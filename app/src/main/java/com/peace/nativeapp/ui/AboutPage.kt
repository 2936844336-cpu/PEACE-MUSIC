package com.peace.nativeapp.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.peace.nativeapp.R
import com.peace.nativeapp.theme.appBg
import com.peace.nativeapp.theme.appCard
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.appSub
import com.peace.nativeapp.theme.currentIsDark

/** 关于/致谢页局部颜色：随全局深色主题切换。 */
private fun aboutBg() = appBg()
private fun aboutCard() = appCard()
private fun aboutFg() = appFg()
private fun aboutSub() = appSub()
private fun aboutDivider(): Color = if (currentIsDark.value) Color(0xFF2C2C2E) else Color(0xFFECECF0)
private fun aboutChip(): Color = if (currentIsDark.value) Color(0xFF2A2A30) else Color(0xFFE9E9EE)

private fun openUrl(ctx: Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
}

/** 关于页（二级）：图二 —— 图标横幅 + 软件信息 + 开发者 + 联系 + 致谢入口 */
@Composable
fun AboutPage(onBack: () -> Unit, onAck: () -> Unit, onReplayGuide: () -> Unit = {}, onCheckUpdate: () -> Unit = {}) {
    val ctx = LocalContext.current
    val version = remember {
        try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "4.0.1 Next"
        } catch (e: Exception) { "4.0.1 Next" }
    }
    Column(
        Modifier.fillMaxSize().background(aboutBg()).statusBarsPadding()
            .verticalScroll(rememberScrollState()).padding(bottom = 116.dp)
    ) {
        // 顶栏
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(aboutChip())
                .clickable { Haptics.tick(); onBack() }, Alignment.Center) {
                Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(20.dp),
                    colorFilter = ColorFilter.tint(aboutFg()))
            }
            Spacer(Modifier.width(12.dp))
            Text("关于", color = aboutFg(), fontSize = 26.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }

        // 图标横幅：高清 App 图标 + 液态玻璃质感。
        // 浅色=马卡龙彩玻；深色=同色相（蓝/紫/橙/绿）暗色系，质感一致但深色下不刺眼。
        val isDarkBanner = currentIsDark.value
        val bannerColors = if (isDarkBanner) {
            listOf(
                Color(0xFF26364F), Color(0xFF3A2C48),
                Color(0xFF47372D), Color(0xFF27473C)
            )
        } else {
            listOf(
                Color(0xFFDCE6F2), Color(0xFFF0E8F4),
                Color(0xFFF8EDE2), Color(0xFFE2F0E8)
            )
        }
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
                .height(com.peace.nativeapp.ui.LargeScreen.metrics().artBanner)
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(bannerColors)),
            Alignment.Center
        ) {
            // 玻璃高光层：深色下减弱柔光与描边，避免发白刺眼
            Box(Modifier.matchParentSize().clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(
                    listOf(
                        Color.White.copy(if (isDarkBanner) 0.14f else 0.45f),
                        Color.White.copy(if (isDarkBanner) 0.02f else 0.05f),
                        Color.White.copy(0.0f)
                    )
                ))
            )
            Box(Modifier.matchParentSize().clip(RoundedCornerShape(22.dp))
                .border(1.dp, Color.White.copy(if (isDarkBanner) 0.16f else 0.6f), RoundedCornerShape(22.dp)))
            // 高清图标：投影 + 玻璃描边，深色下描边减弱、投影加深增强立体感
            Image(
                painterResource(R.drawable.app_icon_hd), "PEACE MUSIC 图标",
                Modifier.size(112.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .graphicsLayer {
                        shadowElevation = 18f
                        shape = RoundedCornerShape(26.dp)
                        clip = true
                        ambientShadowColor = Color(0x40000000)
                        spotShadowColor = Color(if (isDarkBanner) 0x70000000 else 0x50000000)
                    }
                    .border(1.5.dp, Color.White.copy(if (isDarkBanner) 0.30f else 0.75f), RoundedCornerShape(26.dp)),
                contentScale = ContentScale.Crop
            )
        }

        // 软件信息
        SectionTitle("软件信息")
        InfoCard {
            Column(Modifier.padding(16.dp)) {
                Text("PEACE MUSIC", color = aboutFg(), fontSize = 16.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(version, color = aboutSub(), fontSize = 13.sp)
            }
        }

        // 检查更新（从主设置页移入关于页）
        Spacer(Modifier.height(14.dp))
        InfoCard {
            Column(Modifier.padding(vertical = 4.dp)) {
                AboutRow("检查更新", "当前版本 v$version", onClick = onCheckUpdate)
            }
        }

        // 开发者
        SectionTitle("开发者")
        InfoCard {
            Row(
                Modifier.fillMaxWidth().clickable {
                    Haptics.click()
                    openUrl(ctx, "https://github.com/2936844336-cpu")
                }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painterResource(R.drawable.dev_avatar), "AMISEI",
                    Modifier.size(46.dp).clip(CircleShape), contentScale = ContentScale.Crop
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("AMISEI", color = aboutFg(), fontSize = 15.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Spacer(Modifier.height(3.dp))
                    Text("主要开发者", color = aboutSub(), fontSize = 12.sp)
                }
                Text("›", color = aboutSub(), fontSize = 18.sp)
            }
        }

        // 联系 + 致谢（同一卡片，行间细线）
        Spacer(Modifier.height(14.dp))
        InfoCard {
            Column(Modifier.padding(vertical = 4.dp)) {
                AboutRow("重新查看欢迎引导", null, onClick = onReplayGuide)
                Divider()
                AboutRow("致谢", null, onClick = onAck)
                Divider()
                AboutRow(
                    "联系开发者", "前往开发者的酷安主页",
                    accent = true,
                    onClick = { openUrl(ctx, "https://www.coolapk.com/u/14920949") }
                )
                Divider()
                AboutRow(
                    "前往我们的 GitHub 开源项目", "查看源码 · 提交 Issue · 一起完善 PEACE MUSIC",
                    accent = true,
                    onClick = { openUrl(ctx, "https://github.com/2936844336-cpu/PEACE-MUSIC") }
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = aboutSub(), fontSize = 13.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
}

@Composable
private fun InfoCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp)).background(aboutCard()),
        content = content
    )
}

@Composable
private fun AboutRow(title: String, subtitle: String?, accent: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { Haptics.tick(); onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (accent) Color(0xFFF52549) else aboutFg(),
                fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                Text(subtitle, color = aboutSub(), fontSize = 12.sp)
            }
        }
        Text("›", color = aboutSub(), fontSize = 18.sp)
    }
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(0.5.dp).background(aboutDivider()))
}

// ===== 致谢条目 =====
private data class AckItem(val name: String, val desc: String, val url: String)
private data class AckGroup(val title: String, val items: List<AckItem>)

private val ACK_GROUPS = listOf(
    AckGroup("项目", listOf(
        AckItem("Sonify", "逐字歌词渲染引擎（lyrics-ui patched28）：扫色前沿 / 辉光 / 景深虚化 / 弹簧跟随，本 App 歌词核心。", "https://github.com/XiaoZhi0729/Sonify"),
        AckItem("Flamingo", "仿 Apple Music 风格的安卓本地音乐播放器（Yos-X）：参考了其歌词解析排版理念与播放界面美学。", "https://github.com/Yos-X/FlamingoHere"),
        AckItem("kyant0 / Backdrop", "液态玻璃与背景模糊采样（Backdrop / Shape），毛玻璃质感与折射效果。", "https://github.com/Kyant0/Backdrop"),
        AckItem("PEACE MUSIC Web", "本 App 的数据源与样式参考，网页端同款账号 / 搜索 / 歌单同步。", "https://music.lnjzzyh.xyz"),
        AckItem("Aura Player", "底部 dock 与液态玻璃设计参考（ColdP/AuraPlayer）。", "https://github.com/ColdP/AuraPlayer"),
    )),
    AckGroup("开源库", listOf(
        AckItem("Jetpack Compose", "Android 声明式 UI 框架，全 App 界面基础。", "https://github.com/androidx/androidx"),
        AckItem("Media3 / ExoPlayer", "播放内核与 MediaSession 后台播放、队列管理。", "https://github.com/androidx/media"),
        AckItem("Coil", "图片异步加载与缓存。", "https://github.com/coil-kt/coil"),
        AckItem("OkHttp", "网络请求与 Range 音频头探测。", "https://github.com/square/okhttp"),
        AckItem("Moshi", "JSON 解析。", "https://github.com/square/moshi"),
        AckItem("ZXing", "音乐平台扫码登录二维码生成。", "https://github.com/zxing/zxing"),
        AckItem("Kotlin Coroutines", "异步与并发。", "https://github.com/Kotlin/kotlinx.coroutines"),
        AckItem("Accompanist", "Compose 扩展集合。", "https://github.com/google/accompanist"),
        AckItem("Material Color Utilities", "动态取色与主题配色。", "https://github.com/material-foundation/material-color-utilities"),
        AckItem("AndroidX Palette", "封面取色生成背景渐变。", "https://github.com/androidx/androidx"),
    ))
)

/** 致谢页（三级）：图四 —— 分类列出所有开源组件，点击跳 GitHub */
@Composable
fun AckPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    Column(
        Modifier.fillMaxSize().background(aboutBg()).statusBarsPadding()
            .verticalScroll(rememberScrollState()).padding(bottom = 116.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(aboutChip())
                .clickable { Haptics.tick(); onBack() }, Alignment.Center) {
                Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(20.dp),
                    colorFilter = ColorFilter.tint(aboutFg()))
            }
            Spacer(Modifier.width(12.dp))
            Text("致谢", color = aboutFg(), fontSize = 26.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }

        Text(
            "PEACE MUSIC 站在这些优秀开源项目与库的肩膀上。点击任一项前往其主页。",
            color = aboutSub(), fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
        )

        ACK_GROUPS.forEach { group ->
            SectionTitle(group.title)
            InfoCard {
                Column {
                    group.items.forEachIndexed { i, item ->
                        if (i > 0) Divider()
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                Haptics.tick(); openUrl(ctx, item.url)
                            }.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(item.name, color = aboutFg(), fontSize = 15.sp,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                Text(item.desc, color = aboutSub(), fontSize = 12.sp)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text("›", color = aboutSub(), fontSize = 18.sp)
                        }
                    }
                }
            }
        }
    }
}
