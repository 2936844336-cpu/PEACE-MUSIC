package yos.music.player.code

import android.net.Uri

/** PEACE 移植适配 stub：代理健康探测，登录策略不需要，默认直连。 */
object OnlineProxyHealth {
    fun isBypassed(): Boolean = true
    fun usesSystemProxy(uri: Uri): Boolean = false
    fun markProxyFailed() {}
}
