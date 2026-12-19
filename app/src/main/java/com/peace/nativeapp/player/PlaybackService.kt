package com.peace.nativeapp.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import coil.imageLoader
import coil.request.ImageRequest
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.MoreExecutors

/**
 * 原生播放服务：ExoPlayer + MediaSession。
 * - 服务器解析的播放 URL 交给 ExoPlayer 真正出声；
 * - MediaSession 自动生成系统通知/锁屏/灵动岛控制（播放/暂停/上下首）；
 * - UI 通过 MediaController 绑定同一 Session，进度与状态天然同步。
 *
 * 【v4.0.3 状态修复包 2】通知栏/系统媒体面板按钮彻底修复：
 * 旧版在 onPlayerCommandRequest 里拦截 next/prev/play 并返回 RESULT_INFO_SKIPPED，
 * 靠自己调用 handleMediaAction 切歌。但 Media3 1.7.0 的 MediaSessionStub 明确规定：
 * onPlayerCommandRequest 返回非 RESULT_SUCCESS 就【直接丢弃命令、绝不下发给 player】，
 * 且 vivo OriginOS / 三星 OneUI 系统媒体面板的点击链路在这套拦截下失效 → 按钮点不动。
 * 现改为官方推荐做法：所有 player command 一律 RESULT_SUCCESS 放行，命令标准下发到
 * ForwardingPlayer，由它重写 play/pause/seekToNext/seekToPrevious 执行自定义逻辑
 * （next/prev 走 PlayerController 自行解析 URL，避免 Uri.EMPTY 占位项卡死）。
 * 播放/暂停不再做 toggle 去重（play/pause 是幂等状态设置，双击不会相互抵消）。
 */
class PlaybackService : MediaSessionService() {
    /** 交给 MediaSession 的播放器：包装真实 ExoPlayer，拦截控制命令 */
    private var player: ForwardingPlayer? = null
    /** 真正出声的底层播放器 */
    private var basePlayer: ExoPlayer? = null
    private var session: MediaSession? = null
    /** Service 自连接 controller（对齐 Sonify 官方做法）：保证系统通知栏/媒体面板的
     *  控制命令始终有可用 controller，即使 App UI 进程未启动、PlayerController.init 未执行。 */
    private var selfController: MediaController? = null
    private var wakeLock: PowerManager.WakeLock? = null

    // ===== ColorOS 锁屏逐字歌词（lyricInfo 正道）=====
    /** 当前已发布的 lyricInfo JSON 与其所属曲目标识（title|artist）；宿主替换 metadata 丢字段时据此补回 */
    private var cachedLyricJson: String? = null
    private var cachedLyricTrack: String? = null

    // 自管理音频焦点：只在「其他 App 真正抢走焦点」时暂停自己，不永久霸占导致别人无声
    private var audioManager: android.media.AudioManager? = null
    private var focusRequest: android.media.AudioFocusRequest? = null
    private var focusGranted = false
    private val focusListener = android.media.AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            android.media.AudioManager.AUDIOFOCUS_LOSS,
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                focusGranted = false
                player?.pause()
            }
            android.media.AudioManager.AUDIOFOCUS_GAIN -> focusGranted = true
        }
    }

    override fun onCreate() {
        super.onCreate()
        PlaybackDiag.init(this)
        PlaybackDiag.log("SVC", "onCreate pid=${android.os.Process.myPid()}")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel("playback", "播放", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }

        val real = ExoPlayer.Builder(this).build().apply {
            playWhenReady = false
            repeatMode = Player.REPEAT_MODE_ALL
            applyAudioFocus(this)
            addListener(object : Player.Listener {
                /** 宿主更新 metadata 后可能丢掉我们写入的 lyricInfo，按同曲条件补回 */
                override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
                    maybeRestoreLyricInfo()
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    PlaybackDiag.log("PLAYER", "onIsPlayingChanged=$isPlaying idx=${currentMediaItemIndex}")
                    if (isPlaying) acquireWakeLock() else releaseWakeLock()
                    if (isPlaying) requestFocusIfNeeded() else abandonFocusIfNeeded()
                    if (isPlaying) {
                        EqEngine.attach(audioSessionId)
                        EqEngine.apply(com.peace.nativeapp.data.AppSettings.eqPreset)
                    }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED && com.peace.nativeapp.data.AppSettings.sleepAfterSong) {
                        pause()
                        com.peace.nativeapp.data.AppSettings.sleepAfterSong = false
                    }
                }
            })
        }
        basePlayer = real

        // 包装层：把系统面板/通知栏/蓝牙耳机发来的控制命令收敛到统一入口。
        // Media3 默认把命令下发到 player，这里重写关键方法执行本 App 的自定义逻辑。
        player = object : ForwardingPlayer(real) {
            /**
             * 【关键】强制声明支持 播放/暂停/上一首/下一首。
             *
             * Media3 在系统媒体面板（vivo OriginOS / 三星 OneUI 等）渲染按钮前，
             * 会先查 player.getAvailableCommands() / isCommandAvailable()：
             * 若报告"不支持下一首"，面板的下一首按钮会变灰/不发命令，
             * 且命令在到达 onPlayerCommandRequest 前就被 MediaSessionStub 丢弃。
             * 本项目队列用 Uri.EMPTY 占位，底层 ExoPlayer 可能误报 next 不可用，
             * 所以这里强制覆盖：这四类命令永远 available。
             */
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_PLAY_PAUSE)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .build()

            override fun isCommandAvailable(command: Int): Boolean = when (command) {
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_PREVIOUS -> true
                else -> super.isCommandAvailable(command)
            }

            override fun play() {
                logCmd("FWD play", "isPlaying=${basePlayer?.isPlaying} item=${basePlayer?.currentMediaItemIndex}")
                super.play()
            }
            override fun pause() {
                logCmd("FWD pause", "isPlaying=${basePlayer?.isPlaying}")
                super.pause()
            }
            override fun seekToNextMediaItem() {
                logCmd("FWD next(mediaItem)", "queue=${PlayerController.queue.value.size} ctr=${PlayerController.hasController()}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.next() else super.seekToNextMediaItem()
            }
            override fun seekToNext() {
                logCmd("FWD next", "queue=${PlayerController.queue.value.size} ctr=${PlayerController.hasController()}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.next() else super.seekToNext()
            }
            override fun seekToPreviousMediaItem() {
                logCmd("FWD prev(mediaItem)", "queue=${PlayerController.queue.value.size} ctr=${PlayerController.hasController()}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.prev() else super.seekToPreviousMediaItem()
            }
            override fun seekToPrevious() {
                logCmd("FWD prev", "queue=${PlayerController.queue.value.size} ctr=${PlayerController.hasController()}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.prev() else super.seekToPrevious()
            }
        }

        // 通知/锁屏/媒体面板点击 → 打开 App 并展开播放页
        val openPlayerIntent = Intent(this, com.peace.nativeapp.MainActivity::class.java).apply {
            action = ACTION_OPEN_PLAYER
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val piFlags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or
            android.app.PendingIntent.FLAG_IMMUTABLE
        val openPi = android.app.PendingIntent.getActivity(this, 1001, openPlayerIntent, piFlags)

        // 【终极修复 v5】自定义通知 Provider：三个按钮用显式 PendingIntent 指向本 Service，
        // 点一下直接执行切歌，绕开 vivo/系统媒体面板失效的命令协议。
        try {
            setMediaNotificationProvider(
                ExplicitNotificationProvider(
                    this,
                    PlaybackService::class.java,
                    { basePlayer?.currentMediaItem },
                    { basePlayer?.isPlaying == true }
                )
            )
            PlaybackDiag.log("NOTIF", "ExplicitNotificationProvider installed")
        } catch (t: Throwable) {
            PlaybackDiag.log("NOTIF", "provider install failed: ${t.message}")
        }

        session = MediaSession.Builder(this, player!!)
            .setSessionActivity(openPi)
            .setCallback(object : MediaSession.Callback {
                /**
                 * 【关键】一律放行（RESULT_SUCCESS），让命令标准下发到 ForwardingPlayer。
                 * 任何非 SUCCESS 返回值都会被 MediaSessionStub 直接丢弃、绝不下发——
                 * 这正是旧版通知栏按钮失效的根因。自定义逻辑全部放在 ForwardingPlayer 里。
                 */
                override fun onPlayerCommandRequest(
                    session: MediaSession,
                    controllerInfo: MediaSession.ControllerInfo,
                    playerCommand: Int
                ): Int {
                    PlaybackDiag.log("CMD", "playerCommand=$playerCommand from=${controllerInfo.packageName} trusted=${controllerInfo.isTrusted}")
                    return androidx.media3.session.SessionResult.RESULT_SUCCESS
                }

                override fun onMediaButtonEvent(
                    session: MediaSession,
                    controllerInfo: MediaSession.ControllerInfo,
                    mediaButtonEvent: Intent
                ): Boolean {
                    val key: android.view.KeyEvent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                        mediaButtonEvent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                    else @Suppress("DEPRECATION")
                        mediaButtonEvent.getParcelableExtra<android.view.KeyEvent>(Intent.EXTRA_KEY_EVENT)
                    PlaybackDiag.log("BTN", "key=${key?.keyCode} action=${key?.action} from=${controllerInfo.packageName}")
                    // 只处理抬键（UP），避免按下/抬起各触发一次
                    if (key == null || key.action != android.view.KeyEvent.ACTION_UP) {
                        return super.onMediaButtonEvent(session, controllerInfo, mediaButtonEvent)
                    }
                    // 显式把媒体按键收敛到 ForwardingPlayer（通知栏按钮/蓝牙耳机/系统媒体键都走这里）。
                    // 处理成功返回 true，不再交给 super，避免重复触发。
                    val handled = when (key.keyCode) {
                        android.view.KeyEvent.KEYCODE_MEDIA_PLAY,
                        android.view.KeyEvent.KEYCODE_MEDIA_PAUSE,
                        android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        android.view.KeyEvent.KEYCODE_HEADSETHOOK -> {
                            logCmd("BTN playpause", "isPlaying=${basePlayer?.isPlaying}")
                            if (player?.isPlaying == true) player?.pause() else player?.play()
                            true
                        }
                        android.view.KeyEvent.KEYCODE_MEDIA_NEXT,
                        android.view.KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> {
                            logCmd("BTN next", "queue=${PlayerController.queue.value.size}")
                            player?.seekToNext()
                            true
                        }
                        android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                        android.view.KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> {
                            logCmd("BTN prev", "queue=${PlayerController.queue.value.size}")
                            player?.seekToPrevious()
                            true
                        }
                        android.view.KeyEvent.KEYCODE_MEDIA_STOP -> {
                            player?.pause(); true
                        }
                        else -> false
                    }
                    return if (handled) true else super.onMediaButtonEvent(session, controllerInfo, mediaButtonEvent)
                }
            })
            .build()

        // 【对齐 Sonify】Service 内部保持一个自连接 controller，确保通知栏/系统媒体面板
        // 的播放控制命令永远有 controller 接收，不依赖 App UI 进程是否已初始化 PlayerController。
        try {
            val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
            val future = MediaController.Builder(this, token).buildAsync()
            future.addListener({
                runCatching {
                    selfController = future.get()
                    PlaybackDiag.log("SELF", "selfController connected ok")
                }.onFailure {
                    PlaybackDiag.log("SELF", "selfController connect failed: ${it.message}")
                }
            }, MoreExecutors.directExecutor())
        } catch (t: Throwable) {
            PlaybackDiag.log("SELF", "selfController setup failed: ${t.message}")
        }
    }

    private fun logCmd(action: String, detail: String) {
        val line = "$action $detail"
        android.util.Log.d("PlaybackCmd", line)
        PlaybackDiag.log("FWD", line)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        PlaybackDiag.log("CONNECT", "onGetSession from=${controllerInfo.packageName} uid=${controllerInfo.uid} trusted=${controllerInfo.isTrusted}")
        return session
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "PEACE MUSIC"
                val artist = intent.getStringExtra(EXTRA_ARTIST) ?: ""
                val artUrl = intent.getStringExtra(EXTRA_COVER) ?: ""
                val mediaItem = MediaItem.Builder()
                    .setUri(url)
                    .setMediaMetadata(
                        androidx.media3.common.MediaMetadata.Builder()
                            .setTitle(title)
                            .setArtist(artist)
                            .setArtworkUri(if (artUrl.isNotEmpty()) android.net.Uri.parse(artUrl) else null)
                            .build()
                    )
                    .build()
                realPlayer()?.apply {
                    setMediaItem(mediaItem)
                    prepare()
                    playWhenReady = true
                }
            }
            ACTION_STOP -> {
                realPlayer()?.stop()
                stopSelf()
            }
            ACTION_EQ -> {
                val preset = intent.getStringExtra(EXTRA_PRESET) ?: "off"
                com.peace.nativeapp.data.AppSettings.eqPreset = preset
                basePlayer?.let { EqEngine.attach(it.audioSessionId) }
                EqEngine.apply(preset)
            }
            ACTION_AUDIO_FOCUS -> {
                if (com.peace.nativeapp.data.AppSettings.allowMultiAudio) {
                    abandonFocusIfNeeded()
                } else if (player?.isPlaying == true) {
                    requestFocusIfNeeded()
                }
            }
            ACTION_LYRIC_INFO -> {
                // ColorOS 锁屏逐字歌词正道：接收完整时间轴 JSON，发布到平台 metadata。
                val json = intent.getStringExtra(EXTRA_LYRIC_JSON) ?: ""
                val track = intent.getStringExtra(EXTRA_LYRIC_TRACK) ?: ""
                if (json.isNotBlank()) publishLyricInfo(json, track)
                else clearLyricInfo()
            }
            // 旧版逐行写 title 方式：仅作为非 ColorOS 机型的兜底（默认不再推送）
            ACTION_LYRIC -> {
                val line = intent.getStringExtra(EXTRA_LYRIC_LINE) ?: ""
                val origTitle = intent.getStringExtra(EXTRA_TITLE) ?: ""
                val origArtist = intent.getStringExtra(EXTRA_ARTIST) ?: ""
                val cover = intent.getStringExtra(EXTRA_COVER) ?: ""
                basePlayer?.let { updateLockScreenLyric(it, line, origTitle, origArtist, cover) }
            }
            // 【v5】通知栏三个按钮的显式 action：点一下直接执行，绕开系统媒体面板协议
            ACTION_PLAYPAUSE -> {
                PlaybackDiag.log("NOTIF", "ACTION_PLAYPAUSE isPlaying=${basePlayer?.isPlaying}")
                if (basePlayer?.isPlaying == true) player?.pause() else player?.play()
            }
            ACTION_NEXT -> {
                PlaybackDiag.log("NOTIF", "ACTION_NEXT ctr=${PlayerController.hasController()} q=${PlayerController.queue.value.size}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.next()
                else player?.seekToNext()
            }
            ACTION_PREV -> {
                PlaybackDiag.log("NOTIF", "ACTION_PREV ctr=${PlayerController.hasController()} q=${PlayerController.queue.value.size}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.prev()
                else player?.seekToPrevious()
            }
        }
        return START_STICKY
    }

    private fun realPlayer(): ExoPlayer? = basePlayer

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val pm = getSystemService(POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PEACE::Playback")
                ?.apply { setReferenceCounted(false) }
        }
        try { wakeLock?.takeIf { !it.isHeld }?.acquire() } catch (e: Exception) {}
    }
    private fun releaseWakeLock() {
        try { wakeLock?.takeIf { it.isHeld }?.release() } catch (e: Exception) {}
    }

    /**
     * ColorOS 锁屏逐字歌词：发布 lyricInfo 到平台 MediaSession metadata。
     * @param track 当前曲目身份 "title|artist"，用于宿主替换 metadata 后判定是否同曲补回
     */
    private fun publishLyricInfo(json: String, track: String) {
        cachedLyricJson = json
        cachedLyricTrack = track
        val s = session ?: return
        val ok = androidx.media3.session.PlatformLyricsAccess.publish(s, json)
        PlaybackDiag.log("LYRICINFO", "publish track=$track ok=$ok len=${json.length}")
    }

    /** 清除 lyricInfo（切歌/无歌词/关闭锁屏歌词），恢复干净宿主 metadata */
    private fun clearLyricInfo() {
        if (cachedLyricJson == null && cachedLyricTrack == null) return
        cachedLyricJson = null
        cachedLyricTrack = null
        val s = session ?: return
        val ok = androidx.media3.session.PlatformLyricsAccess.clear(s)
        PlaybackDiag.log("LYRICINFO", "clear ok=$ok")
    }

    /**
     * 宿主（切歌/URL 替换/音质切换）重建 metadata 会丢掉 lyricInfo。
     * 当发现平台 metadata 已无 lyricInfo、且缓存 JSON 仍属于当前曲目时补回。
     * 若当前曲目身份已变（旧歌词），则清掉缓存，不把旧歌词贴到新歌上。
     */
    private fun maybeRestoreLyricInfo() {
        val json = cachedLyricJson ?: return
        val s = session ?: return
        if (androidx.media3.session.PlatformLyricsAccess.hasLyricInfo(s)) return
        val p = basePlayer ?: return
        val item = p.currentMediaItem ?: return
        val curTrack = "${item.mediaMetadata.title ?: ""}|${item.mediaMetadata.artist ?: ""}"
        if (curTrack == cachedLyricTrack) {
            val ok = androidx.media3.session.PlatformLyricsAccess.publish(s, json)
            PlaybackDiag.log("LYRICINFO", "restore ok=$ok track=$curTrack")
        } else {
            // 曲目已变，旧歌词作废
            cachedLyricJson = null
            cachedLyricTrack = null
            androidx.media3.session.PlatformLyricsAccess.clear(s)
            PlaybackDiag.log("LYRICINFO", "drop stale lyric, track changed: $curTrack")
        }
    }

    /** 锁屏歌词：动态改写当前 MediaItem 的 metadata.title 为歌词行 */
    private fun updateLockScreenLyric(p: ExoPlayer, line: String, origTitle: String, origArtist: String, cover: String) {
        val idx = p.currentMediaItemIndex
        val item = p.currentMediaItem ?: return
        val title = if (line.isNotBlank()) line else origTitle
        val artist = if (line.isNotBlank() && origTitle.isNotBlank())
            listOf(origArtist, origTitle).filter { it.isNotBlank() }.joinToString(" - ")
        else origArtist
        val mb = item.mediaMetadata.buildUpon().setTitle(title).setArtist(artist)
        if (cover.isNotBlank()) mb.setArtworkUri(android.net.Uri.parse(cover))
        try {
            p.replaceMediaItem(idx, item.buildUpon().setMediaMetadata(mb.build()).build())
        } catch (e: Exception) {}
    }

    private fun applyAudioFocus(p: ExoPlayer) {
        val attr = androidx.media3.common.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        p.setAudioAttributes(attr, false)
    }

    private fun requestFocusIfNeeded() {
        if (com.peace.nativeapp.data.AppSettings.allowMultiAudio) return
        if (focusGranted) return
        if (audioManager == null) audioManager = getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
        val am = audioManager ?: return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            if (focusRequest == null) {
                focusRequest = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
            }
            focusGranted = am.requestAudioFocus(focusRequest!!) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            focusGranted = am.requestAudioFocus(
                focusListener,
                android.media.AudioManager.STREAM_MUSIC,
                android.media.AudioManager.AUDIOFOCUS_GAIN
            ) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonFocusIfNeeded() {
        if (!focusGranted) return
        val am = audioManager ?: return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(focusListener)
        }
        focusGranted = false
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        player?.let { if (!it.isPlaying) stopSelf() }
    }

    override fun onDestroy() {
        releaseWakeLock()
        abandonFocusIfNeeded()
        clearLyricInfo()
        EqEngine.release()
        selfController?.release()
        selfController = null
        session?.release()
        player?.release()
        basePlayer?.release()
        session = null
        player = null
        basePlayer = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_OPEN_PLAYER = "com.peace.nativeapp.OPEN_PLAYER"
        const val ACTION_PLAY = "play"
        const val ACTION_STOP = "stop"
        const val ACTION_EQ = "eq"
        const val ACTION_AUDIO_FOCUS = "audio_focus"
        const val ACTION_LYRIC = "lyric"
        const val ACTION_LYRIC_INFO = "lyric_info"
        const val ACTION_PLAYPAUSE = "notif_playpause"
        const val ACTION_NEXT = "notif_next"
        const val ACTION_PREV = "notif_prev"
        const val EXTRA_LYRIC_LINE = "lyric_line"
        const val EXTRA_LYRIC_JSON = "lyric_json"
        const val EXTRA_LYRIC_TRACK = "lyric_track"
        const val EXTRA_PRESET = "preset"
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_COVER = "cover"
    }
}
