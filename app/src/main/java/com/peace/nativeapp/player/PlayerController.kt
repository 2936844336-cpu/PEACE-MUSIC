package com.peace.nativeapp.player

import coil.imageLoader
import coil.request.ImageRequest
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.HeartRating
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
import kotlinx.coroutines.withTimeoutOrNull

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
    /** 智能换源回调（播放失败时调用）：返回 Pair(新URL, 命中平台)。由 ViewModel 注入 VipFallbackResolver。 */
    var altSourceResolver: (suspend (Song, Set<String>) -> Pair<String?, String?>)? = null
    /** 当前歌已尝试过的音源平台（smartSwitchTried）：播放失败换源时跳过，避免反复试同一个坏源 */
    private val smartSwitchTried = mutableSetOf<String>()
    /** 正在智能换源：UI 显示"正在切换音源"轻提示 */
    private val _switchingSource = MutableStateFlow(false)
    val switchingSource: StateFlow<Boolean> = _switchingSource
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
    /** 已缓冲位置(ms)：进度条暗影用。ExoPlayer bufferedPosition，覆盖当前已下载音频段 */
    private val _buffered = MutableStateFlow(0L)
    val buffered: StateFlow<Long> = _buffered
    /** 正在解析播放地址（切歌缓冲中）：UI 显示加载态、屏蔽播放按钮避免操作到旧曲 */
    private val _buffering = MutableStateFlow(false)
    val buffering: StateFlow<Boolean> = _buffering
    /** buffering 置位时刻（elapsedRealtime），用于看门狗自愈：解析协程崩溃时不会永久卡死播放按钮 */
    private var bufferingSinceMs = 0L
    private fun markBuffering(on: Boolean) {
        bufferingSinceMs = if (on) android.os.SystemClock.elapsedRealtime() else 0L
        _buffering.value = on
    }
    private fun bufferingStuck(): Boolean =
        _buffering.value && bufferingSinceMs > 0L &&
            (android.os.SystemClock.elapsedRealtime() - bufferingSinceMs) > BUFFERING_TIMEOUT_MS
    /** resolver 统一异常保护：解析失败只当作"无 URL"，绝不让协程崩溃导致 buffering 卡死/队列不播放 */
    private suspend fun safeResolve(s: Song): String? =
        runCatching { resolver?.invoke(s) }.getOrNull().takeUnless { it.isNullOrEmpty() }
    /** 播放/暂停点击脉冲：UI 封面据此做点击放大回弹动画 */
    private val _playPulse = MutableStateFlow(0L)
    val playPulse: StateFlow<Long> = _playPulse
    fun pulsePlay() { _playPulse.value++ }

    /** 循环模式（与随机/自动续播解耦）：0 单曲循环 / 1 列表循环 */
    private val _playMode = MutableStateFlow(1)
    val playMode: StateFlow<Int> = _playMode
    /** 随机播放独立开关：可与自动续播共存 */
    private val _shuffle = MutableStateFlow(false)
    val shuffle: StateFlow<Boolean> = _shuffle
    /** 自动续播独立开关：可与随机共存，再次点击取消并清空续播列表 */
    private val _autoContinue = MutableStateFlow(false)
    val autoContinue: StateFlow<Boolean> = _autoContinue
    /** 随机前的原始顺序快照：关随机时据此还原；进入随机时以当前曲为锚点打乱 */
    private var originalSongs: List<Song> = emptyList()
    /** 自动续播回调：队列播完/需要加歌时由 UI 补充相似歌曲；取消时清空续播列表 */
    var onNeedSimilar: (() -> Unit)? = null
    var onClearSimilar: (() -> Unit)? = null

    /** 循环模式切换：0 单曲 / 1 列表（不影响随机与自动续播） */
    fun setPlayMode(mode: Int) {
        val m = mode.coerceIn(0, 1)
        _playMode.value = m
        com.peace.nativeapp.data.AppSettings.playMode = m
        controller?.repeatMode = if (m == 0) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL
        PlaybackService.requestIslandSync()
    }

    /** 随机开关：物理打乱/还原列表，让手动"下一首"也按乱序走 */
    fun setShuffle(on: Boolean) {
        if (_shuffle.value == on) return
        val prevShuffle = _shuffle.value
        _shuffle.value = on
        com.peace.nativeapp.data.AppSettings.shuffleEnabled = on
        applyShuffle(prevShuffle, on)
        controller?.shuffleModeEnabled = false // 列表已物理打乱，原生 shuffle 恒关避免二次打乱
        PlaybackService.requestIslandSync()
    }

    /**
     * 自动续播开关：可与随机共存。
     * 关闭时清空自动补充的相似歌曲（队列回到进入续播前的规模），并停止继续补歌。
     */
    fun setAutoContinue(on: Boolean) {
        if (_autoContinue.value == on) return
        _autoContinue.value = on
        com.peace.nativeapp.data.AppSettings.autoContinue = on
        if (on) onNeedSimilar?.invoke()
        else onClearSimilar?.invoke()
    }

    /**
     * 切换随机模式时重排队列。进入随机：以当前正在播放的曲为锚点固定在当前 index，
     * 其余曲随机洗牌；退出随机：还原进入前的原始顺序（当前曲仍固定在当前 index）。
     * 重建 MediaItem 时用 setMediaItems(items, curIdx, 当前进度) 保持播放不中断。
     */
    private fun applyShuffle(wasShuffle: Boolean, wantShuffle: Boolean) {
        val c = controller ?: return
        if (wasShuffle == wantShuffle) return
        val cur = _currentIndex.value
        if (songs.size < 2) return
        if (wantShuffle) {
            originalSongs = songs.toList()
            val anchor = songs.getOrNull(cur)
            val pool = songs.filterIndexed { i, _ -> i != cur }.shuffled()
            val reordered = ArrayList<Song>(songs.size)
            // 把锚点插回原位置，其余填乱序
            var pi = 0
            for (i in songs.indices) {
                if (i == cur && anchor != null) reordered.add(anchor)
                else if (pi < pool.size) reordered.add(pool[pi++])
            }
            songs = reordered
        } else {
            val anchor = songs.getOrNull(cur)
            val base = if (originalSongs.isNotEmpty()) originalSongs else songs
            val pool = base.filterIndexed { i, _ -> base.getOrNull(i)?.key != anchor?.key }
            val reordered = ArrayList<Song>(base.size)
            var pi = 0
            for (i in base.indices) {
                if (base[i].key == anchor?.key && anchor != null) reordered.add(anchor)
                else if (pi < pool.size) reordered.add(pool[pi++])
            }
            songs = reordered
        }
        _queue.value = songs
        val keepIdx = cur.coerceIn(0, songs.size - 1)
        val pos = runCatching { c.currentPosition }.getOrDefault(0L)
        val wasPlaying = runCatching { c.isPlaying }.getOrDefault(false)
        val items = songs.mapIndexed { i, s -> mediaItem(s, i) }
        runCatching {
            c.setMediaItems(items, keepIdx, pos)
            c.playWhenReady = wasPlaying
        }.onFailure { PlaybackDiag.log("SHUFFLE", "applyShuffle fail: $it") }
        PlaybackDiag.log("SHUFFLE", "shuffle=$wantShuffle size=${songs.size} anchor=$keepIdx")
    }

    /** 实时读取当前播放位置（ms）——供歌词页 60Hz 逐字扫光使用，比 200ms 轮询更跟手 */
    fun currentPositionMs(): Long =
        controller?.currentPosition?.coerceAtLeast(0) ?: _position.value

    private val handler = Handler(Looper.getMainLooper())
    /** UI 播放态防抖：过滤交接/seek 瞬间 isPlaying=false 的短尖峰，避免播放按钮跳动。 */
    private var pendingPause: Runnable? = null
    private var polling = false

    // 锁屏歌词（ColorOS lyricInfo 正道）：歌词数据 + 曲目身份，由 MainViewModel 在歌词加载后注入
    private var lockLyrics: List<com.peace.nativeapp.data.LyricLine> = emptyList()
    private var lockTitle = ""; private var lockArtist = ""; private var lockSongId = ""; private var lockAlbum = ""
    /** 换曲单调递增代次：拒绝迟到的旧歌词贴到新歌 */
    private var lyricGeneration = 0
    /** 已发布 lyricInfo 所属队列 index；切到别的 index 时主动清除，避免旧歌词残留 */
    private var lyricIndex = -1
    /** 上一次 onMediaItemTransition 对应歌曲 key：区分"真正切歌"与"换源替换同一首 URI"（跨进程回调也会触发 transition） */
    private var lastTransitionKey: String? = null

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
        PlaybackService.updateVivoIslandLyrics(
            if (lyricIndex >= 0) lyricIndex.toString() else null,
            lyrics,
        )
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

    /**
     * 当前曲混音锚点：过滤元数据行后的首句开唱 / 末句结束时间（ms）。
     * 只在歌词属于当前队列项时返回，避免切歌后残留旧歌词时间。
     */
    fun currentMixPoints(): com.peace.nativeapp.player.SongMixPoints {
        if (lockLyrics.isEmpty() || lyricIndex != _currentIndex.value) {
            return com.peace.nativeapp.player.SongMixPoints(null, null)
        }
        return com.peace.nativeapp.player.LyricMixPointExtractor.extract(lockLyrics)
    }

    /**
     * 当前曲最后一句人声结束时间（ms）——用提取器过滤「作词/作曲/歌名-歌手」等元数据行。
     * 供交叉淡化控制器避开尾奏静音段：人声唱完即切入下一首。
     */
    fun lastLyricEndMs(): Long? = currentMixPoints().lastVocalEndMs

    /**
     * 取队列 index 对应歌曲的混音锚点（预加载下一首时算 entryPositionMs 用）。
     * 优先读歌词缓存，未命中则联网拉取（带超时），解析后过滤元数据行。
     * 任何失败返回 null → 控制器回退「从头播放 + 固定窗口淡化」，绝不卡住切歌。
     */
    suspend fun mixPointsForIndex(index: Int): com.peace.nativeapp.player.SongMixPoints? {
        val song = songs.getOrNull(index) ?: return null
        return withTimeoutOrNull(4500L) {
            runCatching {
                val rawLrc: String
                val tlyric: String
                val roma: String
                val ruby: String
                if (song.isLocal && song.localLyric.isNotBlank()) {
                    rawLrc = song.localLyric; tlyric = ""; roma = ""; ruby = ""
                } else {
                    val key = com.peace.nativeapp.data.LyricCache.key(
                        song.name, song.platform, song.songId, song.artistText
                    )
                    var data = com.peace.nativeapp.data.LyricCache.get(key)
                    if (data == null || (data.yrc.isBlank() && data.lrc.isBlank())) {
                        data = com.peace.nativeapp.data.ApiClient.lyric(
                            song.name, song.platform, song.songId, song.artistText
                        )
                        if (data != null && (data.yrc.isNotBlank() || data.lrc.isNotBlank())) {
                            com.peace.nativeapp.data.LyricCache.save(key, data)
                        }
                    }
                    if (data == null) return@runCatching null
                    rawLrc = if (data.yrc.isNotBlank()) data.yrc else data.lrc
                    tlyric = data.tlyric; roma = data.roma; ruby = data.ruby
                }
                if (rawLrc.isBlank()) return@runCatching null
                val lines = com.peace.nativeapp.data.LyricParser.parse(rawLrc, tlyric, roma, true, ruby)
                com.peace.nativeapp.player.LyricMixPointExtractor.extract(lines)
            }.getOrNull()
        }
    }

    /** 【测试】触发一次交叉淡化，供自动混音设置页的一键验证按钮调用 */
    fun testCrossfade() {
        val ctx = appCtx ?: return
        try {
            ctx.startService(android.content.Intent(ctx, PlaybackService::class.java).apply {
                action = PlaybackService.ACTION_TEST_CROSSFADE
            })
        } catch (t: Throwable) {
            PlaybackDiag.log("XFADE", "test intent failed: ${t.message}")
        }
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
        val appContext = context.applicationContext
        appCtx = appContext
        // 【v464】已有 controller 时直接复用：换桌面图标等场景 MainActivity 重建会再次调用 init，
        // 老逻辑会 release 旧 controller → MediaControllerImplBase 在 Handler 里 unbindService 时
        // 抛 IllegalArgumentException: Service not registered 导致闪退。
        if (controller != null) return
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        // 打标记：让 Service 端能准确区分「App 自己的 controller」与「系统/通知栏 controller」。
        // 播放/暂停命令据此外理：自己的放行、通知栏的自己处理并去重，避免双重触发导致点不动。
        val hints = android.os.Bundle().apply { putBoolean("app_self", true) }
        val future = MediaController.Builder(appContext, token)
            .setConnectionHints(hints)
            .buildAsync()
        future.addListener({
            runCatching { future.get() }?.getOrNull()?.let { ctrl ->
                controller = ctrl
                // 恢复三个独立开关：循环 / 随机 / 自动续播（互不影响、可共存）
                _playMode.value = com.peace.nativeapp.data.AppSettings.playMode
                _shuffle.value = com.peace.nativeapp.data.AppSettings.shuffleEnabled
                _autoContinue.value = com.peace.nativeapp.data.AppSettings.autoContinue
                ctrl.repeatMode = if (_playMode.value == 0) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL
                ctrl.shuffleModeEnabled = false // 列表物理打乱，原生 shuffle 恒关
                ctrl.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) {
                            pendingPause?.let { handler.removeCallbacks(it) }
                            pendingPause = null
                            _playing.value = true
                        } else {
                            // 延迟确认暂停：交接/seek 瞬间的 false 尖峰会在 240ms 内被 true 取消，
                            // 真正暂停则以 controller 实时状态落定，避免按钮来回跳。
                            pendingPause?.let { handler.removeCallbacks(it) }
                            val r = Runnable {
                                _playing.value = controller?.isPlaying == true
                                pendingPause = null
                            }
                            pendingPause = r
                            handler.postDelayed(r, 240L)
                        }
                    }
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val idx = mediaItem?.mediaId?.toIntOrNull() ?: return
                        // 【换源死循环修复】智能换源走 replaceMediaItem 换同一首的 URI，跨进程仍会触发本回调，
                        // 但歌曲 key 不变。只有真正切到"另一首歌"才可重置换源去重集合，否则会把刚失败的
                        // 平台从 smartSwitchTried 清掉 → 下一轮换源又换回坏源 → 无限识别换源/一直转圈。
                        val songKey = songs.getOrNull(idx)?.key
                        val songChanged = songKey != null && songKey != lastTransitionKey
                        if (songChanged) {
                            lastTransitionKey = songKey
                            if (smartSwitchTried.isNotEmpty()) smartSwitchTried.clear()
                            // 切歌：清掉上一首的 lyricInfo，等新歌歌词加载后再发布，避免串歌词
                            PlaybackService.updateVivoIslandLyrics(null, null)
                            if (idx != lyricIndex && lyricIndex != -1) clearLyricInfoTimeline()
                        }
                        _currentIndex.value = idx
                        PlaybackService.requestIslandSync()
                        // 【自动续播】开关打开时切到队尾倒数第2首就请求补相似歌曲，
                        // 放在播放器回调里最可靠（只依赖真实切歌事件）。与随机完全独立、可共存。
                        if (_autoContinue.value && songs.isNotEmpty() && idx >= songs.size - 2) {
                            onNeedSimilar?.invoke()
                        }
                        // 切歌时确保当前项的 URI 真的有效：若为空则用缓存/重新解析后静默替换。
                        // 关键：替换 URI 不再 prepare()/playWhenReady 反复切换——那是"播放暂停按钮乱跳"的根因。
                        // 播放器对当前项 replaceMediaItem 后会自动续上，UI 播放态由 onIsPlayingChanged 单一驱动。
                        if (idx in songs.indices) {
                            val actualUri = controller?.getMediaItemAt(idx)?.localConfiguration?.uri
                            val uriEmpty = actualUri == null || actualUri == android.net.Uri.EMPTY ||
                                actualUri.toString().isBlank()
                            if (uriEmpty) ensureUrl(idx) // 静默替换，不打断播放态
                        }
                        // 【v402 预缓存】自然切歌（自动播下一首）也预热后续曲到磁盘缓存
                        sendPreloadHint(idx)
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
                // 【卡死修复】轮询看门狗：缓冲态异常滞留超时自动清除，无需用户点击/重启
                if (bufferingStuck()) {
                    markBuffering(false)
                    PlaybackDiag.log("PLAY", "tick: buffering watchdog cleared stuck flag")
                }
                controller?.let { c ->
                    val pos = c.currentPosition.coerceAtLeast(0)
                    val dur = if (c.duration > 0) c.duration else 0L
                    _position.value = pos
                    _duration.value = dur
                    _buffered.value = c.bufferedPosition.coerceAtLeast(0)
                    _playing.value = c.isPlaying
                    // 兜底同步索引：交叉淡化扶正后底层 player 被替换，可能不会重发
                    // onMediaItemTransition，这里轮询校正 UI 当前曲目索引。
                    val idxNow = c.currentMediaItemIndex
                    if (idxNow >= 0 && idxNow != _currentIndex.value) _currentIndex.value = idxNow
                    // 锁屏歌词走 ColorOS lyricInfo 正道：完整时间轴一次发布，
                    // 逐字进度由 SystemUI 从 PlaybackState 读取，这里不再逐行改写 title。
                }
                handler.postDelayed(this, 200)
            }
        }
        handler.post(tick)
    }

    /**
     * 双播放器扶正后立即重同步 UI：MediaSession 换 player 后 controller 会自动跟随新 player，
     * 但进度/播放态/索引做一次强制刷新，确保进度条立刻恢复可拖动（修复"自动播放后拖不动进度条"）。
     */
    fun resyncAfterPromote(expectedIdx: Int = -1) {
        fun syncOnce(tag: String) {
            controller?.let { c ->
                val idxNow = runCatching { c.currentMediaItemIndex }.getOrDefault(-1)
                // 【v450】MediaController 重绑未完成时 idxNow 还是旧歌（日志 idx=33，+160 才 idx=34）。
                // 把旧 idx 写进 UI 会让封面先切回旧歌再切新歌（切画面卡一下）。idx 不符则本次整段跳过，
                // 等后续 +160/+480 读到新 idx 再刷新。
                if (expectedIdx >= 0 && idxNow != expectedIdx) {
                    PlaybackDiag.log("AM", "resync($tag) skip stale idx=$idxNow expected=$expectedIdx")
                    return@let
                }
                if (idxNow >= 0) _currentIndex.value = idxNow
                _position.value = runCatching { c.currentPosition }.getOrDefault(0L).coerceAtLeast(0)
                // 重绑窗口内 c.duration 可能暂读到 0：读到 0 时保留 UI 已有 duration，别清成 0
                val dur = runCatching { c.duration }.getOrDefault(0L)
                if (dur > 0) _duration.value = dur
                _buffered.value = runCatching { c.bufferedPosition }.getOrDefault(0L).coerceAtLeast(0)
                val nowPlaying = runCatching { c.isPlaying }.getOrDefault(false)
                _playing.value = nowPlaying
                markBuffering(false)
                PlaybackDiag.log("AM", "resync($tag) idx=$idxNow dur=$dur pos=${_position.value} playing=$nowPlaying")
            }
            if (!polling) startPolling()
        }
        // 文档 §7 step6：扶正换代理后必须重建同步，否则界面进度/播放键会冻结错乱。
        // MediaController 重绑是异步的，单次 resync 可能落在窗口内 → 立即 + 两次延迟兜底。
        syncOnce("now")
        handler.postDelayed({ syncOnce("+160") }, 160L)
        handler.postDelayed({ syncOnce("+480") }, 480L)
    }

    /** 播放请求序号：连点歌曲时，只有最新一次请求允许 setMediaItems+播放，防止旧协程乱序覆盖导致串音 */
    private var playReqSeq = 0

    /** 设置队列并从 index 播放（resolver 用于按需解析服务器播放 URL） */
    fun playQueue(list: List<Song>, startIndex: Int, urlResolver: suspend (Song) -> String?) {
        if (list.isEmpty() || startIndex !in list.indices) return
        val seq = ++playReqSeq
        resolver = urlResolver
        // 随机模式下点歌：立即按选中曲为锚点打乱列表，之后"下一首"就走乱序。
        // 原始顺序留档，关闭随机时 applyShuffle 会还原。
        val ordered: List<Song>
        if (_shuffle.value && list.size >= 2) {
            originalSongs = list.toList()
            val anchor = list.getOrNull(startIndex)
            val pool = list.filterIndexed { i, _ -> i != startIndex }.shuffled()
            val reordered = ArrayList<Song>(list.size)
            var pi = 0
            for (i in list.indices) {
                if (i == startIndex && anchor != null) reordered.add(anchor)
                else if (pi < pool.size) reordered.add(pool[pi++])
            }
            ordered = reordered
        } else {
            if (!_shuffle.value) originalSongs = list.toList()
            ordered = list
        }
        songs = ordered
        _queue.value = ordered
        _currentIndex.value = startIndex
        // 立即停掉旧曲 + 进入缓冲态，避免解析期间还播上一首、点播放误操作旧曲
        controller?.stop()
        markBuffering(true)
        CoroutineScope(Dispatchers.Main).launch {
            // 【卡死修复】try/finally 保证任何退出路径（异常/取消/return）都清除缓冲态，
            // 否则 _buffering 永久为 true 会让 togglePlay 吞掉所有播放点击，只能重启恢复。
            try {
                // 先解析当前曲 URL（用局部 ordered 捕获，避免读到被后续调用覆盖的成员变量；
                // ordered 是已按随机模式打乱后的顺序，与 songs/_queue 一致）
                val s = ordered[startIndex]
                if (urlCache[s.key].isNullOrEmpty()) {
                    val u = safeResolve(s)
                    if (!u.isNullOrEmpty()) urlCache[s.key] = u!!
                }
                // 关键：URL 解析是挂起点，回来后必须确认自己仍是最新请求，否则丢弃——
                // 这正是"连点第一首没声、点第二首却听到第一首"的根因（旧协程解析完后 setMediaItems 覆盖新歌）。
                if (seq != playReqSeq) return@launch
                val items = ordered.mapIndexed { i, song -> mediaItem(song, i) }
                controller?.apply {
                    setMediaItems(items, startIndex, 0L)
                    prepare()
                    playWhenReady = true
                }
                // 【转圈修复】当前曲 URL 已就绪并提交播放，立即解除缓冲态；UI 不再被后续
                // 相邻曲的慢解析卡在转圈。此时即使相邻曲还没解析完，播放页也应显示播放/暂停按钮。
                if (seq == playReqSeq) markBuffering(false)
                // 预解析前后各一首（同样校验序号，过期则不写缓存影响新队列）
                // 关键：解析到 URL 后必须 replaceMediaItem 把真实 URI 写入队列项，
                // 否则 ExoPlayer 看到的是 Uri.EMPTY 占位，无法预缓冲下一首（这就是"没有预加载"的根因）。
                listOf(startIndex - 1, startIndex + 1).forEach { i ->
                    if (seq != playReqSeq) return@forEach
                    if (i in ordered.indices && urlCache[ordered[i].key].isNullOrEmpty()) {
                        val u = safeResolve(ordered[i])
                        if (!u.isNullOrEmpty()) {
                            urlCache[ordered[i].key] = u
                            if (i < (controller?.mediaItemCount ?: 0)) {
                                controller?.replaceMediaItem(i, mediaItem(ordered[i], i))
                            }
                        }
                    }
                }
                // 【v402 预缓存】把当前曲 + 相邻曲的 URL 发给 Service 后台预热到磁盘缓存
                sendPreloadHint(startIndex)
            } finally {
                // 只有最新请求才负责清缓冲态，避免旧请求 finally 误清掉新请求的加载态
                if (seq == playReqSeq) markBuffering(false)
            }
        }
    }

    /**
     * 把当前曲与相邻两首的已解析 URL 发给播放服务预热（只发已缓存的真实 URL）。
     * 通过 Intent 传递，跨进程；Service 侧 AudioCache 后台下载到磁盘缓存。
     */
    private fun sendPreloadHint(center: Int) {
        val ctx = appCtx ?: return
        val urls = listOf(center, center + 1, center + 2)
            .mapNotNull { i -> songs.getOrNull(i)?.let { urlCache[it.key] } }
            .filter { it.isNotBlank() }
            .toTypedArray()
        if (urls.isEmpty()) return
        try {
            ctx.startService(android.content.Intent(ctx, PlaybackService::class.java).apply {
                action = PlaybackService.ACTION_PRELOAD
                putExtra(PlaybackService.EXTRA_PRELOAD_URLS, urls)
            })
        } catch (t: Throwable) {
            // 预热失败不影响播放
        }
    }

    private suspend fun ensureUrlSafe(index: Int) {
        if (index !in songs.indices) return
        val s = songs[index]
        if (urlCache[s.key].isNullOrEmpty()) {
            val u = safeResolve(s)
            if (!u.isNullOrEmpty()) urlCache[s.key] = u!!
        }
    }

    private fun ensureUrl(index: Int) {
        if (index !in songs.indices) return
        val s = songs[index]
        CoroutineScope(Dispatchers.Main).launch {
            // 优先用已缓存的 URL，避免重复请求；没有再解析
            val cached = urlCache[s.key]
            val u = if (!cached.isNullOrEmpty()) cached else safeResolve(s)
            if (!u.isNullOrEmpty()) {
                urlCache[s.key] = u!!
                controller?.let { c ->
                    if (index < c.mediaItemCount) {
                        c.replaceMediaItem(index, mediaItem(s, index))
                        // 不调用 prepare()/playWhenReady：那会让 isPlaying 抖动→播放按钮乱跳。
                        // 若是当前项且处于空 URI 卡住态，用 seekTo 到自身位置触发重新加载（不切歌、不改播放态）。
                        if (c.currentMediaItemIndex == index && c.playbackState == Player.STATE_BUFFERING) {
                            runCatching { c.seekTo(index, c.currentPosition) }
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
            val u = safeResolve(song)                       // 用新 level 重新请求服务器（异常已保护）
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
        val url = urlCache[song.key].orEmpty().ifEmpty { song.localUri }
        val loop = VivoIslandProtocol.vivoLoopMode(_playMode.value, _shuffle.value)
        val extras = android.os.Bundle().apply {
            putLong(VivoIslandProtocol.SUPPORT_EVENT_KEY, VivoIslandProtocol.SUPPORT_EVENT)
            putLong(VivoIslandProtocol.LOOP_MODE_KEY, loop.toLong())
        }
        return MediaItem.Builder()
            .setMediaId(index.toString())
            .setUri(if (url.isNotEmpty()) android.net.Uri.parse(url) else android.net.Uri.EMPTY)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.name)
                    .setArtist(song.artistText)
                    .setArtworkUri(if (song.cover.isNotEmpty()) android.net.Uri.parse(song.cover) else null)
                    .setOverallRating(HeartRating(VivoIslandBridge.isFavorite(song)))
                    .setExtras(extras)
                    .build()
            )
            .build()
    }

    /**
     * 供 vivo 原子岛外部列表点播立即返回队列快照。必须与当前 songs/_queue 同步；
     * 未解析的在线曲保留 Uri.EMPTY 占位，由 playQueue 协程解析后替换。
     */
    fun snapshotIslandMediaItems(): List<MediaItem> =
        songs.mapIndexed { index, song -> mediaItem(song, index) }

    /**
     * 准备播放队列但暂停（用于 App 重启后恢复上次歌曲）：
     * 解析好 URL、setMediaItems 到目标曲，但不自动出声；用户点播放即可续播。
     */
    fun prepareQueuePaused(list: List<Song>, startIndex: Int, urlResolver: suspend (Song) -> String?) {
        if (list.isEmpty() || startIndex !in list.indices) return
        val seq = ++playReqSeq   // 队列被替换，作废旧 step 协程
        resolver = urlResolver
        songs = list
        _queue.value = list
        _currentIndex.value = startIndex
        controller?.stop()
        markBuffering(true)
        CoroutineScope(Dispatchers.Main).launch {
            // 【卡死修复】try/finally 保证缓冲态一定被清除，即使解析异常/协程取消
            try {
                ensureUrlSafe(startIndex)
                if (seq != playReqSeq) return@launch
                val items = list.mapIndexed { i, s -> mediaItem(s, i) }
                controller?.apply {
                    setMediaItems(items, startIndex, 0L)
                    prepare()
                    playWhenReady = false  // 关键：不自动播放
                }
            } finally {
                if (seq == playReqSeq) markBuffering(false)
            }
        }
    }

    fun togglePlay() {
        // 缓冲中忽略播放点击，避免操作到还没切换的旧曲。
        // 【卡死修复】看门狗：若缓冲态异常滞留超过阈值，强制放行，杜绝"点播放没反应只能重启"。
        if (_buffering.value) {
            if (bufferingStuck()) {
                markBuffering(false)
                PlaybackDiag.log("PLAY", "togglePlay: buffering stuck >${BUFFERING_TIMEOUT_MS}ms, force clear")
            } else return
        }
        val c = controller
        if (c == null) {
            constableReconnect()
            return
        }
        pulsePlay()
        runCatching { if (c.isPlaying) c.pause() else c.play() }
            .onFailure { PlaybackDiag.log("PLAY", "togglePlay fail: $it") }
    }

    /** controller 引用失效时请求 Service 重新初始化 App 侧 controller（进程被回收后可能发生）。 */
    private fun constableReconnect() {
        appCtx?.let { init(it) }
    }
    fun next() = step(1)
    fun prev() = step(-1)

    /** 供诊断：UI 侧 MediaController 是否已连接（未连接时通知栏切歌会静默失败） */
    fun hasController(): Boolean = controller != null

    /** 供 Legato 淡入淡出分析：按队列索引取已解析的播放 URL（未解析返回空串）。 */
    fun uriAt(index: Int): String {
        val song = songs.getOrNull(index) ?: return ""
        return urlCache[song.key].orEmpty()
    }

    /** 供 Legato 分析：当前实际队列长度。 */
    fun queueSize(): Int = songs.size

    /**
     * 供真双播放器 crossfade：确保从 startIndex 起的若干首 URL 就绪，返回队列 MediaItem 快照。
     * 副播放器用这份快照加载，seekTo(nextIndex) 时才不会遇到 Uri.EMPTY。
     * 注意：这是挂起函数，在后台解析缺失 URL；返回的主播放器当前项 URI 不受影响。
     */
    suspend fun prepareQueueItems(startIndex: Int, count: Int): List<MediaItem> {
        val snapshot = songs
        if (snapshot.isEmpty()) return emptyList()
        // 确保 startIndex 及其后一首 URL 就绪（副播放器马上要播 startIndex）
        for (i in startIndex..(startIndex + 1).coerceAtMost(snapshot.lastIndex)) {
            val s = snapshot.getOrNull(i) ?: continue
            if (urlCache[s.key].isNullOrEmpty()) {
                val u = safeResolve(s)
                if (!u.isNullOrEmpty()) urlCache[s.key] = u
            }
        }
        // 预热下一首封面到 Coil 内存缓存：扶正切歌瞬间 AsyncImage 命中缓存直接出图，
        // 不再"先灰框后加载"闪一下（文档 §7 step10：封面由播放状态驱动，但需提前备好）。
        appCtx?.let { ctx ->
            snapshot.getOrNull(startIndex)?.let { s ->
                if (s.cover.isNotEmpty()) {
                    runCatching {
                        val url = com.peace.nativeapp.data.ApiClient.imageUrl(s.cover)
                        ctx.imageLoader.enqueue(ImageRequest.Builder(ctx).data(url).build())
                    }
                }
            }
        }
        return snapshot.mapIndexed { i, song -> mediaItem(song, i) }
    }

    /** 下一首索引（考虑列表循环；单曲循环返回当前）。 */
    fun nextIndexForCrossfade(curr: Int): Int {
        if (songs.isEmpty()) return curr
        if (_playMode.value == 0) return curr // 单曲循环
        return if (curr + 1 < songs.size) curr + 1 else if (_playMode.value == 1) 0 else curr
    }

    /**
     * 切歌：优先走 ExoPlayer 原生无缝切换（利用已预缓冲的相邻曲，不 stop 不清 buffer），
     * 只有在目标 URL 尚未就绪时才解析补齐。切完滚动预缓冲下一首/上一首。
     */
    private fun step(delta: Int) {
        val c = controller
        if (c == null) {
            PlaybackDiag.log("STEP", "step($delta) ABORT: controller==null (queue=${_queue.value.size})")
            return
        }
        // 【闪退修复】捕获不可变队列快照 + 请求序号。点歌(playQueue/clearQueue)会在本协程
        // 挂起期间替换成员 songs，若恢复后再读成员 songs 并用挂起前的旧索引访问，
        // 就会 IndexOutOfBounds（java.util.Collections$SingletonList.get）。全程只用快照。
        val seq = playReqSeq
        val snapshot = songs
        val target = c.currentMediaItemIndex + delta
        if (target !in snapshot.indices) {
            PlaybackDiag.log("STEP", "step($delta) ABORT: target=$target out of snapshot.indices=${snapshot.indices} curIdx=${c.currentMediaItemIndex}")
            return
        }
        // 【切歌并发保护】正在切歌时忽略重复点击（连点下一首不再连跳两首/状态抖动）
        if (stepping) {
            PlaybackDiag.log("STEP", "step($delta) skip: already stepping")
            return
        }
        PlaybackDiag.log("STEP", "step($delta) GO curIdx=${c.currentMediaItemIndex} target=$target songs=${snapshot.size} playing=${c.isPlaying}")
        stepping = true
        CoroutineScope(Dispatchers.Main).launch {
            try {
                var finalTarget = target
                // 最多尝试 N 首：某首音源解析失败就自动跳过（对齐 Alive「跳过无法播放的曲目」），
                // 绝不 seekTo 到 Uri.EMPTY 导致"新封面但一直转圈不出声"。
                var attempt = 0
                var resolved = false
                while (attempt < snapshot.size) {
                    val targetSong = snapshot.getOrNull(finalTarget)
                    if (targetSong == null || seq != playReqSeq) return@launch
                    if (urlCache[targetSong.key].isNullOrEmpty()) {
                        val u = safeResolve(targetSong)            // ← 挂起点（异常已保护）
                        if (seq != playReqSeq) return@launch       // 期间点歌换队列 → 放弃
                        if (!u.isNullOrEmpty()) urlCache[targetSong.key] = u!!
                    }
                    if (urlCache[targetSong.key].isNullOrEmpty()) {
                        // 解析失败：跳过这首，试下一首（循环队列内），避免空 URI 卡死
                        PlaybackDiag.log("STEP", "step($delta) no url for ${targetSong.name}, auto-skip")
                        finalTarget += delta
                        if (finalTarget !in snapshot.indices) finalTarget = if (delta > 0) 0 else snapshot.size - 1
                        attempt++
                        continue
                    }
                    resolved = true
                    break
                }
                if (seq != playReqSeq) return@launch
                if (!resolved) {
                    // 整队列都无可用音源：停止播放、清缓冲态，绝不 seek 到空 URI 无限转圈
                    PlaybackDiag.log("STEP", "step($delta) all sources unavailable, stop")
                    runCatching { c.stop() }
                    _playing.value = false
                    return@launch
                }
                if (finalTarget >= c.mediaItemCount) {
                    PlaybackDiag.log("STEP", "step($delta) drop stale seek target=$finalTarget count=${c.mediaItemCount}")
                    return@launch
                }
                val playSong = snapshot[finalTarget]
                // URL 已解析，一次性写入真实 URI 再 seekTo：命中预缓冲则无缝，无空 URI 转圈。
                c.replaceMediaItem(finalTarget, mediaItem(playSong, finalTarget))
                val shouldPlay = c.isPlaying
                c.seekTo(finalTarget, 0L)
                c.playWhenReady = true
                if (shouldPlay) c.play()
                PlaybackDiag.log("STEP", "step($delta) DONE -> seekTo($finalTarget) shouldPlay=$shouldPlay")

                // 滚动预缓冲下一首：用快照 + getOrNull，解析挂起后再次校验序号
                val nextIdx = finalTarget + delta
                val nextSong = snapshot.getOrNull(nextIdx)
                if (seq == playReqSeq && nextSong != null && urlCache[nextSong.key].isNullOrEmpty()) {
                    val u = safeResolve(nextSong)
                    if (seq != playReqSeq) return@launch
                    if (!u.isNullOrEmpty()) {
                        urlCache[nextSong.key] = u
                        if (nextIdx < c.mediaItemCount) c.replaceMediaItem(nextIdx, mediaItem(nextSong, nextIdx))
                    }
                }
                if (seq == playReqSeq) sendPreloadHint(finalTarget)
            } finally {
                stepping = false
            }
        }
    }

    /** 切歌进行中标志：防止连点导致连跳/状态抖动 */
    private var stepping = false

    /**
     * 播放出错（网络/损坏/无源）时由 Service 回调：对齐 Alive「跳过无法播放的曲目」。
     * 清掉当前曲坏 URL 缓存，自动切下一首；若已是队尾则停掉并清除缓冲态，绝不无限转圈。
     */
    /**
     * 播放出错（对齐 Alive smart_source_switch）：
     * 1) 先把「当前这首歌的来源平台」记入已试集合，避免换源又换回同一个坏源；
     * 2) 调 altSourceResolver 按 VIP 可用性优先级为同一首歌换一个没试过的平台音源；
     * 3) 换源成功 → 原地替换当前 MediaItem 的 URI，从原进度续播，不切歌、不重建队列；
     * 4) 换源失败（所有源都试过）→ 才走原来的自动跳过下一首。
     */
    fun handlePlaybackError() {
        // 【防风暴】一次换源期间播放器可能因 replaceMediaItem/seek 连续抛出多个 error，
        // 若每个都重入换源就会"一直识别换源"。进行中直接忽略后续回调。
        if (_switchingSource.value) {
            PlaybackDiag.log("SRC", "handlePlaybackError ignored: switching in progress")
            return
        }
        markBuffering(false)
        stepping = false
        val idx = _currentIndex.value
        val song = songs.getOrNull(idx)
        val key = song?.key
        if (!key.isNullOrEmpty()) urlCache.remove(key)

        // 当前歌的来源平台加入已试集合（本平台刚失败，不要再换回它）
        if (song != null && song.platform.isNotBlank()) smartSwitchTried.add(song.platform)
        // 本地歌没有跨平台源，直接跳过
        if (song == null || song.isLocal) { skipAfterError(idx); return }

        val resolveAlt = altSourceResolver
        if (resolveAlt == null) { skipAfterError(idx); return }

        val resumeAt = (runCatching { controller?.currentPosition }.getOrNull() ?: 0L).coerceAtLeast(0L)
        val seq = playReqSeq
        _switchingSource.value = true
        CoroutineScope(Dispatchers.Main).launch {
            // 【超时保护】换源会串行请求多个平台（会员判定+搜索+取址），慢网络下可能十几秒不返回，
            // 观感就是"一直识别换源/一直转圈"。加超时：超时即当失败跳过，绝不无限挂起。
            val result = withTimeoutOrNull(SOURCE_SWITCH_TIMEOUT_MS) {
                try { resolveAlt(song, smartSwitchTried.toSet()) } catch (e: Exception) {
                    PlaybackDiag.log("SRC", "altSource error=${e.message}")
                    null
                }
            }
            val (newUrl, usedPlatform) = result ?: (null to null)
            _switchingSource.value = false
            markBuffering(false)  // 换源结束（成功/失败/超时）都确保解除缓冲，UI 不留转圈
            if (seq != playReqSeq || controller == null) return@launch  // 期间点歌/换队列了，放弃
            if (!newUrl.isNullOrEmpty() && !usedPlatform.isNullOrEmpty()) {
                smartSwitchTried.add(usedPlatform)
                urlCache[song.key] = newUrl
                val c = controller!!
                if (idx < c.mediaItemCount) {
                    c.replaceMediaItem(idx, mediaItem(song, idx))
                    c.seekTo(idx, resumeAt)      // 从原进度续播，用户无感
                    c.playWhenReady = true
                    if (!c.isPlaying) c.play()    // 换源后确保真正恢复出声，不停在暂停态
                    PlaybackDiag.log("SRC", "switch OK -> $usedPlatform resumeAt=$resumeAt song=${song.name}")
                    return@launch
                }
            }
            // 换不动：所有可用源都失败 → 自动跳过（清掉已试集合，下一首重新计）
            PlaybackDiag.log("SRC", "switch exhausted -> skip song=${song.name}")
            smartSwitchTried.clear()
            skipAfterError(idx)
        }
    }

    /** 换源失败后的兜底：跳过当前歌（队尾非列表循环则停止）。 */
    private fun skipAfterError(idx: Int) {
        val c = controller ?: return
        val atEnd = idx >= c.mediaItemCount - 1
        if (atEnd && _playMode.value != 1) {
            runCatching { c.stop() }
            _playing.value = false
        } else {
            next()
        }
    }

    /** 当前是否仍持有有效 controller（避免 release 后协程误操作） */
    private fun seqGuardValid(): Boolean = controller != null

    fun seekTo(fraction: Float) {
        val c = controller ?: run {
            PlaybackDiag.log("SEEK", "seekTo skip: no controller")
            return
        }
        // 文档 §7：扶正换代理重绑窗口内 c.duration 可能读到 0。
        // 多级兜底：controller 实时 → UI 缓存(_duration) → 当前歌曲元数据，绝不让拖动被吞。
        var d = runCatching { c.duration }.getOrDefault(0L)
        if (d <= 0) d = _duration.value
        if (d <= 0) d = (runCatching { songs.getOrNull(_currentIndex.value)?.duration }.getOrNull() ?: 0L)
        val f = fraction.coerceIn(0f, 1f)
        if (d > 0) {
            val targetMs = (d * f).toLong()
            val idx = runCatching { c.currentMediaItemIndex }.getOrDefault(-1)
            runCatching {
                if (idx >= 0) c.seekTo(idx, targetMs) else c.seekTo(targetMs)
            }.onFailure { PlaybackDiag.log("SEEK", "seekTo fail: $it") }
            // 进度立即跟手落位，不等 200ms 轮询，避免"拖了没反应/弹回"观感。
            _position.value = targetMs
            // 定位后保持播放（用户要求：过渡后那首一直播，进度才不变、不卡）。
            if (runCatching { c.isPlaying }.getOrDefault(false) == false) runCatching { c.play() }
            PlaybackDiag.log("SEEK", "seekTo f=$f dur=$d target=$targetMs idx=$idx")
        } else {
            PlaybackDiag.log("SEEK", "seekTo skip: duration=0 after all fallbacks")
        }
    }

    /**
     * 用给定列表替换队列，保持当前正在播放的歌不变（按 key 定位，找不到则退回 index 0）。
     * 供"关闭自动续播时清空补歌"使用：不打断当前播放、进度与播放态保留。
     */
    fun setQueuePreservingCurrent(list: List<Song>) {
        val c = controller
        val currentKey = songs.getOrNull(_currentIndex.value)?.key
        // list 为空时保留当前曲，避免清空导致播放中断；正常情况直接用传入的过滤结果
        val newList = if (list.isEmpty()) {
            songs.getOrNull(_currentIndex.value)?.let { listOf(it) } ?: emptyList()
        } else list
        if (newList.isEmpty()) return
        playReqSeq++
        val newCur = newList.indexOfFirst { it.key == currentKey }.coerceAtLeast(0)
        songs = newList
        _queue.value = newList
        _currentIndex.value = newCur
        if (c == null) return
        CoroutineScope(Dispatchers.Main).launch {
            ensureUrlSafe(newCur)
            val items = newList.mapIndexed { i, s -> mediaItem(s, i) }
            val pos = runCatching { c.currentPosition }.getOrDefault(0L)
            val wasPlaying = runCatching { c.isPlaying }.getOrDefault(false)
            runCatching {
                c.setMediaItems(items, newCur, pos)
                c.playWhenReady = wasPlaying
            }
        }
    }

    /**
     * 清空播放列表：保留当前正在播放的歌（播放不中断），移除其余所有队列项。
     * 供播放列表面板「清除」按钮调用。
     */
    fun clearQueue() {
        playReqSeq++   // 队列被替换（SingletonList），作废旧 step 协程避免拿旧索引越界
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
        playReqSeq++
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
                    playReqSeq++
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
                playReqSeq++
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
        if (urlCache[s.key].isNullOrEmpty()) safeResolve(s)?.let { urlCache[s.key] = it }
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

    /**
     * 智能混音落地（AliveSmusic 文档 §7 landOnNext）：head 混音完成后，把 MediaController
     * 从当前曲切到 nextIndex 并从 landMs（下一首首句）续播。
     * URL 已由 prepareQueueItems 解析写入 urlCache，媒体项已带真实 URI；
     * 走 controller.seekTo(index, position) 让 onMediaItemTransition 自然更新索引/歌词/封面。
     * 保持 playWhenReady，绝不主动 pause（修正旧版扶正后暂停的根因）。
     */
    fun landOnNextFromMix(nextIndex: Int, landMs: Long) {
        val c = controller ?: run {
            PlaybackDiag.log("AM", "landOnNext fail: no controller")
            return
        }
        val wasPlaying = c.isPlaying
        runCatching {
            // URL 已在 beginPlan 阶段由 prepareQueueItems 解析就绪，这里直接落地，不阻塞衔接。
            if (nextIndex < c.mediaItemCount) {
                c.seekTo(nextIndex, landMs.coerceAtLeast(0L))
                c.playWhenReady = true
                if (wasPlaying) c.play()
                PlaybackDiag.log("AM", "landOnNext -> index=$nextIndex pos=$landMs wasPlaying=$wasPlaying")
            } else {
                PlaybackDiag.log("AM", "landOnNext fail: index out of range $nextIndex/${c.mediaItemCount}")
            }
        }.onFailure { PlaybackDiag.log("AM", "landOnNext err: ${it.message}") }
    }

    fun release() {
        runCatching { controller?.release() }
        controller = null
        polling = false
        handler.removeCallbacksAndMessages(null)
    }

    /** 缓冲态滞留超过此时长即判定为卡死（解析协程异常退出等），看门狗强制放行播放 */
    private const val BUFFERING_TIMEOUT_MS = 10_000L
    /** 智能换源超时：多平台串行取址超过此时长即判失败跳过，避免"一直识别换源/转圈" */
    private const val SOURCE_SWITCH_TIMEOUT_MS = 12_000L
}
