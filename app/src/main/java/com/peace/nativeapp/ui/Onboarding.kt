package com.peace.nativeapp.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.peace.nativeapp.R
import kotlinx.coroutines.launch
import com.peace.nativeapp.data.AppSettings
import com.peace.nativeapp.theme.appBg
import com.peace.nativeapp.theme.appCard
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.appSub
import com.peace.nativeapp.theme.currentIsDark

private enum class ObStep { WELCOME, FEATURES, AGREEMENTS, ACCOUNT, APPEARANCE, DONE }
private enum class LegalDoc { AGREEMENT, DISCLAIMER, PRIVACY }

private val ObAccent = Color(0xFFFF3B5C)

/**
 * Peace Music 首次启动引导（参考 SP / Aura 的 OOBE，视觉与文案独立设计）。
 * 流程：欢迎 → 功能介绍（可横滑）→ 协议与声明（需勾选同意）→ 完成。
 * 全磨砂毛玻璃卡片，跟随深色主题。onFinish 后写 onboardingDone，之后不再显示。
 */
@Composable
fun OnboardingScreen(onFinish: () -> Unit) {
    var step by remember { mutableStateOf(ObStep.WELCOME) }
    var agreed by remember { mutableStateOf(false) }
    var legalDoc by remember { mutableStateOf<LegalDoc?>(null) }
    val fg = appFg()
    val sub = appSub()

    Box(Modifier.fillMaxSize().background(appBg())) {
        AnimatedContent(targetState = step, transitionSpec = {
            fadeIn() togetherWith fadeOut()
        }, label = "onboard") { s ->
            when (s) {
                ObStep.WELCOME -> ObWelcome(fg, sub) { step = ObStep.FEATURES }
                ObStep.FEATURES -> ObFeatures(fg, sub) { step = ObStep.AGREEMENTS }
                ObStep.AGREEMENTS -> ObAgreements(
                    fg, sub, agreed,
                    onAgree = { agreed = it },
                    onOpenDoc = { legalDoc = it },
                    onNext = { step = ObStep.ACCOUNT }
                )
                ObStep.ACCOUNT -> ObAccount(fg, sub) { step = ObStep.APPEARANCE }
                ObStep.APPEARANCE -> ObAppearance(fg, sub) { step = ObStep.DONE }
                ObStep.DONE -> ObDone(fg, sub) {
                    AppSettings.onboardingDone = true
                    onFinish()
                }
            }
        }
    }

    legalDoc?.let { doc ->
        LegalDocDialog(doc, fg, sub) { legalDoc = null }
    }
}

@Composable
private fun ObWelcome(fg: Color, sub: Color, onNext: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painterResource(R.drawable.app_icon_hd), "Peace Music",
            Modifier.size(112.dp).clip(RoundedCornerShape(26.dp))
                .border(1.5.dp, Color.White.copy(if (currentIsDark.value) 0.25f else 0.7f), RoundedCornerShape(26.dp))
                .graphicsLayer { shadowElevation = 20f; shape = RoundedCornerShape(26.dp); clip = true },
            contentScale = ContentScale.Crop
        )
        Spacer(Modifier.height(36.dp))
        Text("欢迎使用", color = sub, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        Text("Peace Music", color = fg, fontSize = 32.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp)
        Spacer(Modifier.height(18.dp))
        Text("让音乐回到生活", color = sub, fontSize = 15.sp, textAlign = TextAlign.Center,
            lineHeight = 24.sp)
        Text("全网音源 · 逐字歌词 · 液态玻璃", color = sub, fontSize = 13.sp,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(56.dp))
        ObNextButton("开始探索", onNext)
    }
}

private data class ObFeature(val icon: Int, val title: String, val desc: String)
private val OB_FEATURES = listOf(
    ObFeature(R.drawable.menu_lyric, "逐字歌词", "精准到字的卡拉OK歌词，支持翻译与实时音质检测。"),
    ObFeature(R.drawable.lib_playlist, "全平台曲库", "网易云、QQ、酷狗、酷我、汽水等，一处搜索全网播放。"),
    ObFeature(R.drawable.menu_sfx, "沉浸音效", "按歌曲曲风智能匹配 EQ，搭配液态玻璃视觉。"),
    ObFeature(R.drawable.ic_star, "你的资料库", "收藏、歌单、历史云端同步，多端无缝续听。"),
)

@Composable
private fun ObFeatures(fg: Color, sub: Color, onNext: () -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    val f = OB_FEATURES[page]
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, dragAmount ->
                    change.consume()
                    if (dragAmount < -40 && page < OB_FEATURES.lastIndex) page++
                    else if (dragAmount > 40 && page > 0) page--
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("功能亮点", color = sub, fontSize = 15.sp)
        Spacer(Modifier.height(30.dp))
        AnimatedContent(targetState = page, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "feat") { p ->
            val feat = OB_FEATURES[p]
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(120.dp).clip(CircleShape)
                    .background(ObAccent.copy(if (currentIsDark.value) 0.18f else 0.12f)), Alignment.Center) {
                    Image(painterResource(feat.icon), feat.title, Modifier.size(56.dp),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(ObAccent))
                }
                Spacer(Modifier.height(36.dp))
                Text(feat.title, color = fg, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Text(feat.desc, color = sub, fontSize = 14.sp, textAlign = TextAlign.Center,
                    lineHeight = 22.sp, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
        Spacer(Modifier.height(40.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OB_FEATURES.indices.forEach { i ->
                Box(
                    Modifier.size(if (i == page) 20.dp else 8.dp, 8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (i == page) ObAccent else sub.copy(0.35f))
                )
            }
        }
        Spacer(Modifier.height(48.dp))
        ObNextButton(
            text = if (page == OB_FEATURES.lastIndex) "继续" else "下一个",
            onClick = {
                if (page == OB_FEATURES.lastIndex) onNext() else page++
            }
        )
    }
}

@Composable
private fun ObAgreements(
    fg: Color, sub: Color, agreed: Boolean,
    onAgree: (Boolean) -> Unit, onOpenDoc: (LegalDoc) -> Unit, onNext: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("协议与声明", color = fg, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("使用前请阅读以下条款", color = sub, fontSize = 13.sp)
        Spacer(Modifier.height(28.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(appCard()).padding(6.dp)
        ) {
            ObDocRow("免责声明", fg, sub) { onOpenDoc(LegalDoc.DISCLAIMER) }
            ObDocRow("用户协议", fg, sub) { onOpenDoc(LegalDoc.AGREEMENT) }
            ObDocRow("隐私政策", fg, sub) { onOpenDoc(LegalDoc.PRIVACY) }
        }
        Spacer(Modifier.height(24.dp))
        Row(
            Modifier.fillMaxWidth().clickable { onAgree(!agreed) }
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                    .background(if (agreed) ObAccent else Color.Transparent)
                    .border(1.5.dp, if (agreed) ObAccent else sub.copy(0.5f), RoundedCornerShape(6.dp)),
                Alignment.Center
            ) {
                if (agreed) Image(painterResource(R.drawable.ic_checkmark), "已同意",
                    Modifier.size(14.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White))
            }
            Spacer(Modifier.width(10.dp))
            Text("我已阅读并同意上述条款", color = fg, fontSize = 13.sp)
        }
        Spacer(Modifier.height(24.dp))
        ObNextButton("进入 Peace Music", onNext, enabled = agreed)
    }
}

@Composable
private fun ObDocRow(title: String, fg: Color, sub: Color, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = fg, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text("›", color = sub, fontSize = 20.sp)
    }
}

@Composable
private fun ObDone(fg: Color, sub: Color, onFinish: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(96.dp).clip(CircleShape).background(ObAccent.copy(0.16f)), Alignment.Center) {
            Image(painterResource(R.drawable.ic_checkmark), "完成",
                Modifier.size(48.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(ObAccent))
        }
        Spacer(Modifier.height(32.dp))
        Text("准备就绪", color = fg, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text("现在开始，享受属于你的音乐。", color = sub, fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(56.dp))
        ObNextButton("开始使用", onFinish)
    }
}

@Composable
private fun ObNextButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    val scale by animateFloatAsState(targetValue = if (enabled) 1f else 0.97f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 300f), label = "btn")
    Box(
        Modifier.fillMaxWidth().height(52.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(26.dp))
            .background(if (enabled) ObAccent else ObAccent.copy(0.4f))
            .clickable(enabled = enabled) { onClick() },
        Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LegalDocDialog(doc: LegalDoc, fg: Color, sub: Color, onDismiss: () -> Unit) {
    val (title, body) = when (doc) {
        LegalDoc.DISCLAIMER -> "免责声明" to
            "Peace Music 免责声明\n\n" +
            "一、服务性质\nPeace Music（以下简称“本应用”）是一款音乐信息聚合与在线播放工具，为用户提供音乐检索、歌词展示、播放控制等技术服务。本应用为开源软件，仅供个人学习、研究与技术演示使用。\n\n" +
            "二、版权归属\n本应用通过公开网络接口获取音乐元数据与播放链接，本身不复制、存储、上传或分发任何音乐文件。所有音乐作品的著作权、录音制作者权及其他相关知识产权均归原权利人所有。用户应自行确认其所在地区法律对相关内容的授权要求。\n\n" +
            "三、合法使用\n用户承诺仅将本应用用于个人合法用途，不得用于任何商业性传播、公开表演、牟利或侵犯他人合法权益的活动，不得利用本应用从事违反《中华人民共和国著作权法》《网络安全法》等法律法规的行为。\n\n" +
            "四、第三方内容\n本应用展示的歌曲、封面、歌词、艺人信息等内容来自第三方平台或公开接口，其准确性、完整性、合法性由内容提供方负责。本应用不对第三方内容的真实性、可用性作任何明示或默示担保。\n\n" +
            "五、责任限制\n在适用法律允许的最大范围内，因使用或无法使用本应用、依赖第三方内容、网络中断、接口变更、账号封禁、数据丢失等所导致的任何直接、间接、 incidental、后果性损失，本应用开发者不承担赔偿责任。\n\n" +
            "六、服务变更\n开发者保留随时修改、暂停或终止本应用全部或部分功能的权利，无需另行通知。继续使用时请自行查阅最新条款。\n\n" +
            "七、争议解决\n本声明适用中华人民共和国法律。因本应用产生的争议，双方应友好协商；协商不成的，提交开发者所在地有管辖权的人民法院解决。"
        LegalDoc.AGREEMENT -> "用户协议" to
            "Peace Music 用户协议\n\n" +
            "一、协议范围\n本协议由用户与 Peace Music 开发者（以下简称“我们”）就下载、安装、注册、使用本应用所订立，具有法律约束力。下载或首次使用即视为你已阅读并接受本协议全部条款；如不同意，请停止使用。\n\n" +
            "二、账号注册与使用\n1. 你应使用真实、合法的信息注册账号，并对账号下的一切操作负责。\n2. 账号密码属于个人敏感信息，请妥善保管；因泄露、转借他人造成的损失由你自行承担。\n3. 我们有权对违规账号采取警告、限制功能、封禁等措施。\n\n" +
            "三、用户行为规范\n你不得：(1) 逆向工程、反编译、篡改本应用或绕过授权机制；(2) 使用外挂、脚本或自动化手段干扰服务运行；(3) 上传、传播违法违规内容；(4) 冒用他人身份或侵害他人合法权益；(5) 对本应用服务器进行攻击、爬取、流量压测等破坏性操作。\n\n" +
            "四、知识产权\n本应用源代码、界面设计、图标及相关文档受著作权等法律保护。本应用为开源项目，具体使用、修改、分发须遵守其开源许可证约定。音乐及相关内容的权利归各原权利人所有。\n\n" +
            "五、服务免责与变更\n本应用按“现状”提供，我们不保证服务不间断、无错误或完全满足你的需求。我们可因技术调整、政策变化等原因修改或终止服务，具体以实际公示为准。关于版权与第三方内容的责任限制详见《免责声明》。\n\n" +
            "六、隐私\n我们按照《隐私政策》收集、使用和保护你的个人信息。使用本应用即表示你同意隐私政策所述处理方式。\n\n" +
            "七、协议更新\n我们可能修订本协议，更新后将在应用内公示。继续使用修改后的应用即视为接受新协议；如不接受，应停止使用并注销账号。\n\n" +
            "八、法律适用与争议解决\n本协议适用中华人民共和国法律。因本协议产生的争议，先友好协商解决；协商不成的，提交我们所在地有管辖权的人民法院裁决。"
        LegalDoc.PRIVACY -> "隐私政策" to
            "Peace Music 隐私政策\n\n" +
            "更新日期：2026年。本政策说明我们如何收集、使用、存储和保护你的个人信息。使用本应用即表示你同意本政策。\n\n" +
            "一、我们收集的信息\n1. 账号信息：你注册时提供的用户名、昵称、头像及登录凭证（token），用于身份识别与云端同步。\n2. 使用数据：搜索关键词、播放历史、收藏与歌单、最近搜索记录，默认保存在本机；登录后会同步至服务器以提供跨设备续听。\n3. 设备与网络信息：为按网络选择音质、适配显示与排查问题，我们会在本机读取网络类型（WiFi/移动数据）、系统版本、屏幕尺寸等基础信息，此类信息通常不上传服务器。\n4. 你主动提供的信息：如你选择的下载目录、反馈内容等。\n\n" +
            "二、信息的使用目的\n仅用于：(1) 提供音乐检索、播放、歌词、同步等核心功能；(2) 记住你的偏好（音质、主题、字号、播放模式）；(3) 改进稳定性与体验。我们不投放广告，不进行商业化用户画像，不出售你的个人信息。\n\n" +
            "三、信息的存储与安全\n账号凭证与偏好设置通过系统安全存储保存在本机；与服务器通信采用 HTTPS 传输。我们采取合理技术措施防止数据泄露、篡改或丢失，但因网络环境的固有风险，无法承诺绝对安全。\n\n" +
            "四、第三方共享\n本应用会向音乐内容服务方发起检索与播放请求，该过程中会按其接口要求传递必要的查询参数（如歌曲名），但不向其提供你的账号密码。除上述为提供服务所必需的情形或法律法规要求外，我们不会向第三方披露你的个人信息。\n\n" +
            "五、你的权利\n你有权：(1) 访问、更正你的账号资料（设置-账号-编辑资料）；(2) 删除本地缓存与历史（设置-清理缓存）；(3) 退出登录并要求删除账号相关数据；(4) 撤回同意后停止使用相关功能。注销或删除账号数据请通过应用内入口或联系我们。\n\n" +
            "六、权限说明\n本应用可能请求以下系统权限，均用于对应功能且可拒绝：存储/文件访问权限（导出与选择下载目录）、网络访问（在线播放与同步）、通知权限（后台播放控制）。拒绝后相关功能不可用，但不影响其他功能。\n\n" +
            "七、未成年人\n本应用面向年满 14 周岁的用户。未成年人在监护人指导下使用。\n\n" +
            "八、政策更新\n本政策可能修订，更新后将在应用内公示。你的持续使用视为接受更新后的政策。\n\n" +
            "九、联系我们\n如对本政策有任何疑问、意见或投诉，可通过设置页“联系开发者”与我们取得联系。"
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(0.5f)).clickable { onDismiss() },
            Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 28.dp)
                    .clip(RoundedCornerShape(20.dp)).background(appCard()).padding(20.dp)
                    .clickable(enabled = false) {}
            ) {
                Text(title, color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                Text(body, color = sub, fontSize = 13.sp, lineHeight = 22.sp,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()))
                Spacer(Modifier.height(18.dp))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ObAccent)
                    .clickable { onDismiss() }.padding(vertical = 12.dp), Alignment.Center) {
                    Text("我知道了", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** 引导页账号页：登录 / 注册 Peace Music 账号云同步；可跳过。 */
@Composable
private fun ObAccount(fg: Color, sub: Color, onNext: () -> Unit) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isRegister by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    val ctx = androidx.compose.ui.platform.LocalContext.current

    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(ObAccent.copy(0.16f)), Alignment.Center) {
            Image(painterResource(R.drawable.ic_star), "账号", Modifier.size(30.dp),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(ObAccent))
        }
        Spacer(Modifier.height(24.dp))
        Text("云同步，随时随地", color = fg, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text("现在开始使用你的 Peace Music 账号进行云同步，体验个性化功能吧",
            color = sub, fontSize = 13.sp, textAlign = TextAlign.Center, lineHeight = 20.sp)
        Spacer(Modifier.height(28.dp))
        androidx.compose.material3.TextField(
            value = username, onValueChange = { username = it }, singleLine = true,
            placeholder = { Text("账号 / 用户名", color = sub) },
            modifier = Modifier.fillMaxWidth(),
            colors = androidx.compose.material3.TextFieldDefaults.colors(
                focusedContainerColor = appCard(), unfocusedContainerColor = appCard(),
                focusedTextColor = fg, unfocusedTextColor = fg,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                cursorColor = ObAccent),
            shape = RoundedCornerShape(12.dp)
        )
        Spacer(Modifier.height(12.dp))
        androidx.compose.material3.TextField(
            value = password, onValueChange = { password = it }, singleLine = true,
            placeholder = { Text("密码", color = sub) },
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = {
                // 回车提交交给下面按钮逻辑（这里仅收起键盘）
            }),
            modifier = Modifier.fillMaxWidth(),
            colors = androidx.compose.material3.TextFieldDefaults.colors(
                focusedContainerColor = appCard(), unfocusedContainerColor = appCard(),
                focusedTextColor = fg, unfocusedTextColor = fg,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                cursorColor = ObAccent),
            shape = RoundedCornerShape(12.dp)
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(if (isRegister) "已有账号？去登录" else "没有账号？去注册", color = ObAccent,
                fontSize = 12.sp, modifier = Modifier.clickable { isRegister = !isRegister; msg = "" })
        }
        if (msg.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(msg, color = ObAccent, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(20.dp))
        ObNextButton(
            text = if (busy) "请稍候…" else if (isRegister) "注册并登录" else "登录",
            enabled = !busy,
            onClick = {
                if (username.isBlank() || password.isBlank()) { msg = "请输入账号和密码"; return@ObNextButton }
                busy = true; msg = ""
                kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    val token = if (isRegister) com.peace.nativeapp.data.ApiClient.register(username.trim(), password)
                                else com.peace.nativeapp.data.ApiClient.login(username.trim(), password)
                    if (!token.isNullOrEmpty()) {
                        com.peace.nativeapp.data.ApiClient.token = token
                        android.widget.Toast.makeText(ctx, "登录成功", android.widget.Toast.LENGTH_SHORT).show()
                        onNext()
                    } else {
                        msg = if (isRegister) "注册失败，账号可能已存在" else "登录失败，请检查账号密码"
                        busy = false
                    }
                }
            }
        )
        Spacer(Modifier.height(14.dp))
        Text("不登陆了，随便看看", color = sub, fontSize = 13.sp,
            modifier = Modifier.clickable { onNext() })
    }
}

/** 引导页外观页：深浅模式/跟随系统 + 歌词字号，一页搞定。 */
@Composable
private fun ObAppearance(fg: Color, sub: Color, onNext: () -> Unit) {
    var mode by remember { mutableStateOf(com.peace.nativeapp.data.AppSettings.themeMode) }
    var lyricSize by remember { mutableIntStateOf(com.peace.nativeapp.data.AppSettings.lyricSize) }
    val modes = listOf("跟随系统", "浅色", "深色")
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("打造你的视觉", color = fg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("选择喜欢的外观，之后也能在设置里随时更改",
            color = sub, fontSize = 13.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(30.dp))
        // 主题模式三选一
        Text("外观模式", color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            modes.forEach { m ->
                val selected = m == mode
                Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .background(if (selected) ObAccent.copy(0.16f) else appCard())
                    .border(1.dp, if (selected) ObAccent else Color.Transparent, RoundedCornerShape(12.dp))
                    .clickable {
                        mode = m
                        com.peace.nativeapp.data.AppSettings.themeMode = m
                        com.peace.nativeapp.theme.refreshTheme()
                    }.padding(vertical = 14.dp), Alignment.Center) {
                    Text(m, color = if (selected) ObAccent else fg, fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
        Spacer(Modifier.height(30.dp))
        // 歌词字号
        Text("歌词字号  ${lyricSize}sp", color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        androidx.compose.material3.Slider(
            value = lyricSize.toFloat(),
            onValueChange = { lyricSize = it.toInt() },
            onValueChangeFinished = { com.peace.nativeapp.data.AppSettings.lyricSize = lyricSize },
            valueRange = 16f..40f,
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = ObAccent, activeTrackColor = ObAccent)
        )
        Spacer(Modifier.height(48.dp))
        ObNextButton("完成设置", onNext)
    }
}
