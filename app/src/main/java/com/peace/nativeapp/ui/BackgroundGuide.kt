package com.peace.nativeapp.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import com.peace.nativeapp.theme.dlgCard
import com.peace.nativeapp.theme.dlgBg
import com.peace.nativeapp.theme.dlgChip
import com.peace.nativeapp.theme.dlgFg
import com.peace.nativeapp.theme.dlgFg2
import com.peace.nativeapp.theme.dlgSub
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.peace.nativeapp.R

/** 机型品牌检测：对齐网页后台播放引导 */
private enum class Brand { OPPO, VIVO, XIAOMI, HUAWEI, SAMSUNG, MEIZU, OTHER }
private fun detectBrand(): Brand {
    val m = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
    return when {
        m.contains("oppo") || m.contains("oneplus") || m.contains("realme") -> Brand.OPPO
        m.contains("vivo") -> Brand.VIVO
        m.contains("meizu") -> Brand.MEIZU
        m.contains("xiaomi") || m.contains("redmi") || m.contains("blackshark") -> Brand.XIAOMI
        m.contains("huawei") || m.contains("honor") -> Brand.HUAWEI
        m.contains("samsung") -> Brand.SAMSUNG
        else -> Brand.OTHER
    }
}

private data class BrandGuide(val title: String, val steps: List<String>, val note: String)
private fun guideFor(b: Brand): BrandGuide = when (b) {
    Brand.OPPO -> BrandGuide("OPPO / 一加 / realme", listOf(
        "自启动：设置 → 应用管理 → PEACE MUSIC → 允许自启动",
        "后台运行：设置 → 应用管理 → 电池 → 允许后台运行",
        "省电策略：设置为「无限制 / 不优化」"), "不同 ColorOS 版本入口略有差异，找不到可在「设置-应用管理」搜索本应用手动开启。")
    Brand.VIVO -> BrandGuide("vivo / iQOO", listOf(
        "自启动：设置 → 应用 → 自启动 → 允许 PEACE MUSIC",
        "后台高耗电：设置 → 电池 → 后台高耗电 → 允许",
        "省电模式：关闭或把本应用加入白名单"), "找不到入口可在「设置-应用」中搜索本应用手动开启。")
    Brand.XIAOMI -> BrandGuide("小米 / Redmi", listOf(
        "自启动：设置 → 应用设置 → 授权管理 → 自启动管理 → 允许",
        "省电策略：安全中心 → 省电与电池 → 应用省电策略 → 无限制",
        "锁定后台：多任务界面下拉应用 → 锁定"), "MIUI/HyperOS 入口可能不同，可在「应用设置」中搜索本应用。")
    Brand.HUAWEI -> BrandGuide("华为 / 荣耀", listOf(
        "自启动：设置 → 应用 → 启动管理 → 手动允许自动/关联启动",
        "后台活动：设置 → 电池 → 后台高耗电 → 允许",
        "省电模式：关闭或加入受保护应用"), "找不到入口可在「设置-应用」中搜索本应用手动开启。")
    Brand.MEIZU -> BrandGuide("魅族", listOf(
        "自启动：设置 → 应用管理 → PEACE MUSIC → 自启动",
        "后台运行：设置 → 电量 → 后台管理 → 允许后台运行",
        "省电：关闭「省电模式」或加入白名单"), "Flyme 版本不同入口略有差异，可在「设置-应用管理」搜索本应用。")
    Brand.SAMSUNG -> BrandGuide("三星", listOf(
        "后台运行：设置 → 应用程序 → PEACE MUSIC → 电池 → 不受限制的后台使用",
        "自启动：设置 → 应用程序 → 安装的应用 → 开启自启动",
        "省电：关闭「限制后台运行」"), "One UI 版本不同入口略有差异，可在「设置-应用程序」搜索本应用。")
    Brand.OTHER -> BrandGuide("通用设置", listOf(
        "自启动：在系统「应用管理」中找到 PEACE MUSIC，允许自启动",
        "后台运行：在「电池 / 省电」设置中允许本应用后台运行",
        "省电策略：设为「无限制 / 不优化」并加入白名单"), "不同机型入口略有差异，可在「设置-应用管理」搜索本应用手动开启。")
}

/** 打开本 App 的系统应用详情页（自启动/权限入口的通用落点） */
private fun openAppSettings(ctx: Context) {
    try {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${ctx.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
    } catch (e: Exception) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
    }
}

/**
 * 后台播放设置引导弹窗（图一参考）：机型检测 + 分步指引 + 跳系统设置。
 */
@Composable
fun BackgroundPlayGuide(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val brand = remember { detectBrand() }
    val guide = remember { guideFor(brand) }
    val accent = Color(0xFFFF3B5C)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(0.5f))
            .clickable(enabled = false) {}, Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 32.dp)
                    .clip(RoundedCornerShape(20.dp)).background(dlgCard()).padding(22.dp)
            ) {
                // 图标 + 标题
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(if (com.peace.nativeapp.theme.currentIsDark.value) accent.copy(0.15f) else Color(0xFFFFEBEE)), Alignment.Center) {
                        Image(painterResource(R.drawable.ic_apple_mp_play), "后台播放",
                            Modifier.size(22.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(accent))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("后台播放设置", color = dlgFg(), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(guide.title, color = dlgSub(), fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text("检测到你的机型，为保证息屏、切后台后音乐持续播放，请在系统中开启以下设置：",
                    color = dlgFg2(), fontSize = 13.sp, lineHeight = 19.sp)
                Spacer(Modifier.height(12.dp))
                // 步骤
                guide.steps.forEachIndexed { i, step ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                        Box(Modifier.size(22.dp).clip(androidx.compose.foundation.shape.CircleShape)
                            .background(accent.copy(0.12f)), Alignment.Center) {
                            Text("${i + 1}", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(step, color = dlgFg2(), fontSize = 13.sp,
                            lineHeight = 19.sp, modifier = Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(guide.note, color = dlgSub(), fontSize = 11.sp, lineHeight = 16.sp)
                Spacer(Modifier.height(20.dp))
                Row {
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(dlgChip())
                        .clickable { onDismiss() }.padding(vertical = 13.dp), Alignment.Center) {
                        Text("稍后", color = dlgFg2(), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(accent)
                        .clickable {
                            Haptics.click()
                            openAppSettings(ctx)
                            onDismiss()
                        }.padding(vertical = 13.dp), Alignment.Center) {
                        Text("去设置", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
