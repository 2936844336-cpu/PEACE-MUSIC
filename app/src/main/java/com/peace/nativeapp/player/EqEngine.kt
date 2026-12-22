package com.peace.nativeapp.player

import android.media.audiofx.Equalizer
import android.util.Log

/**
 * 音效引擎：内置 OPPO Enco X4 EQ Pro 的 22 套曲线（Wavelet/flowmix 风格），
 * 按网站命名风格标注曲风，支持智能音效（按歌曲曲风自动匹配）。
 * Android 系统 Equalizer 波段有限（多为 5 段），按中心频率把 16 段曲线归并到设备波段。
 */
object EqEngine {
    data class EqPreset(val name: String, val genre: String, val model: String, val bands: FloatArray)

    private var equalizer: Equalizer? = null
    private var sessionId = -1
    private var curPreset = OFF

    const val OFF = "原音"

    /** 16 频点（Hz） */
    private val SITE_FREQS = intArrayOf(20, 31, 50, 80, 125, 200, 315, 500, 800, 1250, 2000, 3150, 5000, 8000, 12500, 16000)

    /** 22 套 OPPO EQ 曲线（网站风格命名 + 曲风描述） */
    val PRESETS: Map<String, EqPreset> = mapOf(
        OFF to EqPreset(OFF, "关闭音效 · 还原母带原声", "", floatArrayOf()),
    "清亮女声" to EqPreset("清亮女声", "人声细腻，适合女声与ACG", "Softears VolumeS", fa(-4.42f,-4.97f,-4.87f,-2.71f,0.07f,-0.49f,-1.99f,-2.28f,-1.02f,1.02f,1.13f,-0.16f,-0.59f,0.18f,0.0f,0.0f)),
    "均衡通透" to EqPreset("均衡通透", "三频均衡解析自然，适合通吃", "Openaudio Siren", fa(3.12f,1.57f,0.06f,0.38f,1.73f,0.69f,-0.64f,-1.57f,-1.48f,2.69f,3.77f,-0.36f,0.46f,-0.0f,0.0f,0.0f)),
    "明亮人声" to EqPreset("明亮人声", "高频清亮，适合流行与现场", "Truthear Nova", fa(1.91f,0.24f,-1.38f,-1.2f,-0.11f,-1.62f,-2.55f,-2.54f,-1.52f,1.86f,2.6f,1.42f,-1.09f,0.68f,-0.02f,1.57f)),
    "清澈人声" to EqPreset("清澈人声", "干净通透，适合女声与轻音乐", "Zen Pro", fa(-2.8f,-2.58f,-2.19f,-0.34f,1.98f,1.58f,-0.48f,-1.67f,-1.21f,1.02f,2.85f,1.82f,-0.97f,-0.25f,0.0f,0.0f)),
    "空灵清透" to EqPreset("空灵清透", "低频收敛高频通透，适合轻音乐", "Moondrop Illumination", fa(-4.68f,-4.98f,-5.35f,-3.88f,-1.66f,-2.42f,-3.68f,-4.08f,-3.36f,0.7f,2.8f,1.16f,0.52f,0.03f,0.0f,0.0f)),
    "自然均衡" to EqPreset("自然均衡", "三频均衡耐听，适合爵士民谣", "Thieaudio Monarch II", fa(1.69f,0.2f,-1.22f,-0.78f,0.63f,-0.33f,-1.55f,-2.35f,-2.06f,2.31f,3.97f,-0.47f,-1.31f,-0.74f,0.0f,0.0f)),
    "监听参考" to EqPreset("监听参考", "还原监听风格，适合器乐发烧", "Crinear Reference", fa(-4.94f,-4.77f,-4.63f,-3.12f,-1.06f,-0.74f,-0.11f,-0.09f,-0.69f,2.73f,4.06f,1.56f,-2.92f,-0.84f,0.0f,0.0f)),
    "高解析人声" to EqPreset("高解析人声", "高频细节丰富，适合流行ACG", "Crinear Pro", fa(-3.44f,-3.27f,-3.13f,-2.51f,-1.06f,-0.74f,-0.11f,-0.09f,-0.69f,2.74f,4.89f,1.14f,-2.23f,-0.66f,1.08f,2.01f)),
    "高清明亮" to EqPreset("高清明亮", "高频明亮，适合古典与人声", "Simgot EA1000", fa(-3.93f,-3.9f,-3.56f,-1.45f,1.19f,0.65f,-0.62f,-1.64f,-1.1f,1.67f,4.31f,1.25f,0.76f,-1.29f,0.0f,0.0f)),
    "悦耳人声" to EqPreset("悦耳人声", "人声温润饱满，适合流行抒情", "Agasound Pearl", fa(-3.8f,-3.88f,-3.58f,-1.44f,1.34f,0.96f,-0.48f,-1.62f,-1.13f,1.87f,5.33f,2.53f,-1.57f,-2.36f,-0.28f,-0.09f)),
    "宽松自然" to EqPreset("宽松自然", "宽松不压迫，久听不累", "Falcon Ultra Blue", fa(0.05f,0.06f,0.13f,1.1f,2.42f,1.2f,-0.88f,-2.3f,-1.89f,1.21f,3.01f,1.26f,-2.65f,-0.1f,0.08f,1.68f)),
    "醇厚人声" to EqPreset("醇厚人声", "中低频醇厚，男声磁性", "EarAcoustic G318s", fa(-0.0f,-0.33f,-0.31f,1.27f,3.83f,2.81f,0.58f,-0.99f,-0.89f,1.56f,4.21f,0.19f,0.03f,-0.4f,0.0f,0.0f)),
    "超重低音" to EqPreset("超重低音", "低频深沉有力，适合电子嘻哈", "Sennheiser IE600", fa(3.68f,2.45f,0.62f,0.61f,1.8f,0.48f,-1.07f,-2.08f,-1.62f,3.38f,5.57f,-1.23f,-2.65f,-0.45f,0.0f,0.0f)),
    "暖调人声" to EqPreset("暖调人声", "温润宽松，适合抒情老歌", "Falcon Ultra Golden", fa(-0.95f,-0.94f,-0.49f,1.59f,3.42f,2.19f,-0.5f,-2.3f,-1.78f,2.56f,4.61f,-0.19f,-3.08f,-0.32f,0.0f,0.0f)),
    "旗舰均衡" to EqPreset("旗舰均衡", "三频平衡，适合发烧通吃", "DUNU Titan S2", fa(-0.6f,-0.51f,1.37f,4.0f,3.79f,2.74f,0.77f,-0.93f,-1.2f,2.32f,3.48f,2.54f,2.05f,-0.31f,0.0f,0.0f)),
    "清亮女声" to EqPreset("清亮女声", "高频清亮，适合女声ACG", "Dunu TitanS", fa(-5.07f,-4.84f,-4.56f,-2.74f,-0.31f,-0.62f,-1.57f,-2.19f,-1.56f,3.26f,5.82f,3.11f,-1.12f,-1.07f,0.0f,0.2f)),
    "深沉低音" to EqPreset("深沉低音", "低频深沉，适合电子摇滚", "JM1-tilt", fa(-4.88f,-5.88f,-6.19f,-4.91f,-3.04f,-3.64f,-3.6f,-2.84f,-1.23f,1.74f,2.07f,1.2f,-1.54f,-2.06f,0.0f,0.0f)),
    "流行清亮" to EqPreset("流行清亮", "人声清亮，适合流行说唱", "Galaxy BudsPro", fa(-4.46f,-4.24f,-3.62f,-1.78f,0.41f,-0.13f,-0.48f,-0.7f,-0.65f,0.73f,3.36f,1.28f,1.08f,1.41f,0.0f,0.0f)),
    "经典哈曼" to EqPreset("经典哈曼", "哈曼曲线，均衡耐听通吃", "Technics-AZ80", fa(-6.4f,-4.19f,-3.54f,-1.85f,0.18f,0.11f,-1.33f,-2.34f,-1.67f,1.85f,3.02f,-0.69f,-2.28f,0.54f,0.0f,0.0f)),
    "纯净人声" to EqPreset("纯净人声", "人声纯净，高频柔和", "Truthear Hexa", fa(-1.07f,-2.53f,-3.6f,-2.25f,0.35f,0.77f,0.38f,-0.45f,-0.79f,1.84f,1.83f,0.77f,-2.09f,-2.93f,1.35f,1.53f)),
    "哈曼经典" to EqPreset("哈曼经典", "经典哈曼曲线，全曲风通吃", "Harman Target", fa(-1.08f,-2.1f,-2.49f,-1.85f,-1.17f,-2.25f,-2.67f,-2.39f,-1.16f,1.7f,3.53f,0.97f,0.01f,-2.68f,0.0f,0.0f)),
    "温暖醇厚" to EqPreset("温暖醇厚", "中低频温暖，适合抒情慢歌", "Truthear Pure", fa(2.38f,0.56f,-0.97f,-0.07f,2.33f,2.08f,1.26f,-0.01f,-0.76f,1.84f,1.52f,-0.13f,-2.4f,-4.52f,0.0f,0.0f)),
    )

    private fun fa(vararg v: Float) = floatArrayOf(*v)

    fun presetNames(): List<Pair<String, String>> = listOf(OFF to OFF) + PRESETS.keys.filter { it != OFF }.map { it to it }

    fun presetName(id: String): String = if (id.isEmpty()) OFF else PRESETS.keys.firstOrNull { it == id } ?: id

    fun presetGenre(id: String): String = PRESETS[id]?.genre ?: ""

    /**
     * 【v453】智能音效曲线写入软件十段 EQ（TenBandEqProcessor.State）。
     * 不再用系统 Equalizer(AudioEffect)——它与自定义音频处理器链叠加会在切歌时造成断流。
     * 把 16 频点曲线按对数频率归并到软件十段的 10 个中心频点（31..16k）。
     * 十段 EQ 本身是另一套用户手动设置；这里只写 State，切歌时自动覆盖，用户手动调整时再覆盖回来。
     */
    fun applyToSoftwareTenBand(presetId: String) {
        // 智能音效关闭时完全不碰 State：手动十段 EQ 由 AppSettings/UI 自主写入，二者不再互相覆盖。
        if (!com.peace.nativeapp.data.AppSettings.smartEq) return
        val raw = PRESETS[presetId]?.bands
        if (raw == null || raw.isEmpty()) {
            // 智能音效=原音：恢复用户手动十段设置（不是简单关闭），让手动十段正常生效。
            try {
                com.peace.nativeapp.player.TenBandEqProcessor.State.set(
                    com.peace.nativeapp.data.AppSettings.tenBandEqEnabled,
                    com.peace.nativeapp.data.AppSettings.tenBandEqGains
                )
            } catch (_: Throwable) {}
            return
        }
        val centers = com.peace.nativeapp.player.TenBandEqualizer.CENTER_FREQUENCIES
        val ten = FloatArray(centers.size)
        for (i in centers.indices) {
            val lo = 20.0 * Math.pow(16000.0 / 20.0, i.toDouble() / centers.size)
            val hi = 20.0 * Math.pow(16000.0 / 20.0, (i + 1).toDouble() / centers.size)
            var sum = 0f; var cnt = 0
            for (j in SITE_FREQS.indices) {
                val f = SITE_FREQS[j].toDouble()
                if (f in lo..hi) { sum += raw.getOrElse(j) { 0f }; cnt++ }
            }
            ten[i] = if (cnt > 0) sum / cnt else raw.getOrElse((i * raw.size / centers.size).coerceIn(0, raw.size - 1)) { 0f }
        }
        // 智能曲线增益可能超过软件十段的 ±12dB；clamp 到合法范围，避免 BiQuad 过载/破音。
        for (i in ten.indices) ten[i] = ten[i].coerceIn(-12f, 12f)
        try { com.peace.nativeapp.player.TenBandEqProcessor.State.set(true, ten) } catch (_: Throwable) {}
    }

    /**
     * 智能音效：按歌曲曲风关键词匹配最合适的音效（网站智能音效同款思路）。
     * genre 关键词 → 音效名；未命中时回退到"哈曼经典"通吃。
     */
    fun autoMatch(songName: String, artist: String): String {
        val text = (songName + " " + artist).lowercase()
        fun has(vararg kw: String) = kw.any { text.contains(it) }
        return when {
            has("女声", "girl", "樱花", "甜", "恋", "爱", "心", "她", "美") -> "清亮女声"
            has("男声", "兄弟", "爸", "男人", "鼓", "rock", "摇滚") -> "醇厚人声"
            has("电子", "dj", "电音", "舞", "remix", "electronic", "蹦") -> "超重低音"
            has("古典", "钢琴", "小提琴", "交响", "classical", "奏鸣", "月光") -> "高清明亮"
            has("古风", "中国风", "禅", "冥想", "古筝", "笛") -> "安静古风"
            has("轻音乐", "轻", "纯音乐", "放松", "睡眠", "雨", "海") -> "空灵清透"
            has("抒情", "慢", "伤感", "回忆", "怀念", "泪", "离") -> "温暖醇厚"
            has("说唱", "rap", "hip", "嘻哈", "flow") -> "流行清亮"
            has("流行", "pop", "青春", "夏", "光") -> "悦耳人声"
            else -> "哈曼经典"
        }.let { if (it in PRESETS) it else "哈曼经典" }
    }

    /** 绑定到新的 audio session（切歌/换源后调用） */
    fun attach(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == sessionId) return
        release()
        sessionId = audioSessionId
        try {
            equalizer = Equalizer(0, audioSessionId).apply { enabled = true }
            apply(curPreset)
        } catch (e: Exception) {
            Log.w("EqEngine", "attach failed: " + e.message)
            equalizer = null
        }
    }

    /** 应用预设：把 16 段 dB 归并到设备实际波段 */
    fun apply(presetId: String) {
        curPreset = presetId
        val eq = equalizer ?: return
        try {
            val bands = PRESETS[presetId]?.bands ?: floatArrayOf()
            val minI = eq.bandLevelRange[0].toInt()
            val maxI = eq.bandLevelRange[1].toInt()
            if (bands.isEmpty()) {
                for (b in 0 until eq.numberOfBands) eq.setBandLevel(b.toShort(), ((minI + maxI) / 2).toShort())
                return
            }
            val center = (minI + maxI) / 2f
            val halfRange = (maxI - minI) / 2f
            val n = eq.numberOfBands.coerceAtLeast(1)
            for (b in 0 until n) {
                val loFreq = 20.0 * Math.pow(16000.0 / 20.0, b.toDouble() / n)
                val hiFreq = 20.0 * Math.pow(16000.0 / 20.0, (b + 1).toDouble() / n)
                var sum = 0f; var cnt = 0
                for (i in SITE_FREQS.indices) {
                    val f = SITE_FREQS[i].toDouble()
                    if (f in loFreq..hiFreq) { sum += bands.getOrElse(i) { 0f }; cnt++ }
                }
                val db = if (cnt > 0) sum / cnt else bands.getOrElse((b * bands.size / n).coerceIn(0, bands.size - 1)) { 0f }
                val level = (center + (db / 6f) * halfRange * 0.8f).toInt().coerceIn(minI, maxI)
                eq.setBandLevel(b.toShort(), level.toShort())
            }
            Log.i("EqEngine", "applied $presetId (${PRESETS[presetId]?.genre})")
        } catch (e: Exception) {
            Log.w("EqEngine", "apply failed: " + e.message)
        }
    }

    fun release() {
        try { equalizer?.release() } catch (_: Exception) {}
        equalizer = null
        sessionId = -1
    }
}
