package com.peace.nativeapp.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** 网络类型判断：用于按 WLAN / 移动数据自动套用对应默认音质。 */
object NetworkUtil {
    /** 当前是否连着 WiFi（严格：活动网络有 WIFI transport 且非蜂窝） */
    fun isWifi(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) != true
    } catch (_: Exception) { false }

    /**
     * 是否正在使用移动数据：这是下载确认弹窗的判断依据。
     * 只要活动网络是蜂窝（哪怕同时显示 WiFi 图标但未实际走 WiFi）就算流量；
     * 取不到状态时保守返回 true（弹确认，避免用户意外消耗流量）。
     */
    fun isCellular(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        if (caps == null) true
        else caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    } catch (_: Exception) { true }
}
