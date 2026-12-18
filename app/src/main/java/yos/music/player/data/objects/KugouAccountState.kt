package yos.music.player.data.objects

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 酷狗账号状态镜像 —— 1:1 对齐 Sonify KugouAccountState 的字段与方法签名。
 * 登录核心（KugouApiService.publishAuth）通过它同步登录态，PEACE 侧可直接
 * 观察 isLoggedIn/userid/credentialsRejected 来决定是否展示"重新登录"。
 */
object KugouAccountState {
    var isLoggedIn by mutableStateOf(false)
        private set
    var userid by mutableStateOf<String?>(null)
        private set
    var hasVipToken by mutableStateOf(false)
        private set
    var credentialsRejected by mutableStateOf(false)
        private set
    var authVersion by mutableStateOf(0L)
        private set

    fun apply(userid: String?, hasVipToken: Boolean) {
        this.isLoggedIn = userid != null
        this.userid = userid
        this.hasVipToken = hasVipToken
        if (userid != null) this.credentialsRejected = false
    }
    fun updateAuthVersion(version: Long) { authVersion = version }
    fun onCredentialsRejected() { credentialsRejected = true }
    fun onPlaybackSucceeded() { if (credentialsRejected) credentialsRejected = false }
    fun clear() {
        isLoggedIn = false; userid = null; hasVipToken = false; credentialsRejected = false
    }
}
