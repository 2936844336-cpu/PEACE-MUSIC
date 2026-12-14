package com.peace.nativeapp.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 收藏桥接：让播放页/歌词页/播放列表的星星与 MainViewModel 的收藏状态联动，
 * 避免超长参数链。由 MainActivity 绑定 vm 的实现，UI 组件直接读写。
 */
object FavBridge {
    private val _keys = MutableStateFlow<Set<String>>(emptySet())
    val keys: StateFlow<Set<String>> = _keys.asStateFlow()

    /** 由 MainActivity 在收藏列表变化时调用，同步服务器收藏集合 */
    fun updateFrom(songs: List<Song>) {
        _keys.value = songs.map { it.key }.toSet()
    }

    fun isFav(song: Song): Boolean = _keys.value.contains(song.key)

    /** 点击星星：走 vm 的服务器同步，完成后由 updateFrom 回写 */
    var onToggle: ((Song) -> Unit)? = null
    fun toggle(song: Song) { onToggle?.invoke(song) }
}
