package com.peace.nativeapp.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * 原生播放服务：ExoPlayer + MediaSession。
 * - 服务器解析的播放 URL 交给 ExoPlayer 真正出声；
 * - MediaSession 自动生成系统通知/锁屏/灵动岛控制（播放/暂停/上下首）；
 * - UI 通过 MediaController 绑定同一 Session，进度与状态天然同步。
 */
class PlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null

    // 自管理音频焦点：只在「其他 App 真正抢走焦点」时暂停自己，不永久霸占导致别人无声
    private var audioManager: android.media.AudioManager? = null
    private var focusRequest: android.media.AudioFocusRequest? = null
    private var focusGranted = false
    private val focusListener = android.media.AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            // 其他 App 永久拿到焦点（如打开另一个音乐软件）→ 暂停本 App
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel("playback", "播放", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }
        player = ExoPlayer.Builder(this).build().apply {
            playWhenReady = false
            repeatMode = Player.REPEAT_MODE_ALL
            // 音频焦点：默认独占（其他音乐App播放时本App自动暂停），
            // 用户可在设置开启「允许与其他应用同时播放」改为不请求焦点。
            applyAudioFocus(this)
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    // 机型保活：小米/MIUI 等后台会冻结 CPU，持有部分 WakeLock 保证播放不中断
                    if (isPlaying) acquireWakeLock() else releaseWakeLock()
                    // 音频焦点：开始播放时请求焦点；停止时释放（仅"独占"模式）
                    if (isPlaying) requestFocusIfNeeded() else abandonFocusIfNeeded()
                    // 首次出声时把 EQ 绑定到本 player 的 audio session
                    if (isPlaying) {
                        EqEngine.attach(audioSessionId)
                        EqEngine.apply(com.peace.nativeapp.data.AppSettings.eqPreset)
                    }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    // 定时：播完当前歌曲后暂停
                    if (state == Player.STATE_ENDED && com.peace.nativeapp.data.AppSettings.sleepAfterSong) {
                        pause()
                        com.peace.nativeapp.data.AppSettings.sleepAfterSong = false
                    }
                }
            })
        }
        // 通知/锁屏/媒体面板点击 → 打开 App 并展开播放页。
        // 三星 OneUI / vivo 等「无灵动岛」机型的系统媒体面板，点击卡片正是走 sessionActivity；
        // 缺失它时点击通知毫无反应（OPPO 流体云只读取 metadata 显示，不代表点击可用）。
        val openPlayerIntent = Intent(this, com.peace.nativeapp.MainActivity::class.java).apply {
            action = ACTION_OPEN_PLAYER
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val piFlags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or
            android.app.PendingIntent.FLAG_IMMUTABLE
        val openPi = android.app.PendingIntent.getActivity(this, 1001, openPlayerIntent, piFlags)

        session = MediaSession.Builder(this, player!!)
            .setSessionActivity(openPi)
            .setCallback(object : MediaSession.Callback {
                /**
                 * 拦截媒体面板的「上一首/下一首」——不能直接交给 player：
                 * 本 App 队列各项 URI 是按需解析的 Uri.EMPTY，player.next() 会切到空 URI 无声卡死。
                 * 转发给 PlayerController.next/prev（内含 URL 解析 + replaceMediaItem + 续播）。
                 *
                 * 【关键】Media3 的命令分发：只有本回调返回 RESULT_SUCCESS，session 才会把命令
                 * 下发给 ExoPlayer；返回任何非 SUCCESS（含 RESULT_INFO_SKIPPED）都会被当成
                 * 「拒绝」直接丢弃（见 MediaSessionStub.onPlayerCommand: "Don't run rejected command"）。
                 * 因此除 next/prev 外的所有命令（setMediaItems/prepare/play/pause/seekTo/stop 等）
                 * 必须返回 SUCCESS 放行，否则 App 自己的 MediaController 命令全部被丢弃 →
                 * 媒体项加载不进去、时长 0、进度 0、一直暂停（无法播放的致命 bug）。
                 *
                 * next/prev 由 PlayerController.next/prev 自行完成切歌（内部 stop/seek/replace/
                 * prepare/play 走的是别的命令，会命中 else 放行）；这里必须返回 SKIPPED 拒绝
                 * session 再下发一次默认 next/prev 给 player，否则会双重切歌。
                 */
                override fun onPlayerCommandRequest(
                    session: MediaSession,
                    controllerInfo: MediaSession.ControllerInfo,
                    playerCommand: Int
                ): Int {
                    return when (playerCommand) {
                        androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT -> {
                            PlayerController.next()
                            androidx.media3.session.SessionResult.RESULT_INFO_SKIPPED
                        }
                        androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                        androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS -> {
                            PlayerController.prev()
                            androidx.media3.session.SessionResult.RESULT_INFO_SKIPPED
                        }
                        // 其余全部放行给 ExoPlayer：这是能正常播放的前提。
                        else -> androidx.media3.session.SessionResult.RESULT_SUCCESS
                    }
                }

                /** 部分 ROM 的通知面板按钮发的是媒体按键广播，这里一并接住上一首/下一首。 */
                override fun onMediaButtonEvent(
                    session: MediaSession,
                    controllerInfo: MediaSession.ControllerInfo,
                    mediaButtonIntent: Intent
                ): Boolean {
                    val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                        mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                    else @Suppress("DEPRECATION")
                        mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                    return when (key?.keyCode) {
                        android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> { PlayerController.next(); true }
                        android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { PlayerController.prev(); true }
                        // play/pause 交回系统默认处理（player.play()/pause()），不拦截避免递归
                        else -> false
                    }
                }
            })
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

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
                player?.apply {
                    setMediaItem(mediaItem)
                    prepare()
                    playWhenReady = true
                }
            }
            ACTION_STOP -> {
                player?.stop()
                stopSelf()
            }
            ACTION_EQ -> {
                val preset = intent.getStringExtra(EXTRA_PRESET) ?: "off"
                com.peace.nativeapp.data.AppSettings.eqPreset = preset
                player?.let { EqEngine.attach(it.audioSessionId) }
                EqEngine.apply(preset)
            }
            ACTION_AUDIO_FOCUS -> {
                // 设置切换「允许与其他应用同时播放」后，动态调整焦点：
                // 开=混音→释放焦点；关=独占→若正在播放则请求焦点（别人抢走才暂停）
                if (com.peace.nativeapp.data.AppSettings.allowMultiAudio) {
                    abandonFocusIfNeeded()
                } else if (player?.isPlaying == true) {
                    requestFocusIfNeeded()
                }
            }
            ACTION_LYRIC -> {
                // 锁屏歌词：把当前歌词行写进 MediaItem 的 title，系统锁屏/通知栏/灵动岛读取显示
                val line = intent.getStringExtra(EXTRA_LYRIC_LINE) ?: ""
                val origTitle = intent.getStringExtra(EXTRA_TITLE) ?: ""
                val origArtist = intent.getStringExtra(EXTRA_ARTIST) ?: ""
                val cover = intent.getStringExtra(EXTRA_COVER) ?: ""
                player?.let { updateLockScreenLyric(it, line, origTitle, origArtist, cover) }
            }
        }
        return START_STICKY
    }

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
     * 锁屏歌词：动态改写当前 MediaItem 的 metadata.title 为歌词行。
     * 用 replaceMediaItem 保留 URI 与播放位置，系统锁屏/通知栏/灵动岛读 MediaSession metadata 时会显示歌词。
     * line 为空 → 恢复原始歌名。
     */
    private fun updateLockScreenLyric(p: ExoPlayer, line: String, origTitle: String, origArtist: String, cover: String) {
        val idx = p.currentMediaItemIndex
        val item = p.currentMediaItem ?: return
        // 目标 title/artist（对齐 SP SessionLyricTitles：歌词行做标题，歌手-歌名做副标题）
        val title = if (line.isNotBlank()) line else origTitle
        val artist = if (line.isNotBlank() && origTitle.isNotBlank())
            listOf(origArtist, origTitle).filter { it.isNotBlank() }.joinToString(" - ")
        else origArtist
        // 关键（对齐 SP）：用 buildUpon() 在原 item 上只改 title/artist，保留 URI/标签等全部字段。
        // Media3 对相同 URI 的 item 做 replaceMediaItem 不会重新加载音频源 —— 不卡。
        // 绝不 seekTo/play —— 那会重新定位音源造成每句歌词卡一次。
        val mb = item.mediaMetadata.buildUpon().setTitle(title).setArtist(artist)
        if (cover.isNotBlank()) mb.setArtworkUri(android.net.Uri.parse(cover))
        try {
            p.replaceMediaItem(idx, item.buildUpon().setMediaMetadata(mb.build()).build())
        } catch (e: Exception) {}
    }

    /**
     * 设置音频属性。handleAudioFocus 恒为 false —— 焦点由本类自管理，
     * 避免 ExoPlayer 内建逻辑在 setAudioAttributes 重入时反复 request/abandon 造成误暂停、别人无声。
     */
    private fun applyAudioFocus(p: ExoPlayer) {
        val attr = androidx.media3.common.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        p.setAudioAttributes(attr, false)
    }

    /** 独占模式下请求音频焦点：本 App 出声时请求 GAIN；其他 App 抢走时 focusListener 会暂停自己 */
    private fun requestFocusIfNeeded() {
        if (com.peace.nativeapp.data.AppSettings.allowMultiAudio) return // 允许混音：完全不碰焦点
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

    /** 停止播放时释放焦点，让其他 App 可以正常出声 */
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
        // 从最近任务划掉时不主动停播（前台服务继续），对齐主流音乐 App 行为
        player?.let { if (!it.isPlaying) stopSelf() }
    }

    override fun onDestroy() {
        releaseWakeLock()
        abandonFocusIfNeeded()
        EqEngine.release()
        session?.release()
        player?.release()
        session = null
        player = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_OPEN_PLAYER = "com.peace.nativeapp.OPEN_PLAYER"
        const val ACTION_PLAY = "play"
        const val ACTION_STOP = "stop"
        const val ACTION_EQ = "eq"
        const val ACTION_AUDIO_FOCUS = "audio_focus"
        const val ACTION_LYRIC = "lyric"
        const val EXTRA_LYRIC_LINE = "lyric_line"
        const val EXTRA_PRESET = "preset"
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_COVER = "cover"
    }
}
