package com.peace.nativeapp.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Rating
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import coil.imageLoader
import coil.request.ImageRequest
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 原生播放服务：ExoPlayer + MediaSession。
 * - 服务器解析的播放 URL 交给 ExoPlayer 真正出声；
 * - MediaSession 自动生成系统通知/锁屏/灵动岛控制（播放/暂停/上下首）；
 * - UI 通过 MediaController 绑定同一 Session，进度与状态天然同步。
 *
 * 【v4.0.3 状态修复包 2】通知栏/系统媒体面板按钮彻底修复：
 * 旧版在 onPlayerCommandRequest 里拦截 next/prev/play 并返回 RESULT_INFO_SKIPPED，
 * 靠自己调用 handleMediaAction 切歌。但 Media3 1.7.0 的 MediaSessionStub 明确规定：
 * onPlayerCommandRequest 返回非 RESULT_SUCCESS 就【直接丢弃命令、绝不下发给 player】，
 * 且 vivo OriginOS / 三星 OneUI 系统媒体面板的点击链路在这套拦截下失效 → 按钮点不动。
 * 现改为官方推荐做法：所有 player command 一律 RESULT_SUCCESS 放行，命令标准下发到
 * ForwardingPlayer，由它重写 play/pause/seekToNext/seekToPrevious 执行自定义逻辑
 * （next/prev 走 PlayerController 自行解析 URL，避免 Uri.EMPTY 占位项卡死）。
 * 播放/暂停不再做 toggle 去重（play/pause 是幂等状态设置，双击不会相互抵消）。
 */
class PlaybackService : MediaLibraryService() {
    /** 交给 MediaSession 的播放器：包装真实 ExoPlayer，拦截控制命令 */
    private var player: VivoIslandPlayer? = null
    /** 当前会话使用的包装播放器（VivoIslandPlayer.state 轮询/强制快照用）。 */
    private var islandPlayer: VivoIslandPlayer? = null
    /** 真正出声的底层播放器 */
    private var basePlayer: ExoPlayer? = null
    private var session: MediaLibrarySession? = null
    /** Island sync runnable: coalesces metadata/favorite/loop changes on the main thread. */
    private val islandSyncRunnable = Runnable { performIslandSync() }
    /** Service 自连接 controller（对齐 Sonify 官方做法）：保证系统通知栏/媒体面板的
     *  控制命令始终有可用 controller，即使 App UI 进程未启动、PlayerController.init 未执行。 */
    private var selfController: MediaController? = null
    private var wakeLock: PowerManager.WakeLock? = null

    // ===== 平滑交叉淡化（Legato 式内容驱动）=====
    private var crossfade: CrossfadeController? = null
    /** 【AliveSmusic 文档方案】智能混音总控（head mix + 等功率 + 自适应窗口 + 无缝续播）。 */
    private var auraMix: AuraMixManager? = null
    /** head PCM 解码器（懒创建，运行在主线程作用域；解码体在 IO 线程）。 */
    private var headDecoder: HeadPcmDecoder? = null
    /** 混音落地/seek 引起的媒体项切换，抑制误 abort。 */
    private var auraLanding = false
    /** 主线程 Handler（混音落地延迟复位用）。 */
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    /** 扶正进行中：抑制新主首个 transition/seek 误触发 abort。 */
    private var dualPromoting = false
    /** 【v450】扶正重绑保护窗口截止时戳：期间忽略 AUDIOFOCUS_LOSS 的假阳性 pause。 */
    private var handoffGuardUntilMs = 0L
    /** 【文档 §7 双播放器交接】静音预缓冲的 helper 播放器：交接时扶正为新主，不 seek。 */
    private var helperPlayer: ExoPlayer? = null
    /** helper 是否已缓冲 READY（STATE_READY）且停在预定落点。 */
    private var helperReady = false
    /** 音量交叉 ramp 定时任务（主 volume 1→0 / helper 0→1，等功率）。 */
    private var xfadeRunnable: Runnable? = null
    /** 交叉进度（0..1），由 helper 真实播放位置驱动；供总控按音频时钟判定扶正。 */
    private var xfadeProgress = 0f
    /** helper 的起点 entryMs（交叉开始时要拉回这里重新对齐）。 */
    private var helperIndex = 0
    private var helperEntryMs = 0L
    /** Legato 淡入淡出异步分析作用域（尾奏/前奏能量包络解码） */
    private val fadeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // 共享结构分析结果（供单/双两个控制器读取，缓存去重）
    private var structIndex = androidx.media3.common.C.INDEX_UNSET
    private var structMixOutMs: Long? = null
    private var structNextIntroEndMs: Long? = null
    private var structFadeEnv: FloatArray? = null
    /** 供 buildSecondary 复用的播放器构建参数（onCreate 中赋值）。 */
    private var renderersFactory: androidx.media3.exoplayer.RenderersFactory? = null
    private var loadControlCompat: androidx.media3.exoplayer.LoadControl? = null
    private var mediaSourceFactory: androidx.media3.exoplayer.source.MediaSource.Factory? = null
    /** 主播放器变化监听（扶正后迁到新 player）。 */
    private var primaryListener: Player.Listener? = null

    // ===== ColorOS 锁屏逐字歌词（lyricInfo 正道）=====
    /** 当前已发布的 lyricInfo JSON 与其所属曲目标识（title|artist）；宿主替换 metadata 丢字段时据此补回 */
    private var cachedLyricJson: String? = null
    private var cachedLyricTrack: String? = null

    // 自管理音频焦点：只在「其他 App 真正抢走焦点」时暂停自己，不永久霸占导致别人无声
    private var audioManager: android.media.AudioManager? = null
    private var focusRequest: android.media.AudioFocusRequest? = null
    private var focusGranted = false
    private val focusListener = android.media.AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            android.media.AudioManager.AUDIOFOCUS_LOSS,
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                focusGranted = false
                // 【v450】扶正换代理重绑窗口内，系统会短暂报 LOSS；此时 pause 会把刚扶正的
                // 新主掐停，+160/+480 再 re-play → 声音卡一下 + 暂停再播放。窗口内忽略。
                if (android.os.SystemClock.elapsedRealtime() >= handoffGuardUntilMs) player?.pause()
                else PlaybackDiag.log("AM", "focus LOSS ignored (handoff guard)")
            }
            android.media.AudioManager.AUDIOFOCUS_GAIN -> focusGranted = true
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        PlaybackDiag.init(this)
        PlaybackDiag.log("SVC", "onCreate pid=${android.os.Process.myPid()}")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel("playback", "播放", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }

        // 预缓冲调参：显式写死一套自洽的缓冲值（min < max），不依赖 DEFAULT 常量——
        // 新版 Media3 的 DEFAULT_MIN_BUFFER_MS 已 ≥30s，若 min 用常量、max 写 30_000
        // 会触发 "maxBufferMs cannot be less than minBufferMs" 导致服务无法创建。
        // 任何异常都回退到默认 LoadControl：缓冲调参是锦上添花，绝不能拖垮服务。
        val loadControl = try {
            androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    15_000, // minBuffer 15s
                    30_000, // maxBuffer 30s：当前曲预缓冲更长一段（进度条暗影可见）
                    2_500,  // bufferForPlayback 2.5s：快起播
                    5_000   // bufferForPlaybackAfterRebuffer 5s
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        } catch (t: Throwable) {
            PlaybackDiag.log("SVC", "loadControl fallback to default: ${t.message}")
            null
        }
        // 【音轨分离】恢复持久化设置：默认改用 MSS/TFLite AI 时频掩码分离（与 SP 同源），
        // 比纯 mid/side 中置相消更干净。模型随包，VocalSepManager 负责加载引擎。
        try { com.peace.nativeapp.vocalsep.VocalSepManager.init(this) } catch (_: Throwable) {}
        try { com.peace.nativeapp.data.AppSettings.ensureVocalMixRestored() } catch (_: Throwable) {}
        try { com.peace.nativeapp.data.AppSettings.ensureTenBandEqRestored() } catch (_: Throwable) {}
        // 【验证包】智能自动混音默认开启一次：autoMixEnabled 出厂默认 false，若用户从未手动
        // 打开，crossfade 控制器 enabled() 恒为 false，听起来就是原生硬切、像没做一样。
        // 用独立 key 保证只强制一次，之后完全尊重用户在设置里的开关。
        try {
            val s = com.peace.nativeapp.data.AppSettings
            s.ensureAutoMixOnOnce()
        } catch (_: Throwable) {}
        val rf = try {
            object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
                override fun buildAudioSink(
                    context: android.content.Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean
                ): androidx.media3.exoplayer.audio.AudioSink {
                    return try {
                        // 音轨分离：MSS/TFLite AI 时频掩码分离（与 SP 完全同源），去人声/去伴奏更干净。
                        // VocalSepManager 提供引擎与 CPU 兜底；未启用时 ratio=1 逐样本直通（仅固有分块延迟）。
                        val vs = com.peace.nativeapp.vocalsep.VocalSeparationProcessor(
                            com.peace.nativeapp.vocalsep.VocalSepManager.engineProvider(),
                            onUnavailable = { reason ->
                                PlaybackDiag.log("VOCAL", "vsep unavailable: $reason")
                            },
                            fallbackEngineProvider = com.peace.nativeapp.vocalsep.VocalSepManager.cpuFallbackProvider(),
                            onHardwareFallback = { backend, reason ->
                                com.peace.nativeapp.vocalsep.VocalSepManager.onHardwareFallback(backend, reason)
                            },
                        )
                        com.peace.nativeapp.vocalsep.VocalSepManager.attach(vs)
                        // 【AliveSmusic 文档方案】head mix 处理器：重叠期下一首声音由主处理器
                        // 在 PCM 采样点级混入（内存 head buffer），不依赖副播放器/volume 状态。
                        val headMix = HeadMixProcessor()
                        com.peace.nativeapp.player.HeadMixRegistry.attach(headMix)
                        // 保留淡化处理器作为单曲快速淡出的失败回退通道（正常混音不 arm 它）。
                        val fadeProc = CrossfadeProcessor()
                        com.peace.nativeapp.player.FadeProcessorRegistry.attach(fadeProc)
                        androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                            // 音频处理链：AI 音轨分离 → head mix 交叉淡化 → 十段 EQ（纯软件 DSP）。
                            // 重叠声音在 head mix 处理器内逐样本产生，绕开 volume 被机型忽略的问题。
                            // 各处理器格式不匹配/关闭时直通，异常一概降级，绝不影响播放。
                            .setAudioProcessors(arrayOf(vs, headMix, fadeProc, TenBandEqProcessor()))
                            .setEnableFloatOutput(enableFloatOutput)
                            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                            .build()
                    } catch (t: Throwable) {
                        PlaybackDiag.log("VOCAL", "audioSink with AI processor failed, fallback: ${t.message}")
                        super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)!!
                    }
                }
            }
        } catch (t: Throwable) {
            PlaybackDiag.log("VOCAL", "renderersFactory failed: ${t.message}")
            null
        }
        renderersFactory = rf
        loadControlCompat = loadControl
        // 【v402 磁盘缓存】把 SimpleCache 作为网络源接入：当前曲播放即落盘到
        // cacheDir/audio_cache，切歌命中缓存秒开；失败则回退默认网络源，绝不影响播放。
        try {
            val cf = AudioCache.init(this)
            if (cf != null) {
                mediaSourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(cf)
                PlaybackDiag.log("CACHE", "ExoPlayer mediaSourceFactory -> CacheDataSource")
            }
        } catch (t: Throwable) {
            PlaybackDiag.log("CACHE", "attach mediaSourceFactory failed: ${t.message}")
        }
        val real = buildExoPlayer().apply {
            playWhenReady = false
            repeatMode = Player.REPEAT_MODE_ALL
            applyAudioFocus(this)
        }
        primaryListener = createPrimaryListener(real).also { real.addListener(it) }
        basePlayer = real

        // 包装层：把系统面板/通知栏/蓝牙耳机发来的控制命令收敛到统一入口。
        player = wrapPlayer(real)
        islandPlayer = player

        // 通知/锁屏/媒体面板点击 → 打开 App 并展开播放页
        val openPlayerIntent = Intent(this, com.peace.nativeapp.MainActivity::class.java).apply {
            action = ACTION_OPEN_PLAYER
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val piFlags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or
            android.app.PendingIntent.FLAG_IMMUTABLE
        val openPi = android.app.PendingIntent.getActivity(this, 1001, openPlayerIntent, piFlags)

        // 【终极修复 v5】自定义通知 Provider：三个按钮用显式 PendingIntent 指向本 Service，
        // 点一下直接执行切歌，绕开 vivo/系统媒体面板失效的命令协议。
        try {
            setMediaNotificationProvider(
                ExplicitNotificationProvider(
                    this,
                    PlaybackService::class.java,
                    { basePlayer?.currentMediaItem },
                    { basePlayer?.isPlaying == true }
                )
            )
            PlaybackDiag.log("NOTIF", "ExplicitNotificationProvider installed")
        } catch (t: Throwable) {
            PlaybackDiag.log("NOTIF", "provider install failed: ${t.message}")
        }

        val librarySessionCallback = object : MediaLibrarySession.Callback {
                /**
                 * 【关键】一律放行（RESULT_SUCCESS），让命令标准下发到 ForwardingPlayer。
                 * 任何非 SUCCESS 返回值都会被 MediaSessionStub 直接丢弃、绝不下发——
                 * 这正是旧版通知栏按钮失效的根因。自定义逻辑全部放在 ForwardingPlayer 里。
                 */
                override fun onPlayerCommandRequest(
                    session: MediaSession,
                    controllerInfo: MediaSession.ControllerInfo,
                    playerCommand: Int
                ): Int {
                    PlaybackDiag.log("CMD", "playerCommand=$playerCommand from=${controllerInfo.packageName} trusted=${controllerInfo.isTrusted}")
                    return androidx.media3.session.SessionResult.RESULT_SUCCESS
                }

                override fun onMediaButtonEvent(
                    session: MediaSession,
                    controllerInfo: MediaSession.ControllerInfo,
                    mediaButtonEvent: Intent
                ): Boolean {
                    val key: android.view.KeyEvent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                        mediaButtonEvent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                    else @Suppress("DEPRECATION")
                        mediaButtonEvent.getParcelableExtra<android.view.KeyEvent>(Intent.EXTRA_KEY_EVENT)
                    PlaybackDiag.log("BTN", "key=${key?.keyCode} action=${key?.action} from=${controllerInfo.packageName}")
                    // 只处理抬键（UP），避免按下/抬起各触发一次
                    if (key == null || key.action != android.view.KeyEvent.ACTION_UP) {
                        return super.onMediaButtonEvent(session, controllerInfo, mediaButtonEvent)
                    }
                    // 显式把媒体按键收敛到 ForwardingPlayer（通知栏按钮/蓝牙耳机/系统媒体键都走这里）。
                    // 处理成功返回 true，不再交给 super，避免重复触发。
                    val handled = when (key.keyCode) {
                        android.view.KeyEvent.KEYCODE_MEDIA_PLAY,
                        android.view.KeyEvent.KEYCODE_MEDIA_PAUSE,
                        android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        android.view.KeyEvent.KEYCODE_HEADSETHOOK -> {
                            logCmd("BTN playpause", "isPlaying=${basePlayer?.isPlaying}")
                            if (player?.isPlaying == true) player?.pause() else player?.play()
                            true
                        }
                        android.view.KeyEvent.KEYCODE_MEDIA_NEXT,
                        android.view.KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> {
                            logCmd("BTN next", "queue=${PlayerController.queue.value.size}")
                            player?.seekToNext()
                            true
                        }
                        android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                        android.view.KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> {
                            logCmd("BTN prev", "queue=${PlayerController.queue.value.size}")
                            player?.seekToPrevious()
                            true
                        }
                        android.view.KeyEvent.KEYCODE_MEDIA_STOP -> {
                            player?.pause(); true
                        }
                        else -> false
                    }
                    return if (handled) true else super.onMediaButtonEvent(session, controllerInfo, mediaButtonEvent)
                }

                // ===== vivo 原子岛媒体库协议（对齐 AliveSmusic-island-work）=====
                override fun onGetLibraryRoot(
                    session: MediaLibrarySession,
                    browser: MediaSession.ControllerInfo,
                    params: MediaLibraryService.LibraryParams?,
                ): ListenableFuture<LibraryResult<MediaItem>> {
                    PlaybackDiag.log("ISLAND", "onGetLibraryRoot from=${browser.packageName} uid=${browser.uid} params=${params?.extras}")
                    val root = MediaItem.Builder()
                        .setMediaId(VivoIslandProtocol.ROOT_ID)
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle("PEACE Music")
                                .setIsBrowsable(true)
                                .setIsPlayable(false)
                                .build()
                        )
                        .build()
                    return Futures.immediateFuture(LibraryResult.ofItem(root, params))
                }

                override fun onSubscribe(
                    session: MediaLibrarySession,
                    browser: MediaSession.ControllerInfo,
                    parentId: String,
                    params: MediaLibraryService.LibraryParams?,
                ): ListenableFuture<LibraryResult<Void>> {
                    PlaybackDiag.log("ISLAND", "onSubscribe from=${browser.packageName} parentId=$parentId params=${params?.extras}")
                    val ok = parentId == VivoIslandProtocol.CURRENT_LIST_ID ||
                        parentId == VivoIslandProtocol.FAVORITE_LIST_ID ||
                        parentId == VivoIslandProtocol.LOCAL_LIST_ID ||
                        parentId == VivoIslandProtocol.ROOT_ID
                    return if (ok) Futures.immediateFuture(LibraryResult.ofVoid(params))
                    else Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE, params))
                }

                override fun onGetChildren(
                    session: MediaLibrarySession,
                    browser: MediaSession.ControllerInfo,
                    parentId: String,
                    page: Int,
                    pageSize: Int,
                    params: MediaLibraryService.LibraryParams?,
                ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
                    val isCurrent = parentId == VivoIslandProtocol.CURRENT_LIST_ID
                    val externalSongs = when (parentId) {
                        VivoIslandProtocol.FAVORITE_LIST_ID -> VivoIslandBridge.songsFor(parentId)
                        VivoIslandProtocol.LOCAL_LIST_ID -> VivoIslandBridge.songsFor(parentId)
                        else -> null
                    }
                    if (!isCurrent && externalSongs == null) {
                        return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE, params))
                    }
                    val p = player
                    val total = if (isCurrent) p?.mediaItemCount ?: 0 else externalSongs!!.size
                    val requestedPage = (params?.extras?.getInt(VivoIslandProtocol.PAGE_KEY, page) ?: page).coerceAtLeast(0)
                    val start = requestedPage * VivoIslandProtocol.PAGE_SIZE
                    val end = minOf(start + VivoIslandProtocol.PAGE_SIZE, total)
                    PlaybackDiag.log("ISLAND", "onGetChildren from=${browser.packageName} parent=$parentId page=$requestedPage size=$pageSize total=$total range=$start..$end")
                    val items = ArrayList<MediaItem>(maxOf(0, end - start))
                    for (index in start until end) {
                        val title: String
                        val artist: String
                        if (isCurrent) {
                            val md = p?.getMediaItemAt(index)?.mediaMetadata
                            title = md?.title?.toString().orEmpty()
                            artist = md?.artist?.toString().orEmpty()
                        } else {
                            val song = externalSongs!![index]
                            title = song.name
                            artist = song.artistText
                        }
                        val prefix = when (parentId) {
                            VivoIslandProtocol.FAVORITE_LIST_ID -> VivoIslandProtocol.FAVORITE_ITEM_PREFIX
                            VivoIslandProtocol.LOCAL_LIST_ID -> VivoIslandProtocol.LOCAL_ITEM_PREFIX
                            else -> VivoIslandProtocol.CURRENT_ITEM_PREFIX
                        }
                        val metadata = MediaMetadata.Builder()
                            .setTitle(title)
                            .setArtist(artist)
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .setExtras(Bundle().apply {
                                if (index == end - 1) {
                                    // vivo 通过末项的 extras 决定是否续订下一页。
                                    putInt(VivoIslandProtocol.PAGE_KEY, requestedPage + 1)
                                    putBoolean(VivoIslandProtocol.HAS_MORE_KEY, end < total)
                                }
                            })
                            .build()
                        items += MediaItem.Builder()
                            .setMediaId("$prefix$index")
                            .setMediaMetadata(metadata)
                            .build()
                    }
                    return Futures.immediateFuture(LibraryResult.ofItemList(items, params))
                }

                override fun onSetMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: List<MediaItem>,
                    startIndex: Int,
                    startPositionMs: Long,
                ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                    if (mediaItems.size == 1) {
                        val mediaId = mediaItems[0].mediaId
                        val externalListId = when {
                            mediaId.startsWith(VivoIslandProtocol.FAVORITE_ITEM_PREFIX) -> VivoIslandProtocol.FAVORITE_LIST_ID
                            mediaId.startsWith(VivoIslandProtocol.LOCAL_ITEM_PREFIX) -> VivoIslandProtocol.LOCAL_LIST_ID
                            else -> null
                        }
                        if (externalListId != null) {
                            val index = mediaId.substringAfterLast(':').toIntOrNull() ?: -1
                            PlaybackDiag.log("ISLAND", "onSetMediaItems external from=${controller.packageName} list=$externalListId index=$index id=$mediaId")
                            VivoIslandBridge.onPlayList?.invoke(externalListId, index)
                            val items = PlayerController.snapshotIslandMediaItems()
                            val actualIndex = PlayerController.currentIndex.value
                            if (items.isNotEmpty() && actualIndex in items.indices) {
                                return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(items, actualIndex, 0L))
                            }
                            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(mediaItems, 0, startPositionMs))
                        }
                        if (mediaId.startsWith(VivoIslandProtocol.CURRENT_ITEM_PREFIX)) {
                            val index = mediaId.substringAfterLast(':').toIntOrNull()
                            val items = PlayerController.snapshotIslandMediaItems()
                            if (index != null && index in items.indices) {
                                return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(items, index, startPositionMs))
                            }
                        }
                    }
                    return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
                }

                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult {
                    PlaybackDiag.log("ISLAND", "onConnect from=${controller.packageName} uid=${controller.uid} trusted=${controller.isTrusted} hints=${controller.connectionHints.keySet()}")
                    val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                        .buildUpon()
                        .add(SessionCommand(VivoIslandProtocol.LOOP_COMMAND_ACTION, Bundle()))
                        .build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(sessionCommands)
                        .build()
                        .also {
                            if (controller.packageName == "com.vivo.musicwidgetmix") {
                                // 旧版 MediaControllerCompat 会在 onConnect 返回后才注册回调；
                                // 进程恢复队列/歌词时先发的 extras 不会重放，延迟再推一次。
                                handler.postDelayed({
                                    applyVivoIslandLyrics()
                                    scheduleIslandSync(0L)
                                }, 800L)
                            }
                        }
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ): ListenableFuture<SessionResult> {
                    if (customCommand.customAction == VivoIslandProtocol.LOOP_COMMAND_ACTION) {
                        val requested = runCatching { args.getInt(VivoIslandProtocol.LOOP_MODE_KEY) }.getOrNull()
                        PlaybackDiag.log("ISLAND", "loop command from=${controller.packageName} requested=$requested keys=${args.keySet()}")
                        if (requested != null && requested in 1..3) {
                            // onCustomCommand 返回后再改播放器，确保 Media3 把新的 Metadata 广播给 vivo。
                            handler.post { applyVivoIslandLoopMode(requested) }
                        }
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    return super.onCustomCommand(session, controller, customCommand, args)
                }

                override fun onSetRating(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaId: String,
                    rating: Rating,
                ): ListenableFuture<SessionResult> {
                    PlaybackDiag.log("ISLAND", "onSetRating from=${controller.packageName} mediaId=$mediaId rating=$rating")
                    if (rating !is HeartRating) {
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
                    }
                    val currentItem = basePlayer?.currentMediaItem
                    val index = basePlayer?.currentMediaItemIndex ?: C.INDEX_UNSET
                    if (currentItem == null || index == C.INDEX_UNSET) {
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
                    }
                    val currentId = currentItem.mediaId
                    val accepted = mediaId == currentId || mediaId == "${VivoIslandProtocol.CURRENT_ITEM_PREFIX}$index"
                    if (!accepted) {
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
                    }
                    val song = PlayerController.queue.value.getOrNull(index)
                        ?: return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
                    val wasFav = VivoIslandBridge.isFavorite(song)
                    if (wasFav != rating.isHeart) {
                        VivoIslandBridge.toggleFavorite(song) { ok ->
                            PlaybackDiag.log("ISLAND", "favorite toggle ok=$ok song=${song.key}")
                            scheduleIslandSync(if (ok) 0L else 120L)
                        }
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
        }

        session = MediaLibrarySession.Builder(this, player!!, librarySessionCallback)
            .setSessionActivity(openPi)
            .build()
        applyVivoIslandLyrics()
        scheduleIslandSync(0L)

        // 【对齐 Sonify】Service 内部保持一个自连接 controller，确保通知栏/系统媒体面板
        // 的播放控制命令永远有 controller 接收，不依赖 App UI 进程是否已初始化 PlayerController。
        try {
            val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
            val future = MediaController.Builder(this, token).buildAsync()
            future.addListener({
                runCatching {
                    selfController = future.get()
                    PlaybackDiag.log("SELF", "selfController connected ok")
                }.onFailure {
                    PlaybackDiag.log("SELF", "selfController connect failed: ${it.message}")
                }
            }, MoreExecutors.directExecutor())
        } catch (t: Throwable) {
            PlaybackDiag.log("SELF", "selfController setup failed: ${t.message}")
        }

        // 【平滑切歌】启动单播放器淡入淡出控制器（尾奏自动切歌 + 淡入淡出）
        try {
            crossfade = CrossfadeController(object : CrossfadeController.Host {
                override fun primary(): ExoPlayer? = basePlayer
                override fun next() {
                    // 走 App 队列切歌，确保目标 URL 解析就绪；否则退回播放器原生 next
                    if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) {
                        PlayerController.next()
                    } else {
                        player?.seekToNext()
                    }
                }
                override fun enabled(): Boolean = false // head mix 由 AuraMixManager 接管，单播放器淡化让位避免冲突
                override fun durationMs(): Int = try {
                    com.peace.nativeapp.data.AppSettings.autoMixDurationSec * 1000
                } catch (_: Throwable) { 8000 }
                override fun curve(): Int = try {
                    when (com.peace.nativeapp.data.AppSettings.autoMixFadeCurve) {
                        "线性" -> 1
                        "平滑" -> 2
                        else -> 0
                    }
                } catch (_: Throwable) { 0 }
                override fun uriAt(index: Int): String =
                    runCatching { PlayerController.uriAt(index) }.getOrDefault("")
                override fun requestStructure(currentIndex: Int) = requestFadeStructure(currentIndex)
                override fun log(msg: String) { PlaybackDiag.log("XFADE", msg) }
            }).also { it.start() }
        } catch (t: Throwable) {
            PlaybackDiag.log("XFADE", "setup failed: ${t.message}")
        }

        // 【AliveSmusic 文档 v95 方案】智能混音总控：head mix + 等功率 + 5-9s 自适应窗口。
        try {
            auraMix = AuraMixManager(object : AuraMixManager.Host {
                override fun primary(): ExoPlayer? = basePlayer
                override fun enabled(): Boolean = try {
                    com.peace.nativeapp.data.AppSettings.autoMixEnabled
                } catch (_: Throwable) { false }
                override fun durationMs(): Long =
                    (basePlayer?.duration ?: 0L).takeIf { it > 0 } ?: 0L
                override fun configuredOverlapMs(): Long = try {
                    (com.peace.nativeapp.data.AppSettings.autoMixDurationSec * 1000L)
                        .coerceIn(3_000L, 12_000L)
                } catch (_: Throwable) { 6_000L }
                override fun adaptive(): Boolean = true // 文档 v95 默认自适应（跟随歌词/时长）
                override fun skipLongIntro(): Boolean = try {
                    com.peace.nativeapp.data.AppSettings.autoMixSkipIntro
                } catch (_: Throwable) { true }
                override fun lastVocalEndMs(): Long? =
                    runCatching { PlayerController.lastLyricEndMs() }.getOrNull()
                override suspend fun nextMixPoints(index: Int): SongMixPoints? =
                    runCatching { PlayerController.mixPointsForIndex(index) }.getOrNull()
                override suspend fun prepareQueue(nextIndex: Int): List<MediaItem>? =
                    runCatching { PlayerController.prepareQueueItems(nextIndex, 2) }.getOrNull()
                override fun nextIndex(curr: Int): Int =
                    runCatching { PlayerController.nextIndexForCrossfade(curr) }.getOrDefault(curr + 1)
                // ===== 文档 §6/§7 head PCM 主重叠 + 静音 helper 交接 =====
                /** 解码下一首 head PCM（IO 线程）。 */
                override suspend fun decodeHead(uri: String, startMs: Long, durationMs: Long): HeadPcmDecoder.Result? {
                    val hp = HeadMixRegistry.primary() ?: return null
                    val dec = headDecoder ?: HeadPcmDecoder(this@PlaybackService).also { headDecoder = it }
                    return runCatching {
                        dec.decode(
                            android.net.Uri.parse(uri), startMs, durationMs,
                            hp.configuredSampleRate.takeIf { it > 0 } ?: 48_000,
                            hp.configuredChannels.takeIf { it > 0 } ?: 2,
                        )
                    }.onFailure { PlaybackDiag.log("AM", "decodeHead fail: ${it.message}") }.getOrNull()
                }
                /** 【v449 autocue】智能尾奏分析：解码当前歌尾段算响度帧，跑 autocue cue 算法。 */
                override suspend fun analyzeOutro(): OutroAnalyzer.Cue? {
                    val p = basePlayer ?: return null
                    val uri = runCatching { p.currentMediaItem?.localConfiguration?.uri?.toString() }.getOrNull()
                        ?: return null
                    val dur = runCatching { p.duration }.getOrDefault(0L)
                    if (dur <= 0L) return null
                    val tailMs = 20_000L.coerceAtMost(dur)
                    val startMs = dur - tailMs
                    // 独立 decoder，避免与 decodeHead 并发复用同一实例
                    val dec = HeadPcmDecoder(this@PlaybackService)
                    // 用低采样率单声道分析即可（响度相对比较，省内存/CPU）
                    val decoded = runCatching {
                        dec.decode(android.net.Uri.parse(uri), startMs, tailMs, 22_050, 1)
                    }.getOrNull() ?: return null
                    val frames = OutroAnalyzer.framesFromPcm(decoded.pcm, decoded.channels, 100L, 22_050)
                    // 帧时间要加上尾段起点偏移，得到绝对媒体时间
                    val shifted = frames.map { OutroAnalyzer.Frame(it.tMs + startMs, it.db) }
                    return OutroAnalyzer.analyze(shifted, 100L)
                }
                /** 装载 head PCM：主处理器逐样本混入下一首前奏（真重叠，非播放器音量对推）。 */
                override fun armHead(pcm: FloatArray, fadeMs: Long) {
                    HeadMixRegistry.primary()?.arm(pcm, fadeMs)
                }
                override fun headFadeCompleted(): Boolean =
                    HeadMixRegistry.primary()?.isFadeCompleted() == true
                /** 清残留 head（fallback/abort 必须，否则新歌被 gainA=0 静音）。 */
                override fun clearHead() { HeadMixRegistry.primary()?.clear() }

                // ===== 文档 §7 双播放器 helper 交接 =====
                override fun prepareHelper(items: List<MediaItem>, index: Int, startMs: Long) {
                    // 构建与主播放器同配置的 helper；静音、定位到 landMs、缓冲待命（不抢占焦点/控制）。
                    handler.post {
                        releaseHelperInternal("rebuild")
                        try {
                            // 【关键】helper 用干净轻量播放器：绝不挂 VocalSep/headMix/EQ 重型音频链，
                            // 否则每实例都 attach 一套处理器 + CPU 峰值 → 缓冲推不动、永远 READY 不了。
                            // 只用缓存媒体源（命中已预加载数据）+ 默认音频渲染，保证快速缓冲到 READY。
                            // 【v441】helper 必须带一条轻量 head 链（只挂 head DSP + fade，
                            // 不挂 VocalSep/EQ 重型链，避免缓冲卡）。这样扶正成新主后，
                            // HeadMixRegistry.promoteSecondaryToPrimary 才能把 helper 的处理器
                            // 提升为 primary，下一首 armHead 才不会 arm 到已释放的旧处理器（第二首失效根因）。
                            val helperRf = object : androidx.media3.exoplayer.DefaultRenderersFactory(this@PlaybackService) {
                                override fun buildAudioSink(
                                    context: android.content.Context,
                                    enableFloatOutput: Boolean,
                                    enableAudioTrackPlaybackParams: Boolean
                                ): androidx.media3.exoplayer.audio.AudioSink {
                                    // 【v446b】helper 必须和主链一样挂 VocalSep —— 否则扶正成新主后
                                    // 人声/伴奏分离失效（用户反馈）。VocalSepManager 支持主副双实例
                                    // （attach 两次 + promoteSecondaryToPrimary 移除旧主），独立引擎不冲突。
                                    val vs = com.peace.nativeapp.vocalsep.VocalSeparationProcessor(
                                        com.peace.nativeapp.vocalsep.VocalSepManager.engineProvider(),
                                        onUnavailable = { reason ->
                                            PlaybackDiag.log("VOCAL", "helper vsep unavailable: $reason")
                                        },
                                        fallbackEngineProvider = com.peace.nativeapp.vocalsep.VocalSepManager.cpuFallbackProvider(),
                                        onHardwareFallback = { backend, reason ->
                                            com.peace.nativeapp.vocalsep.VocalSepManager.onHardwareFallback(backend, reason)
                                        },
                                    )
                                    com.peace.nativeapp.vocalsep.VocalSepManager.attach(vs)
                                    val hm = HeadMixProcessor()
                                    HeadMixRegistry.attach(hm)
                                    val fp = CrossfadeProcessor()
                                    FadeProcessorRegistry.attach(fp)
                                    return androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                                        .setAudioProcessors(arrayOf(vs, hm, fp, TenBandEqProcessor()))
                                        .setEnableFloatOutput(enableFloatOutput)
                                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                                        .build()
                                }
                            }
                            val hb = androidx.media3.exoplayer.ExoPlayer.Builder(this@PlaybackService, helperRf)
                            mediaSourceFactory?.let { hb.setMediaSourceFactory(it) }
                            val h = hb.build()
                            helperReady = false
                            helperEntryMs = startMs.coerceAtLeast(0L)
                            helperIndex = index
                            h.addListener(object : Player.Listener {
                                override fun onPlaybackStateChanged(state: Int) {
                                    val tag = when (state) {
                                        Player.STATE_IDLE -> "IDLE"
                                        Player.STATE_BUFFERING -> "BUFFERING"
                                        Player.STATE_READY -> "READY"
                                        Player.STATE_ENDED -> "ENDED"
                                        else -> "STATE_$state"
                                    }
                                    PlaybackDiag.log("AM", "helper state=$tag pos=${h.currentPosition}")
                                    helperReady = state == Player.STATE_READY
                                }
                                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                    helperReady = false
                                    PlaybackDiag.log("AM", "helper ERROR code=${error.errorCode} ${error.message}")
                                }
                                override fun onIsPlayingChanged(isPlaying: Boolean) {
                                    PlaybackDiag.log("AM", "helper isPlaying=$isPlaying pos=${h.currentPosition}")
                                }
                            })
                            h.repeatMode = Player.REPEAT_MODE_OFF
                            h.shuffleModeEnabled = false
                            // 【v451】helper 创建时就设好 audioAttributes（与主链一致）。
                            // 否则扶正时首次 setAudioAttributes 会让 Media3 重建 AudioTrack →
                            // 旧主已 release + 新主 sink 重建 = 280ms 数字静音空档（录屏音频铁证）。
                            applyAudioFocus(h)
                            // 静音连续播放：从 entry 起 playWhenReady=true + volume=0，缓冲真实推进、
                            // 时钟是真实音频时钟。过渡期绝不 pause/release（用户要求不切断），
                            // 只在 trigger 点静音 seek 回 entry 对齐，扶正时正好到 land 无缝续播。
                            h.setMediaItems(items, index, helperEntryMs)
                            h.volume = 0f
                            h.playWhenReady = true
                            h.prepare()
                            helperPlayer = h
                            PlaybackDiag.log("AM", "helper prepared(light, muted, playing) index=$index entry=$helperEntryMs")
                        } catch (t: Throwable) {
                            PlaybackDiag.log("AM", "prepareHelper fail: ${t.message}")
                            helperReady = false
                        }
                    }
                }
                override fun helperReady(): Boolean {
                    val h = helperPlayer ?: return false
                    return helperReady && h.playbackState == Player.STATE_READY
                }
                override fun promoteHelper() {
                    handler.post { promoteHelperInternal() }
                }
                override fun releaseHelper() {
                    handler.post { releaseHelperInternal("abort") }
                }
                /** trigger 点静音 seek helper 回 entry（听不到），与 head PCM 对齐。 */
                override fun realignHelper(startMs: Long) {
                    handler.post { realignHelperInternal(startMs) }
                }
                /** arm 时刻把 helper seek 到 entry 并静音持续播放（此后不 seek）。 */
                override fun startHelperContinuous(positionMs: Long) {
                    handler.post { startHelperContinuousInternal(positionMs) }
                }
                /** 文档 §6.4/§7 互补交接 ramp 的 host 实现。 */
                override fun startHandoffRamp(durationMs: Long) {
                    handler.post { startHandoffRampInternal(durationMs) }
                }

                override fun landOnNext(items: List<MediaItem>, nextIndex: Int, landMs: Long) {
                    auraLanding = true
                    PlayerController.landOnNextFromMix(nextIndex, landMs)
                    handler.postDelayed({ auraLanding = false }, 1500L)
                }
                override fun isUserSeeking(): Boolean = auraLanding
                override fun log(msg: String) { PlaybackDiag.log("AM", msg) }
            }).also { it.start() }
            PlaybackDiag.log("AM", "AuraMixManager installed (auramix-v95-port)")
        } catch (t: Throwable) {
            PlaybackDiag.log("AM", "setup failed: ${t.message}")
        }
    }

    /**
     * 共享结构分析（轻量优先）：先用网络 Range 快速解码拿前后奏点（切歌零阻塞），
     * 不支持 Range 的源会返回 null → 实时旁路检测兜底；同时后台低优先级把整首缓存到本地，
     * 供下一次命中后做精确分析（缓存增强，慢慢补上，绝不抢当前播放带宽）。
     */
    /**
     * 验证包采用固定窗口淡化（曲尾 cfgMs ↔ 下一首开头 cfgMs），不再做前后奏网络分析——
     * 那些分析既不准又占带宽拖慢切歌。保留空实现以兼容既有调用点。
     */
    private fun requestFadeStructure(currentIndex: Int) { /* no-op: 固定窗口 */ }

    /** 实时旁路已移除（无 TeeAudioProcessor），门控不再需要。 */
    private fun syncRealtimeGate() { /* no-op */ }

    /** 用与主播放器相同的配置构建一台 ExoPlayer（主、副共用，扶正后可复用）。 */
    private fun buildExoPlayer(): ExoPlayer {
        val b = if (renderersFactory != null) ExoPlayer.Builder(this, renderersFactory!!)
                else ExoPlayer.Builder(this)
        loadControlCompat?.let { b.setLoadControl(it) }
        mediaSourceFactory?.let { b.setMediaSourceFactory(it) }
        return b.build().apply {
            playWhenReady = false
            repeatMode = Player.REPEAT_MODE_ALL
            applyAudioFocus(this)
        }
    }

    /** 主播放器监听：wakeLock/焦点/EQ + 锁屏歌词 + 播完即停 + 切歌时重置 AI 分离与淡化。 */
    private fun createPrimaryListener(player: ExoPlayer) = object : Player.Listener {
        override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
            maybeRestoreLyricInfo()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            PlaybackDiag.log("PLAYER", "onIsPlayingChanged=$isPlaying idx=${player.currentMediaItemIndex}")
            if (isPlaying) acquireWakeLock() else releaseWakeLock()
            // 【v450】扶正窗口内短暂 isPlaying=false 是重绑假阳性，不弃焦点，避免焦点来回抖动。
            if (isPlaying) requestFocusIfNeeded()
            else if (android.os.SystemClock.elapsedRealtime() >= handoffGuardUntilMs) abandonFocusIfNeeded()
            if (isPlaying) {
                // 【v453】智能音效改走软件十段 EQ，不再 new 系统 Equalizer（切歌断流根因）。
                EqEngine.applyToSoftwareTenBand(com.peace.nativeapp.data.AppSettings.eqPreset)
            }
            // 实时能量追踪门控：只有主在播、且不在交叉淡化重叠段才计入
            if (player === basePlayer) syncRealtimeGate()
        }
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED && com.peace.nativeapp.data.AppSettings.sleepAfterSong) {
                player.pause()
                com.peace.nativeapp.data.AppSettings.sleepAfterSong = false
            }
        }
        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            // 对齐 Alive「跳过无法播放的曲目」：解析失败/源损坏不无限转圈，自动切下一首。
            // App 队列就绪时交给 PlayerController 重新解析并跳过坏源；否则让原生 player 自己 next。
            PlaybackDiag.log("PLAYER", "onPlayerError code=${error.errorCode}: ${error.message}")
            if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) {
                PlayerController.handlePlaybackError()
            } else {
                runCatching { player.seekToNext() }
            }
        }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // 换曲：重置 AI 分离引擎状态（不动开关），避免上一首的分离缓冲串到新歌
            try { com.peace.nativeapp.vocalsep.VocalSepManager.resetEngine() } catch (_: Throwable) {}
            // 重置实时尾奏检测，开始新歌能量累积。
            // 注意：切歌时【不】在这里触发整首下载分析——那会占满带宽拖慢正常切歌响应。
            // 结构分析只在预缓冲阶段（离曲尾还有一段距离）由 dual 控制器触发。
            val d = runCatching { player.duration }.getOrDefault(0L)
            com.peace.nativeapp.player.RealtimeEnergyTracker.resetSong(d)
            // 非自动过渡的切歌要中止交叉淡化
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                crossfade?.abort("transition_$reason")
                // 混音落地(landOnNext)引起的切歌，不能中止正在进行的 head 桥接交接
                if (!auraLanding && !dualPromoting) auraMix?.abort("transition_$reason")
            }
        }
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                crossfade?.abort("seek")
                // 混音落地 seek 引起的位移，不能中止 head 桥接交接
                if (!auraLanding && !dualPromoting) auraMix?.abort("seek")
                // 拖进度后能量时间轴变了，重置实时检测（保留时长）
                if (player === basePlayer) {
                    com.peace.nativeapp.player.RealtimeEnergyTracker.resetSong()
                    syncRealtimeGate()
                }
            }
        }
    }

    /** 把底层播放器包装成 ForwardingPlayer（扶正时对新主播放器复用同一套逻辑）。 */
    private fun wrapPlayer(real: ExoPlayer): VivoIslandPlayer =
        object : VivoIslandPlayer(real) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_PLAY_PAUSE)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .build()

            override fun isCommandAvailable(command: Int): Boolean = when (command) {
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_PREVIOUS -> true
                else -> super.isCommandAvailable(command)
            }

            override fun play() {
                logCmd("FWD play", "isPlaying=${basePlayer?.isPlaying} item=${basePlayer?.currentMediaItemIndex}")
                super.play()
            }
            override fun pause() {
                logCmd("FWD pause", "isPlaying=${basePlayer?.isPlaying}")
                super.pause()
            }
            override fun seekToNextMediaItem() {
                logCmd("FWD next(mediaItem)", "queue=${PlayerController.queue.value.size} ctr=${PlayerController.hasController()}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.next() else super.seekToNextMediaItem()
            }
            override fun seekToNext() {
                logCmd("FWD next", "queue=${PlayerController.queue.value.size} ctr=${PlayerController.hasController()}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.next() else super.seekToNext()
            }
            override fun seekToPreviousMediaItem() {
                logCmd("FWD prev(mediaItem)", "queue=${PlayerController.queue.value.size} ctr=${PlayerController.hasController()}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.prev() else super.seekToPreviousMediaItem()
            }
            override fun seekToPrevious() {
                logCmd("FWD prev", "queue=${PlayerController.queue.value.size} ctr=${PlayerController.hasController()}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.prev() else super.seekToPrevious()
            }
        }

    /**
     * 【文档 §7】trigger 点把静音 helper 拉回 entry 对齐 —— 但只 seek、不 pause。
     * 用户听不到这次 seek（helper volume=0），重叠期的声音完全由主处理器 head PCM
     * 逐样本混入产生（连续、不切断）。helper 从 entry 静音连续播放 overlap 时长后
     * 正好到 land（下一首首句），此刻扶正即可无缝续播。
     */
    /**
     * 【文档 §6.4/§7】互补交接 ramp：主处理器输出 gate 1→0（按帧），helper volume 0→1（墙钟）。
     * 两者从 land 播同一首 B、同一位置，相加恒为 1 → 消除硬切卡顿、渐入渐出明显平滑。
     */
    private fun startHandoffRampInternal(durationMs: Long) {
        val h = helperPlayer ?: return
        // ① 主处理器 gate 先置满（1），helper 从 land 解除暂停、音量从 0 起播
        HeadMixRegistry.primary()?.setHandoffGateGain(1f)
        runCatching { h.volume = 0f }
        runCatching { h.playWhenReady = true }
        runCatching { h.play() }
        val start = android.os.SystemClock.elapsedRealtime()
        val ramp = object : Runnable {
            override fun run() {
                if (helperPlayer !== h) return
                val f = ((android.os.SystemClock.elapsedRealtime() - start).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                // 【v446】S 曲线(smoothstep)：两头慢、中间快，渐入渐出更温柔；
                // gate=1-sf 与 helper=sf 严格互补（同一个 f），相加恒为 1，无响度跳变。
                val sf = f * f * (3f - 2f)
                runCatching { HeadMixRegistry.primary()?.setHandoffGateGain(1f - sf) }
                runCatching { h.volume = sf }
                if (f < 1f) handler.postDelayed(this, 16L)
                else {
                    runCatching { HeadMixRegistry.primary()?.setHandoffGateGain(0f) }
                    runCatching { h.volume = 1f }
                    PlaybackDiag.log("AM", "helper ramp end vol=1 (gate 1→0 done)")
                }
            }
        }
        handler.post(ramp)
        PlaybackDiag.log("AM", "handoff ramp internal begin dur=$durationMs helperPos=${h.currentPosition}")
    }

    /**
     * 【v447】arm 时刻把 helper seek 到 entry 并静音【持续播放】，从重叠开始一路播到 land，
     * 交接点不再 seek —— 第二首全程连续、不定位。head 桥接段负责覆盖 seek 缓冲期。
     */
    private fun startHelperContinuousInternal(positionMs: Long) {
        val h = helperPlayer ?: return
        helperEntryMs = positionMs.coerceAtLeast(0L)
        helperIndex = h.currentMediaItemIndex.coerceAtLeast(0)
        runCatching { h.seekTo(helperIndex, helperEntryMs) }
        runCatching { h.volume = 0f }
        runCatching { h.playWhenReady = true }
        runCatching { h.play() }
        PlaybackDiag.log("AM", "helper START continuous seek=$helperEntryMs (no more seek until promote)")
    }

    private fun realignHelperInternal(startMs: Long) {
        val h = helperPlayer ?: return
        helperEntryMs = startMs.coerceAtLeast(0L)
        helperIndex = h.currentMediaItemIndex.coerceAtLeast(0)
        runCatching { h.seekTo(helperIndex, helperEntryMs) }
        runCatching { h.volume = 0f }
        // 【v443】seek 到 land 后【暂停】，不让 helper 继续推进越过 land。
        // 之前保持播放态，从 align 到扶正这 250ms helper 走到 land+677ms，
        // 切换点新歌开头被跳过约一秒 →「进度少一秒」。暂停态仍会缓冲到 READY（轻量链），
        // 扶正时再 play，从 land 精确开始；head 桥接段覆盖这段缓冲期的声音。
        runCatching { h.playWhenReady = false }
        PlaybackDiag.log("AM", "helper realign(seek land, PAUSE) idx=$helperIndex land=$helperEntryMs")
    }

    /** 【文档 §7】把静音预缓冲好的 helper 扶正为新主：恢复音量→续播→稳定代理 swap→重绑 UI。 */
    private fun promoteHelperInternal() {
        val h = helperPlayer
        if (h == null) { PlaybackDiag.log("AM", "promoteHelper: no helper"); return }
        // 停止音量交叉 ramp，避免继续操作即将释放的旧主播放器。
        xfadeRunnable?.let { handler.removeCallbacks(it) }
        xfadeRunnable = null
        xfadeProgress = 0f
        // 【v443】helper 已在 align 阶段精确停在 land 并缓冲 READY，这里直接满音量 +
        // 播放即可，从 land 精确续播，新歌开头一秒不丢。绝不再 seek（会重新 BUFFERING 卡顿）。
        runCatching { h.volume = 1f }
        runCatching { h.playWhenReady = true }
        runCatching { h.play() }
        try {
            promoteSecondary(h) // 稳定代理 swap：session/UI/通知/焦点全部跟随，不 seek。
            helperPlayer = null  // 所有权移交 basePlayer，避免 onDestroy 重复释放
            helperReady = false
            // 扶正后 UI 的 MediaController 会自动跟随 session 的新 player；
            // 补一次轮询同步，确保进度条/播放态立刻刷新、可拖动（修复"自动播放后拖不动"）。
            PlayerController.resyncAfterPromote(h.currentMediaItemIndex)
            // 文档 §7：扶正后新主要一直保持播放，进度才连续、不卡一下。
            // 多次延迟确认：MediaController 异步重绑期间可能被短暂置暂停，兜底重新 play。
            handler.postDelayed({
                if (!h.isPlaying) {
                    PlaybackDiag.log("AM", "helper re-play after promote +160 state=${h.playbackState}")
                    runCatching { h.playWhenReady = true }
                    runCatching { h.play() }
                }
            }, 160L)
            handler.postDelayed({
                if (!h.isPlaying) {
                    PlaybackDiag.log("AM", "helper re-play after promote +480 state=${h.playbackState}")
                    runCatching { h.playWhenReady = true }
                    runCatching { h.play() }
                }
                PlayerController.resyncAfterPromote(h.currentMediaItemIndex)
            }, 480L)
            PlaybackDiag.log("AM", "helper PROMOTED idx=${h.currentMediaItemIndex} pos=${h.currentPosition}")
        } catch (t: Throwable) {
            PlaybackDiag.log("AM", "promoteHelper fail: ${t.message}")
        }
    }

    /** 释放未交接的 helper（abort / 重建时），连同其注册的处理器的副实例。 */
    private fun releaseHelperInternal(reason: String) {
        val h = helperPlayer ?: return
        xfadeRunnable?.let { handler.removeCallbacks(it) }
        xfadeRunnable = null
        xfadeProgress = 0f
        // abort 时把旧主音量恢复，避免 ramp 中途被打断导致主曲静音。
        runCatching { basePlayer?.volume = 1f }
        helperPlayer = null
        helperReady = false
        runCatching { h.playWhenReady = false }
        runCatching { h.stop() }
        runCatching { h.release() }
        try { FadeProcessorRegistry.releaseSecondary() } catch (_: Throwable) {}
        try { HeadMixRegistry.releaseLast() } catch (_: Throwable) {}
        // 【v446b】abort 时清副 VocalSep 注册（helper 挂了 VocalSep），避免注册泄漏
        try { com.peace.nativeapp.vocalsep.VocalSepManager.releaseLastSecondary() } catch (_: Throwable) {}
        PlaybackDiag.log("AM", "helper released ($reason)")
    }

    /**
     * 扶正：副播放器（仍在发声）就地成为新主播放器。会话重绑后 UI/通知/蓝牙命令全部跟随它，
     * 无需 seek、不换音源，接缝处无静音。契约：setPlayer 之前的步骤失败要抛出。
     */
    private fun promoteSecondary(newPrimary: ExoPlayer) {
        val old = basePlayer ?: return
        val s = session ?: return
        dualPromoting = true
        // 【v450】扶正开始设 700ms 保护窗：覆盖 setPlayer 重绑 + UI 刷新，期间忽略假阳性 pause/弃焦。
        handoffGuardUntilMs = android.os.SystemClock.elapsedRealtime() + 700L
        // ① 摘旧主播放器监听
        primaryListener?.let { old.removeListener(it) }
        // ② 副播放器以主身份接管音量/焦点
        runCatching { newPrimary.volume = 1f }
        // 【v451】不在这里 setAudioAttributes：helper 创建时已设好同款属性，扶正时再设会让
        // Media3 重建 AudioTrack → 280ms 静音。焦点由 onIsPlayingChanged 手动管理，无需在此处理。
        // ③ 重建会话外壳（不可回退点）；监听要捕获新 player 引用，
        //    否则 wakeLock/EQ/焦点会作用在已释放的旧 player 上
        val newForwarding = wrapPlayer(newPrimary)
        primaryListener = createPrimaryListener(newPrimary).also { newPrimary.addListener(it) }
        s.setPlayer(newForwarding)
        player = newForwarding
        islandPlayer = newForwarding
        basePlayer = newPrimary
        // ④ 人声分离处理器身份搬迁（不清引擎状态，保持正在淡入新曲的分离效果）
        try { com.peace.nativeapp.vocalsep.VocalSepManager.promoteSecondaryToPrimary() } catch (_: Throwable) {}
        // ④b 淡化处理器身份搬迁：注销旧主实例，副处理器成为新主（保持满增益直通）
        try { com.peace.nativeapp.player.FadeProcessorRegistry.promoteSecondaryToPrimary() } catch (_: Throwable) {}
        // ④c head mix 处理器身份搬迁：注销旧主实例，helper 处理器成为新主。
        //    否则扶正后 HeadMixRegistry.primary() 仍指向旧主已释放的处理器，clearHead 失效。
        try { com.peace.nativeapp.player.HeadMixRegistry.promoteSecondaryToPrimary() } catch (_: Throwable) {}
        // ⑤ 释放旧主播放器【v450】release 前先把旧主音量归零，杜绝 gate 复位/残留导致
        //    A 尾奏在扶正窗口冒出来与 helper(B) 叠加（破音/卡顿的双保险）。
        runCatching { old.volume = 0f }
        runCatching { old.stop() }
        runCatching { old.release() }
        // ⑥ 扶正完成，重置结构索引（下一首要重新分析）
        structIndex = androidx.media3.common.C.INDEX_UNSET
        structMixOutMs = null
        structNextIntroEndMs = null
        structFadeEnv = null
        android.os.Handler(android.os.Looper.getMainLooper()).post { dualPromoting = false }
        scheduleIslandSync(80L)
        PlaybackDiag.log("DUAL", "PROMOTED newIdx=${newPrimary.currentMediaItemIndex}")
    }

    /** vivo 原子岛：合并短时间内的收藏/循环/元数据变更，统一刷新 MediaItem 后强制广播快照。 */
    private fun scheduleIslandSync(delayMs: Long = 30L) {
        handler.removeCallbacks(islandSyncRunnable)
        if (delayMs <= 0L) handler.post(islandSyncRunnable) else handler.postDelayed(islandSyncRunnable, delayMs)
    }

    private fun performIslandSync() {
        val p = player ?: return
        val index = p.currentMediaItemIndex
        val item = p.currentMediaItem
        if (item == null || index == C.INDEX_UNSET || index !in 0 until p.mediaItemCount) return
        val song = PlayerController.queue.value.getOrNull(index) ?: return
        val loop = VivoIslandProtocol.vivoLoopMode(
            PlayerController.playMode.value,
            PlayerController.shuffle.value,
        )
        val favorite = VivoIslandBridge.isFavorite(song)
        val metadata = item.mediaMetadata
        val ext = Bundle(metadata.extras ?: Bundle()).apply {
            putLong(VivoIslandProtocol.SUPPORT_EVENT_KEY, VivoIslandProtocol.SUPPORT_EVENT)
            putLong(VivoIslandProtocol.LOOP_MODE_KEY, loop.toLong())
        }
        val changed = (metadata.overallRating as? HeartRating)?.isHeart != favorite ||
            metadata.extras?.getLong(VivoIslandProtocol.SUPPORT_EVENT_KEY, -1L) != VivoIslandProtocol.SUPPORT_EVENT ||
            metadata.extras?.getLong(VivoIslandProtocol.LOOP_MODE_KEY, -1L) != loop.toLong()
        if (changed) {
            val updatedMetadata = metadata.buildUpon()
                .setOverallRating(HeartRating(favorite))
                // MediaMetadata.equals compares extras only by nullness. Vary a field that is
                // actually compared so a LOOP_MODE change produces a real metadata event.
                .setWriter("aliveisland-loop:$loop")
                .setExtras(ext)
                .build()
            runCatching { p.replaceMediaItem(index, item.buildUpon().setMediaMetadata(updatedMetadata).build()) }
                .onFailure { PlaybackDiag.log("ISLAND", "metadata update failed: $it") }
        }
        PlaybackDiag.log("ISLAND", "sync index=$index fav=$favorite loop=$loop changed=$changed")
        // PlayerWrapper 有时只更新 timeline 快照而不发 metadata 回调，延迟主动回放一次。
        handler.postDelayed({ islandPlayer?.announceCurrentState() }, 100L)
    }

    private fun applyVivoIslandLoopMode(vivoMode: Int) {
        when (vivoMode) {
            VivoIslandProtocol.LOOP_SINGLE -> {
                PlayerController.setShuffle(false)
                PlayerController.setPlayMode(0)
            }
            VivoIslandProtocol.LOOP_RANDOM -> {
                PlayerController.setPlayMode(1)
                PlayerController.setShuffle(true)
            }
            else -> {
                PlayerController.setShuffle(false)
                PlayerController.setPlayMode(1)
            }
        }
        scheduleIslandSync(0L)
        PlaybackDiag.log("ISLAND", "loop applied vivo=$vivoMode pm=${PlayerController.playMode.value} shuffle=${PlayerController.shuffle.value}")
    }

    private fun applyVivoIslandLyrics() {
        val activeSession = session ?: return
        val trackId = VivoIslandLyrics.mediaId.orEmpty()
        val lrc = VivoIslandLyrics.lrc
        val extras = Bundle().apply {
            putString("vivomusicmix.meida.extra.key.action", "vivomusicmix.extra.lrc_change")
            putString("vivomusicmix.extra.key.meidia_id", trackId)
            putString("vivomusicmix.extra.key.lyric", lrc)
        }
        runCatching { activeSession.setSessionExtras(extras) }
            .onFailure { PlaybackDiag.log("ISLAND", "publish lyrics failed: $it") }
        PlaybackDiag.log("ISLAND", "lyrics id=$trackId chars=${lrc.length}")
    }

    private fun logCmd(action: String, detail: String) {
        val line = "$action $detail"
        android.util.Log.d("PlaybackCmd", line)
        PlaybackDiag.log("FWD", line)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        PlaybackDiag.log("CONNECT", "onGetSession from=${controllerInfo.packageName} uid=${controllerInfo.uid} trusted=${controllerInfo.isTrusted}")
        return session
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Peace Music"
                val artist = intent.getStringExtra(EXTRA_ARTIST) ?: ""
                val artUrl = intent.getStringExtra(EXTRA_COVER) ?: ""
                val mediaItem = MediaItem.Builder()
                    .setUri(url)
                    .setMediaMetadata(
                        androidx.media3.common.MediaMetadata.Builder()
                            .setTitle(title)
                            .setArtist(artist)
                            .setArtworkUri(if (artUrl.isNotEmpty()) android.net.Uri.parse(artUrl) else null)
                            .build()
                    )
                    .build()
                realPlayer()?.apply {
                    setMediaItem(mediaItem)
                    prepare()
                    playWhenReady = true
                }
            }
            ACTION_STOP -> {
                realPlayer()?.stop()
                stopSelf()
            }
            ACTION_EQ -> {
                val preset = intent.getStringExtra(EXTRA_PRESET) ?: "off"
                com.peace.nativeapp.data.AppSettings.eqPreset = preset
                // 【v453】改走软件十段 EQ，不重建系统 AudioEffect，避免与处理器链冲突断流。
                EqEngine.applyToSoftwareTenBand(preset)
            }
            ACTION_AUDIO_FOCUS -> {
                if (com.peace.nativeapp.data.AppSettings.allowMultiAudio) {
                    abandonFocusIfNeeded()
                } else if (player?.isPlaying == true) {
                    requestFocusIfNeeded()
                }
            }
            // 【v402 预缓存】App 侧解析好相邻曲 URL 后发来，后台提前下载到磁盘缓存
            ACTION_PRELOAD -> {
                val urls = intent.getStringArrayExtra(EXTRA_PRELOAD_URLS)
                if (!urls.isNullOrEmpty()) {
                    urls.forEach { AudioCache.preload(it) }
                }
            }
            ACTION_LYRIC_INFO -> {
                // ColorOS 锁屏逐字歌词正道：接收完整时间轴 JSON，发布到平台 metadata。
                val json = intent.getStringExtra(EXTRA_LYRIC_JSON) ?: ""
                val track = intent.getStringExtra(EXTRA_LYRIC_TRACK) ?: ""
                if (json.isNotBlank()) publishLyricInfo(json, track)
                else clearLyricInfo()
            }
            // 旧版逐行写 title 方式：仅作为非 ColorOS 机型的兜底（默认不再推送）
            ACTION_LYRIC -> {
                val line = intent.getStringExtra(EXTRA_LYRIC_LINE) ?: ""
                val origTitle = intent.getStringExtra(EXTRA_TITLE) ?: ""
                val origArtist = intent.getStringExtra(EXTRA_ARTIST) ?: ""
                val cover = intent.getStringExtra(EXTRA_COVER) ?: ""
                basePlayer?.let { updateLockScreenLyric(it, line, origTitle, origArtist, cover) }
            }
            // 【v5】通知栏三个按钮的显式 action：点一下直接执行，绕开系统媒体面板协议
            ACTION_PLAYPAUSE -> {
                PlaybackDiag.log("NOTIF", "ACTION_PLAYPAUSE isPlaying=${basePlayer?.isPlaying}")
                if (basePlayer?.isPlaying == true) player?.pause() else player?.play()
            }
            ACTION_NEXT -> {
                PlaybackDiag.log("NOTIF", "ACTION_NEXT ctr=${PlayerController.hasController()} q=${PlayerController.queue.value.size}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.next()
                else player?.seekToNext()
            }
            ACTION_PREV -> {
                PlaybackDiag.log("NOTIF", "ACTION_PREV ctr=${PlayerController.hasController()} q=${PlayerController.queue.value.size}")
                if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) PlayerController.prev()
                else player?.seekToPrevious()
            }
            // 【测试】立即触发一次交叉淡化，用于验证双播放器链路是否接通
            ACTION_TEST_CROSSFADE -> {
                PlaybackDiag.log("XFADE", "ACTION_TEST_CROSSFADE received")
                crossfade?.testNow()
            }
        }
        return START_STICKY
    }

    private fun realPlayer(): ExoPlayer? = basePlayer

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val pm = getSystemService(POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PEACE::Playback")
                ?.apply { setReferenceCounted(false) }
        }
        try { wakeLock?.takeIf { !it.isHeld }?.acquire() } catch (e: Exception) {}
    }
    private fun releaseWakeLock() {
        try { wakeLock?.takeIf { it.isHeld }?.release() } catch (e: Exception) {}
    }

    /**
     * ColorOS 锁屏逐字歌词：发布 lyricInfo 到平台 MediaSession metadata。
     * @param track 当前曲目身份 "title|artist"，用于宿主替换 metadata 后判定是否同曲补回
     */
    private fun publishLyricInfo(json: String, track: String) {
        cachedLyricJson = json
        cachedLyricTrack = track
        val s = session ?: return
        val ok = androidx.media3.session.PlatformLyricsAccess.publish(s, json)
        PlaybackDiag.log("LYRICINFO", "publish track=$track ok=$ok len=${json.length}")
    }

    /** 清除 lyricInfo（切歌/无歌词/关闭锁屏歌词），恢复干净宿主 metadata */
    private fun clearLyricInfo() {
        if (cachedLyricJson == null && cachedLyricTrack == null) return
        cachedLyricJson = null
        cachedLyricTrack = null
        val s = session ?: return
        val ok = androidx.media3.session.PlatformLyricsAccess.clear(s)
        PlaybackDiag.log("LYRICINFO", "clear ok=$ok")
    }

    /**
     * 宿主（切歌/URL 替换/音质切换）重建 metadata 会丢掉 lyricInfo。
     * 当发现平台 metadata 已无 lyricInfo、且缓存 JSON 仍属于当前曲目时补回。
     * 若当前曲目身份已变（旧歌词），则清掉缓存，不把旧歌词贴到新歌上。
     */
    private fun maybeRestoreLyricInfo() {
        val json = cachedLyricJson ?: return
        val s = session ?: return
        if (androidx.media3.session.PlatformLyricsAccess.hasLyricInfo(s)) return
        val p = basePlayer ?: return
        val item = p.currentMediaItem ?: return
        val curTrack = "${item.mediaMetadata.title ?: ""}|${item.mediaMetadata.artist ?: ""}"
        if (curTrack == cachedLyricTrack) {
            val ok = androidx.media3.session.PlatformLyricsAccess.publish(s, json)
            PlaybackDiag.log("LYRICINFO", "restore ok=$ok track=$curTrack")
        } else {
            // 曲目已变，旧歌词作废
            cachedLyricJson = null
            cachedLyricTrack = null
            androidx.media3.session.PlatformLyricsAccess.clear(s)
            PlaybackDiag.log("LYRICINFO", "drop stale lyric, track changed: $curTrack")
        }
    }

    /** 锁屏歌词：动态改写当前 MediaItem 的 metadata.title 为歌词行 */
    private fun updateLockScreenLyric(p: ExoPlayer, line: String, origTitle: String, origArtist: String, cover: String) {
        val idx = p.currentMediaItemIndex
        val item = p.currentMediaItem ?: return
        val title = if (line.isNotBlank()) line else origTitle
        val artist = if (line.isNotBlank() && origTitle.isNotBlank())
            listOf(origArtist, origTitle).filter { it.isNotBlank() }.joinToString(" - ")
        else origArtist
        val mb = item.mediaMetadata.buildUpon().setTitle(title).setArtist(artist)
        if (cover.isNotBlank()) mb.setArtworkUri(android.net.Uri.parse(cover))
        try {
            p.replaceMediaItem(idx, item.buildUpon().setMediaMetadata(mb.build()).build())
        } catch (e: Exception) {}
    }

    private fun applyAudioFocus(p: ExoPlayer) {
        val attr = androidx.media3.common.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        p.setAudioAttributes(attr, false)
    }

    private fun requestFocusIfNeeded() {
        if (com.peace.nativeapp.data.AppSettings.allowMultiAudio) return
        if (focusGranted) return
        if (audioManager == null) audioManager = getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
        val am = audioManager ?: return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            if (focusRequest == null) {
                focusRequest = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
            }
            focusGranted = am.requestAudioFocus(focusRequest!!) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            focusGranted = am.requestAudioFocus(
                focusListener,
                android.media.AudioManager.STREAM_MUSIC,
                android.media.AudioManager.AUDIOFOCUS_GAIN
            ) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonFocusIfNeeded() {
        if (!focusGranted) return
        val am = audioManager ?: return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(focusListener)
        }
        focusGranted = false
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        player?.let { if (!it.isPlaying) stopSelf() }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        handler.removeCallbacks(islandSyncRunnable)
        VivoIslandLyrics.update(null, null)
        releaseWakeLock()
        abandonFocusIfNeeded()
        clearLyricInfo()
        crossfade?.release()
        crossfade = null
        auraMix?.release()
        auraMix = null
        releaseHelperInternal("destroy")
        fadeScope.cancel()
        com.peace.nativeapp.player.FadeProcessorRegistry.clearAll()
        com.peace.nativeapp.player.HeadMixRegistry.clearAll()
        EqEngine.release()
        runCatching { selfController?.release() }
        selfController = null
        session?.release()
        player?.release()
        basePlayer?.release()
        session = null
        player = null
        islandPlayer = null
        basePlayer = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instance: PlaybackService? = null

        /** 收藏/循环/曲库变化后由任意线程调用；内部 post 到主线程合并处理。 */
        fun requestIslandSync() {
            instance?.scheduleIslandSync()
        }

        /** 歌词加载/切歌时由 PlayerController 调用：先更新进程内快照，再推送到 vivo 会话 extras。 */
        fun updateVivoIslandLyrics(mediaId: String?, lines: List<com.peace.nativeapp.data.LyricLine>?) {
            VivoIslandLyrics.update(mediaId, lines)
            instance?.applyVivoIslandLyrics()
        }

        const val ACTION_OPEN_PLAYER = "com.peace.nativeapp.OPEN_PLAYER"
        const val ACTION_PLAY = "play"
        const val ACTION_STOP = "stop"
        const val ACTION_EQ = "eq"
        const val ACTION_AUDIO_FOCUS = "audio_focus"
        const val ACTION_LYRIC = "lyric"
        const val ACTION_LYRIC_INFO = "lyric_info"
        const val ACTION_PLAYPAUSE = "notif_playpause"
        const val ACTION_NEXT = "notif_next"
        const val ACTION_PREV = "notif_prev"
        const val ACTION_PRELOAD = "preload"
        const val ACTION_TEST_CROSSFADE = "test_crossfade"
        const val EXTRA_PRELOAD_URLS = "preload_urls"
        const val EXTRA_LYRIC_LINE = "lyric_line"
        const val EXTRA_LYRIC_JSON = "lyric_json"
        const val EXTRA_LYRIC_TRACK = "lyric_track"
        const val EXTRA_PRESET = "preset"
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_COVER = "cover"
    }
}
