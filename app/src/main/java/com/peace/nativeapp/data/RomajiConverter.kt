package com.peace.nativeapp.data

/**
 * 本地罗马音转换器：假名 -> 罗马音（赫本式 Hepburn）。
 * 不依赖任何网络接口，直接从日文歌词原文生成罗马音，覆写/兜底服务器 roma。
 *
 * 支持：
 *  - 平假名 / 片假名五十音
 *  - 浊音（がざだば）、半浊音（ぱ）
 *  - 拗音（きゃ→kya、しゃ→sha、ちゃ→cha 等）
 *  - 促音（っ → 后一音节辅音双写，如 き→kki、し→sshi、つ→ttsu）
 *  - 长音（ー → 延长前一音节元音）
 *  - 汉字：用常用歌词汉字读音表覆盖高频词，其余保留原汉字（本地无法查词典）
 */
object RomajiConverter {

    // 单假名基础表（行×段），值用赫本式
    private val BASE = mapOf(
        // あ行
        "あ" to "a", "い" to "i", "う" to "u", "え" to "e", "お" to "o",
        "ア" to "a", "イ" to "i", "ウ" to "u", "エ" to "e", "オ" to "o",
        // か行
        "か" to "ka", "き" to "ki", "く" to "ku", "け" to "ke", "こ" to "ko",
        "カ" to "ka", "キ" to "ki", "ク" to "ku", "ケ" to "ke", "コ" to "ko",
        // さ行
        "さ" to "sa", "し" to "shi", "す" to "su", "せ" to "se", "そ" to "so",
        "サ" to "sa", "シ" to "shi", "ス" to "su", "セ" to "se", "ソ" to "so",
        // た行
        "た" to "ta", "ち" to "chi", "つ" to "tsu", "て" to "te", "と" to "to",
        "タ" to "ta", "チ" to "chi", "ツ" to "tsu", "テ" to "te", "ト" to "to",
        // な行
        "な" to "na", "に" to "ni", "ぬ" to "nu", "ね" to "ne", "の" to "no",
        "ナ" to "na", "ニ" to "ni", "ヌ" to "nu", "ネ" to "ne", "ノ" to "no",
        // は行
        "は" to "ha", "ひ" to "hi", "ふ" to "fu", "へ" to "he", "ほ" to "ho",
        "ハ" to "ha", "ヒ" to "hi", "フ" to "fu", "ヘ" to "he", "ホ" to "ho",
        // ま行
        "ま" to "ma", "み" to "mi", "む" to "mu", "め" to "me", "も" to "mo",
        "マ" to "ma", "ミ" to "mi", "ム" to "mu", "メ" to "me", "モ" to "mo",
        // や行
        "や" to "ya", "ゆ" to "yu", "よ" to "yo",
        "ヤ" to "ya", "ユ" to "yu", "ヨ" to "yo",
        // ら行
        "ら" to "ra", "り" to "ri", "る" to "ru", "れ" to "re", "ろ" to "ro",
        "ラ" to "ra", "リ" to "ri", "ル" to "ru", "レ" to "re", "ロ" to "ro",
        // わ行
        "わ" to "wa", "を" to "wo", "ん" to "n",
        "ワ" to "wa", "ヲ" to "wo", "ン" to "n",
        // 浊音
        "が" to "ga", "ぎ" to "gi", "ぐ" to "gu", "げ" to "ge", "ご" to "go",
        "ガ" to "ga", "ギ" to "gi", "グ" to "gu", "ゲ" to "ge", "ゴ" to "go",
        "ざ" to "za", "じ" to "ji", "ず" to "zu", "ぜ" to "ze", "ぞ" to "zo",
        "ザ" to "za", "ジ" to "ji", "ズ" to "zu", "ゼ" to "ze", "ゾ" to "zo",
        "だ" to "da", "ぢ" to "ji", "づ" to "zu", "で" to "de", "ど" to "do",
        "ダ" to "da", "ヂ" to "ji", "ヅ" to "zu", "デ" to "de", "ド" to "do",
        "ば" to "ba", "び" to "bi", "ぶ" to "bu", "べ" to "be", "ぼ" to "bo",
        "バ" to "ba", "ビ" to "bi", "ブ" to "bu", "ベ" to "be", "ボ" to "bo",
        // 半浊音
        "ぱ" to "pa", "ぴ" to "pi", "ぷ" to "pu", "ぺ" to "pe", "ぽ" to "po",
        "パ" to "pa", "ピ" to "pi", "プ" to "pu", "ペ" to "pe", "ポ" to "po",
    )

    // 拗音：小假名组合（きゃ 等）。key 为两字符，value 为罗马音
    private val YOON = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "ギャ" to "gya", "ギュ" to "gyu", "ギョ" to "gyo", "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
        "ジャ" to "ja", "ジュ" to "ju", "ジョ" to "jo", "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho",
        "チャ" to "cha", "チュ" to "chu", "チョ" to "cho",
        "ぢゃ" to "ja", "ぢゅ" to "ju", "ぢょ" to "jo",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ニャ" to "nya", "ニュ" to "nyu", "ニョ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "ビャ" to "bya", "ビュ" to "byu", "ビョ" to "byo", "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ピャ" to "pya", "ピュ" to "pyu", "ピョ" to "pyo", "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "リャ" to "rya", "リュ" to "ryu", "リョ" to "ryo", "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "キャ" to "kya", "キュ" to "kyu", "キョ" to "kyo",
        "シャ" to "sha", "シュ" to "shu", "ショ" to "sho",
        "ミャ" to "mya", "ミュ" to "myu", "ミョ" to "myo",
    )

    // 常用日文歌词汉字读音（高频词/单字），命中即转，未命中保留原字
    private val KANJI = mapOf(
        "今" to "いま", "日" to "ひ", "本" to "ほん", "人" to "ひと", "事" to "こと",
        "明" to "あ", "惑" to "わく", "星" to "せい", "叶" to "かな", "出" to "で",
        "時" to "とき", "方" to "かた", "居" to "い", "行" to "い", "来" to "く",
        "言" to "い", "葉" to "は", "思" to "おも", "出" to "で", "会" to "あ",
        "話" to "はな", "聞" to "き", "見" to "み", "知" to "し", "待" to "ま",
        "泣" to "な", "笑" to "わら", "泣" to "な", "声" to "こえ", "心" to "こころ",
        "夜" to "よる", "朝" to "あさ", "昼" to "ひる", "星" to "ほし", "空" to "そら",
        "海" to "うみ", "山" to "やま", "川" to "かわ", "風" to "かぜ", "雨" to "あめ",
        "雪" to "ゆき", "花" to "はな", "草" to "くさ", "木" to "き", "光" to "ひかり",
        "夢" to "ゆめ", "目" to "め", "耳" to "みみ", "手" to "て", "足" to "あし",
        "恋" to "こい", "愛" to "あい", "君" to "きみ", "僕" to "ぼく", "私" to "わたし",
        "彼" to "かれ", "彼女" to "かのじょ", "友" to "とも", "世界" to "せかい",
        "明日" to "あした", "今日" to "きょう", "昨日" to "きのう", "一生" to "いっしょう",
        "好" to "す", "大" to "おお", "小" to "ちい", "多" to "おお", "少" to "すく",
        "激酶" to "き", "惑星" to "わくせい", "何" to "なに", "誰" to "だれ",
        "何故" to "なぜ", "為" to "ため", "様" to "よう", "東京" to "とうきょう",
        "電話" to "でんわ", "時間" to "じかん", "分" to "ふん", "秒" to "びょう",
        "年" to "ねん", "月" to "つき", "火" to "ひ", "水" to "みず", "金" to "かね",
        "土" to "つち", "曜" to "よう", "生" to "う", "死" to "し", "自由" to "じゆう",
        "幸" to "しあわ", "楽" to "たの", "苦" to "くる", "悲" to "かな", "嬉" to "うれ",
        "遠" to "とお", "近" to "ちか", "高" to "たか", "低" to "ひく", "長" to "なが",
        "永遠" to "えいえん", "約束" to "やくそく", "答" to "こた", "迷" to "まよ",
        "進" to "すす", "戻" to "もど", "忘" to "わす", "覚" to "おぼ", "探" to "さが",
        "見" to "み", "続" to "つづ", "始" to "はじ", "終" to "おわ", "止" to "と",
        "溢" to "あふ", "想" to "おも", "言葉" to "ことば", "出来" to "でき",
        "今も" to "いまも", "此処" to "ここ", "彼方" to "かなた", "此方" to "こちら",
        // 《キセキ》及常见 J-POP 高频汉字/词组
        "日々" to "ひび", "積" to "つ", "重" to "かさ", "過" to "す", "去" to "さ",
        "歩" to "ある", "軌跡" to "きせき", "奇跡" to "きせき", "奇" to "き", "跡" to "せき",
        "逢" to "あ", "偶" to "ぐう", "然" to "ぜん", "運命" to "うんめい", "運" to "うん",
        "命" to "いのち", "巡" to "めぐ", "合" to "あ", "寄" to "よ", "添" to "そ",
        "永久" to "えいきゅう", "久" to "きゅう", "形" to "かたち", "横" to "よこ",
        "側" to "そば", "傍" to "そば", "傍ら" to "わき",
        "足" to "た", "依然" to "いぜん", "繰" to "く", "返" to "かえ",
        "探" to "さが", "続" to "つづ", "道" to "みち", "進" to "すす", "歩" to "ある",
        "刻" to "きざ", "記憶" to "きおく", "忆" to "おく",
        // 《キセキ》剩余汉字
        "一" to "いち", "中" to "なか", "伝" to "つた", "例" to "れい", "先" to "さき",
        "全" to "ぜん", "切" to "き", "初" to "はじ", "包" to "つつ", "十" to "じゅう",
        "千" to "せん", "右" to "みぎ", "喜" to "よろこ", "失" to "うしな", "寂" to "さび",
        "左" to "ひだり", "帰" to "かえ", "平" to "たい", "強" to "つよ", "後" to "あと",
        "情" to "じょう", "感" to "かん", "旅" to "たび", "晴" to "は", "最" to "さい",
        "未" to "み", "満" to "み", "百" to "ひゃく", "表" to "おもて", "超" to "ちょう",
        "途" to "と", "間" to "あいだ", "顔" to "かお",
        "誓" to "ちか", "胸" to "むね", "描" to "えが", "願" to "ねが", "叶" to "かな",
        "届" to "とど", "二者" to "にしゃ", "何度" to "なんど", "度" to "ど",
        "単" to "たん", "残" to "のこ", "消" to "け", "散" to "ち", "咲" to "さ",
        "咲く" to "さく", "散る" to "ちる", "生き" to "いき", "生" to "い",
    )

    /** 判断字符串是否含假名（日文特征） */
    fun hasKana(s: String): Boolean = s.any { c ->
        val v = c.code
        (v in 0x3040..0x30ff) // 平假名+片假名
    }

    /** 把单个假名/字符转成罗马音片段；返回 null 表示非假名 */
    private fun kanaToRomaji(c: Char): String? = BASE[c.toString()]

    /**
     * 把一句日文转成罗马音（赫本式，空格分隔每个音节）。
     * 汉字先查 KANJI 表转假名再转罗马音；未命中的汉字保留原样。
     */
    fun convert(text: String): String {
        if (text.isBlank()) return ""
        val sb = StringBuilder()
        var i = 0
        val chars = text.toCharArray()
        while (i < chars.size) {
            val c = chars[i]
            // 拗音优先（当前字 + 下一个小假名）
            if (i + 1 < chars.size) {
                val pair = "$c${chars[i + 1]}"
                val yoonR = YOON[pair]
                if (yoonR != null) {
                    appendSyllable(sb, yoonR)
                    i += 2
                    continue
                }
            }
            // 促音 っ/ッ：不单独发音，把后一个音节的辅音双写
            if (c == 'っ' || c == 'ッ') {
                if (i + 1 < chars.size) {
                    val next = chars[i + 1]
                    // 先解析下一个音（可能是拗音）
                    val nextPair = if (i + 2 < chars.size) "$next${chars[i + 2]}" else ""
                    val nextRomaji = YOON[nextPair] ?: kanaToRomaji(next) ?: kanjiToKana(next.toString()).let { k ->
                        if (k.length == 1) kanaToRomaji(k[0]) else null
                    }
                    if (nextRomaji != null && nextRomaji.isNotEmpty()) {
                        val consonant = nextRomaji[0]
                        // 特殊：ch→tch, sh→ssh, ts→tts
                        val geminate = when {
                            nextRomaji.startsWith("chi") -> "tchi"
                            nextRomaji.startsWith("cha") -> "tcha"
                            nextRomaji.startsWith("chu") -> "tchu"
                            nextRomaji.startsWith("cho") -> "tcho"
                            nextRomaji.startsWith("shi") -> "sshi"
                            nextRomaji.startsWith("sha") -> "ssha"
                            nextRomaji.startsWith("shu") -> "sshu"
                            nextRomaji.startsWith("sho") -> "ssho"
                            nextRomaji.startsWith("tsu") -> "ttsu"
                            else -> "$consonant$nextRomaji"
                        }
                        appendSyllable(sb, geminate)
                    }
                }
                i++
                continue
            }
            // 长音 ー：延长前一音节末尾元音
            if (c == 'ー') {
                if (sb.isNotEmpty()) {
                    // 找到已追加的最后一个音节，末尾元音重复
                    val lastSpace = sb.lastIndexOf(' ')
                    val lastStart = if (lastSpace >= 0) lastSpace + 1 else 0
                    val last = sb.substring(lastStart)
                    val lastVowel = last.lastOrNull { it in "aeiou" }
                    if (lastVowel != null) sb.append(lastVowel)
                }
                i++
                continue
            }
            // 普通假名
            val basicR = kanaToRomaji(c)
            if (basicR != null) {
                appendSyllable(sb, basicR)
                i++
                continue
            }
            // 汉字：优先匹配最长词组（3字→2字→1字），命中后转成假名再转罗马音
            var kanjiLen = 0
            var kana = ""
            for (len in 3 downTo 1) {
                if (i + len <= chars.size) {
                    val seg = String(chars, i, len)
                    val k = KANJI[seg]
                    if (!k.isNullOrEmpty()) { kana = k; kanjiLen = len; break }
                }
            }
            if (kanjiLen > 0 && kana.isNotEmpty()) {
                var converted = ""
                var j = 0
                while (j < kana.length) {
                    if (j + 1 < kana.length) {
                        val p = YOON["${kana[j]}${kana[j + 1]}"]
                        if (p != null) { converted += p + " "; j += 2; continue }
                    }
                    converted += (BASE[kana[j].toString()] ?: "") + " "
                    j++
                }
                if (converted.isNotBlank()) {
                    converted.trim().split(' ').filter { it.isNotEmpty() }.forEach { appendSyllable(sb, it) }
                    i += kanjiLen
                    continue
                }
            }
            // 其他字符（标点/字母/数字）：保留
            if (!c.isWhitespace()) appendSyllable(sb, c.toString())
            i++
        }
        return sb.toString().trim()
    }

    private fun appendSyllable(sb: StringBuilder, s: String) {
        if (s.isEmpty()) return
        if (sb.isNotEmpty() && !sb.endsWith(' ')) sb.append(' ')
        sb.append(s)
    }

    private fun kanjiToKana(s: String): String = KANJI[s] ?: ""
}
