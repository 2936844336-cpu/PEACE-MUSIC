package com.peace.nativeapp.ui

import android.graphics.Bitmap
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.io.ByteArrayOutputStream
import java.io.InputStream

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.MeInfo
import com.peace.nativeapp.theme.currentIsDark
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val RedAccent = Color(0xFFF52549)
/** 账号页配色：随全局深色主题切换（原为写死的浅色 val，故深色模式不生效）。 */
private fun sheetBg(): Color = if (currentIsDark.value) Color(0xFF000000) else Color(0xFFF7F7F9)
private fun sheetFg(): Color = if (currentIsDark.value) Color.White else Color(0xFF1A1A1A)
private fun sheetSub(): Color = if (currentIsDark.value) Color(0xFF9A9AA0) else Color(0xFF8A8A90)
private fun sheetCard(): Color = if (currentIsDark.value) Color(0xFF1C1C1E) else Color(0xFFFFFFFF)
private fun sheetChip(): Color = if (currentIsDark.value) Color(0xFF2A2A30) else Color(0xFFE9E9EE)
private fun sheetField(): Color = if (currentIsDark.value) Color(0xFF2A2A30) else Color(0xFFF0F0F3)
private fun sheetSubText(): Color = if (currentIsDark.value) Color(0xFF9A9AA0) else Color(0xFF666670)

/**
 * 账户页（对齐网页 showAccountSheet）：
 * - 未登录：Peace Music 登录/注册表单（图五/图六）
 * - 已登录：头像账号卡 + 音乐平台列表 + 底部居中退出登录
 */
@Composable
fun AccountPage(
    me: MeInfo,
    loggedIn: Boolean,
    onBack: () -> Unit,
    onLoggedIn: () -> Unit,
    onLoggedOut: () -> Unit,
    onProfileUpdated: (nickname: String, avatar: String) -> Unit = { _, _ -> },
    onOpenNeteaseProfile: () -> Unit = {},
    autoBindPlatform: String? = null,
    onAutoBindConsumed: () -> Unit = {},
) {
    var bindPlatform by remember { mutableStateOf<String?>(null) }
    var showKugouVip by remember { mutableStateOf(false) }
    // 从听歌报告页退出登录后跳回账号页，自动弹出对应平台的扫码登录
    androidx.compose.runtime.LaunchedEffect(autoBindPlatform) {
        if (!autoBindPlatform.isNullOrBlank()) {
            bindPlatform = autoBindPlatform
            onAutoBindConsumed()
        }
    }
    val appContext = LocalContext.current
    // 酷狗本机资料（昵称/头像）：进账户页触发拉取，登录/切号后自动刷新这一行
    val kugouNick by remember { derivedStateOf { yos.music.player.data.objects.KugouProfileState.nickname } }
    val kugouAvatar by remember { derivedStateOf { yos.music.player.data.objects.KugouProfileState.avatarUrl } }
    LaunchedEffect(Unit) {
        try { yos.music.player.data.repositories.KugouProfileRepository.ensureLoaded() } catch (e: Exception) {}
    }
    // 编辑资料弹窗状态
    var showEditProfile by remember { mutableStateOf(false) }
    var editNickname by remember { mutableStateOf("") }
    var editAvatarData by remember { mutableStateOf<String?>(null) }
    var savingProfile by remember { mutableStateOf(false) }
    val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            appContext.contentResolver.openInputStream(uri)?.use { input: InputStream ->
                val bytes = ByteArrayOutputStream().apply {
                    val buf = ByteArray(8192); var n: Int
                    while (input.read(buf).also { n = it } != -1) write(buf, 0, n)
                }.toByteArray()
                // 压到 256px 以内再转 dataURL，避免太大
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                val scaled = if (bmp.width > 256 || bmp.height > 256) {
                    val ratio = 256f / maxOf(bmp.width, bmp.height)
                    android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
                } else bmp
                val out = ByteArrayOutputStream()
                scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                editAvatarData = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }
        }
    }

    if (showKugouVip) {
        com.peace.nativeapp.ui.KugouVipPage(onBack = { showKugouVip = false })
        return
    }

    Column(Modifier.fillMaxSize().background(sheetBg()).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(sheetChip())
                    .clickable { Haptics.tick(); onBack() }, Alignment.Center
            ) {
                Image(
                    painterResource(R.drawable.ic_back_web), "返回", Modifier.size(20.dp),
                    colorFilter = ColorFilter.tint(sheetFg())
                )
            }
            Spacer(Modifier.width(12.dp))
            Text("账户", color = sheetFg(), fontSize = 26.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }

        if (!loggedIn) {
            LoginRegisterForm(onSuccess = {
                Toast.makeText(appContext, "登录成功，欢迎回来", Toast.LENGTH_SHORT).show()
                onLoggedIn()
            })
        } else {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                // 账号卡
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
                        .clip(RoundedCornerShape(16.dp)).background(sheetCard()).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (me.avatar.isNotEmpty()) {
                        AsyncImage(
                            model = ApiClient.imageUrl(me.avatar), contentDescription = null,
                            modifier = Modifier.size(56.dp).clip(CircleShape).background(sheetChip()),
                            contentScale = ContentScale.Crop,
                            error = painterResource(R.mipmap.ic_launcher)
                        )
                    } else {
                        Box(Modifier.size(56.dp).clip(CircleShape).background(sheetChip()), Alignment.Center) {
                            Text("P", color = sheetSub(), fontSize = 24.sp,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(me.nickname.ifEmpty { me.username.ifEmpty { "Peace Music" } },
                            color = sheetFg(), fontSize = 18.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text("账号：${me.username}", color = sheetSub(), fontSize = 13.sp)
                    }
                }

                Spacer(Modifier.height(10.dp))
                // 编辑资料：更换头像/昵称，云端同步
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                        .clip(RoundedCornerShape(14.dp)).background(sheetCard())
                        .clickable { editNickname = me.nickname; editAvatarData = null; showEditProfile = true }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("✎", color = sheetFg(), fontSize = 18.sp, modifier = Modifier.padding(start = 18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("编辑资料", color = sheetFg(), fontSize = 15.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        modifier = Modifier.weight(1f))
                    Text("头像 · 昵称", color = sheetSub(), fontSize = 12.sp)
                    Text("›", color = sheetSub(), fontSize = 18.sp, modifier = Modifier.padding(end = 18.dp))
                }

                Spacer(Modifier.height(14.dp))
                Text("音乐平台", color = sheetSub(), fontSize = 13.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))

                // 平台列表
                val platforms = listOf(
                    PlatformDef("ncm", "网易云音乐", null, null),
                    PlatformDef("qq", "QQ音乐", null, null),
                    PlatformDef("kugou", "酷狗概念版", "狗", Color(0xFF1E9FFF)),
                )
                platforms.forEach { def ->
                    val p = me.platforms[def.key]
                    var logged = p?.loggedIn == true
                    var nick = p?.nickname.orEmpty()
                    val vip = (p?.vipType ?: 0) > 0
                    var avatar = p?.avatar?.takeIf { it.isNotEmpty() }
                    var badgeText = def.badgeText
                    var badgeColor = def.badgeColor
                    var subtitle: String
                    var btnText: String
                    if (def.key == "kugou") {
                        // 酷狗：本机 so 登录态为准，昵称/头像取本机资料，不再显示"狗"字占位符
                        val kgLocalOn = try { yos.music.player.native.KugouApiService.isLoggedIn() } catch (e: Exception) { false }
                        logged = kgLocalOn || logged
                        if (kgLocalOn) {
                            if (!kugouNick.isNullOrBlank()) nick = kugouNick!!
                            if (!kugouAvatar.isNullOrBlank()) { avatar = kugouAvatar; badgeText = null; badgeColor = null }
                            subtitle = (if (!kugouNick.isNullOrBlank()) "$nick · " else "") + "签到领概念版会员 · 导入凭证"
                        } else {
                            subtitle = "扫码登录 · 签到领概念版会员 · 导入凭证"
                        }
                        btnText = "进入"
                    } else if (def.key == "ncm") {
                        // 网易云：本地 MMKV 凭证为准（扫码/手机号登录只存本机，不走服务器）
                        val ncmOn = runCatching { com.peace.nativeapp.data.NeteaseLocalApi.isLoggedIn() }.getOrDefault(false)
                        logged = ncmOn
                        if (ncmOn) {
                            val localNick = com.peace.nativeapp.data.NeteaseLocalApi.currentNickname()
                            if (localNick.isNotEmpty()) nick = localNick
                        }
                        subtitle = if (logged) nick + " · 听歌报告（本机登录）"
                                   else "未登录 · 扫码登录后查看听歌报告"
                        btnText = if (logged) "进入" else "立即登录"
                    } else {
                        subtitle = if (logged) nick + (if (vip) " · VIP" else "")
                                   else if (def.key == "qq") "未登录 · 扫码绑定后可听 VIP 并评论"
                                   else "未登录 · 导入凭证后可同步歌单"
                        btnText = if (logged) "重新绑定" else "扫码登录"
                    }
                    val rowClick = when {
                        def.key == "kugou" -> { { Haptics.click(); showKugouVip = true } }
                        def.key == "ncm" && logged -> { { Haptics.click(); onOpenNeteaseProfile() } }
                        else -> { { bindPlatform = def.key } }
                    }
                    PlatformRow(
                        name = def.name, loggedIn = logged, avatarUrl = avatar,
                        badgeText = badgeText, badgeColor = badgeColor,
                        subtitle = subtitle,
                        btnText = btnText,
                        onClick = rowClick
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    "网易云/QQ 扫码绑定；酷狗概念版可扫码登录并签到领取会员，也可导入凭证同步歌单。",
                    color = sheetSub(), fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                )
                Spacer(Modifier.height(24.dp))

                // 退出登录（放进滚动区，跟随页面滑动）
                Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.clip(RoundedCornerShape(14.dp)).background(sheetCard())
                            .clickable {
                                Haptics.click()
                                Toast.makeText(appContext, "已退出登录", Toast.LENGTH_SHORT).show()
                                onLoggedOut()
                            }.padding(horizontal = 40.dp, vertical = 13.dp)
                    ) {
                        Text("退出登录", color = RedAccent, fontSize = 16.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    }
                }
                // 底部留白：滚到底时退出登录不被 dock + 迷你播放器遮挡
                Spacer(Modifier.height(110.dp))
            }
        }
    }

    bindPlatform?.let { key ->
        if (key == "kugou") {
            // Sonify 1:1 酷狗本机登录策略（MMKV 凭证 + 固定 dfid + 业务接口判活，登录不掉线）
            KugouNativeLoginSheet(
                onDismiss = { bindPlatform = null },
                onSuccess = { _ ->
                    Toast.makeText(appContext, "酷狗已在本机登录", Toast.LENGTH_SHORT).show()
                    bindPlatform = null; onLoggedIn()
                }
            )
        } else if (key == "ncm" || key == "qq") {
            QrLoginSheet(
                platform = key,
                onDismiss = { bindPlatform = null },
                onSuccess = {
                    Toast.makeText(appContext, "绑定成功，正在同步歌单", Toast.LENGTH_SHORT).show()
                    bindPlatform = null; onLoggedIn()
                }
            )
        } else {
            CredSheet(
                platform = key,
                name = when (key) {
                    "ncm" -> "网易云音乐"; "qq" -> "QQ音乐"; "kugou" -> "酷狗概念版"; else -> key
                },
                onDismiss = { bindPlatform = null },
                onSuccess = {
                    Toast.makeText(appContext, "凭证已导入，正在同步歌单", Toast.LENGTH_SHORT).show()
                    bindPlatform = null; onLoggedIn()
                }
            )
        }
    }

    if (showEditProfile) {
        EditProfileDialog(
            nickname = editNickname,
            onNicknameChange = { editNickname = it },
            avatarData = editAvatarData,
            onPickAvatar = { pickAvatar.launch("image/*") },
            saving = savingProfile,
            onDismiss = { showEditProfile = false },
            onSave = {
                savingProfile = true
                kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    val result = ApiClient.updateProfile(editNickname.trim().ifEmpty { null }, editAvatarData)
                    savingProfile = false
                    result.fold(
                        onSuccess = { pair ->
                            val nick = pair.first
                            val avatar = pair.second
                            com.peace.nativeapp.data.AppSettings.meNickname = nick
                            com.peace.nativeapp.data.AppSettings.meAvatar = avatar
                            onProfileUpdated(nick, avatar)
                            Toast.makeText(appContext, "资料已保存", Toast.LENGTH_SHORT).show()
                            showEditProfile = false
                        },
                        onFailure = { e ->
                            Toast.makeText(appContext, "保存失败：${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }
        )
    }
}

private data class PlatformDef(
    val key: String, val name: String, val badgeText: String?, val badgeColor: Color?
)

@Composable
private fun PlatformRow(
    name: String, loggedIn: Boolean, avatarUrl: String?,
    badgeText: String?, badgeColor: Color?,
    subtitle: String, btnText: String, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(16.dp)).background(sheetCard()).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (avatarUrl != null) {
            AsyncImage(
                model = ApiClient.imageUrl(avatarUrl), contentDescription = null,
                modifier = Modifier.size(44.dp).clip(CircleShape).background(sheetChip()),
                contentScale = ContentScale.Crop, error = painterResource(R.mipmap.ic_launcher)
            )
        } else if (badgeText != null && badgeColor != null) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(badgeColor), Alignment.Center) {
                Text(badgeText, color = Color.White, fontSize = 20.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            }
        } else {
            Box(Modifier.size(44.dp).clip(CircleShape).background(Color(0xFF2B3A45)), Alignment.Center) {
                Text("音", color = Color.White, fontSize = 18.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = sheetFg(), fontSize = 16.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Spacer(Modifier.height(3.dp))
            Text(subtitle, color = sheetSub(), fontSize = 12.sp, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier.clip(RoundedCornerShape(20.dp)).background(RedAccent)
                .clickable { Haptics.click(); onClick() }
                .padding(horizontal = 16.dp, vertical = 9.dp)
        ) {
            Text(btnText, color = Color.White, fontSize = 13.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }
    }
}

/** 登录/注册表单（图五/图六） */
@Composable
private fun LoginRegisterForm(onSuccess: () -> Unit) {
    var mode by remember { mutableStateOf("login") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(24.dp))
        Text("Peace Music", color = sheetFg(), fontSize = 24.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Spacer(Modifier.height(28.dp))
        FormField("账号", username) { username = it; msg = "" }
        Spacer(Modifier.height(14.dp))
        FormField("密码", password, password = true) { password = it; msg = "" }
        Spacer(Modifier.height(22.dp))
        Box(
            Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(14.dp)).background(RedAccent)
                .clickable(enabled = !busy) {
                    val u = username.trim(); val p = password
                    if (u.isEmpty() || p.isEmpty()) { msg = "请输入账号和密码"; return@clickable }
                    if (mode == "register") {
                        if (u.length < 2 || u.length > 24) { msg = "账号需 2-24 位（字母/数字/下划线/中文/点/横线）"; return@clickable }
                        if (!Regex("[\\w\\u4e00-\\u9fa5.-]{2,24}").matches(u)) { msg = "账号只能包含字母/数字/下划线/中文/点/横线"; return@clickable }
                        if (p.length < 6 || p.length > 64) { msg = "密码需 6-64 位"; return@clickable }
                    }
                    busy = true; msg = ""
                    scope.launch {
                        ApiClient.lastAuthError = ""
                        val token = if (mode == "login") ApiClient.login(u, p) else ApiClient.register(u, p)
                        busy = false
                        if (!token.isNullOrEmpty()) {
                            Haptics.click()
                            com.peace.nativeapp.data.ApiClient.token = token
                            onSuccess()
                        } else {
                            // 优先显示服务器返回的精确错误（如"密码需 6-64 位"/"账号已存在"）
                            msg = ApiClient.lastAuthError.ifEmpty {
                                if (mode == "login") "登录失败，请检查账号密码" else "注册失败，请稍后重试"
                            }
                        }
                    }
                }, Alignment.Center
        ) {
            Text(
                if (busy) "请稍候…" else if (mode == "login") "登录" else "注册并登录",
                color = Color.White, fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            if (mode == "login") "没有账号？点此注册（仅限 Peace Music 使用）" else "已有账号？点此登录",
            color = sheetSub(), fontSize = 13.sp,
            modifier = Modifier.clickable { mode = if (mode == "login") "register" else "login"; msg = "" }
        )
        if (msg.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(msg, color = RedAccent, fontSize = 13.sp)
        }
    }
}

@Composable
private fun FormField(placeholder: String, value: String, password: Boolean = false, onChange: (String) -> Unit) {
    TextField(
        value = value, onValueChange = onChange,
        placeholder = { Text(placeholder, color = sheetSub()) },
        modifier = Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(12.dp)),
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
            imeAction = if (password) ImeAction.Done else ImeAction.Next
        ),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = sheetCard(), unfocusedContainerColor = sheetCard(),
            focusedTextColor = sheetFg(), unfocusedTextColor = sheetFg(),
            cursorColor = RedAccent, focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent
        ),
        shape = RoundedCornerShape(12.dp)
    )
}

/** 扫码/手机号登录弹窗（图二/图三） */
@Composable
private fun QrLoginSheet(
    platform: String,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit,
) {
    val title = if (platform == "qq") "扫码登录 QQ音乐" else "扫码登录网易云音乐"
    var tab by remember { mutableStateOf("qr") }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(sheetBg()).padding(20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(28.dp))
                Text(title, color = sheetFg(), fontSize = 18.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(sheetChip())
                        .clickable { onDismiss() }, Alignment.Center
                ) {
                    Text("✕", color = sheetSubText(), fontSize = 15.sp)
                }
            }
            Spacer(Modifier.height(18.dp))
            // 网易云手机号验证码登录已改成本机 weapi 直连（NeteaseLocalApi），走用户手机网络，
            // 不再经服务器 IP，保留扫码 + 手机号两种；QQ 手机号登录也保留。
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(sheetField())) {
                SegTab("扫码登录", tab == "qr", Modifier.weight(1f)) { tab = "qr" }
                SegTab("手机号登录", tab == "phone", Modifier.weight(1f)) { tab = "phone" }
            }
            Spacer(Modifier.height(20.dp))
            if (tab == "qr") QrTab(platform, onSuccess) else PhoneTab(platform, onSuccess)
        }
        }
    }
}

@Composable
private fun SegTab(text: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(if (active) RedAccent else Color.Transparent)
            .clickable { Haptics.tick(); onClick() }.padding(vertical = 10.dp), Alignment.Center
    ) {
        Text(text, color = if (active) Color.White else sheetSubText(), fontSize = 15.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    }
}

@Composable
private fun QrTab(platform: String, onSuccess: () -> Unit) {
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var tip by remember { mutableStateOf("正在生成二维码…") }
    var ok by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun genQr() {
        tip = "正在生成二维码…"; qrBitmap = null
        if (platform == "qq") {
            val pair = ApiClient.qqQrCreate()
            if (pair != null && pair.first.isNotEmpty()) {
                qrBitmap = base64ToBitmap(pair.first)
                tip = "请用手机 QQ 扫码"
            } else tip = "二维码生成失败，点刷新重试"
        } else {
            // 网易云：本地 eapi 生成 unikey，凭证只存本机，不走服务器
            val r = com.peace.nativeapp.data.NeteaseLocalApi.qrCreate()
            if (r.code == 0 && r.qrContent.isNotEmpty()) {
                qrBitmap = QrCodegen(textToQrBitmap(r.qrContent, 512))
                tip = "请用手机网易云 App 扫码"
            } else tip = "二维码生成失败，请刷新"
        }
    }

    LaunchedEffect(platform) { genQr() }
    LaunchedEffect(platform) {
        while (true) {
            delay(2500)
            val code: Int
            if (platform == "qq") {
                code = ApiClient.qrCheck(platform)
            } else {
                val r = com.peace.nativeapp.data.NeteaseLocalApi.qrCheck()
                code = r.code
                if (code == 802) { tip = "已扫码，请在手机上确认"; continue }
                if (code == 801) { if (!ok) tip = "等待扫码…"; continue }
                if (r.state == "ok") { tip = "✓ 登录成功"; ok = true; delay(700); onSuccess(); break }
            }
            when (code) {
                0 -> { tip = "✓ 登录成功"; ok = true; delay(700); onSuccess(); break }
                802 -> tip = "已扫码，请在手机上确认"
                801 -> if (!ok) tip = "等待扫码…"
                800 -> { tip = "二维码已过期，请刷新"; qrBitmap = null }
            }
        }
    }

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(230.dp).clip(RoundedCornerShape(12.dp)).background(Color.White), Alignment.Center) {
            if (qrBitmap != null) {
                Image(qrBitmap!!.asImageBitmap(), contentDescription = "二维码",
                    modifier = Modifier.size(216.dp), contentScale = ContentScale.Fit)
            } else {
                Text(tip, color = sheetSubText(), fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(tip, color = if (ok) Color(0xFF34C759) else sheetSub(), fontSize = 14.sp)
        Spacer(Modifier.height(18.dp))
        Text("刷新二维码", color = Color(0xFF007AFF), fontSize = 14.sp,
            modifier = Modifier.clickable { scope.launch { genQr() } })
    }
}

/** 网易云风控提示识别：服务器 IP 被标记时返回"网络环境存在安全风险"等文案，需引导去官方验证页 */
private fun looksLikeRisk(msg: String?): Boolean {
    if (msg.isNullOrEmpty()) return false
    return msg.contains("风险") || msg.contains("安全验证") || msg.contains("本人") ||
        msg.contains("异常") || msg.contains("verify", true) || msg.contains("risk", true) ||
        msg.contains("-462")
}

/** 验证页地址：优先用服务端下发的 jumpUrl/securityURL，缺省落到网易云官方登录页 */
private fun verificationUrl(r: org.json.JSONObject?): String {
    val jump = r?.optString("jumpUrl", "") ?: ""
    val sec = r?.optString("securityURL", "") ?: ""
    return jump.ifEmpty { sec }.ifEmpty { "https://music.163.com/login?from=music" }
}

@Composable
private fun PhoneTab(platform: String, onSuccess: () -> Unit) {
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var tip by remember { mutableStateOf("") }
    var tipOk by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var sending by remember { mutableStateOf(false) }
    var logging by remember { mutableStateOf(false) }
    var captchaUrl by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val phCtx = LocalContext.current

    LaunchedEffect(Unit) { while (true) { delay(1000); if (countdown > 0) countdown-- } }

    fun sendCode() {
        val ph = phone.trim()
        if (!Regex("^1\\d{10}$").matches(ph)) { tip = "请输入 11 位手机号"; tipOk = false; return }
        scope.launch {
            sending = true
            if (platform == "ncm") {
                // 网易云：本地 weapi 直连（用户手机网络，规避服务器出口 IP 风控）
                val r = com.peace.nativeapp.data.NeteaseLocalApi.phoneSend(ph)
                sending = false
                if (r.code == 0) {
                    tip = "验证码已发送，请查收短信"; tipOk = true; countdown = 60
                } else if (r.state == "captcha" || looksLikeRisk(r.msg)) {
                    captchaUrl = r.jumpUrl.ifEmpty { "https://music.163.com/login?from=music" }
                    tip = "网易云要求安全验证：点下方打开验证页，完成后回来重试"; tipOk = false
                } else {
                    tip = r.msg.ifEmpty { "发送失败" }; tipOk = false
                }
            } else {
                val r = ApiClient.phoneSend(platform, ph)
                sending = false
                val state = r?.optString("state", "")
                if (r?.optInt("code", -1) == 0 || state == "sent") {
                    tip = "验证码已发送，请查收短信"; tipOk = true; countdown = 60
                } else if (state == "captcha" || looksLikeRisk(r?.optString("msg", ""))) {
                    captchaUrl = verificationUrl(r)
                    tip = "网易云要求安全验证：点下方打开验证页，完成后回来重试"; tipOk = false
                } else {
                    tip = r?.optString("msg", "发送失败") ?: "发送失败"; tipOk = false
                }
            }
        }
    }

    fun doLogin() {
        val ph = phone.trim(); val cd = code.trim()
        if (!Regex("^1\\d{10}$").matches(ph) || cd.isEmpty()) { tip = "请输入手机号和验证码"; tipOk = false; return }
        scope.launch {
            logging = true
            if (platform == "ncm") {
                val r = com.peace.nativeapp.data.NeteaseLocalApi.phoneLogin(ph, cd)
                logging = false
                if (r.code == 0) {
                    tip = "✓ 登录成功"; tipOk = true; delay(700); onSuccess()
                } else if (r.state == "captcha" || looksLikeRisk(r.msg)) {
                    captchaUrl = r.jumpUrl.ifEmpty { "https://music.163.com/login?from=music" }
                    tip = "网易云要求安全验证：点下方打开验证页，完成后回来重试"; tipOk = false
                } else {
                    tip = r.msg.ifEmpty { "登录失败" }; tipOk = false
                }
            } else {
                val r = ApiClient.phoneLogin(platform, ph, cd)
                logging = false
                if (r?.optInt("code", -1) == 0) {
                    tip = "✓ 登录成功"; tipOk = true; delay(700); onSuccess()
                } else if (r?.optString("state", "") == "captcha" || looksLikeRisk(r?.optString("msg", ""))) {
                    captchaUrl = verificationUrl(r)
                    tip = "网易云要求安全验证：点下方打开验证页，完成后回来重试"; tipOk = false
                } else {
                    tip = r?.optString("msg", "登录失败") ?: "登录失败"; tipOk = false
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        FormField("手机号", phone) { phone = it; tip = "" }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { FormField("验证码", code) { code = it; tip = "" } }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.clip(RoundedCornerShape(12.dp)).background(RedAccent)
                .clickable(enabled = countdown == 0 && !sending) { sendCode() }
                .padding(horizontal = 14.dp, vertical = 15.dp)) {
                Text(if (countdown > 0) "${countdown}s" else if (sending) "发送中…" else "发送验证码",
                    color = Color.White, fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(20.dp))
        Box(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp)).background(RedAccent)
            .clickable(enabled = !logging) { doLogin() }, Alignment.Center) {
            Text(if (logging) "登录中…" else "登录", color = Color.White, fontSize = 17.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Text("登录后将自动同步该平台歌单", color = sheetSub(), fontSize = 12.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally))
        if (tip.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(tip, color = if (tipOk) Color(0xFF34C759) else RedAccent, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally))
        }
        if (captchaUrl.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier.align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xFF007AFF))
                    .clickable {
                        try {
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(captchaUrl))
                            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            phCtx.startActivity(intent)
                        } catch (e: Exception) {
                            tip = "无法打开浏览器：" + (e.message ?: "")
                        }
                    }.padding(horizontal = 24.dp, vertical = 10.dp)
            ) {
                Text("打开验证页", color = Color.White, fontSize = 14.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            Text("验证完成后回来重试", color = sheetSub(), fontSize = 12.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

/** 凭证导入弹窗 */
@Composable
private fun CredSheet(platform: String, name: String, onDismiss: () -> Unit, onSuccess: () -> Unit) {
    var cookie by remember { mutableStateOf("") }
    var tip by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val guide = "打开${name}App → 手机号登录 → 抓包获取 Cookie，整段粘贴到下方，即可同步账号歌单。"
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(0.45f))) {
        Column(
            Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 32.dp)
                .clip(RoundedCornerShape(18.dp)).background(sheetCard()).padding(20.dp)
        ) {
            Text("导入 $name 凭证", color = sheetFg(), fontSize = 18.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(guide, color = sheetSub(), fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            TextField(
                value = cookie, onValueChange = { cookie = it; tip = "" },
                placeholder = { Text("粘贴 Cookie", color = sheetSub()) },
                modifier = Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(12.dp)),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = sheetBg(), unfocusedContainerColor = sheetBg(),
                    focusedTextColor = sheetFg(), unfocusedTextColor = sheetFg(),
                    cursorColor = RedAccent, focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ), shape = RoundedCornerShape(12.dp)
            )
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(sheetField())
                    .clickable { onDismiss() }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text("取消", color = sheetSubText(), fontSize = 14.sp)
                }
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(RedAccent)
                    .clickable(enabled = !busy && cookie.isNotBlank()) {
                        busy = true; tip = "保存中…"
                        scope.launch {
                            val r = ApiClient.saveCred(platform, cookie.trim())
                            busy = false
                            if (r?.optInt("code", -1) == 0) {
                                ApiClient.syncPlaylists(platform)
                                onSuccess()
                            } else tip = r?.optString("msg", "保存失败") ?: "保存失败"
                        }
                    }.padding(vertical = 12.dp), Alignment.Center) {
                    Text(if (busy) "保存中…" else "保存凭证", color = Color.White, fontSize = 14.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                }
            }
            if (tip.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(tip, color = RedAccent, fontSize = 13.sp)
            }
        }
        }
    }
}

// ===== 二维码生成（ZXing） =====
private fun textToQrBitmap(text: String, size: Int): Bitmap? = try {
    val hints = java.util.Hashtable<com.google.zxing.EncodeHintType, Any>()
    hints[com.google.zxing.EncodeHintType.CHARACTER_SET] = "UTF-8"
    hints[com.google.zxing.EncodeHintType.MARGIN] = 1
    val matrix = com.google.zxing.qrcode.QRCodeWriter()
        .encode(text, com.google.zxing.BarcodeFormat.QR_CODE, size, size, hints)
    val w = matrix.width; val h = matrix.height
    val pixels = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        pixels[y * w + x] = if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, w, 0, 0, w, h) }
} catch (e: Exception) { null }

private fun QrCodegen(b: Bitmap?): Bitmap? = b

private fun base64ToBitmap(base64: String): Bitmap? = try {
    val pure = if (base64.contains(",")) base64.substringAfter(",") else base64
    val bytes = Base64.decode(pure, Base64.DEFAULT)
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
} catch (e: Exception) { null }

/** 编辑资料弹窗：头像（点选相册）+ 昵称，保存到服务器云端。 */
@Composable
private fun EditProfileDialog(
    nickname: String,
    onNicknameChange: (String) -> Unit,
    avatarData: String?,
    onPickAvatar: () -> Unit,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(0.5f)).clickable(enabled = !saving) { onDismiss() },
            Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 36.dp)
                    .clip(RoundedCornerShape(20.dp)).background(sheetCard()).padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("编辑资料", color = sheetFg(), fontSize = 18.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Spacer(Modifier.height(18.dp))
                // 头像：有本地新图先显示 dataURL，否则走 me 的远程图（此处用传入的占位）
                if (avatarData != null) {
                    val bmp = remember(avatarData) {
                        try {
                            val pure = avatarData.substringAfter(",", avatarData)
                            val bytes = Base64.decode(pure, Base64.DEFAULT)
                            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                        } catch (_: Exception) { null }
                    }
                    if (bmp != null) {
                        Image(bmp, "头像预览", Modifier.size(72.dp).clip(CircleShape))
                    } else {
                        Box(Modifier.size(72.dp).clip(CircleShape).background(sheetChip()), Alignment.Center) {
                            Text("图", color = sheetSub(), fontSize = 24.sp)
                        }
                    }
                } else {
                    Box(Modifier.size(72.dp).clip(CircleShape).background(sheetChip())
                        .clickable { onPickAvatar() }, Alignment.Center) {
                        Text("点选头像", color = sheetSub(), fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("点击更换头像", color = sheetSub(), fontSize = 12.sp,
                    modifier = Modifier.clickable { onPickAvatar() })
                Spacer(Modifier.height(16.dp))
                TextField(
                    value = nickname, onValueChange = onNicknameChange,
                    label = { Text("昵称") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = sheetChip(), unfocusedContainerColor = sheetChip(),
                        focusedTextColor = sheetFg(), unfocusedTextColor = sheetFg(),
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = RedAccent, focusedLabelColor = RedAccent
                    )
                )
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(sheetChip())
                        .clickable(enabled = !saving) { onDismiss() }.padding(vertical = 12.dp), Alignment.Center) {
                        Text("取消", color = sheetFg(), fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    }
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(RedAccent)
                        .clickable(enabled = !saving) { onSave() }.padding(vertical = 12.dp), Alignment.Center) {
                        Text(if (saving) "保存中…" else "保存", color = Color.White,
                            fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    }
                }
            }
        }
    }
}
