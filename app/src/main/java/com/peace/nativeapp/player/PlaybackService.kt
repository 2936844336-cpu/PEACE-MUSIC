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
        session = MediaSession.Builder(this, player!!).build()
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
