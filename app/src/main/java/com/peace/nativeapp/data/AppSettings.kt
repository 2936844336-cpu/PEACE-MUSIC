package com.peace.nativeapp.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf

/** 全局设置（SharedPreferences 持久化）——对齐网页端设置项 */
object AppSettings {
    private var sp: SharedPreferences? = null
    private var appContext: Context? = null

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        sp = ctx.applicationContext.getSharedPreferences("peace_settings", Context.MODE_PRIVATE)
        eqPresetState.value = getStr("eq_preset", "原音")
        flowBackgroundState.value = get("flow_background", true)
    }

    /** 懒初始化兜底：任何入口（Service/Receiver/通知栏）先于 Activity 读设置时也能拿到真实值。 */
    private fun ensureInit() {
        if (sp != null) return
        val c = appContext ?: return
        sp = c.getSharedPreferences("peace_settings", Context.MODE_PRIVATE)
    }
    private fun get(key: String, def: Boolean): Boolean {
        ensureInit()
        return sp?.getBoolean(key, def) ?: def
    }
    private fun getStr(key: String, def: String): String {
        ensureInit()
        return sp?.getString(key, def) ?: def
    }
    private fun put(key: String, value: Boolean) {
        ensureInit()
        sp?.edit()?.putBoolean(key, value)?.apply()
    }
    private fun putStr(key: String, value: String) {
        ensureInit()
        sp?.edit()?.putString(key, value)?.apply()
    }

    // 字体：false=苹方(内置,默认)，true=系统默认(OPPO Sans 等)
    var useSystemFont: Boolean
        get() = get("use_system_font", false)
        set(v) = put("use_system_font", v)

    // 液态玻璃效果：开=液态玻璃(折射)，关=磨砂
    var liquidGlass: Boolean
        get() = get("liquid_glass", true)
        set(v) = put("liquid_glass", v)

    // 播放页流光动态背景：开=Apple 流光，关=静态渐变（State 供播放页实时联动）
    val flowBackgroundState = mutableStateOf(get("flow_background", true))
    var flowBackground: Boolean
        get() = flowBackgroundState.value
        set(v) { put("flow_background", v); flowBackgroundState.value = v }

    // 外观模式：跟随系统 / 深色 / 浅色
    var themeMode: String
        get() = getStr("theme_mode", "跟随系统")
        set(v) = putStr("theme_mode", v)

    var qualityBadge: Boolean
        get() = get("quality_badge", true)
        set(v) = put("quality_badge", v)

    // 显示音质检测器（实时检测徽标）：关闭后只显示档位胶囊(带无损波浪图标、居中)，开启则档位+检测一起显示(隐藏图标)
    var showQualityDetector: Boolean
        get() = get("show_quality_detector", false)
        set(v) = put("show_quality_detector", v)

    var mobileDownload: Boolean
        get() = get("mobile_download", true)
        set(v) = put("mobile_download", v)

    // 自定义下载目录（SAF tree URI）；为空则用默认 Download/PEACE-Music
    var downloadDirUri: String
        get() = getStr("download_dir_uri", "")
        set(v) = putStr("download_dir_uri", v)
    var downloadDirName: String
        get() = getStr("download_dir_name", "")
        set(v) = putStr("download_dir_name", v)

    var autoPlay: Boolean
        get() = get("auto_play", false)
        set(v) = put("auto_play", v)

    // 点击振动反馈（对齐 SP）
    var haptics: Boolean
        get() = get("haptics", true)
        set(v) = put("haptics", v)

    var defaultQuality: String
        get() = getStr("default_quality", "高解析无损")
        set(v) = putStr("default_quality", v)

    // 默认音质档位 key（全平台通用）：分别设置 WLAN / 移动数据下自动采用的档位。
    var defaultQualityWifi: String
        get() = getStr("default_quality_wifi", "lossless")
        set(v) = putStr("default_quality_wifi", v)
    var defaultQualityMobile: String
        get() = getStr("default_quality_mobile", "lossless")
        set(v) = putStr("default_quality_mobile", v)

    /** 按当前网络应用默认音质档位：返回本次采用的档位 key。 */
    fun applyDefaultQualityByNetwork(): String {
        val ctx = appContext
        val key = if (ctx != null && !NetworkUtil.isWifi(ctx)) defaultQualityMobile else defaultQualityWifi
        currentQualityLevel = key
        return key
    }

    // 当前播放音质档位（level）：切换后请求服务器用此档位重新解析播放地址
    // ncm: standard/exhigh/lossless/hires/luxury/atmos/jymaster
    // qq:  128/320/flac/hires/atmos/jymaster
    var currentQualityLevel: String
        get() = getStr("current_quality_level", "lossless")
        set(v) = putStr("current_quality_level", v)

    // 歌词字号（sp）：三点菜单「歌词字号」调节，作用于全屏歌词
    var lyricSize: Int
        get() = getInt("lyric_size", 25)
        set(v) = putInt("lyric_size", v)

    // 歌词音译（日语罗马音/粤拼/韩语罗马音）：可观察状态 + 持久化，默认开启。
    // 用 v2 key 让老版本用户也迁移到"默认开"，与 SP「显示音译/罗马音」开关默认一致。
    val showPhoneticState = mutableStateOf(get("show_phonetic_v2", true))
    var showPhonetic: Boolean
        get() = get("show_phonetic_v2", true)
        set(v) { put("show_phonetic_v2", v); showPhoneticState.value = v }

    // 歌词翻译：可观察状态 + 持久化，默认开启
    val showTranslationState = mutableStateOf(get("show_translation", true))
    var showTranslation: Boolean
        get() = get("show_translation", true)
        set(v) { put("show_translation", v); showTranslationState.value = v }

    // 假名注音（日语汉字上方平假名，对齐倾听）：可观察状态 + 持久化，默认关闭。
    // 数据来自服务端 kuromoji 生成的词级 ruby，填进歌词库原生 phonetic 通道渲染。
    val showFuriganaState = mutableStateOf(get("show_furigana", false))
    var showFurigana: Boolean
        get() = get("show_furigana", false)
        set(v) { put("show_furigana", v); showFuriganaState.value = v }

    // 强制云端音源罗马音：开启后只用服务器 QQ 逐音节音译，完全废弃本地假名转换
    // （本地转换读音不标准：汉字依赖小词典、标点原样残留）。默认关闭，用户可在设置中开启。
    var forceCloudRomaji: Boolean
        get() = get("force_cloud_romaji", false)
        set(v) = put("force_cloud_romaji", v)

    // 播放倍速
    var playbackSpeed: Float
        get() = getFloat("playback_speed", 1.0f)
        set(v) = putFloat("playback_speed", v)

    // 循环模式（与随机/自动续播解耦）：0 单曲循环 / 1 列表循环
    // 随机、自动续播是独立开关，可同时开启——三者不再互斥（原 playMode 2=随机 3=无限已拆分）
    var playMode: Int
        get() = getInt("play_mode", 1).coerceIn(0, 1) // 兼容旧值 2/3：旧随机→列表循环，旧无限→列表循环
        set(v) = putInt("play_mode", v.coerceIn(0, 1))

    // 随机播放：独立开关，可与自动续播共存
    var shuffleEnabled: Boolean
        get() = get("shuffle_enabled", false)
        set(v) = put("shuffle_enabled", v)

    // 自动续播（播到队尾自动补相似歌曲）：独立开关，可再次点击取消
    var autoContinue: Boolean
        get() = get("auto_continue", false)
        set(v) = put("auto_continue", v)

    // 搜索页上次使用的搜索引擎（下次进入仍用这个），默认网易云
    var searchPlatform: String
        get() = getStr("search_platform", "ncm")
        set(v) = putStr("search_platform", v)

    // 首页平台：ncm=网易云 / kugou=酷狗概念版（设置里切换，默认网易云）。
    // 首页数据源按此过滤：网易云显示 ncm 内容，酷狗显示本机 so 取到的酷狗内容。
    val homePlatformState = mutableStateOf(getStr("home_platform", "ncm"))
    var homePlatform: String
        get() = getStr("home_platform", "ncm")
        set(v) { putStr("home_platform", v); homePlatformState.value = v }

    // 最近搜索歌曲（对齐网页 pm_search_songs_v2）：存 JSON 数组，点击/搜索过的歌曲
    var recentSearchSongs: String
        get() = getStr("recent_search_songs_v2", "[]")
        set(v) = putStr("recent_search_songs_v2", v)

    // 上次播放的歌曲（JSON）：App 重启后恢复迷你播放器显示，不自动出声。
    var lastSongJson: String
        get() = getStr("last_song_json", "")
        set(v) = putStr("last_song_json", v)

    // 是否已完成首次启动引导（欢迎/功能介绍/协议）
    var onboardingDone: Boolean
        get() = get("onboarding_done", false)
        set(v) = put("onboarding_done", v)

    // 账号资料缓存（头像/昵称/用户名）：进入设置页先用缓存显示，避免每次重新加载闪一下。
    // 只有编辑资料成功或登录后刷新到新值时才更新。
    var meAvatar: String
        get() = getStr("me_avatar", "")
        set(v) = putStr("me_avatar", v)
    var meNickname: String
        get() = getStr("me_nickname", "")
        set(v) = putStr("me_nickname", v)
    var meUsername: String
        get() = getStr("me_username", "")
        set(v) = putStr("me_username", v)

    // 音效 EQ 预设（OPPO Enco X4 EQ Pro，"原音" = 关闭）
    /** EQ 预设的可观察状态（供 Compose 菜单实时显示；setter 自动同步）。 */
    val eqPresetState = mutableStateOf(getStr("eq_preset", "原音"))

    var eqPreset: String
        get() = getStr("eq_preset", "原音")
        set(v) { putStr("eq_preset", v); eqPresetState.value = v }

    // 智能音效：按当前歌曲曲风自动匹配 EQ（默认开）
    var smartEq: Boolean
        get() = get("smart_eq", true)
        set(v) = put("smart_eq", v)

    // 定时：播完当前歌曲后暂停
    var sleepAfterSong: Boolean
        get() = get("sleep_after_song", false)
        set(v) = put("sleep_after_song", v)

    // 允许与其他应用同时播放：默认关闭（独占音频焦点，其他音乐App播时本App暂停）
    var allowMultiAudio: Boolean
        get() = get("allow_multi_audio", false)
        set(v) = put("allow_multi_audio", v)

    // 锁屏歌词（MediaSession metadata 方案：把当前歌词行写进 title，系统锁屏/灵动岛显示）
    var lockScreenLyric: Boolean
        get() = get("lock_screen_lyric", false)
        set(v) = put("lock_screen_lyric", v)

    // 桌面图标："black"=黑色 Apple Music 风格（默认），"original"=原白底黑音符
    var launcherIcon: String
        get() = getStr("launcher_icon", "black")
        set(v) = putStr("launcher_icon", v)

    // 下载功能总开关：默认隐藏（关闭）。仅管理员 2936844336 可通过隐藏入口开启。
    var downloadEnabled: Boolean
        get() = get("download_enabled", false)
        set(v) = put("download_enabled", v)

    // 打开 App 自动领取酷狗概念版 VIP（默认开启，对齐 SP）
    var kugouAutoSignIn: Boolean
        get() = get("kugou_auto_signin", true)
        set(v) = put("kugou_auto_signin", v)

    // 上次自动签到的日期（yyyy-MM-dd）：保证同一天首次打开 App 才执行一次，杀进程重开不重复
    var kgAutoSignDate: String
        get() = getStr("kg_auto_sign_date", "")
        set(v) = putStr("kg_auto_sign_date", v)

    // 本地音源总开关：开启后搜索/播放优先用导入的 LX 插件解析（默认关闭，导入音源后由用户开启）
    var localSourceEnabled: Boolean
        get() = get("local_source_enabled", false)
        set(v) = put("local_source_enabled", v)

    // 会员音源兜底：本平台取不到时，按优先级[绿钻>酷狗>网易云]跨平台找同名同歌手歌曲播放（酷狗与QQ同曲库优先）。
    // 默认开启，让所有用户都能用已登录会员听歌。
    var vipFallbackEnabled: Boolean
        get() = get("vip_fallback_enabled", true)
        set(v) = put("vip_fallback_enabled", v)

    // 已停用的音源插件文件名（逗号分隔）；空=全部启用
    var disabledLxPlugins: String
        get() = getStr("disabled_lx_plugins", "")
        set(v) = putStr("disabled_lx_plugins", v)

    // 缓存上限（MB，0=无限制）：数据与储存页非线性滑块，下次启动生效。默认对齐 SP 截图。
    var audioCacheCapMb: Int
        get() = getInt("audio_cache_cap_mb", 1024)
        set(v) = putInt("audio_cache_cap_mb", v)
    var imageCacheCapMb: Int
        get() = getInt("image_cache_cap_mb", 512)
        set(v) = putInt("image_cache_cap_mb", v)

    // 音轨分离双极性滑块 0..1（三段式，仿 SP）：
    //   0.5 = 中间 = 原声（关闭分离，收起方图标）
    //   <0.5 = 去伴奏、只留人声（VOCALS），越接近 0 人声越纯
    //   >0.5 = 去人声、只留伴奏（ACCOMPANIMENT），越接近 1 伴奏越纯
    // 模型不可用时，去人声方向用本地中置相消（VocalMixProcessor）兜底；去伴奏方向无 AI 则直通原声。
    var vocalMixStrength: Float
        get() = getFloat("vocal_mix_strength2", 0.5f)
        set(v) {
            val c = v.coerceIn(0f, 1f)
            putFloat("vocal_mix_strength2", c)
            applyVocalSepFromStrength(c)
        }

    /**
     * 把双极性 UI 滑块映射到 MSS/TFLite AI 时频掩码分离（与 SP 同源，分离更干净）：
     *  - 去人声（>0.5）：mode=ACCOMPANIMENT，留伴奏；
     *  - 去伴奏（<0.5）：mode=VOCALS，留人声；
     *  - 正中（≈0.5）：原声，AI 关闭逐样本直通。
     * deviation 是分离强度；AI 的 ratio（原声含量）= 1 - deviation，
     * 即拉到端点 ratio=0 为纯分轨，越接近中点原声越多。
     */
    private fun applyVocalSepFromStrength(strength: Float) {
        val deviation = kotlin.math.abs(strength - 0.5f) * 2f  // 0..1
        val active = deviation > 0.02f
        try {
            val mgr = com.peace.nativeapp.vocalsep.VocalSepManager
            val mode = if (strength > 0.5f)
                com.peace.nativeapp.vocalsep.VocalSeparationMode.ACCOMPANIMENT
            else
                com.peace.nativeapp.vocalsep.VocalSeparationMode.VOCALS
            mgr.setMode(mode)
            // ratio = 原声含量：分离越强，dry 越少
            mgr.setRatio((1f - deviation).coerceIn(0f, 1f))
            mgr.setEnabled(active)
        } catch (_: Throwable) {}
        // mid/side 兜底处理器同步关闭，避免与 AI 叠加。
        try {
            com.peace.nativeapp.player.VocalMixProcessor.strength = 0f
        } catch (_: Throwable) {}
    }

    /** 从 SP 恢复音轨分离强度（Service/Application 启动时调用一次）。 */
    fun ensureVocalMixRestored() {
        applyVocalSepFromStrength(vocalMixStrength)
    }

    // ===== 十段 EQ（纯软件 DSP） =====
    // 十段增益（dB，字符串逗号分隔）与开关，持久化 + 可观察状态。
    var tenBandEqEnabled: Boolean
        get() = get("ten_band_eq_enabled", false)
        set(v) {
            put("ten_band_eq_enabled", v)
            try { com.peace.nativeapp.player.TenBandEqProcessor.State.setEnabled(v) } catch (_: Throwable) {}
        }

    /** 十段增益 dB（31/62/125/250/500/1k/2k/4k/8k/16k），默认全 0。 */
    var tenBandEqGains: FloatArray
        get() {
            val raw = getStr("ten_band_eq_gains", "")
            if (raw.isBlank()) return FloatArray(10)
            return try {
                raw.split(",").map { it.trim().toFloat() }.toFloatArray().let {
                    if (it.size == 10) it else FloatArray(10)
                }
            } catch (_: Throwable) { FloatArray(10) }
        }
        set(v) {
            putStr("ten_band_eq_gains", v.joinToString(",") { String.format("%.2f", it) })
            try {
                com.peace.nativeapp.player.TenBandEqProcessor.State.set(tenBandEqEnabled, v)
            } catch (_: Throwable) {}
        }

    var tenBandEqPreset: String
        get() = getStr("ten_band_eq_preset", "自定义")
        set(v) = putStr("ten_band_eq_preset", v)

    /** 从 SP 恢复十段 EQ 设置到 DSP 静态状态（Service/Application 启动时调用一次）。 */
    fun ensureTenBandEqRestored() {
        try {
            com.peace.nativeapp.player.TenBandEqProcessor.State.set(tenBandEqEnabled, tenBandEqGains)
        } catch (_: Throwable) {}
    }

    // ===== BeatNet 智能自动混音 =====
    var autoMixEnabled: Boolean
        get() = get("auto_mix_enabled", false)
        set(v) = put("auto_mix_enabled", v)

    /**
     * 验证包专用：出厂默认 autoMixEnabled=false，若用户从未手动开启，crossfade 控制器
     * enabled() 恒 false → 听起来就是原生硬切、像没做一样。这里用独立 key 只强制开启一次，
     * 之后完全尊重用户在设置页的开关，不会被反复重置。
     */
    fun ensureAutoMixOnOnce() {
        ensureInit()
        val spLocal = sp ?: return
        if (!spLocal.getBoolean("auto_mix_validation_on_v430", false)) {
            spLocal.edit()
                .putBoolean("auto_mix_enabled", true)
                .putBoolean("auto_mix_validation_on_v430", true)
                .apply()
        }
    }
    var autoMixDurationSec: Int
        get() = getInt("auto_mix_duration_sec", 8)
        set(v) = putInt("auto_mix_duration_sec", v.coerceIn(3, 32))
    var autoMixFadeCurve: String
        get() = getStr("auto_mix_fade_curve", "等功率")
        set(v) = putStr("auto_mix_fade_curve", v)
    /** 智能跳过冗长前奏/尾奏：仅当前奏 >8s 时，下一首从「首句歌词前 fadeMs」切入。 */
    var autoMixSkipIntro: Boolean
        get() = get("auto_mix_skip_intro", true)
        set(v) = put("auto_mix_skip_intro", v)
    var autoMixTempoMatching: Boolean
        get() = get("auto_mix_tempo_matching", true)
        set(v) = put("auto_mix_tempo_matching", v)
    var autoMixMaxTempoPercent: Int
        get() = getInt("auto_mix_max_tempo_percent", 8)
        set(v) = putInt("auto_mix_max_tempo_percent", v.coerceIn(0, 8))
    var autoMixBars: Int
        get() = getInt("auto_mix_bars", 8)
        set(v) = putInt("auto_mix_bars", v.coerceIn(1, 16))
    var autoMixTailBars: Int
        get() = getInt("auto_mix_tail_bars", 0)
        set(v) = putInt("auto_mix_tail_bars", v.coerceIn(0, 16))

    /** 当前曲BeatNet分析结果缓存（BPM/置信度），供智能补歌用；JSON: bpm,confidence。 */
    var currentTrackBeat: String
        get() = getStr("current_track_beat", "")
        set(v) = putStr("current_track_beat", v)

    private fun getInt(key: String, def: Int): Int { ensureInit(); return sp?.getInt(key, def) ?: def }
    private fun putInt(key: String, value: Int) { ensureInit(); sp?.edit()?.putInt(key, value)?.apply() }
    private fun getFloat(key: String, def: Float): Float { ensureInit(); return sp?.getFloat(key, def) ?: def }
    private fun putFloat(key: String, value: Float) { ensureInit(); sp?.edit()?.putFloat(key, value)?.apply() }
}
