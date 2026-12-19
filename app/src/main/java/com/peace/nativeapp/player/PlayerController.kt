package com.peace.nativeapp.player

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import com.peace.nativeapp.data.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 播放控制器单例：连接 MediaSessionService，作为 UI 唯一播放状态源。
 * 队列/进度/播放态通过 Controller 与通知、锁屏、灵动岛天然同步。
 * 播放 URL 由服务器 api/play 解析，按歌曲 key 缓存，切歌时按需补齐。
 */
object PlayerController {
    private var appCtx: Context? = null
    private var controller: MediaController? = null
    private val urlCache = mutableMapOf<String, String>()
    private var resolver: (suspend (Song) -> String?)? = null
    private var songs: List<Song> = emptyList()

    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue
    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing
    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position
    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration
    /** 正在解析播放地址（切歌缓冲中）：UI 显示加载态、屏蔽播放按钮避免操作到旧曲 */
    private val _buffering = MutableStateFlow(false)
    val buffering: StateFlow<Boolean> = _buffering
    /** 播放/暂停点击脉冲：UI 封面据此做点击放大回弹动画 */
    private val _playPulse = MutableStateFlow(0L)
    val playPulse: StateFlow<Long> = _playPulse
    fun pulsePlay() { _playPulse.value++ }

    /** 播放模式：0 单曲循环 / 1 列表循环 / 2 随机 / 3 无限播放(自动加相似歌曲) */
    private val _playMode = MutableStateFlow(1)
    val playMode: StateFlow<Int> = _playMode
    /** 无限模式回调：队列播完/需要加歌时由 UI 补充相似歌曲 */
    var onNeedSimilar: (() -> Unit)? = null
    fun setPlayMode(mode: Int) {
        _playMode.value = mode
        com.peace.nativeapp.data.AppSettings.playMode = mode
        controller?.let { c ->
            when (mode) {
                0 -> { c.repeatMode = Player.REPEAT_MODE_ONE; c.shuffleModeEnabled = false }
                1 -> { c.repeatMode = Player.REPEAT_MODE_ALL; c.shuffleModeEnabled = false }
                2 -> { c.repeatMode = Player.REPEAT_MODE_ALL; c.shuffleModeEnabled = true }
                3 -> { c.repeatMode = Player.REPEAT_MODE_ALL; c.shuffleModeEnabled = false }
            }
        }
    }

    /** 实时读取当前播放位置（ms）——供歌词页 60Hz 逐字扫光使用，比 200ms 轮询更跟手 */
    fun currentPositionMs(): Long =
        controller?.currentPosition?.coerceAtLeast(0) ?: _position.value

    private val handler = Handler(Looper.getMainLooper())
    private var polling = false

    // 锁屏歌词（ColorOS lyricInfo 正道）：歌词数据 + 曲目身份，由 MainViewModel 在歌词加载后注入
    private var lockLyrics: List<com.peace.nativeapp.data.LyricLine> = emptyList()
    private var lockTitle = ""; private var lockArtist = ""; private var lockSongId = ""; private var lockAlbum = ""
    /** 换曲单调递增代次：拒绝迟到的旧歌词贴到新歌 */
    private var lyricGeneration = 0
    /** 已发布 lyricInfo 所属队列 index；切到别的 index 时主动清除，避免旧歌词残留 */
    private var lyricIndex = -1

    /**
     * 歌词加载完成后调用：一次性把完整时间轴构造成 lyricInfo JSON 发布给播放服务。
     * 逐字扫光进度由 ColorOS 从 PlaybackState 读取，无需逐行推送。
     */
    fun setLockLyricData(lyrics: List<com.peace.nativeapp.data.LyricLine>, song: com.peace.nativeapp.data.Song) {
        lockLyrics = lyrics
        lockTitle = song.name; lockArtist = song.artistText
        lockSongId = song.key; lockAlbum = song.album
        lyricGeneration++
        lyricIndex = _currentIndex.value
        publishLyricInfoTimeline()
    }

    /** 构造 lyricInfo JSON 并一次推送给 Service（带曲目身份 + generation） */
    private fun publishLyricInfoTimeline() {
        val ctx = appCtx ?: return
        if (!com.peace.nativeapp.data.AppSettings.lockScreenLyric) return
        val json = com.peace.nativeapp.data.ColorOsLyricPayload.build(
            lockLyrics, lockTitle, lockArtist, lockSongId, lockAlbum, lyricGeneration
        ) ?: return
        val intent = android.content.Intent(ctx, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_LYRIC_INFO
            putExtra(PlaybackService.EXTRA_LYRIC_JSON, json)
            putExtra(PlaybackService.EXTRA_LYRIC_TRACK, "$lockTitle|$lockArtist")
        }
        ctx.startService(intent)
    }

    /** 清除平台 lyricInfo（切歌/关闭开关） */
    private fun clearLyricInfoTimeline() {
        val ctx = appCtx ?: return
        lyricIndex = -1
        ctx.startService(android.content.Intent(ctx, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_LYRIC_INFO
            putExtra(PlaybackService.EXTRA_LYRIC_JSON, "")
        })
    }

    /** 设置页切换锁屏歌词开关：开启立即发布时间轴，关闭则清除 lyricInfo */
    fun refreshLockScreenLyric(enabled: Boolean) {
        if (!enabled) { clearLyricInfoTimeline(); return }
        publishLyricInfoTimeline()
    }

    fun init(context: Context) {
        appCtx = context.applicationContext
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        // 打标记：让 Service 端能准确区分「App 自己的 controller」与「系统/通知栏 controller」。
        // 播放/暂停命令据此外理：自己的放行、通知栏的自己处理并去重，避免双重触发导致点不动。
        val hints = android.os.Bundle().apply { putBoolean("app_self", true) }
        val future = MediaController.Builder(context, token)
            .setConnectionHints(hints)
            .buildAsync()
        future.addListener({
            runCatching { future.get() }?.getOrNull()?.let { ctrl ->
                controller = ctrl
                _playMode.value = com.peace.nativeapp.data.AppSettings.playMode
                setPlayMode(_playMode.value)
                ctrl.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) { _playing.value = isPlaying }
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val idx = mediaItem?.mediaId?.toIntOrNull() ?: return
                        // 切歌：清掉上一首的 lyricInfo，等新歌歌词加载后再发布，避免串歌词
                        if (idx != lyricIndex && lyricIndex != -1) clearLyricInfoTimeline()
                        _currentIndex.value = idx
                        // 切歌时确保当前项的 URI 真的有效：
                        // playQueue 用空 URI 预建 MediaItem、预解析只写 urlCache，
                        // 若只看 urlCache 会误判“已就绪”而保留空 URI → 播完切歌卡死。
                        // 这里检查实际播放项的 URI，空则用缓存或重新解析后替换并续播。
                        if (idx in songs.indices) {
                            val actualUri = controller?.getMediaItemAt(idx)?.localConfiguration?.uri
                            val uriEmpty = actualUri == null || actualUri == android.net.Uri.EMPTY ||
                                actualUri.toString().isBlank()
                            if (uriEmpty) ensureUrl(idx, replaceAndResume = true)
                            else if (urlCache[songs[idx].key].isNullOrEmpty()) ensureUrl(idx)
                        }
                    }
                })
                _playing.value = ctrl.isPlaying
                startPolling()
            }
        }, MoreExecutors.directExecutor())
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        val tick = object : Runnable {
            override fun run() {
                controller?.let { c ->
                    _position.value = c.currentPosition.coerceAtLeast(0)
                    _duration.value = if (c.duration > 0) c.duration else 0L
                    _playing.value = c.isPlaying
                    // 锁屏歌词走 ColorOS lyricInfo 正道：完整时间轴一次发布，
                    // 逐字进度由 SystemUI 从 PlaybackState 读取，这里不再逐行改写 title。
                }
                handler.postDelayed(this, 200)
            }
        }
        handler.post(tick)
    }

    /** 播放请求序号：连点歌曲时，只有最新一次请求允许 setMediaItems+播放，防止旧协程乱序覆盖导致串音 */
    private var playReqSeq = 0

    /** 设置队列并从 index 播放（resolver 用于按需解析服务器播放 URL） */
    fun playQueue(list: List<Song>, startIndex: Int, urlResolver: suspend (Song) -> String?) {
        if (list.isEmpty() || startIndex !in list.indices) return
        val seq = ++playReqSeq
        resolver = urlResolver
        songs = list
        _queue.value = list
        _currentIndex.value = startIndex
        // 立即停掉旧曲 + 进入缓冲态，避免解析期间还播上一首、点播放误操作旧曲
        controller?.stop()
        _buffering.value = true
        CoroutineScope(Dispatchers.Main).launch {
            // 先解析当前曲 URL（用局部 list 捕获，避免读到被后续调用覆盖的成员变量）
            val s = list[startIndex]
            if (urlCache[s.key].isNullOrEmpty()) {
                val u = urlResolver(s)
                if (!u.isNullOrEmpty()) urlCache[s.key] = u!!
            }
            // 关键：URL 解析是挂起点，回来后必须确认自己仍是最新请求，否则丢弃——
            // 这正是"连点第一首没声、点第二首却听到第一首"的根因（旧协程解析完后 setMediaItems 覆盖新歌）。
            if (seq != playReqSeq) return@launch
            val items = list.mapIndexed { i, song -> mediaItem(song, i) }
            controller?.apply {
                setMediaItems(items, startIndex, 0L)
                prepare()
                playWhenReady = true
            }
            _buffering.value = false
            // 预解析前后各一首（同样校验序号，过期则不写缓存影响新队列）
            listOf(startIndex - 1, startIndex + 1).forEach { i ->
                if (seq != playReqSeq) return@forEach
                if (i in list.indices && urlCache[list[i].key].isNullOrEmpty()) {
                    val u = urlResolver(list[i])
                    if (!u.isNullOrEmpty()) urlCache[list[i].key] = u
                }
            }
        }
    }

    private suspend fun ensureUrlSafe(index: Int) {
        if (index !in songs.indices) return
        val s = songs[index]
        if (urlCache[s.key].isNullOrEmpty()) {
            val u = resolver?.invoke(s)
            if (!u.isNullOrEmpty()) urlCache[s.key] = u!!
        }
    }

    private fun ensureUrl(index: Int, replaceAndResume: Boolean = false) {
        if (index !in songs.indices) return
        val s = songs[index]
        CoroutineScope(Dispatchers.Main).launch {
            // 优先用已缓存的 URL，避免重复请求；没有再解析
            val cached = urlCache[s.key]
            val u = if (!cached.isNullOrEmpty()) cached else resolver?.invoke(s)
            if (!u.isNullOrEmpty()) {
                urlCache[s.key] = u!!
                controller?.let { c ->
                    if (index < c.mediaItemCount) {
                        c.replaceMediaItem(index, mediaItem(s, index))
                        // 若替换的是当前正在播放且 URI 原本为空的项，替换后需重新 prepare+播放，
                        // 否则播放器停在空 URI 项上“卡住”，不再自动下一首。
                        if (replaceAndResume && c.currentMediaItemIndex == index) {
                            c.prepare()
                            c.playWhenReady = true
                        }
                    }
                }
            }
        }
    }

    /**
     * 切换音质后重新解析当前曲播放地址并从原进度续播。
     * resolver 内部读取 AppSettings.currentQualityLevel，故调用前先更新 level 即可生效。
     */
    fun reloadCurrentUrl(onDone: (Boolean) -> Unit = {}) {
        val idx = _currentIndex.value
        if (idx !in songs.indices) { onDone(false); return }
        val c = controller
        if (c == null) { onDone(false); return }
        val resumeAt = c.currentPosition.coerceAtLeast(0)
        val wasPlaying = c.isPlaying
        val song = songs[idx]
        CoroutineScope(Dispatchers.Main).launch {
            urlCache.remove(song.key)                       // 丢弃旧档位 URL
            val u = resolver?.invoke(song)                  // 用新 level 重新请求服务器
            if (!u.isNullOrEmpty()) {
                urlCache[song.key] = u
                if (idx < c.mediaItemCount) {
                    c.replaceMediaItem(idx, mediaItem(song, idx))
                    c.seekTo(idx, resumeAt)
                    c.playWhenReady = wasPlaying
                    if (wasPlaying) c.play()
                }
                onDone(true)
            } else {
                // 新档位无 URL：保留原播放，回调失败让 UI 提示
                onDone(false)
            }
        }
    }

    private fun mediaItem(song: Song, index: Int): MediaItem {
        val url = urlCache[song.key].orEmpty()
        return MediaItem.Builder()
            .setMediaId(index.toString())
            .setUri(if (url.isNotEmpty()) android.net.Uri.parse(url) else android.net.Uri.EMPTY)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.name)
                    .setArtist(song.artistText)
                    .setArtworkUri(if (song.cover.isNotEmpty()) android.net.Uri.parse(song.cover) else null)
                    .build()
            )
            .build()
    }

    /**
     * 准备播放队列但暂停（用于 App 重启后恢复上次歌曲）：
     * 解析好 URL、setMediaItems 到目标曲，但不自动出声；用户点播放即可续播。
     */
    fun prepareQueuePaused(list: List<Song>, startIndex: Int, urlResolver: suspend (Song) -> String?) {
        if (list.isEmpty() || startIndex !in list.indices) return
        resolver = urlResolver
        songs = list
        _queue.value = list
        _currentIndex.value = startIndex
        controller?.stop()
        _buffering.value = true
        CoroutineScope(Dispatchers.Main).launch {
            ensureUrlSafe(startIndex)
            val items = list.mapIndexed { i, s -> mediaItem(s, i) }
            controller?.apply {
                setMediaItems(items, startIndex, 0L)
                prepare()
                playWhenReady = false  // 关键：不自动播放
            }
            _buffering.value = false
        }
    }

    fun togglePlay() {
        // 缓冲中忽略播放点击，避免操作到还没切换的旧曲
        if (_buffering.value) return
        pulsePlay()
        controller?.let { if (it.isPlaying) it.pause() else it.play() }
    }
    fun next() = step(1)
    fun prev() = step(-1)

    /** 供诊断：UI 侧 MediaController 是否已连接（未连接时通知栏切歌会静默失败） */
    fun hasController(): Boolean = controller != null

    /** 切歌：先确保目标曲 URL 就绪并替换媒体项，再切换，避免旧曲 buffer 残留出声 */
    private fun step(delta: Int) {
        val c = controller
        if (c == null) {
            PlaybackDiag.log("STEP", "step($delta) ABORT: controller==null (queue=${_queue.value.size})")
            return
        }
        val target = c.currentMediaItemIndex + delta
        if (target !in songs.indices) {
            PlaybackDiag.log("STEP", "step($delta) ABORT: target=$target out of songs.indices=${songs.indices} curIdx=${c.currentMediaItemIndex}")
            return
        }
        PlaybackDiag.log("STEP", "step($delta) GO curIdx=${c.currentMediaItemIndex} target=$target songs=${songs.size} playing=${c.isPlaying}")
        CoroutineScope(Dispatchers.Main).launch {
            // 确保目标 URL 已解析并写入缓存 + 替换媒体项（这样切过去立即是新曲，不会放旧 buffer）
            ensureUrlSafe(target)
            if (target < c.mediaItemCount) {
                val s = songs[target]
                c.replaceMediaItem(target, mediaItem(s, target))
            }
            // stop 清掉当前旧曲的 buffer，再从目标曲从头播放（playWhenReady 保持当前播放意图）
            val shouldPlay = c.isPlaying
            c.stop()
            c.seekTo(target, 0L)
            c.prepare()
            c.playWhenReady = true
            if (shouldPlay) c.play()
            PlaybackDiag.log("STEP", "step($delta) DONE -> seekTo($target) shouldPlay=$shouldPlay")
        }
    }

    fun seekTo(fraction: Float) {
        controller?.let { c ->
            val d = c.duration
            if (d > 0) {
                c.seekTo((d * fraction.coerceIn(0f, 1f)).toLong())
                // 拖动进度条/点击歌词定位后自动续播，不因定位操作而暂停。
                if (!c.isPlaying) c.play()
            }
        }
    }

    /**
     * 清空播放列表：保留当前正在播放的歌（播放不中断），移除其余所有队列项。
     * 供播放列表面板「清除」按钮调用。
     */
    fun clearQueue() {
        val cur = songs.getOrNull(_currentIndex.value)
        val newList = if (cur != null) listOf(cur) else emptyList()
        songs = newList
        _queue.value = newList
        _currentIndex.value = if (newList.isEmpty()) 0 else 0
        controller?.let { c ->
            val items = newList.mapIndexed { i, s -> mediaItem(s, i) }
            c.setMediaItems(items, 0, 0L)
        }
    }

    /** 拖动调整顺序：同步 UI 队列 + 重建 Session 队列 */
    fun moveItem(from: Int, to: Int) {
        val list = _queue.value.toMutableList()
        if (from !in list.indices || to !in list.indices) return
        val item = list.removeAt(from)
        list.add(to, item)
        songs = list
        _queue.value = list
        val cur = _currentIndex.value
        val newCur = when {
            cur == from -> to
            from < cur && to >= cur -> cur - 1
            from > cur && to <= cur -> cur + 1
            else -> cur
        }
        _currentIndex.value = newCur
        // 同步重建 MediaSession 队列：先确保当前曲 URL 已解析写入缓存，避免 setMediaItems 时
        // 当前曲是 Uri.EMPTY 导致无声/暂停。保留当前进度与播放状态。
        CoroutineScope(Dispatchers.Main).launch {
            ensureUrlSafe(newCur)
            val items = list.mapIndexed { i, s -> mediaItem(s, i) }
            val resumeAt = controller?.currentPosition ?: 0L
            val wasPlaying = controller?.isPlaying ?: false
            controller?.setMediaItems(items, newCur, resumeAt)
            controller?.playWhenReady = wasPlaying
        }
    }

    /** 播放倍速（ExoPlayer 参数） */
    fun setSpeed(speed: Float) {
        controller?.setPlaybackParameters(
            androidx.media3.common.PlaybackParameters(speed.coerceIn(0.25f, 3f))
        )
    }

    /** 切换音效 EQ：通知播放服务应用预设（同进程 SharedPreferences 共享） */
    fun setEq(preset: String) {
        val ctx = appCtx ?: return
        val intent = android.content.Intent(ctx, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_EQ
            putExtra(PlaybackService.EXTRA_PRESET, preset)
        }
        ctx.startService(intent)
    }

    /** 切换「允许与其他应用同时播放」后，通知播放服务刷新音频焦点策略 */
    fun refreshAudioFocus() {
        val ctx = appCtx ?: return
        val intent = android.content.Intent(ctx, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_AUDIO_FOCUS
        }
        ctx.startService(intent)
    }

    /** 追加歌曲到当前播放队列末尾（不打断当前播放） */
    fun addToQueue(newSongs: List<Song>, onDone: ((Int) -> Unit)? = null) {
        if (newSongs.isEmpty()) { onDone?.invoke(0); return }
        CoroutineScope(Dispatchers.Main).launch {
            var added = 0
            newSongs.forEach { s ->
                if (songs.none { it.key == s.key }) {
                    songs = songs + s
                    added++
                }
            }
            _queue.value = songs
            // 同步到 MediaSession 队列（保留当前播放项与进度）
            val cur = _currentIndex.value.coerceIn(0, songs.size - 1)
            val items = songs.mapIndexed { i, s -> mediaItem(s, i) }
            controller?.setMediaItems(items, cur, controller?.currentPosition ?: 0L)
            onDone?.invoke(added)
        }
    }

    /** 追加歌曲到指定歌曲之后（"下一首播放"） */
    fun addNext(song: Song, onDone: ((Boolean) -> Unit)? = null) {
        CoroutineScope(Dispatchers.Main).launch {
            ensureUrlSafeFor(song)
            val cur = _currentIndex.value
            val insertAt = (cur + 1).coerceAtMost(songs.size)
            val list = songs.toMutableList()
            if (list.none { it.key == song.key }) {
                list.add(insertAt, song)
                songs = list
                _queue.value = list
                val items = songs.mapIndexed { i, s -> mediaItem(s, i) }
                controller?.setMediaItems(items, cur, controller?.currentPosition ?: 0L)
                onDone?.invoke(true)
            } else onDone?.invoke(false)
        }
    }

    private suspend fun ensureUrlSafeFor(s: Song) {
        if (urlCache[s.key].isNullOrEmpty()) resolver?.invoke(s)?.let { urlCache[s.key] = it }
    }

    private var sleepRunnable: Runnable? = null
    /** 定时关闭：分钟数，0=取消；到点暂停播放 */
    fun setSleepTimer(minutes: Int) {
        sleepRunnable?.let { handler.removeCallbacks(it) }
        sleepRunnable = null
        if (minutes > 0) {
            val r = Runnable { controller?.pause() }
            sleepRunnable = r
            handler.postDelayed(r, minutes * 60_000L)
        }
    }

    fun release() {
        controller?.release()
        controller = null
        polling = false
        handler.removeCallbacksAndMessages(null)
    }
}
