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

    private fun get(key: String, def: Boolean) = sp?.getBoolean(key, def) ?: def
    private fun getStr(key: String, def: String) = sp?.getString(key, def) ?: def
    private fun put(key: String, value: Boolean) { sp?.edit()?.putBoolean(key, value)?.apply() }
    private fun putStr(key: String, value: String) { sp?.edit()?.putString(key, value)?.apply() }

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

    // 强制云端音源罗马音：开启后只用服务器 QQ 逐音节音译，完全废弃本地假名转换
    // （本地转换读音不标准：汉字依赖小词典、标点原样残留）。默认关闭，用户可在设置中开启。
    var forceCloudRomaji: Boolean
        get() = get("force_cloud_romaji", false)
        set(v) = put("force_cloud_romaji", v)

    // 播放倍速
    var playbackSpeed: Float
        get() = getFloat("playback_speed", 1.0f)
        set(v) = putFloat("playback_speed", v)

    // 播放模式：0 单曲循环 / 1 列表循环 / 2 随机 / 3 无限播放
    var playMode: Int
        get() = getInt("play_mode", 1)
        set(v) = putInt("play_mode", v)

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

    private fun getInt(key: String, def: Int) = sp?.getInt(key, def) ?: def
    private fun putInt(key: String, value: Int) { sp?.edit()?.putInt(key, value)?.apply() }
    private fun getFloat(key: String, def: Float) = sp?.getFloat(key, def) ?: def
    private fun putFloat(key: String, value: Float) { sp?.edit()?.putFloat(key, value)?.apply() }
}
