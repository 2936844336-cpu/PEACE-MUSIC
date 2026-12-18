package com.peace.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.peace.nativeapp.theme.currentIsDark
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import yos.music.player.data.objects.KugouAccountState
import yos.music.player.data.repositories.KugouVipRepository
import yos.music.player.native.KugouApiService
import yos.music.player.native.KugouLoginAccountCandidate
import yos.music.player.native.PhoneLoginResult

/**
 * 酷狗本机登录（Sonify 1:1 登录策略）。
 *
 * 完整复刻 Sonify KugouLogin 的两种登录方式：
 * - 扫码：loginQrKey → loginQrCreate(base64 PNG) → loginQrCheck 轮询（1.5s，状态码 4=成功）；
 * - 手机号：sendLoginCaptcha → loginByCellphone，34175 多账号时选号重提。
 *
 * 登录成功由 KugouApiService 内部 applyLogin 写 MMKV(kugou_auth) + 固定 dfid，
 * 凭证只存本机；判活走业务接口 /song/url，不用 /login/token（避免缺 t1 误报）。
 * 这套机制让酷狗登录"不掉"。
 */
@Composable
fun KugouNativeLoginSheet(
    onDismiss: () -> Unit,
    onSuccess: (nickname: String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember { KugouApiService.getInstance() }
    val fg = if (currentIsDark.value) Color.White else Color(0xFF1A1A1A)
    val sub = if (currentIsDark.value) Color(0xFF9A9AA0) else Color(0xFF666670)
    val card = if (currentIsDark.value) Color(0xFF1C1C1E) else Color(0xFFFFFFFF)
    val accent = Color(0xFFF52549)

    var tab by remember { mutableStateOf(0) } // 0=扫码 1=手机号
    var autoRenew by remember { mutableStateOf(KugouVipRepository.AutoReceiveVip) }
    var signTip by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxWidth().padding(20.dp).background(card, RoundedCornerShape(20.dp)).padding(20.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("酷狗本机登录", color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("凭证只存手机 · 本机直连，更不容易掉", color = sub, fontSize = 12.sp)
                Spacer(Modifier.height(16.dp))

                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(card)) {
                    SegBtn("扫码登录", tab == 0, Modifier.weight(1f), fg, accent) { tab = 0 }
                    SegBtn("手机号登录", tab == 1, Modifier.weight(1f), fg, accent) { tab = 1 }
                }
                Spacer(Modifier.height(16.dp))

                if (tab == 0) QrLogin(api, fg, sub, onSuccess)
                else PhoneLogin(api, ctx, fg, sub, accent, onSuccess)

                // ===== 自动续期（Sonify 1:1：每日签到领 VIP + 升级概念版）=====
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("自动续期 VIP", color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("每天自动签到领 1 天畅听 + 概念版会员", color = sub, fontSize = 11.sp)
                    }
                    Switch(
                        checked = autoRenew,
                        onCheckedChange = {
                            autoRenew = it
                            KugouVipRepository.AutoReceiveVip = it
                            Toast.makeText(ctx, if (it) "已开启自动续期" else "已关闭自动续期", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
                Text(
                    "立即签到", color = accent, fontSize = 13.sp,
                    modifier = Modifier.clickable {
                        scope.launch {
                            signTip = "签到中…"
                            val (ok, msg) = KugouVipRepository.manualSignIn()
                            signTip = if (ok) "✓ $msg" else msg
                        }
                    }
                )
                if (signTip.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(signTip, color = sub, fontSize = 11.sp)
                }

                Spacer(Modifier.height(12.dp))
                Text("关闭", color = sub, fontSize = 13.sp, modifier = Modifier.clickable { onDismiss() })
            }
        }
    }
}

@Composable
private fun SegBtn(text: String, active: Boolean, m: Modifier, fg: Color, accent: Color, onClick: () -> Unit) {
    Box(m.clip(RoundedCornerShape(12.dp)).background(if (active) accent else Color(0x22000000))
        .clickable { onClick() }.padding(vertical = 10.dp), Alignment.Center) {
        Text(text, color = if (active) Color.White else fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun QrLogin(api: KugouApiService, fg: Color, sub: Color, onSuccess: (String) -> Unit) {
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var tip by remember { mutableStateOf("正在生成二维码…") }
    var done by remember { mutableStateOf(false) }
    var qrKey by remember { mutableStateOf("") } // 用同一个 key 轮询，不能每轮重新取
    val scope = rememberCoroutineScope()

    suspend fun refresh() {
        tip = "正在生成二维码…"; bmp = null
        val key = api.loginQrKey().getOrNull()
        if (key.isNullOrEmpty()) { tip = "二维码生成失败，点刷新重试"; return }
        qrKey = key
        api.loginQrCreate(key).fold(
            onSuccess = { dataUrl ->
                val png = dataUrl.substringAfter(",", dataUrl)
                val bytes = Base64.decode(png, Base64.DEFAULT)
                bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                tip = "请用酷狗 App 扫码"
            },
            onFailure = { tip = "二维码生成失败，点刷新重试" }
        )
    }
    LaunchedEffect(Unit) { refresh() }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            val key = qrKey
            if (key.isEmpty()) continue
            when (api.loginQrCheck(key).getOrNull()) {
                4 -> { if (KugouAccountState.isLoggedIn) {
                    tip = "✓ 正在同步会员与签到…"
                    runCatching { KugouVipRepository.onLoggedIn() }   // 拉 VIP 详情 + 自动补签（Sonify 1:1）
                    tip = "✓ 登录成功"; done = true; delay(600); onSuccess("酷狗用户"); break
                } }
                2, 803 -> tip = "已扫码，请在手机确认"
                800, 0, 402 -> { tip = "二维码已过期，点刷新"; bmp = null }
            }
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(220.dp).clip(RoundedCornerShape(12.dp)).background(Color.White), Alignment.Center) {
            if (bmp != null) Image(bmp!!.asImageBitmap(), "二维码", Modifier.size(210.dp), contentScale = ContentScale.Fit)
            else Text(tip, color = sub, fontSize = 13.sp)
        }
        Spacer(Modifier.height(14.dp))
        Text(tip, color = if (done) Color(0xFF34C759) else fg, fontSize = 14.sp)
        Spacer(Modifier.height(10.dp))
        Text("刷新二维码", color = Color(0xFF007AFF), fontSize = 13.sp, modifier = Modifier.clickable { scope.launch { refresh() } })
    }
}

@Composable
private fun PhoneLogin(
    api: KugouApiService, ctx: android.content.Context,
    fg: Color, sub: Color, accent: Color, onSuccess: (String) -> Unit,
) {
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var tip by remember { mutableStateOf("") }
    var countdown by remember { mutableStateOf(0) }
    var candidates by remember { mutableStateOf<List<KugouLoginAccountCandidate>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { while (true) { delay(1000); if (countdown > 0) countdown-- } }

    fun sendCode() {
        if (!Regex("^1\\d{10}$").matches(phone.trim())) { tip = "请输入 11 位手机号"; return }
        scope.launch {
            api.sendLoginCaptcha(phone.trim()).fold(
                onSuccess = { tip = "验证码已发送"; countdown = 60 },
                onFailure = { tip = "发送失败：${it.message?.take(30)}" }
            )
        }
    }
    fun doLogin(uid: String? = null) {
        if (code.trim().isEmpty()) { tip = "请输入验证码"; return }
        scope.launch {
            api.loginByCellphone(phone.trim(), code.trim(), uid).fold(
                onSuccess = { result ->
                    when (result) {
                        is PhoneLoginResult.Success -> {
                            if (KugouAccountState.isLoggedIn) {
                                tip = "✓ 正在同步会员与签到…"
                                runCatching { KugouVipRepository.onLoggedIn() }   // 拉 VIP 详情 + 自动补签（Sonify 1:1）
                                tip = "✓ 登录成功"
                                Toast.makeText(ctx, "酷狗已在本机登录", Toast.LENGTH_SHORT).show()
                                delay(600); onSuccess("酷狗用户")
                            }
                        }
                        is PhoneLoginResult.NeedChooseAccount -> {
                            tip = "该手机号绑定多个账号，请选择"
                            candidates = result.candidates
                        }
                        is PhoneLoginResult.Failed -> tip = "登录失败：${result.errorMsg?.take(40) ?: "error_code=${result.errorCode}"}"
                    }
                },
                onFailure = { e -> tip = "登录失败：${e.message?.take(40)}" }
            )
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Field("手机号", phone) { phone = it; tip = "" }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Field("验证码", code) { code = it; tip = "" } }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.clip(RoundedCornerShape(12.dp)).background(accent)
                .clickable(enabled = countdown == 0) { sendCode() }.padding(horizontal = 12.dp, vertical = 14.dp)) {
                Text(if (countdown > 0) "${countdown}s" else "发送验证码", color = Color.White, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(14.dp)).background(accent)
            .clickable { doLogin() }, Alignment.Center) {
            Text("登录", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        candidates?.let { list ->
            Spacer(Modifier.height(10.dp))
            Text("选择账号：", color = fg, fontSize = 13.sp)
            list.forEach { c -> Text("· ${c.nickname ?: c.userid}", color = Color(0xFF007AFF), fontSize = 13.sp,
                modifier = Modifier.clickable { doLogin(c.userid) }) }
        }
        if (tip.isNotEmpty()) { Spacer(Modifier.height(10.dp)); Text(tip, color = sub, fontSize = 13.sp) }
    }
}

@Composable
private fun Field(ph: String, value: String, onChange: (String) -> Unit) {
    TextField(value = value, onValueChange = onChange, placeholder = { Text(ph, color = Color(0xFF888888)) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        modifier = Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp)),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color(0x22FFFFFF), unfocusedContainerColor = Color(0x22FFFFFF),
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
        ))
}
