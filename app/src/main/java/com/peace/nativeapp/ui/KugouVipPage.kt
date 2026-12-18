package com.peace.nativeapp.ui

import android.graphics.BitmapFactory
import android.util.Base64
import android.widget.Toast
import org.json.JSONObject
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.theme.currentIsDark
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val KGRed = Color(0xFFF52549)
private fun kbg(): Color = if (currentIsDark.value) Color(0xFF000000) else Color(0xFFF7F7F9)
private fun kfg(): Color = if (currentIsDark.value) Color.White else Color(0xFF1A1A1A)
private fun ksub(): Color = if (currentIsDark.value) Color(0xFF9A9AA0) else Color(0xFF8A8A90)
private fun kcard(): Color = if (currentIsDark.value) Color(0xFF1C1C1E) else Color(0xFFFFFFFF)
private fun kchip(): Color = if (currentIsDark.value) Color(0xFF2A2A30) else Color(0xFFE9E9EE)

/**
 * 酷狗账号 · 概念版 VIP 页（对齐 SP 的「酷狗账号」+「VIP 签到」两页）。
 * 数据全部走服务端 relay（kugou-sidecar，概念版 lite 签名）。
 */
@Composable
fun KugouVipPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(true) }
    var userid by remember { mutableStateOf("") }
    var nickname by remember { mutableStateOf("") }
    var avatar by remember { mutableStateOf("") }
    var vipListen by remember { mutableStateOf<String?>(null) }
    var vipConcept by remember { mutableStateOf<String?>(null) }
    var showSignIn by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var syncingPlaylists by remember { mutableStateOf(false) }
    var uploadDuration by remember { mutableStateOf("加载中…") }

    suspend fun refreshStatus() {
        checking = true
        // 优先认本机 so 登录态（Sonify 1:1，凭证存 MMKV），其次才是服务端凭证
        val localOn = try { yos.music.player.native.KugouApiService.isLoggedIn() } catch (e: Exception) { false }
        if (localOn) {
            loggedIn = true
            userid = try { yos.music.player.data.objects.KugouAccountState.userid.orEmpty() } catch (e: Exception) { "" }
            // 本机 so 登录：昵称/头像走 KugouProfileState（/user/detail → MMKV 按账号缓存）。
            // 进页时 ensureLoaded 触发拉取；拉到后 state 变化会重组这里，不再硬编码占位符。
            val pNick = yos.music.player.data.objects.KugouProfileState.nickname
            val pAvatar = yos.music.player.data.objects.KugouProfileState.avatarUrl
            if (!pNick.isNullOrBlank()) nickname = pNick
            if (!pAvatar.isNullOrBlank()) avatar = pAvatar
            checking = false
            return
        }
        val s = ApiClient.kgStatus()
        if (s != null && s.optBoolean("loggedIn", false)) {
            // 凭证已落库即视为登录成功；valid 仅决定是否尝试拉 VIP 详情，不再踢回登录页
            loggedIn = true
            userid = s.optString("userid", "")
            nickname = s.optString("nickname", "")
            avatar = s.optString("avatar", "")
            if (s.optBoolean("valid", false)) {
                val d = ApiClient.kgBiz("user/vip/detail")
                val data = d?.optJSONObject("data")
                val busi = data?.optJSONArray("busi_vip")
                var listenEnd: String? = null
                var conceptEnd: String? = null
                if (busi != null) for (i in 0 until busi.length()) {
                    val b = busi.optJSONObject(i) ?: continue
                    if (b.optInt("is_vip", 0) != 1) continue
                    val end = b.optString("vip_end_time", "").takeIf { it.length >= 10 }?.substring(0, 10)
                    when (b.optString("product_type", "")) {
                        "tvip" -> listenEnd = end
                        "svip" -> conceptEnd = end
                    }
                }
                vipListen = listenEnd
                vipConcept = conceptEnd
            }
            // valid=false 不再踢回登录页，会员状态显示"未开通"即可，签到接口仍可用
        } else loggedIn = false
        checking = false
    }

    suspend fun refreshDuration(): Boolean {
        // 本机 so 查听歌时长（凭证/指纹在本机）
        val d = runCatching {
            yos.music.player.native.KugouApiService.getInstance().getUserGradeInfo().getOrNull()
        }.getOrNull()
        val sec = d?.optJSONObject("data")?.optLong("d_sec", -1L) ?: -1L
        val ok = d != null && (d.optInt("status", 0) == 1 || d.optInt("error_code", -1) == 0) && sec >= 0
        uploadDuration = if (ok) formatSec(sec) else "暂无数据"
        return ok
    }

    LaunchedEffect(Unit) {
        refreshStatus()
        // 进酷狗账号页强制拉一次用户资料（昵称/头像），登录/切号后即时刷新
        try { yos.music.player.data.repositories.KugouProfileRepository.ensureLoaded(force = true) } catch (e: Exception) {}
        refreshDuration() // 进页面即拉取听歌时长，避免一直显示"加载中"
    }

    // 观察全局资料状态：异步拉取完成后自动把昵称/头像刷新到账号卡
    val profileNick by remember { derivedStateOf { yos.music.player.data.objects.KugouProfileState.nickname } }
    val profileAvatar by remember { derivedStateOf { yos.music.player.data.objects.KugouProfileState.avatarUrl } }
    LaunchedEffect(profileNick, profileAvatar) {
        profileNick?.takeIf { it.isNotBlank() }?.let { nickname = it }
        profileAvatar?.takeIf { it.isNotBlank() }?.let { avatar = it }
    }

    Column(Modifier.fillMaxSize().background(kbg()).statusBarsPadding()) {
        // 顶栏
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(kchip()).clickable { onBack() },
                Alignment.Center) {
                Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(20.dp),
                    colorFilter = ColorFilter.tint(kfg()))
            }
            Spacer(Modifier.width(12.dp))
            Text(if (showSignIn) "VIP 签到" else "酷狗账号", color = kfg(), fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }

        if (showSignIn) {
            VipSignInContent(onBack = { showSignIn = false })
        } else {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                if (checking) {
                    Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
                        Text("检查登录状态…", color = ksub(), fontSize = 14.sp)
                    }
                } else if (!loggedIn) {
                    // 本机 so 登录（Sonify 1:1）：凭证只存本机、设备指纹固定，登录不掉线，播放走本机 so
                    KugouNativeLoginSheet(
                        onDismiss = {},
                        onSuccess = { nk ->
                            scope.launch { refreshStatus() }
                            nickname = nk
                            Toast.makeText(ctx, "酷狗已在本机登录", Toast.LENGTH_SHORT).show()
                        }
                    )
                } else {
                    // 账号卡
                    Card {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).clip(CircleShape).background(KGRed.copy(alpha = 0.15f)), Alignment.Center) {
                                if (avatar.isNotEmpty()) {
                                    AsyncImage(
                                        model = ApiClient.imageUrl(avatar), contentDescription = "酷狗头像",
                                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                                        error = painterResource(R.drawable.ic_apple_mp_play)
                                    )
                                } else {
                                    Text("狗", color = KGRed, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (nickname.isNotEmpty()) nickname else "酷狗用户", color = kfg(), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                                Text("账号：$userid", color = ksub(), fontSize = 12.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // VIP 签到入口
                    Card {
                        Row(Modifier.fillMaxWidth().clickable { showSignIn = true }.padding(horizontal = 16.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("VIP 签到", color = kfg(), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                                Text("签到 / 听歌 / 广告领取概念版会员", color = ksub(), fontSize = 12.sp)
                            }
                            Text("›", color = ksub(), fontSize = 24.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // 打开 App 自动签到 + 同步歌单
                    Card {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Row(Modifier.fillMaxWidth().clickable {
                                com.peace.nativeapp.data.AppSettings.kugouAutoSignIn =
                                    !com.peace.nativeapp.data.AppSettings.kugouAutoSignIn
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("打开 App 自动领 VIP", color = kfg(), fontSize = 15.sp)
                                    Text("启动时自动签到领取概念版会员", color = ksub(), fontSize = 12.sp)
                                }
                                SwitchBox(com.peace.nativeapp.data.AppSettings.kugouAutoSignIn)
                            }
                            Divider()
                            Row(Modifier.fillMaxWidth().clickable {
                                if (syncingPlaylists) return@clickable
                                syncingPlaylists = true
                                Toast.makeText(ctx, "正在同步酷狗歌单…", Toast.LENGTH_SHORT).show()
                                scope.launch {
                                    // 酷狗歌单完全走本机 so（不经过云端服务器）
                                    val msg = try {
                                        val n = com.peace.nativeapp.data.KugouLocalPlaylists.sync()
                                        "已同步 $n 个酷狗歌单到资料库（本机）"
                                    } catch (e: Exception) {
                                        "同步失败：${e.message ?: "请检查酷狗登录"}"
                                    }
                                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                                    syncingPlaylists = false
                                }
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(if (syncingPlaylists) "正在同步…" else "同步酷狗歌单", color = kfg(), fontSize = 15.sp)
                                    Text("把账号歌单导入到资料库", color = ksub(), fontSize = 12.sp)
                                }
                                Text("›", color = ksub(), fontSize = 24.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // 自动领取开关说明 + 上传听歌时长
                    Card {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            Text("上传听歌时长", color = kfg(), fontSize = 15.sp)
                            Text("在线收听时长同步到酷狗账号，累计听歌等级，开播时上报播放历史。", color = ksub(), fontSize = 12.sp)
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth().clickable {
                                if (!uploading) scope.launch {
                                    uploading = true
                                    val ok = refreshDuration()
                                    Toast.makeText(ctx, if (ok) "已更新：$uploadDuration" else "拉取失败，请稍后重试", Toast.LENGTH_SHORT).show()
                                    uploading = false
                                }
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Text("累计听歌时长", color = kfg(), fontSize = 15.sp, modifier = Modifier.weight(1f))
                                Text(uploadDuration, color = ksub(), fontSize = 13.sp)
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth().clickable {
                                if (!uploading) scope.launch {
                                    uploading = true
                                    Toast.makeText(ctx, "正在重新拉取…", Toast.LENGTH_SHORT).show()
                                    val ok = refreshDuration()
                                    Toast.makeText(ctx, if (ok) "已更新：$uploadDuration" else "拉取失败，请稍后重试", Toast.LENGTH_SHORT).show()
                                    uploading = false
                                }
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Text("重新拉取服务器时长", color = kfg(), fontSize = 15.sp, modifier = Modifier.weight(1f))
                                Text("›", color = ksub(), fontSize = 22.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // 退出登录
                    Card {
                        Row(Modifier.fillMaxWidth().clickable {
                            scope.launch {
                                ApiClient.saveCred("kugou", "")
                                loggedIn = false
                                Toast.makeText(ctx, "已退出酷狗账号", Toast.LENGTH_SHORT).show()
                            }
                        }.padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("退出登录", color = KGRed, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(14.dp)).background(kcard()),
        content = content
    )
}

/** 酷狗错误码 → 友好中文提示 */
private fun friendlyKgError(code: Int, serverMsg: String?, action: String): String {
    if (!serverMsg.isNullOrEmpty() && containsChinese(serverMsg)) return serverMsg
    return when (code) {
        51002, 20017, 20018, 51001 -> "当前凭证不支持该活动，请重新扫码 / 手机号登录后重试"
        130012, 131001, 20033, 20028, 20030 -> "今日已领取，无需重复$action"
        30002 -> "今日次数已用光"
        20006 -> "签名错误，请重新登录"
        20010 -> "参数错误，请重新登录"
        else -> "${action}失败（$code）"
    }
}
private fun containsChinese(s: String): Boolean = s.any { it in '\u4e00'..'\u9fa5' }

private fun formatSec(sec: Long): String {
    val m = sec / 60
    return when {
        m >= 1440 -> "${m / 1440}天${(m % 1440) / 60}小时${m % 60}分"
        m >= 60 -> "${m / 60}小时${m % 60}分"
        else -> "${m}分钟"
    }
}

/** 未登录：扫码 / 手机号登录 */
@Composable
private fun LoginContent(onLoggedIn: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var method by remember { mutableIntStateOf(0) }

    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(12.dp)).background(kchip()).padding(3.dp)) {
        listOf("扫码登录", "手机号登录").forEachIndexed { i, label ->
            Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                .background(if (method == i) KGRed else Color.Transparent)
                .clickable { method = i }.padding(vertical = 10.dp), Alignment.Center) {
                Text(label, color = if (method == i) Color.White else ksub(), fontSize = 14.sp,
                    fontWeight = if (method == i) FontWeight.Medium else FontWeight.Normal)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    if (method == 0) QrLogin(onLoggedIn) else PhoneLogin(onLoggedIn)
}

@Composable
private fun QrLogin(onLoggedIn: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var qrBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var state by remember { mutableStateOf("正在生成二维码…") }

    suspend fun gen() {
        state = "正在生成二维码…"; qrBitmap = null
        val keyObj = ApiClient.kgQrKey()
        val key = keyObj?.optJSONObject("data")?.optString("qrcode", "")
        if (key.isNullOrEmpty()) { state = "二维码生成失败，点下方重试"; return }
        val create = ApiClient.kgQrCreate(key)
        val b64 = create?.optJSONObject("data")?.optString("base64", "")
        if (!b64.isNullOrEmpty()) {
            val pure = b64.substringAfter(",", b64)
            val bytes = runCatching { Base64.decode(pure, Base64.DEFAULT) }.getOrNull()
            qrBitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        }
        state = "请用酷狗概念版 App 扫码确认"
        // 轮询：status=4 立即登录并退出；过期/失败立即停止；其余继续
        pollLoop@ for (attempt in 1..80) {
            delay(1500)
            val r = ApiClient.kgQrCheck(key)
            val d = r?.optJSONObject("data")
            val st = d?.optInt("status", -1) ?: -1
            // 任何状态只要带 token 就视为成功（兼容不同 appid 下 status 语义差异）
            val token = d?.optString("token", "")?.ifEmpty { r?.optString("token", "") } ?: ""
            if (token.isNotEmpty()) {
                state = "登录成功"
                onLoggedIn()
                return
            }
            when (st) {
                4 -> {
                    state = "登录成功"
                    onLoggedIn()
                    return
                }
                2, 803 -> state = "已扫码，请在 App 上确认"
                0, 800, 402 -> { state = "二维码已过期，点下方刷新"; break@pollLoop }
            }
        }
    }

    LaunchedEffect(Unit) { gen() }

    Card {
        Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                qrBitmap?.let { bmp ->
                    Image(bmp.asImageBitmap(), "登录二维码", Modifier.size(200.dp).background(Color.White).padding(8.dp))
                    Spacer(Modifier.height(12.dp))
                }
                Text(state, color = ksub(), fontSize = 13.sp)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Card {
        Row(Modifier.fillMaxWidth().clickable { scope.launch { gen() } }.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text("刷新二维码", color = KGRed, fontSize = 15.sp)
        }
    }
}

@Composable
private fun PhoneLogin(onLoggedIn: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var countdown by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(countdown) { if (countdown > 0) { delay(1000); countdown-- } }

    Card {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Field("手机号", phone) { phone = it.filter(Char::isDigit).take(11) }
            Spacer(Modifier.height(8.dp))
            Field("验证码", code) { code = it.filter(Char::isDigit).take(6) }
        }
    }
    msg?.let { Text(it, color = KGRed, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
    Spacer(Modifier.height(12.dp))
    Card {
        Row(Modifier.fillMaxWidth().clickable {
            if (phone.length == 11 && countdown == 0) scope.launch {
                val r = ApiClient.kgCaptchaSent(phone)
                if (r != null && (r.optInt("status", 0) == 1 || r.optInt("error_code", -1) == 0)) countdown = 60
                else msg = "发送失败，请检查手机号"
            }
        }.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(if (countdown > 0) "${countdown}s 后重发" else "获取验证码",
                color = if (countdown == 0) KGRed else ksub(), fontSize = 15.sp, modifier = Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(12.dp))
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(48.dp)
        .clip(RoundedCornerShape(24.dp)).background(if (phone.length == 11 && code.length == 6) KGRed else KGRed.copy(alpha = 0.35f))
        .clickable(enabled = phone.length == 11 && code.length == 6) {
            scope.launch {
                val r = ApiClient.kgLoginCellphone(phone, code)
                val d = r?.optJSONObject("data")
                val ok = r != null && (r.optInt("status", 0) == 1 ||
                    (d != null && (d.has("token") || d.optInt("status", 0) == 1)))
                if (ok) onLoggedIn()
                else msg = r?.optString("error_msg", "")
                    ?.takeIf { !it.isNullOrEmpty() }
                    ?: "登录失败${if (r != null) "（${r.optInt("error_code", 0)}）" else ""}"
            }
        }, Alignment.Center) {
        Text("登录", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Field(placeholder: String, value: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, color = ksub().copy(alpha = 0.6f), fontSize = 15.sp)
            BasicTextField(value, onChange, singleLine = true,
                textStyle = TextStyle(fontSize = 15.sp, color = kfg()),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(), cursorBrush = androidx.compose.ui.graphics.SolidColor(KGRed))
        }
    }
}

/** VIP 签到页：会员状态 + 签到/听歌/广告领取 + 打卡日历 */
@Composable
private fun VipSignInContent(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var listenEnd by remember { mutableStateOf<String?>(null) }
    var conceptEnd by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    var year by remember { mutableIntStateOf(Calendar.getInstance().get(Calendar.YEAR)) }
    var month by remember { mutableIntStateOf(Calendar.getInstance().get(Calendar.MONTH) + 1) }
    var signedDays by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val todayCal = Calendar.getInstance()
    val todayNum = todayCal.get(Calendar.DAY_OF_MONTH)
    val todayYear = todayCal.get(Calendar.YEAR)
    val todayMonth = todayCal.get(Calendar.MONTH) + 1
    // 今日是否已签，直接由打卡日历派生（退出重进页面也能正确恢复，不依赖易丢的局部状态）
    val signedToday: Boolean = (todayYear == year && todayMonth == month && todayNum in signedDays)

    val repo = yos.music.player.data.repositories.KugouVipRepository
    val kgState = yos.music.player.data.objects.KugouVipState

    suspend fun refreshVip() {
        // 本机 so 拉 VIP 详情（凭证/指纹都在本机）
        val detail = repo.refreshVipDetail()
        listenEnd = detail?.listenExpireTime?.takeIf { it.length >= 10 }?.substring(0, 10)
        conceptEnd = detail?.conceptExpireTime?.takeIf { it.length >= 10 }?.substring(0, 10)
    }

    suspend fun refreshCalendar() {
        val key = String.format(Locale.US, "%04d-%02d", year, month)
        val list = repo.loadMonthRecord(key)
        val days = mutableSetOf<Int>()
        for (item in list) {
            if (item.vipType != "svip") continue
            val ts = (item.day ?: "").split("-")
            if (ts.size >= 3 && ts[0].toIntOrNull() == year && ts[1].toIntOrNull() == month) ts[2].toIntOrNull()?.let { days.add(it) }
        }
        signedDays = days
    }

    LaunchedEffect(Unit) { refreshVip(); refreshCalendar() }
    LaunchedEffect(year, month) { refreshCalendar() }

    fun showResult(msg: String) { result = msg; Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(4.dp))
        Text("会员状态", color = ksub(), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        Card {
            VipRow("畅听会员", listenEnd)
            Divider()
            VipRow("概念会员", conceptEnd)
        }
        Spacer(Modifier.height(14.dp))
        Text("免费领 VIP", color = ksub(), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        Card {
            ActionRow(if (busy) "请求中…" else "签到（今日${if (signedToday) "已签" else "未签"}）") {
                scope.launch {
                    busy = true
                    // 本机 so 签到（凭证/设备指纹全在本机，绕开服务端机房IP风控）
                    val (ok, msg) = repo.manualSignIn()
                    showResult(if (ok) "签到成功（$msg）" else msg)
                    refreshVip(); refreshCalendar()
                    busy = false
                }
            }
            Divider()
            ActionRow(if (busy) "请求中…" else "听歌领取") {
                scope.launch {
                    busy = true
                    val (ok, msg) = repo.listenSongClaim()
                    showResult(msg)
                    if (ok) { refreshVip(); refreshCalendar() }
                    busy = false
                }
            }
            Divider()
            ActionRow(if (busy) "领取中（约4分钟，请勿离开）" else "广告领取（最多8次）") {
                scope.launch {
                    busy = true
                    val (ok, msg) = repo.claimAdVip()
                    showResult(if (ok) msg else msg)
                    refreshVip()
                    busy = false
                }
            }
        }
        result?.let { Text(it, color = ksub(), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
        Spacer(Modifier.height(14.dp))
        Text("打卡日历", color = ksub(), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        CalendarCard(year, month, signedDays, onShift = { d ->
            var y = year; var m = month + d
            if (m < 1) { m = 12; y-- }; if (m > 12) { m = 1; y++ }
            year = y; month = m
        })
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun VipRow(title: String, endTime: String?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = kfg(), fontSize = 15.sp)
        Spacer(Modifier.weight(1f))
        Text(if (endTime != null) "$endTime 到期" else "未开通", color = ksub(), fontSize = 13.sp)
    }
}

@Composable
private fun ActionRow(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = kfg(), fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text("›", color = ksub(), fontSize = 22.sp)
    }
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(0.5.dp).background(kfg().copy(alpha = 0.08f)))
}

/** 简洁开关：一个 44x26 的胶囊，拖动圆点 */
@Composable
private fun SwitchBox(checked: Boolean) {
    val track = if (checked) KGRed else kchip()
    Box(
        Modifier.size(44.dp, 26.dp).clip(RoundedCornerShape(13.dp)).background(track),
        Alignment.CenterStart
    ) {
        Box(
            Modifier.padding(start = if (checked) 20.dp else 3.dp)
                .size(20.dp).clip(CircleShape).background(Color.White)
        )
    }
}

@Composable
private fun CalendarCard(year: Int, month: Int, signed: Set<Int>, onShift: (Int) -> Unit) {
    Card {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("‹", color = ksub(), fontSize = 26.sp, modifier = Modifier.clickable { onShift(-1) }.padding(horizontal = 12.dp))
            Text("${year} 年 ${month} 月", color = kfg(), fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text("›", color = ksub(), fontSize = 26.sp, modifier = Modifier.clickable { onShift(1) }.padding(horizontal = 12.dp))
        }
        Divider()
        val first = (Calendar.getInstance().apply { set(year, month - 1, 1) }.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val max = Calendar.getInstance().apply { set(year, month - 1, 1) }.getActualMaximum(Calendar.DAY_OF_MONTH)
        val today = Calendar.getInstance()
        val todayKey = if (today.get(Calendar.YEAR) == year && today.get(Calendar.MONTH) + 1 == month) today.get(Calendar.DAY_OF_MONTH) else -1
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
            listOf("一", "二", "三", "四", "五", "六", "日").let { labels ->
                Row(Modifier.fillMaxWidth()) { labels.forEach { Text(it, color = ksub(), fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f)) } }
            }
            val cells = first + max
            val rows = (cells + 6) / 7
            repeat(rows) { r ->
                Row(Modifier.fillMaxWidth()) {
                    repeat(7) { c ->
                        val day = r * 7 + c - first + 1
                        val valid = day in 1..max
                        val isSigned = valid && day in signed
                        Box(Modifier.weight(1f).aspectRatio(1f).padding(3.dp)
                            .then(if (isSigned) Modifier.background(KGRed.copy(alpha = 0.18f), CircleShape) else Modifier)
                            .then(if (valid && day == todayKey && !isSigned) Modifier.border(1.dp, KGRed.copy(alpha = 0.5f), CircleShape) else Modifier),
                            Alignment.Center) {
                            if (valid) Text("$day", color = if (isSigned) KGRed else kfg().copy(alpha = 0.8f), fontSize = 13.sp,
                                fontWeight = if (isSigned) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
        Divider()
        Text("本月已打卡 ${signed.size} 天", color = ksub(), fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

private fun todayStr(): String {
    val c = Calendar.getInstance()
    return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
}
