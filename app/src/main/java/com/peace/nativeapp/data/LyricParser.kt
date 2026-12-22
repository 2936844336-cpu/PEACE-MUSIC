package com.peace.nativeapp.data

/** 一行歌词 */
data class LyricLine(
    val startMs: Long,
    val durationMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList(),  // 逐字（YRC），空则用整行
    val translation: String = "",              // 翻译行（tlyric），空则不显示
    val phonetic: String = ""                  // 发音行（QQ roma：日语罗马音/粤语拼音），空则不显示
)

/** 服务器歌词接口返回的原始数据 */
data class LyricData(
    val lrc: String = "",
    val yrc: String = "",
    val tlyric: String = "",
    val roma: String = "",                     // QQ 音译 QRC（日语罗马音/粤语拼音）
    val cover: String = "",
    val source: String = "",
    val ruby: String = ""                      // 服务端 kuromoji 词级假名注音 JSON（汉字→假名读音，罗马音终极兜底）
)

/** 一个字/音节 */
data class LyricWord(
    val char: String,
    val startMs: Long,
    val durationMs: Long
)

/**
 * 歌词解析：同时支持 LRC（整行）与 YRC（逐字，QQ音乐格式）。
 * YRC 行格式：[行首ms,行持续ms]字(起ms,持续ms)字(...)...
 */
object LyricParser {
    private val lineRe = Regex("""\[(\d+),(\d+)\](.*)""")
    private val wordRe = Regex("""(.)(?:\[?\(?(\d+),(\d+)\)?\]?)""")

    /**
     * 制作人员/元数据行过滤（对齐 SP 的 YosLrcFactory.isNonLyricMetadata）。
     * 这些行不是歌词，若当成歌词渲染，会在制作名单末尾与真正的第一句歌词之间
     * 制造一段长达十几秒的"假间隙"，被歌词库判定为间奏 → 三点乱冒 + leadingHeight
     * 把后续歌词撑到列表底部（串位）。《世间美好与你环环相扣》制作名单长达 16s，
     * 到首句歌词 28.4s 之间隔了近 12s，正是此问题；其他歌制作名单短则无感。
     */
    private fun isNonLyricMetadata(text: String): Boolean {
        val v = text.trim()
        if (v.isEmpty()) return false
        // SP 既有规则
        if (v.startsWith("原曲歌手") || v.startsWith("作词") || v.startsWith("作曲") ||
            v.startsWith("编曲") || v.startsWith("制作") || v.startsWith("演唱") ||
            v.startsWith("出品")) return true
        // QQ YRC 常见的短署名："词：""曲："（无"作"字前缀）
        if (v.startsWith("词：") || v.startsWith("词:") || v.startsWith("曲：") || v.startsWith("曲:")) return true
        // 制作名单各类职务：以冒号结尾的前缀（编曲：/吉他：/Bass：/鼓：/键盘：/和声：/
        // 录音师：/混音师：/母带：/项目统筹：/制作人：/弦乐：/贝斯：/笛子：/古筝： 等）
        // 这些行的共同特征：文本里含"："且在很靠前的位置，或是明确的职务关键词开头。
        val metaKeywords = listOf(
            "编曲", "制作人", "制作", "吉他", "Bass", "贝斯", "鼓", "键盘", "弦乐",
            "和声", "录音", "混音", "母带", "项目统筹", "统筹", "监制", "策划",
            "出品", "发行", "版权", "OP", "SP", "原唱", "演唱", "作词", "作曲",
            "词：", "词:", "曲：", "曲:", "lyrics", "music", "原曲歌手"
        )
        if (metaKeywords.any { v.startsWith(it, ignoreCase = true) }) return true
        // 标题署名行："歌曲名 - 歌手"（如「世间美好与你环环相扣 - 柏松」）
        if (v.contains(" - ") && v.length <= 40) return true
        return false
    }

    /**
     * 外文歌判定（对齐网页端 isForeignLyric）：翻译按钮只在真正的外文歌显示，中文歌不显示。
     * 依据：接口返回翻译 + 原文语言特征（汉字占比高且无假名/西里尔/成串拉丁字母 → 中文歌）。
     */
    fun isForeignLyric(lines: List<LyricLine>): Boolean {
        if (lines.isEmpty()) return false
        if (!lines.any { it.translation.isNotEmpty() }) return false // 接口没翻译 → 不显示
        var han = 0; var kana = 0; var cyr = 0; var latin = 0; var total = 0
        for (line in lines) {
            for (ch in line.text) {
                val c = ch.code
                total++
                when {
                    c in 0x3040..0x30ff -> kana++              // 日文假名
                    c in 0x0400..0x04ff -> cyr++               // 西里尔字母（俄文）
                    c in 0x4e00..0x9fff -> han++               // 汉字（含繁体）
                    c in 0x41..0x5a || c in 0x61..0x7a -> latin++
                }
            }
        }
        if (total == 0) return false
        if (kana > 0 || cyr > 0) return true                    // 有假名/西里尔 → 明确外文
        if (han.toFloat() / total > 0.2f) return false          // 汉字占比 > 20% → 中文歌
        if (latin.toFloat() / total > 0.3f) return true         // 拉丁字母占比 > 30% → 英文等
        return false
    }

    /**
     * 是否需要显示歌词装饰按钮（发音/翻译/字号二级菜单）：
     * 只要有任意一行带翻译或发音数据即显示（日语/粤语歌通常有发音，外文歌有翻译）。
     */
    fun hasLyricDecorations(lines: List<LyricLine>): Boolean =
        lines.any { it.translation.isNotEmpty() || it.phonetic.isNotEmpty() }

    /** 解析歌词（主歌词 raw + 翻译 tlyric + 音译 roma），按时间就近挂到对应行 */
    fun parse(raw: String, tlyric: String = "", roma: String = "", allowLocalRomaji: Boolean = true, ruby: String = ""): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        var lines = if (raw.contains("[")) parseYrc(raw).ifEmpty { parseLrc(raw) } else return emptyList()
        // 翻译时间轴：[mm:ss.xx]译文
        if (tlyric.isNotBlank() && lines.isNotEmpty()) {
            val tl = mutableListOf<Pair<Long, String>>()
            val timeRe = Regex("""\[(\d+):(\d+(?:\.\d+)?)\](.*)""")
            for (line in tlyric.lines()) {
                val m = timeRe.find(line) ?: continue
                val t = ((m.groupValues[1].toLongOrNull() ?: 0) * 60_000 +
                        (m.groupValues[2].toDoubleOrNull() ?: 0.0) * 1000).toLong()
                val txt = m.groupValues[3].trim()
                if (txt.isNotEmpty() && txt != "//") tl.add(t to txt)
            }
            lines = lines.map { line ->
                var best: Pair<Long, String>? = null
                var bestDiff = 900L
                for ((t, txt) in tl) {
                    val d = kotlin.math.abs(t - line.startMs)
                    if (d < bestDiff) { bestDiff = d; best = t to txt }
                }
                if (best != null) line.copy(translation = best!!.second) else line
            }
        }
        // 音译：优先用【在线 QQ roma】（逐音节、读音标准，和倾听/插件同源）；
        // 只有在线 roma 缺失/该行没匹配上时，才用本地假名→罗马音转换兜底。
        if (lines.isNotEmpty()) {
            // 1) 先把服务器 roma（QQ/酷狗逐音节音译）按时间挂上
            val hasOnlineRoma = roma.isNotBlank()
            if (hasOnlineRoma) {
                val pl = parsePhonetic(roma)
                lines = lines.map { line ->
                    var best: Pair<Long, String>? = null
                    var bestDiff = 900L
                    for ((t, txt) in pl) {
                        val d = kotlin.math.abs(t - line.startMs)
                        if (d < bestDiff) { bestDiff = d; best = t to txt }
                    }
                    if (best != null) line.copy(phonetic = best!!.second) else line
                }
            }
            // 1.5) ruby 兜底（kuromoji 汉字读音）：在线 roma 没挂上的日语行，用服务端 ruby
            //      的假名读音转罗马音补齐——汉字全覆盖，杜绝"埋 me ki re"这种汉字未转。
            val rubyPh = if (ruby.isNotBlank()) rubyToPhonetic(ruby) else emptyList()
            if (rubyPh.isNotEmpty()) {
                lines = lines.map { line ->
                    if (line.phonetic.isBlank()) {
                        var best: Pair<Long, String>? = null
                        var bestDiff = 900L
                        for ((t, txt) in rubyPh) {
                            val d = kotlin.math.abs(t - line.startMs)
                            if (d < bestDiff) { bestDiff = d; best = t to txt }
                        }
                        if (best != null) line.copy(phonetic = best!!.second) else line
                    } else line
                }
            }
            // 2) 本地转换只兜底：日语行若在线没挂上发音，才用本地假名→罗马音。
            //    forceCloudRomaji（强制云端音源）关闭本地兜底——只用服务器标准音译，读音更准。
            if (allowLocalRomaji) {
                lines = lines.map { line ->
                    if (line.phonetic.isBlank() && RomajiConverter.hasKana(line.text)) {
                        val local = RomajiConverter.convert(line.text)
                        if (local.isNotBlank()) line.copy(phonetic = local) else line
                    } else line
                }
            }
        }
        return lines
    }

    /**
     * 校验 roma 音译时间轴是否真能匹配主歌词（防止"纯歌名搜到同名错歌"时，
     * 错歌的 roma 因时间轴对不上挂不到当前歌词，导致罗马音彻底消失）。
     * 返回能匹配上的歌词行占比：>=0.3 认为音译属于同一首歌、可用。
     */
    fun romaMatchRatio(lyricRaw: String, roma: String): Float {
        if (lyricRaw.isBlank() || roma.isBlank()) return 0f
        val lines = if (lyricRaw.contains("[")) parseYrc(lyricRaw).ifEmpty { parseLrc(lyricRaw) } else return 0f
        if (lines.isEmpty()) return 0f
        val pl = parsePhonetic(roma)
        if (pl.isEmpty()) return 0f
        var matched = 0
        for (line in lines) {
            if (pl.any { kotlin.math.abs(it.first - line.startMs) < 900L }) matched++
        }
        return matched.toFloat() / lines.size.toFloat()
    }

    /**
     * 服务端 kuromoji 词级 ruby（汉字→假名读音）→ (行起始ms, 罗马音文本) 列表。
     * 这是罗马音的终极兜底：即使各平台 roma 缺失，ruby 的假名读音也能完整转罗马音（汉字全覆盖）。
     * ruby 结构：[{"s":行起始ms,"e":行结束ms,"words":[{"w":"埋め","k":"うめ","cs":0,"ce":2},...]}]
     * 每个 word 的 k 是假名读音，用 Convert.kanaToRomaji 逐音节转罗马音后按词序拼接。
     * @return (startMs, romaText) 列表，与 parsePhonetic 输出同构。
     */
    fun rubyToPhonetic(rubyJson: String): List<Pair<Long, String>> {
        if (rubyJson.isBlank()) return emptyList()
        val out = mutableListOf<Pair<Long, String>>()
        try {
            val arr = org.json.JSONArray(rubyJson)
            for (i in 0 until arr.length()) {
                val line = arr.optJSONObject(i) ?: continue
                val start = line.optLong("s", -1L)
                if (start < 0) continue
                val words = line.optJSONArray("words") ?: continue
                val sb = StringBuilder()
                for (j in 0 until words.length()) {
                    val w = words.optJSONObject(j) ?: continue
                    val kana = w.optString("k", "")
                    if (kana.isBlank()) continue
                    // k 是假名读音（kuromoji 已把汉字转成假名）→ 本地转换器逐音节转罗马音
                    val roma = RomajiConverter.convert(kana)
                    if (roma.isNotBlank()) {
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append(roma)
                    }
                }
                val text = sb.toString().trim()
                if (text.isNotEmpty()) out.add(start to text)
            }
        } catch (e: Exception) { /* ruby 解析失败不影响主流程 */ }
        return out
    }

    /** 解析音译为 (行起始ms, 发音文本) 列表。支持两种格式：
     *  - QQ QRC：[start,dur]音(起,持续)音(...)...
     *  - 网易云 romalrc LRC：[mm:ss.xxx]罗马音文本（逐行）
     */
    private fun parsePhonetic(raw: String): List<Pair<Long, String>> {
        val out = mutableListOf<Pair<Long, String>>()
        // 网易云 LRC 格式：[mm:ss.xxx]text
        val lrcRe = Regex("""\[(\d+):(\d+(?:\.\d+)?)\](.*)""")
        val isLrc = raw.lines().firstOrNull { it.startsWith("[") }?.let { lrcRe.find(it) != null } ?: false
        if (isLrc) {
            for (line in raw.lines()) {
                val m = lrcRe.find(line) ?: continue
                val t = (m.groupValues[1].toLongOrNull() ?: 0) * 60_000 +
                        (m.groupValues[2].toDoubleOrNull() ?: 0.0) * 1000
                val txt = m.groupValues[3].trim().trim('「', '」')
                if (txt.isNotEmpty() && txt != "//") out.add(t.toLong() to txt)
            }
            return out
        }
        // QQ QRC 格式
        val lineRe = Regex("""\[(\d+),(\d+)\](.*)""")
        val syllableRe = Regex("""([^(]+)\(\d+,\d+\)""")
        for (line in raw.lines()) {
            val m = lineRe.find(line) ?: continue
            val start = m.groupValues[1].toLongOrNull() ?: continue
            val body = m.groupValues[2]
            val sb = StringBuilder()
            var mt = syllableRe.find(body)
            while (mt != null) {
                val seg = mt.groupValues[1].trim()
                if (seg.isNotEmpty()) { if (sb.isNotEmpty()) sb.append(' '); sb.append(seg) }
                mt = syllableRe.find(body, mt.range.last + 1)
            }
            val text = sb.toString().trim()
            // 过滤 QQ 自动声明行（"以下音译标注由AI工具生产"），不是真正的发音
            if (text.isNotEmpty() && !text.startsWith("[") && !text.contains("音译标注")) out.add(start to text)
        }
        return out
    }

    /** 解析 YRC 逐字（QQ音乐格式）
     *  行标记 [行起始ms,行持续ms]，字 字(起始ms,持续ms)。
     *  注意：字的起始时间是【绝对毫秒】（与行起始同一时间轴），不能再加行起始，
     *  否则逐字点亮会整体延后一行起点，出现"字对不上声音"。
     *  行内可能夹带纯数字占位（假名注音/促音，如 1な），统一清洗掉避免出现"1"。
     */
    private fun parseYrc(raw: String): List<LyricLine> {
        val lines = mutableListOf<LyricLine>()
        // 匹配 字(起始,持续) —— 字可能是多字节字符，用 [^(] 匹配一个非括号字符
        val wordPattern = Regex("""([^(]+)\((\d+),(\d+)\)""")
        fun cleanWord(s: String): String = s.replace(Regex("[0-9]"), "")
        for (line in raw.lines()) {
            val m = lineRe.find(line) ?: continue
            val start = m.groupValues[1].toLongOrNull() ?: continue
            val dur = m.groupValues[2].toLongOrNull() ?: 0L
            val body = m.groupValues[3]
            val words = mutableListOf<LyricWord>()
            var match = wordPattern.find(body)
            while (match != null) {
                val ch = cleanWord(match.groupValues[1])
                if (ch.isNotEmpty()) {
                    val ws = match.groupValues[2].toLongOrNull() ?: 0L
                    val wd = match.groupValues[3].toLongOrNull() ?: 0L
                    // ws 已是绝对毫秒，直接用（关键修复）
                    words.add(LyricWord(ch, ws, wd))
                }
                match = wordPattern.find(body, match.range.last + 1)
            }
            // 逐字行的显示文本以 words 拼接为准，保证字->像素下标一一对应（Canvas clip 依赖）
            val text = words.joinToString("") { it.char }.trim()
            if (text.isEmpty()) continue
            if (isNonLyricMetadata(text)) continue
            lines.add(LyricLine(start, dur, text, words))
        }
        return lines.sortedBy { it.startMs }
    }

    /** 解析标准 LRC：[mm:ss.xx]文字 */
    private fun parseLrc(raw: String): List<LyricLine> {
        val timeRe = Regex("""\[(\d+):(\d+(?:\.\d+)?)\](.*)""")
        val lines = mutableListOf<LyricLine>()
        for (line in raw.lines()) {
            val m = timeRe.find(line) ?: continue
            val min = m.groupValues[1].toLongOrNull() ?: continue
            val sec = m.groupValues[2].toDoubleOrNull() ?: continue
            val text = m.groupValues[3].trim()
            if (text.isEmpty()) continue
            if (isNonLyricMetadata(text)) continue
            val start = (min * 60_000 + sec * 1000).toLong()
            lines.add(LyricLine(start, 0, text))
        }
        // 计算每行持续时间 = 下一行开始 - 本行开始
        for (i in lines.indices) {
            val dur = if (i + 1 < lines.size) lines[i + 1].startMs - lines[i].startMs else 5000L
            lines[i] = lines[i].copy(durationMs = dur)
        }
        return lines
    }
}
