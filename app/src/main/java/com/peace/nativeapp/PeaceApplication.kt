package com.peace.nativeapp

import android.app.Application
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * PEACE 应用入口 —— 为 Sonify 1:1 酷狗登录策略做初始化。
 *
 * 三件事（顺序不能反）：
 * 1. MMKV.initialize：酷狗凭证（token/userid/vipToken/dfid）存在 MMKV(kugou_auth)。
 * 2. ensureAuthRestored：冷启动从 MMKV 恢复登录态，任何页面组合前就已是"已登录"。
 * 3. appFilesDir 注入：原生库 libkugou_server.so 用它持久化 device_info.json
 *    （dfid/mid/guid/uuid）。必须传本应用真实 filesDir，否则设备身份每次重启重生成，
 *    酷狗风控回 20028"本次请求需要验证"——这正是"登录老失效"的根因。
 */
class PeaceApplication : Application() {
    /** 应用级 IO 协程作用域：冷启动后台续期任务挂这里，不随页面销毁。 */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // AppSettings 必须在任何入口（Service/Receiver/通知栏）读设置前就绪，
        // 否则 SharedPreferences 为 null，自动混音等开关会永远读到默认 false。
        com.peace.nativeapp.data.AppSettings.init(this)
        com.peace.nativeapp.data.ListenTimeTracker.init(this)
        MMKV.initialize(this)
        yos.music.player.native.KugouApiService.ensureAuthRestored()
        yos.music.player.native.KugouApiService.appFilesDir = filesDir.absolutePath

        // ===== 酷狗自动续期（对齐 Sonify YosBasicApplication）=====
        // 1) 会员凭据补齐：登录响应可能不带 vip_token，冷启动后补刷新一次，
        //    仅"已登录且缺会员凭据"时才发请求；失败静默，不影响登录态。
        appScope.launch {
            runCatching { delay(3000) }
            runCatching { yos.music.player.native.KugouApiService.refreshLoginIfMissingVip() }
            // 周期性保活：每 30 分钟检查一次凭证有效性，仅"已登录但缺会员凭据"才真正刷新。
            // refreshLoginIfMissingVip 内部幂等（已登录且有 vipToken 直接返回 false，不发请求），
            // 长时间前台运行也能保证凭证实时有效，避免几小时后 VIP 歌突然无法播放。
            while (true) {
                delay(30 * 60 * 1000L)
                runCatching { yos.music.player.native.KugouApiService.refreshLoginIfMissingVip() }
            }
        }
        // 2) 自动签到领 VIP：登录态 + 开关开启 + 本地今天未签才发请求，
        //    延迟 5s 错开冷启动渲染高峰；20028 不做二次验证。
        appScope.launch {
            runCatching { delay(5000) }
            runCatching {
                yos.music.player.data.repositories.KugouVipRepository.autoSignInIfNeeded()
            }
        }
        // 3) 缓存上限：按用户设定的音频/图片上限 LRU 淘汰旧缓存（下次启动生效）。
        //    延迟 6s 错开冷启动渲染高峰，纯本地 IO，不影响登录/播放。
        appScope.launch {
            runCatching { delay(6000) }
            runCatching { com.peace.nativeapp.data.AppStorage.enforceCaps(this@PeaceApplication) }
        }
    }
}
