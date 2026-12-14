package com.peace.nativeapp.ui

import com.peace.nativeapp.data.Song

/** 页面导航桥接：让深层 Composable（歌手弹窗等）能打开艺人页/专辑页，避免超长参数链。 */
object NavBridge {
    var onOpenArtist: ((String, String) -> Unit)? = null   // (艺人名, platform)
    var onOpenAlbum: ((Song) -> Unit)? = null             // 从歌曲打开其专辑
    var onAddSimilar: (() -> Unit)? = null                // ∞ 添加相似歌曲
    var onPlaySong: ((Song, List<Song>) -> Unit)? = null  // 播放列表内点击某首歌直接播放 (歌曲, 队列)

    fun openArtist(name: String, platform: String = "qq") { onOpenArtist?.invoke(name, platform) }
    fun openAlbum(song: Song) { onOpenAlbum?.invoke(song) }
    fun addSimilar() { onAddSimilar?.invoke() }
    fun playSong(song: Song, queue: List<Song>) { onPlaySong?.invoke(song, queue) }
}
