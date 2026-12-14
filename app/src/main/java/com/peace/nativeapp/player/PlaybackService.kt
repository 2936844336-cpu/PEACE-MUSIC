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
        const val EXTRA_PRESET = "preset"
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_COVER = "cover"
    }
}
