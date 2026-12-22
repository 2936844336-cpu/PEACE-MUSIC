package com.peace.nativeapp.player

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import coil.imageLoader
import coil.request.ImageRequest
import com.google.common.collect.ImmutableList
import com.peace.nativeapp.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 【自绘媒体通知 v9】三个按钮用显式 PendingIntent 直达播放服务，绕开 vivo 等 ROM 失效的媒体面板协议。
 *
 *  - 歌名 / 歌手：读 MediaMetadata 的 title / artist。
 *  - 专辑封面：后台协程异步加载 + 内存缓存；加载完成后【重新构建带封面的通知】再回调系统刷新。
 *    关键：必须把带封面的新通知传给 onNotificationChanged，传旧的无封面通知不会更新显示——
 *    这正是之前封面"时有时无"的原因。绝不在主线程做阻塞式加载（v5 曾因此启动死锁）。
 *  - 按钮图标：播放器同款 Apple 风格 32x32 矢量图标，三颗尺寸一致不被裁切。
 *  - 小图标：白色单色音符，系统按深/浅色模式自动着色，不再黑块。
 */
class ExplicitNotificationProvider(
    private val ctx: Context,
    private val serviceCls: Class<out android.app.Service>,
    private val currentItem: () -> MediaItem?,
    private val playing: () -> Boolean
) : MediaNotification.Provider {

    private val artCache = ConcurrentHashMap<String, Bitmap>()
    private val loading = ConcurrentHashMap.newKeySet<String>()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun createNotification(
        session: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        callback: MediaNotification.Provider.Callback
    ): MediaNotification = buildNotification(callback, allowLoad = true)

    /**
     * 构建通知。allowLoad=true 时若封面缺失会发起后台加载，完成后重新构建带封面的通知回调系统。
     * allowLoad=false 用于加载完成后的重建，避免重复发起加载造成死循环。
     */
    private fun buildNotification(
        callback: MediaNotification.Provider.Callback?,
        allowLoad: Boolean
    ): MediaNotification {
        val meta = currentItem()?.mediaMetadata
        val title = meta?.title?.toString()?.takeIf { it.isNotBlank() } ?: "Peace Music"
        val artist = meta?.artist?.toString()?.takeIf { it.isNotBlank() } ?: "未知歌手"
        val isPlaying = playing()
        val artUri = meta?.artworkUri?.toString()

        val art = artUri?.let { artCache[it] }
        val needLoad = allowLoad && !artUri.isNullOrBlank() && art == null && loading.add(artUri!!)

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)

        fun svcPi(action: String, code: Int): PendingIntent =
            PendingIntent.getService(ctx, code, Intent(ctx, serviceCls).setAction(action), flags)

        val openPi = runCatching {
            val openIntent = Intent(ctx, com.peace.nativeapp.MainActivity::class.java)
                .setAction(PlaybackService.ACTION_OPEN_PLAYER)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NEW_TASK)
            PendingIntent.getActivity(ctx, 910, openIntent, flags)
        }.getOrNull()

        fun act(iconRes: Int, label: String, action: String, code: Int): Notification.Action =
            Notification.Action.Builder(Icon.createWithResource(ctx, iconRes), label, svcPi(action, code)).build()

        val prevA = act(R.drawable.ic_apple_mp_prev, "上一首", PlaybackService.ACTION_PREV, 901)
        val playA = act(
            if (isPlaying) R.drawable.ic_apple_mp_pause else R.drawable.ic_apple_mp_play,
            if (isPlaying) "暂停" else "播放",
            PlaybackService.ACTION_PLAYPAUSE, 902
        )
        val nextA = act(R.drawable.ic_apple_mp_next, "下一首", PlaybackService.ACTION_NEXT, 903)

        val builder = Notification.Builder(ctx, "playback")
            .setSmallIcon(R.drawable.ic_stat_music_note)
            .setContentTitle(title)
            .setContentText(artist)
            .setSubText(artist)
            .setContentIntent(openPi)
            .setDeleteIntent(svcPi(PlaybackService.ACTION_STOP, 904))
            .setOngoing(isPlaying)
            .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2))
            .addAction(prevA)
            .addAction(playA)
            .addAction(nextA)
        if (art != null) builder.setLargeIcon(art)

        val notification = MediaNotification(1001, builder.build())

        if (needLoad && callback != null) {
            val uri = artUri!!
            ioScope.launch {
                runCatching {
                    val req = ImageRequest.Builder(ctx).data(uri).allowHardware(false).build()
                    val result = ctx.imageLoader.execute(req)
                    (result.drawable as? BitmapDrawable)?.bitmap
                }.getOrNull()?.let { artCache[uri] = it }
                loading.remove(uri)
                // 关键：重新构建带封面的通知再回调，而不是传旧的无封面通知
                withContext(Dispatchers.Main) {
                    runCatching { callback.onNotificationChanged(buildNotification(null, allowLoad = false)) }
                }
            }
        }

        PlaybackDiag.log("NOTIF", "custom notify title=$title artist=$artist playing=$isPlaying art=${art != null}")
        return notification
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean = false
}
