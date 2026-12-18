package com.peace.nativeapp.ui

import com.peace.nativeapp.data.Song

/** 页面导航桥接：让深层 Composable（歌手弹窗等）能打开艺人页/专辑页，避免超长参数链。 */
object NavBridge {
    var onOpenArtist: ((String, String) -> Unit)? = null   // (艺人名, platform)
    var onOpenAlbum: ((Song) -> Unit)? = null             // 从歌曲打开其专辑
    var onAddSimilar: (() -> Unit)? = null                // ∞ 添加相似歌曲
    var onPlaySong: ((Song, List<Song>) -> Unit)? = null  // 播放列表内点击某首歌直接播放 (歌曲, 队列)
    var onOpenPlayerFromNotification: (() -> Unit)? = null  // 系统媒体通知/媒体面板点击 → 展开播放页
    private var pendingOpenPlayer = false  // 冷启动时 intent 早于 AppRoot 注册，先存标志

    fun openArtist(name: String, platform: String = "qq") { onOpenArtist?.invoke(name, platform) }
    fun openAlbum(song: Song) { onOpenAlbum?.invoke(song) }
    fun addSimilar() { onAddSimilar?.invoke() }
    fun playSong(song: Song, queue: List<Song>) { onPlaySong?.invoke(song, queue) }
    fun openPlayerFromNotification() {
        if (onOpenPlayerFromNotification != null) onOpenPlayerFromNotification?.invoke()
        else pendingOpenPlayer = true
    }
    /** AppRoot 注册回调时调用：若冷启动期间有待处理的打开请求，立即补发 */
    fun registerOpenPlayerHandler(handler: () -> Unit) {
        onOpenPlayerFromNotification = handler
        if (pendingOpenPlayer) {
            pendingOpenPlayer = false
            handler()
        }
    }
}
