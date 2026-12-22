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
 *  - .AliasPink     粉 Apple（粉色渐变底 + 白色双音符）
 *  - .AliasPinkDark 粉 Apple 暗色（深底 + 粉色双音符）
 *  - .AliasClassicWhite 经典白（白底 + 彩色双音符）
 *  - .AliasClassicBlack 经典黑（深底 + 彩色双音符）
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
    const val PINK = "$NS.AliasPink"
    const val PINK_DARK = "$NS.AliasPinkDark"
    const val CLASSIC_WHITE = "$NS.AliasClassicWhite"
    const val CLASSIC_BLACK = "$NS.AliasClassicBlack"

    private val ALL = listOf(BLACK, ORIGINAL, WHITE, PINK, PINK_DARK, CLASSIC_WHITE, CLASSIC_BLACK)

    /** key 与 alias 的对应顺序（current 判定与切换共用） */
    private val KEYS = listOf(
        "black" to BLACK, "original" to ORIGINAL, "white" to WHITE,
        "pink" to PINK, "pink_dark" to PINK_DARK,
        "classic_white" to CLASSIC_WHITE, "classic_black" to CLASSIC_BLACK,
    )

    /** 当前实际启用的图标 key（以系统 component 状态为准） */
    fun current(ctx: Context): String {
        val pm = ctx.packageManager
        for ((key, alias) in KEYS) {
            if (pm.getComponentEnabledSetting(ComponentName(ctx.packageName, alias)) ==
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return key
        }
        return "original"
    }

    /** 把 key 映射到 alias 全类名 */
    private fun aliasOf(key: String) = KEYS.firstOrNull { it.first == key }?.second ?: ORIGINAL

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
