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
                // 设置切换「允许与其他应用同时播放」后，动态刷新音频焦点策略
                player?.let { applyAudioFocus(it) }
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
        val pos = p.currentPosition
        val wasPlaying = p.isPlaying
        // 目标 title/artist（对齐 SP SessionLyricTitles：歌词行做标题，歌手-歌名做副标题）
        val title = if (line.isNotBlank()) line else origTitle
        val artist = if (line.isNotBlank() && origTitle.isNotBlank())
            listOf(origArtist, origTitle).filter { it.isNotBlank() }.joinToString(" - ")
        else origArtist
        val newMeta = androidx.media3.common.MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setArtworkUri(if (cover.isNotBlank()) android.net.Uri.parse(cover) else item.mediaMetadata.artworkUri)
            .build()
        val newItem = item.buildUpon().setMediaMetadata(newMeta).build()
        try {
            p.replaceMediaItem(idx, newItem)
            p.seekTo(pos)
            if (wasPlaying) p.play()
        } catch (e: Exception) {}
    }

    /**
     * 应用音频焦点策略。
     * allowMultiAudio=false（默认）：AUDIOFOCUS_GAIN 独占 —— 其他音乐App抢到焦点时本App自动暂停。
     * allowMultiAudio=true：不处理音频焦点 —— 允许与其他App同时播放（混音）。
     */
    private fun applyAudioFocus(p: ExoPlayer) {
        val allowMulti = com.peace.nativeapp.data.AppSettings.allowMultiAudio
        val usage = android.media.AudioAttributes.USAGE_MEDIA
        val contentType = android.media.AudioAttributes.CONTENT_TYPE_MUSIC
        val attr = androidx.media3.common.AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(contentType)
            .build()
        p.setAudioAttributes(attr, !allowMulti) // handleAudioFocus = !allowMulti
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 从最近任务划掉时不主动停播（前台服务继续），对齐主流音乐 App 行为
        player?.let { if (!it.isPlaying) stopSelf() }
    }

    override fun onDestroy() {
        releaseWakeLock()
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
