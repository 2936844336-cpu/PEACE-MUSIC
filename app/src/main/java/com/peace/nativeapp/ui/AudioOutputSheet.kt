package com.peace.nativeapp.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.peace.nativeapp.R
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * 音频输出面板（移植自 Sonify / Cirro 的 AudioOutputPanel）。
 *
 * 复刻要点：
 *  - 投屏按钮：默认显示投屏图标；一旦检测到已连接的蓝牙音频设备，改为对应耳机图标 + 设备名；
 *  - 面板：半屏 BottomSheet；上方显示当前歌曲封面/名/艺人 + 播放频谱；下方为输出设备列表，
 *    当前设备那一行本身就是音量滑块（点按/拖动调系统 STREAM_MUSIC 音量），标签就是设备名；
 *  - 背景：铺与播放页一致的 Apple 流光背景（不是纯色），切歌/取色联动；
 *  - 交互：顶部下拉横条可下拉关闭；点击上方遮罩关闭；返回键可返回；不卡死。
 */

enum class OutputKind(val label: String) { Phone("手机"), Wired("有线耳机"), Bluetooth("蓝牙耳机"), Other("音频设备") }

data class OutputDevice(
    val id: String,
    val name: String,
    val kind: OutputKind,
    val iconRes: Int,
    val isCurrent: Boolean,
    val volume: Int,
    val maxVolume: Int,
) {
    val level: Float get() = if (maxVolume > 0) (volume.toFloat() / maxVolume).coerceIn(0f, 1f) else 0f
}

private fun hasBtConnectPermission(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

private fun btIconForClass(deviceClass: Int?): Int = when (deviceClass) {
    BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET -> R.drawable.ic_output_earbuds
    BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> R.drawable.ic_output_headphones
    BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO -> R.drawable.ic_output_hifispeaker
    else -> R.drawable.ic_output_earbuds
}

private val BT_AUDIO_TYPES = setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID,
)
private val WIRED_AUDIO_TYPES = setOf(
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
)

/** 反射调用 BluetoothDevice.isConnected()（隐藏 API），SP 现成实现——国产 ROM 上比 getConnectedDevices 可靠。 */
private val BluetoothIsConnectedMethod by lazy {
    runCatching {
        BluetoothDevice::class.java.getMethod("isConnected").apply { isAccessible = true }
    }.getOrNull()
}

private fun BluetoothDevice.isConnectedCompat(): Boolean = runCatching {
    BluetoothIsConnectedMethod?.invoke(this) as? Boolean ?: false
}.getOrDefault(false)

/**
 * 探测「当前已连接的蓝牙音频设备」名字——照搬 SP 的 resolveConnectedAudioDeviceName：
 * bondedDevices 中 majorDeviceClass==AUDIO_VIDEO 且 isConnected()==true 的设备。
 * 这是投屏按钮显示耳机图标+设备名的权威判据（OPPO 等国产 ROM 上 getConnectedDevices 常返回空，
 * 但反射 isConnected() 能读到真实连接态，这正是"连了耳机却不识别"的根因）。
 */
@SuppressLint("MissingPermission")
private fun activeBluetoothName(ctx: Context): String? {
    if (!hasBtConnectPermission(ctx)) return null

    // 主判据（SP 同款）：已配对 && 音频类 && 当前连接
    val mgr = ctx.getSystemService(BluetoothManager::class.java)
    val adapter = mgr?.adapter
    val bonded = runCatching { adapter?.bondedDevices?.toList() }.getOrNull().orEmpty()
    val connected = bonded.firstOrNull { d ->
        d.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO && d.isConnectedCompat()
    }
    if (connected != null) {
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) connected.alias ?: connected.name else connected.name
        raw?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    }

    // 兜底 1：系统音频层当前 routing 的蓝牙输出（productName）
    val audio = ctx.getSystemService(AudioManager::class.java)
    if (audio != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in BT_AUDIO_TYPES }?.let { dev ->
            dev.productName?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        }
    }

    // 兜底 2：BluetoothManager 连接态
    val profiles = mutableListOf(BluetoothProfile.A2DP)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) profiles += BluetoothProfile.LE_AUDIO
    profiles += BluetoothProfile.HEADSET
    for (profile in profiles) {
        val list = try { mgr?.getConnectedDevices(profile) } catch (e: Exception) { emptyList() } ?: emptyList()
        val dev = list.firstOrNull { d ->
            d.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO
        } ?: list.firstOrNull()
        if (dev != null) {
            return (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) dev.alias ?: dev.name else dev.name)
                ?: dev.address
        }
    }
    return null
}

/** 判断当前是否有线耳机在输出（用于决定蓝条该停在耳机还是手机）。 */
@SuppressLint("MissingPermission")
private fun hasActiveWired(ctx: Context): Boolean {
    val audio = ctx.getSystemService(AudioManager::class.java) ?: return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        return audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in WIRED_AUDIO_TYPES }
    }
    return audio.isWiredHeadsetOn
}

/** 读取当前活跃输出 + 已配对蓝牙设备，合成设备列表。当前活跃设备排第一且 isCurrent=true（蓝条在它上面）。 */
@SuppressLint("MissingPermission")
private fun readDevices(ctx: Context): List<OutputDevice> {
    val audio = ctx.getSystemService(AudioManager::class.java) ?: return emptyList()
    val curVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    val out = mutableListOf<OutputDevice>()

    val activeBtName = activeBluetoothName(ctx)
    val wiredActive = if (activeBtName == null) hasActiveWired(ctx) else false

    // 已配对的蓝牙音频设备（候选列表）
    val paired = mutableListOf<Pair<String, BluetoothDevice>>()
    if (hasBtConnectPermission(ctx)) {
        val mgr = ctx.getSystemService(BluetoothManager::class.java)
        mgr?.adapter?.bondedDevices?.orEmpty()?.forEach { dev ->
            val major = dev.bluetoothClass?.majorDeviceClass
            val audioVideo = major == BluetoothClass.Device.Major.AUDIO_VIDEO ||
                dev.bluetoothClass?.deviceClass?.let {
                    it == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET ||
                        it == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES ||
                        it == BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO ||
                        it == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO
                } == true
            if (!audioVideo) return@forEach
            val name = dev.name ?: (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) dev.alias else null) ?: return@forEach
            paired.add(name to dev)
        }
    }

    when {
        // 蓝牙正在输出 → 蓝牙设备成为当前（蓝条移到这里）
        activeBtName != null -> {
            // 优先用真正处于连接态的那个设备拿图标 class
            val curDev = paired.firstOrNull { it.second.isConnectedCompat() }?.second
                ?: paired.firstOrNull { it.first == activeBtName }?.second
            val curLabel = activeBtName
            out.add(OutputDevice("current", curLabel, OutputKind.Bluetooth,
                btIconForClass(curDev?.bluetoothClass?.deviceClass), true, curVol, maxVol))
            // 手机作为候选
            out.add(OutputDevice("phone", "手机", OutputKind.Phone, R.drawable.ic_output_iphone, false, 0, maxVol))
            // 其余已配对蓝牙设备（排除当前名字 / 当前地址）
            paired.forEach { (name, dev) ->
                if (name == curLabel || dev.address == curDev?.address) return@forEach
                out.add(OutputDevice(dev.address, name, OutputKind.Bluetooth,
                    btIconForClass(dev.bluetoothClass?.deviceClass), false, 0, maxVol))
            }
        }
        // 有线耳机在输出
        wiredActive -> {
            out.add(OutputDevice("wired", "有线耳机", OutputKind.Wired, R.drawable.ic_output_headphones, true, curVol, maxVol))
            out.add(OutputDevice("phone", "手机", OutputKind.Phone, R.drawable.ic_output_iphone, false, 0, maxVol))
            paired.forEach { (name, dev) ->
                out.add(OutputDevice(dev.address, name, OutputKind.Bluetooth,
                    btIconForClass(dev.bluetoothClass?.deviceClass), false, 0, maxVol))
            }
        }
        // 手机外放
        else -> {
            out.add(OutputDevice("phone", "手机", OutputKind.Phone, R.drawable.ic_output_iphone, true, curVol, maxVol))
            paired.forEach { (name, dev) ->
                out.add(OutputDevice(dev.address, name, OutputKind.Bluetooth,
                    btIconForClass(dev.bluetoothClass?.deviceClass), false, 0, maxVol))
            }
        }
    }
    return out
}

/** 监听音量键 / 蓝牙连接变化，返回当前设备信息供投屏按钮显示。 */
@Composable
fun rememberActiveOutput(ctx: Context): OutputDevice {
    var device by remember { mutableStateOf(readDevices(ctx).firstOrNull() ?: OutputDevice("current", "手机", OutputKind.Phone, R.drawable.ic_output_iphone, true, 0, 15)) }
    DisposableEffect(ctx) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                device = readDevices(ctx).firstOrNull() ?: device
            }
        }
        val filter = IntentFilter().apply {
            addAction("android.media.VOLUME_CHANGED_ACTION")
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED")
            addAction("android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED")
            addAction("android.bluetooth.le_audio.profile.action.CONNECTION_STATE_CHANGED")
        }
        ContextCompat.registerReceiver(ctx, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        device = readDevices(ctx).firstOrNull() ?: device
        onDispose { runCatching { ctx.unregisterReceiver(receiver) } }
    }
    // 定时兜底刷新：部分 ROM 蓝牙连接态变更不发广播，1 秒轮询确保投屏按钮最终同步。
    LaunchedEffect(ctx) {
        while (true) { delay(1000); device = readDevices(ctx).firstOrNull() ?: device }
    }
    return device
}

/** 投屏按钮内容：蓝牙连接时显示耳机图标 + 设备名，否则显示投屏图标。 */
@Composable
fun CastButtonContent(active: OutputDevice) {
    if (active.kind == OutputKind.Bluetooth || active.kind == OutputKind.Wired) {
        // 用 SP 同款对称耳机图标（ic_earphone），避免斜置入耳式图标带来的"歪"感；
        // 图标居中（与左右两个按钮图标同一水平线），设备名偏移到图标正下方并居中显示。
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.ic_earphone), "音频输出", Modifier.size(26.dp), colorFilter = ColorFilter.tint(Color.White.copy(0.9f)))
            Text(active.name, color = Color.White.copy(0.88f), fontSize = 10.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().offset(y = 20.dp))
        }
    } else {
        Image(painterResource(R.drawable.ic_cast), "投屏", Modifier.size(26.dp), colorFilter = ColorFilter.tint(Color.White.copy(0.78f)))
    }
}

@Composable
private fun SpectrumBars(color: Color, playing: Boolean, modifier: Modifier = Modifier) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        while (true) { withFrameNanos { t = it / 1_000_000f }; delay(16) }
    }
    // 未播放时频谱静止在低位，不跳动
    val idle = listOf(0.22f, 0.22f, 0.22f)
    val bars = if (playing) listOf(
        (kotlin.math.sin(t / 260f) * 0.5f + 0.5f) * 0.7f + 0.25f,
        (kotlin.math.sin(t / 190f + 1.2f) * 0.5f + 0.5f) * 0.7f + 0.25f,
        (kotlin.math.sin(t / 320f + 2.4f) * 0.5f + 0.5f) * 0.7f + 0.25f,
    ) else idle
    Box(modifier) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val bw = size.width * 0.075f; val gap = size.width * 0.11f
            val total = bw * 3 + gap * 2; val sx = (size.width - total) / 2
            bars.forEachIndexed { i, b ->
                val h = size.height * b.coerceIn(0.1f, 1f)
                drawRoundRect(color, Offset(sx + i * (bw + gap), (size.height - h) / 2), Size(bw, h), androidx.compose.ui.geometry.CornerRadius(bw / 2))
            }
        }
    }
}

@Composable
private fun DeviceRow(device: OutputDevice, accent: Color, ctx: Context, onChanged: () -> Unit) {
    val audio = ctx.getSystemService(AudioManager::class.java)
    var width by remember { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    var dragLevel by remember { mutableFloatStateOf(device.level) }
    val label = if (device.kind == OutputKind.Phone) "手机" else device.name
    Row(
        Modifier.fillMaxWidth().height(56.dp)
            .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
            .clip(RoundedCornerShape(28.dp))
            .drawBehind {
                drawRect(Color.White.copy(0.10f))
                if (device.isCurrent) {
                    val lv = if (dragging) dragLevel else device.level
                    drawRect(accent.copy(0.42f), size = Size(size.width * lv, size.height))
                }
            }
            .then(
                if (device.isCurrent && audio != null) Modifier.draggable(
                    state = rememberDraggableState { d ->
                        dragLevel = (dragLevel + d / width).coerceIn(0f, 1f)
                        val v = (dragLevel * device.maxVolume).roundToInt()
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                        onChanged()
                    },
                    orientation = Orientation.Horizontal,
                    onDragStarted = { dragLevel = device.level; dragging = true },
                    onDragStopped = { dragging = false },
                ) else Modifier.clickable {
                    Toast.makeText(ctx, "请在系统设置中切换音频输出", Toast.LENGTH_SHORT).show()
                }
            )
            .pointerInputTaps { x ->
                if (device.isCurrent && audio != null) {
                    val lv = (x / width).coerceIn(0f, 1f)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (lv * device.maxVolume).roundToInt(), 0)
                    onChanged()
                }
            }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(device.iconRes), null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(Color.White))
        Spacer(Modifier.width(12.dp))
        Text(label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

private fun Modifier.pointerInputTaps(onTapX: (Float) -> Unit): Modifier =
    this.pointerInput(Unit) {
        detectTapGestures { offset -> onTapX(offset.x) }
    }

/**
 * 音频输出面板（半屏 Dialog）。背景为流光，设备行可点按/拖动调系统音量。
 * 交互：顶部下拉横条可下拉关闭；点击上方遮罩关闭；返回键可返回。
 */
@Composable
fun AudioOutputSheet(
    songName: String,
    artist: String,
    coverUrl: String?,
    c1: Color,
    c2: Color,
    playing: Boolean = false,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val transition = updateTransition(targetState = true, label = "audioOutput")
    val scale by transition.animateFloat(
        transitionSpec = { spring(dampingRatio = 0.82f, stiffness = 300f) }, label = "scale") { 1f }
    val alpha by transition.animateFloat(
        transitionSpec = { tween(180, easing = FastOutSlowInEasing) }, label = "alpha") { 1f }
    val slide by transition.animateFloat(
        transitionSpec = { spring(dampingRatio = 0.78f, stiffness = 260f) }, label = "slide") { 0f }

    var devices by remember { mutableStateOf(readDevices(ctx)) }
    var dragY by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) { delay(400); devices = readDevices(ctx) }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        devices = readDevices(ctx)
    }
    val accent = Color(0xFF0A84FF)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            // 允许返回键与点击外部关闭——之前设为 false 导致面板卡死无法返回。
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        // 外层铺满：上方是遮罩（点击关闭），下方半屏是面板。
        Box(Modifier.fillMaxSize().clickable(onClick = onDismiss)) {
            Box(
                Modifier.fillMaxWidth().fillMaxHeight(0.62f).align(Alignment.BottomCenter)
                    .graphicsLayer {
                        this.alpha = alpha
                        scaleX = scale; scaleY = scale
                        translationY = (1f - slide) * 40f + dragY.coerceAtLeast(0f)
                    }
                    .clickable { } // 拦截，避免点面板内容误触遮罩关闭
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            ) {
                // 流光背景：共享播放页进程级时钟相位 / 封面缓存，revealMs=0 消除弹出闪烁。
                val coverBitmap = rememberCoverBitmap(coverUrl)
                AppleFlowBackground(coverBitmap = coverBitmap, c1 = c1, c2 = c2, animate = true,
                    modifier = Modifier.fillMaxSize(), revealMs = 0)
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                    // 顶部手势横条：可下拉关闭（下拉超过阈值即 dismiss）
                    Box(
                        Modifier.fillMaxWidth().height(28.dp)
                            .clickable(onClick = onDismiss)
                            .draggable(
                                state = rememberDraggableState { d -> dragY = (dragY + d).coerceAtLeast(0f) },
                                orientation = Orientation.Vertical,
                                onDragStopped = { if (dragY > 120f) onDismiss(); dragY = 0f },
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(Modifier.size(width = 40.dp, height = 4.dp)
                            .clip(RoundedCornerShape(2.dp)).background(Color.White.copy(0.35f)))
                    }
                    Spacer(Modifier.height(8.dp))
                    // 歌曲信息 + 频谱（频谱随播放状态：不播放静止）
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        coil.compose.AsyncImage(
                            model = coverUrl ?: R.mipmap.ic_launcher,
                            contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(songName, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(artist, color = Color.White.copy(0.7f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        SpectrumBars(Color.White.copy(0.9f), playing, Modifier.size(28.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    // 设备列表（当前活跃设备排第一，蓝条在其上）
                    devices.forEach { d ->
                        DeviceRow(d, accent, ctx) { devices = readDevices(ctx) }
                        Spacer(Modifier.height(10.dp))
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBtConnectPermission(ctx)) {
                        Row(Modifier.fillMaxWidth().height(48.dp)
                            .clip(RoundedCornerShape(24.dp)).background(Color.White.copy(0.1f))
                            .clickable { permLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) }
                            .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Image(painterResource(R.drawable.ic_output_earbuds), null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Color.White))
                            Spacer(Modifier.width(12.dp))
                            Text("允许访问蓝牙设备", color = Color.White, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}
