package com.peace.nativeapp.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * 桌面图标切换（对齐 SP 的 App 内选图标）。
 *
 * Manifest 里有三个 LAUNCHER activity-alias：
 *  - .AliasBlack    黑色 Apple 风格图标（满幅黑底 + 自适应图标）
 *  - .AliasOriginal 默认白底黑音符图标
 *  - .AliasWhite    默认白底黑音符图标（与 Original 相同的白图标）
 * 通过 PackageManager.setComponentEnabledSetting 只启用其中一个，
 * 系统会重建桌面入口并读取该 alias 的 android:icon。
 *
 * 注意：alias 的完整类名基于 namespace(com.peace.nativeapp)，
 * 而 applicationId 是 com.tencent.qqmusic —— 两者不同，
 * 早期版本误用 "$packageName.AliasXxx" 导致切换无效，这里用全类名修正。
 */
object LauncherIconManager {
    private const val NS = "com.peace.nativeapp"
    const val BLACK = "$NS.AliasBlack"
    const val ORIGINAL = "$NS.AliasOriginal"
    const val WHITE = "$NS.AliasWhite"

    private val ALL = listOf(BLACK, ORIGINAL, WHITE)

    /** 当前实际启用的图标 key："black" / "original" / "white"（以系统 component 状态为准） */
    fun current(ctx: Context): String {
        val pm = ctx.packageManager
        val on = pm.getComponentEnabledSetting(ComponentName(ctx.packageName, BLACK)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        return when {
            on -> "black"
            pm.getComponentEnabledSetting(ComponentName(ctx.packageName, WHITE)) ==
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> "white"
            else -> "original"
        }
    }

    /** 把 key 映射到 alias 全类名 */
    private fun aliasOf(key: String) = when (key) {
        "black" -> BLACK
        "white" -> WHITE
        else -> ORIGINAL
    }

    /**
     * 切换图标：先把目标 alias 置为 ENABLED，再把其余全部置为 DISABLED。
     * DONT_KILL_APP 避免杀进程，但桌面仍需回到桌面/重启才刷新图标。
     */
    fun switch(ctx: Context, key: String) {
        val pm = ctx.packageManager
        val pkg = ctx.packageName
        val target = aliasOf(key)
        try {
            for (alias in ALL) {
                pm.setComponentEnabledSetting(
                    ComponentName(pkg, alias),
                    if (alias == target) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            AppSettings.launcherIcon = key
        } catch (t: Throwable) {
            // 某些 ROM 禁止切换自身 component，忽略即可，不影响播放功能
        }
    }
}
