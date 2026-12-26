package io.github.samgum.aegisub.domain.edit

import java.util.Locale

/**
 * 日语假名 ↔ 罗马音双向映射表（完整移植自桌面 Aegisub `src/kana_table.cpp`）：
 * - 完整覆盖平假名（Hiragana）、片假名（Katakana）、平文式（Hepburn）、训令式（Kunrei-shiki）及日本式/Wapuro 输入变体
 * - 支持促音（`っ` / `ッ` 双辅音如 `kka`、`tte`、`cchi`、`sshi`）、拨音（`ん` / `ン`：`n` / `nn` / `n'`）、长音符 `ー` 及拗音/外来语小假名组合
 * - 支持助词常用罗马音等价匹配（`は` ↔ `ha`/`wa`、`を` ↔ `wo`/`o`、`へ` ↔ `he`/`e`）供 [KaraokeMatcher] 精准锚定助词。
 *
 * @author 伤感咩吖
 */
object KanaTable {

    data class Entry(
        val hiragana: String,
        val katakana: String,
        val romaji: String,
    )

    val entries: List<Entry> = buildList {
        fun addPair(hira: String, kata: String, vararg romajis: String) {
            for (r in romajis) add(Entry(hira, kata, r))
        }

        // 清音元音
        addPair("あ", "ア", "a")
        addPair("い", "イ", "i", "yi")
        addPair("う", "ウ", "u", "wu")
        addPair("え", "エ", "e")
        addPair("お", "オ", "o")
        addPair("ぁ", "ァ", "la", "xa")
        addPair("ぃ", "ィ", "li", "xi")
        addPair("ぅ", "ゥ", "lu", "xu")
        addPair("ぇ", "ェ", "le", "xe")
        addPair("ぉ", "ォ", "lo", "xo")

        // K / G 行 + 拗音
        addPair("か", "カ", "ka", "ca")
        addPair("き", "キ", "ki")
        addPair("く", "ク", "ku", "cu", "qu")
        addPair("け", "ケ", "ke")
        addPair("こ", "コ", "ko", "co")
        addPair("きゃ", "キャ", "kya")
        addPair("きゅ", "キュ", "kyu")
        addPair("きょ", "キョ", "kyo")
        addPair("きぇ", "キェ", "kye")
        addPair("くぁ", "クァ", "kwa", "qa")
        addPair("くぃ", "クィ", "kwi", "qi")
        addPair("くぇ", "クェ", "kwe", "qe")
        addPair("くぉ", "クォ", "kwo", "qo")

        addPair("が", "ガ", "ga")
        addPair("ぎ", "ギ", "gi")
        addPair("ぐ", "グ", "gu")
        addPair("げ", "ゲ", "ge")
        addPair("ご", "ゴ", "go")
        addPair("ぎゃ", "ギャ", "gya")
        addPair("ぎゅ", "ギュ", "gyu")
        addPair("ぎょ", "ギョ", "gyo")
        addPair("ぐぁ", "グァ", "gwa")

        // S / Z 行 + 拗音
        addPair("さ", "サ", "sa")
        addPair("し", "シ", "shi", "si", "ci")
        addPair("す", "ス", "su")
        addPair("せ", "セ", "se", "ce")
        addPair("そ", "ソ", "so")
        addPair("しゃ", "シャ", "sha", "sya")
        addPair("しゅ", "シュ", "shu", "syu")
        addPair("しょ", "ショ", "sho", "syo")
        addPair("しぇ", "シェ", "she", "sye")

        addPair("ざ", "ザ", "za")
        addPair("じ", "ジ", "ji", "zi")
        addPair("ず", "ズ", "zu")
        addPair("ぜ", "ゼ", "ze")
        addPair("ぞ", "ゾ", "zo")
        addPair("じゃ", "ジャ", "ja", "jya", "zya")
        addPair("じゅ", "ジュ", "ju", "jyu", "zyu")
        addPair("じょ", "ジョ", "jo", "jyo", "zyo")
        addPair("じぇ", "ジェ", "je", "jye", "zye")

        // T / D 行 + 拗音 / 外来语
        addPair("た", "タ", "ta")
        addPair("ち", "チ", "chi", "ti")
        addPair("つ", "ツ", "tsu", "tu")
        addPair("て", "テ", "te")
        addPair("と", "ト", "to")
        addPair("っ", "ッ", "ltu", "xtu", "ltsu")
        addPair("ちゃ", "チャ", "cha", "tya", "cya")
        addPair("ちゅ", "チュ", "chu", "tyu", "cyu")
        addPair("ちょ", "チョ", "cho", "tyo", "cyo")
        addPair("ちぇ", "チェ", "che", "tye")
        addPair("つぁ", "ツァ", "tsa")
        addPair("つぃ", "ツィ", "tsi")
        addPair("つぇ", "ツェ", "tse")
        addPair("つぉ", "ツォ", "tso")
        addPair("てぃ", "ティ", "thi", "ti")
        addPair("てゅ", "テュ", "thu")
        addPair("とぅ", "トゥ", "twu", "tu")

        addPair("だ", "ダ", "da")
        addPair("ぢ", "ヂ", "di", "ji")
        addPair("づ", "ヅ", "du", "zu", "dzu")
        addPair("で", "デ", "de")
        addPair("ど", "ド", "do")
        addPair("ぢゃ", "ヂャ", "dya")
        addPair("ぢゅ", "ヂュ", "dyu")
        addPair("ぢょ", "ヂョ", "dyo")
        addPair("でぃ", "ディ", "dhi", "di")
        addPair("でゅ", "デュ", "dhu")
        addPair("どぅ", "ドゥ", "dwu", "du")

        // N 行 + 拨音
        addPair("な", "ナ", "na")
        addPair("に", "ニ", "ni")
        addPair("ぬ", "ヌ", "nu")
        addPair("ね", "ネ", "ne")
        addPair("の", "ノ", "no")
        addPair("にゃ", "ニャ", "nya")
        addPair("にゅ", "ニュ", "nyu")
        addPair("にょ", "ニョ", "nyo")
        addPair("ん", "ン", "nn", "n'", "n", "m")

        // H / B / P / F 行
        addPair("は", "ハ", "ha", "wa")
        addPair("ひ", "ヒ", "hi")
        addPair("ふ", "フ", "fu", "hu")
        addPair("へ", "ヘ", "he", "e")
        addPair("ほ", "ホ", "ho")
        addPair("ひゃ", "ヒャ", "hya")
        addPair("ひゅ", "ヒュ", "hyu")
        addPair("ひょ", "ヒョ", "hyo")
        addPair("ふぁ", "ファ", "fa")
        addPair("ふぃ", "フィ", "fi")
        addPair("ふぇ", "フェ", "fe")
        addPair("ふぉ", "フォ", "fo")
        addPair("ふゅ", "フュ", "fyu")

        addPair("ば", "バ", "ba")
        addPair("び", "ビ", "bi")
        addPair("ぶ", "ブ", "bu")
        addPair("べ", "ベ", "be")
        addPair("ぼ", "ボ", "bo")
        addPair("びゃ", "ビャ", "bya")
        addPair("びゅ", "ビュ", "byu")
        addPair("びょ", "ビョ", "byo")

        addPair("ぱ", "パ", "pa")
        addPair("ぴ", "ピ", "pi")
        addPair("ぷ", "プ", "pu")
        addPair("ぺ", "ペ", "pe")
        addPair("ぽ", "ポ", "po")
        addPair("ぴゃ", "ピャ", "pya")
        addPair("ぴゅ", "ピュ", "pyu")
        addPair("ぴょ", "ピョ", "pyo")

        // M 行
        addPair("ま", "マ", "ma")
        addPair("み", "ミ", "mi")
        addPair("む", "ム", "mu")
        addPair("め", "メ", "me")
        addPair("も", "モ", "mo")
        addPair("みゃ", "ミャ", "mya")
        addPair("みゅ", "ミュ", "myu")
        addPair("みょ", "ミョ", "myo")

        // Y 行
        addPair("や", "ヤ", "ya")
        addPair("ゆ", "ユ", "yu")
        addPair("よ", "ヨ", "yo")
        addPair("ゃ", "ャ", "lya", "xya")
        addPair("ゅ", "ュ", "lyu", "xyu")
        addPair("ょ", "ョ", "lyo", "xyo")
        addPair("いぇ", "イェ", "ye")

        // R 行
        addPair("ら", "ラ", "ra", "la")
        addPair("り", "リ", "ri", "li")
        addPair("る", "ル", "ru", "lu")
        addPair("れ", "レ", "re", "le")
        addPair("ろ", "ロ", "ro", "lo")
        addPair("りゃ", "リャ", "rya", "lya")
        addPair("りゅ", "リュ", "ryu", "lyu")
        addPair("りょ", "リョ", "ryo", "lyo")

        // W / V 行 + 古假名
        addPair("わ", "ワ", "wa")
        addPair("ゐ", "ヰ", "wi")
        addPair("ゑ", "ヱ", "we")
        addPair("を", "ヲ", "wo", "o")
        addPair("ゎ", "ヮ", "lwa", "xwa")
        addPair("うぃ", "ウィ", "wi")
        addPair("うぇ", "ウェ", "we")
        addPair("うぉ", "ウォ", "wo")
        addPair("ゔ", "ヴ", "vu")
        addPair("ゔぁ", "ヴァ", "va")
        addPair("ゔぃ", "ヴィ", "vi")
        addPair("ゔぇ", "ヴェ", "ve")
        addPair("ゔぉ", "ヴォ", "vo")

        // 长音符
        addPair("ー", "ー", "-")
    }

    // 优先按罗马音长度降序索引，供最长前缀切分
    private val romajiToHiraCandidates: Map<String, List<String>> = run {
        val map = LinkedHashMap<String, MutableList<String>>()
        for (e in entries) {
            // 默认转换时：避免 "wa" 首选变为助词 "は"（仍保留在候选集合供匹配器使用）
            val list = map.getOrPut(e.romaji) { mutableListOf() }
            if (e.hiragana !in list) list += e.hiragana
        }
        // 确保标准读音排在助词变体前面：wa -> ["わ", "は"], o -> ["お", "を"], e -> ["え", "へ"]
        map["wa"]?.sortBy { if (it == "わ") 0 else 1 }
        map["o"]?.sortBy { if (it == "お") 0 else 1 }
        map["e"]?.sortBy { if (it == "え") 0 else 1 }
        map
    }

    private val sortedRomajiKeys: List<String> =
        romajiToHiraCandidates.keys.sortedByDescending { it.length }

    private val hiraToPrimaryRomaji: Map<String, String> = run {
        val map = LinkedHashMap<String, String>()
        for (e in entries) {
            if (e.hiragana !in map) map[e.hiragana] = e.romaji
        }
        map
    }

    /** 将片假名统一转换为平假名（长音符 `ー` 与其它字符保留原样）。 */
    fun toHiragana(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch.code) {
                in 0x30A1..0x30F6 -> append((ch.code - 0x60).toChar())
                else -> append(ch)
            }
        }
    }

    /** 将平假名统一转换为片假名。 */
    fun toKatakana(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch.code) {
                in 0x3041..0x3096 -> append((ch.code + 0x60).toChar())
                else -> append(ch)
            }
        }
    }

    fun isKana(ch: Char): Boolean =
        ch.code in 0x3041..0x309F || ch.code in 0x30A0..0x30FF

    fun isKanji(ch: Char): Boolean =
        ch.code in 0x4E00..0x9FFF || ch.code in 0x3400..0x4DBF || ch == '々' || ch == '〆' || ch == 'ヶ'

    private fun isAsciiVowel(c: Char): Boolean = c in "aeiou"

    /** 将一段罗马音字符串转换为平假名（含双辅音促音 `っ` 与拨音 `ん` 消歧）。 */
    fun romajiToHiragana(romaji: String): String = buildString {
        val s = romaji.lowercase(Locale.ROOT)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (!c.isLetter() && c != '-' && c != '\'') {
                append(c)
                i++
                continue
            }
            // "nn" 或 "n'" 或 辅音前的单 'n'（非 ny/na/ni/nu/ne/no） -> ん
            if (c == 'n') {
                val next = s.getOrNull(i + 1)
                if (next == '\'') {
                    append('ん'); i += 2; continue
                }
                if (next == 'n' && s.getOrNull(i + 2)?.let { !isAsciiVowel(it) && it != 'y' } != false) {
                    append('ん'); i += 2; continue
                }
                if (next == null || (!isAsciiVowel(next) && next != 'y')) {
                    append('ん'); i += 1; continue
                }
            }
            // 促音：连续相同辅音（如 kk, tt, ss, pp）或 tch / cch
            val next = s.getOrNull(i + 1)
            if (next != null && c.isLetter() && !isAsciiVowel(c) && c != 'n' &&
                (c == next || (c == 't' && s.startsWith("tch", i)))
            ) {
                append('っ')
                i++
                continue
            }

            var matched = false
            for (key in sortedRomajiKeys) {
                if (key == "n" || key == "m") continue
                if (s.startsWith(key, i)) {
                    append(romajiToHiraCandidates.getValue(key).first())
                    i += key.length
                    matched = true
                    break
                }
            }
            if (!matched) {
                append(c)
                i++
            }
        }
    }

    /** 将一段罗马音字符串转换为片假名。 */
    fun romajiToKatakana(romaji: String): String = toKatakana(romajiToHiragana(romaji))

    /** 将假名字符串转换为标准平文式罗马音。 */
    fun kanaToRomaji(kana: String): String = buildString {
        val hira = toHiragana(kana)
        var i = 0
        var sokuon = false
        while (i < hira.length) {
            if (hira[i] == 'っ') {
                sokuon = true
                i++
                continue
            }
            val two = if (i + 1 < hira.length) hira.substring(i, i + 2) else ""
            val rom2 = if (two.length == 2) hiraToPrimaryRomaji[two] else null
            if (rom2 != null) {
                if (sokuon && rom2.isNotEmpty()) {
                    append(if (rom2.startsWith("ch")) 't' else rom2[0])
                    sokuon = false
                }
                append(rom2)
                i += 2
                continue
            }
            val one = hira[i].toString()
            val rom1 = hiraToPrimaryRomaji[one]
            if (rom1 != null) {
                if (sokuon && rom1.isNotEmpty() && rom1[0].isLetter()) {
                    append(rom1[0])
                    sokuon = false
                }
                append(rom1)
            } else {
                sokuon = false
                append(hira[i])
            }
            i++
        }
    }

    /**
     * 检查目标文本 [targetText] 从 [targetPos] 开始的前缀是否能与罗马音（或假名/英文字面量）[sourceToken] 匹配。
     * 若匹配成功，返回在 [targetText] 中消费的 `Char` 长度（`>= 1`）；否则返回 `0`。
     */
    fun matchesRomajiPrefix(sourceToken: String, targetText: String, targetPos: Int): Int {
        if (targetPos >= targetText.length) return 0
        val cleanSrc = sourceToken.trim()
        if (cleanSrc.isEmpty()) return 0

        // 1. 直接字面量前缀匹配（如源本身是假名、英文单词或标点）
        val targetHira = toHiragana(targetText.substring(targetPos))
        val srcHiraLiteral = toHiragana(cleanSrc)
        if (targetHira.startsWith(srcHiraLiteral, ignoreCase = true)) {
            return cleanSrc.length.coerceAtMost(targetText.length - targetPos)
        }

        // 2. 罗马音回溯匹配（支持单音节如 "shi"/"wa"/"o" 及复合音节如 "shita"/"kko"/"kyou"）
        val lowerRomaji = cleanSrc.lowercase(Locale.ROOT)
        return matchRomajiAt(lowerRomaji, 0, targetHira, 0).coerceAtMost(targetText.length - targetPos)
    }

    private fun matchRomajiAt(rom: String, rPos: Int, hiraTarget: String, hPos: Int): Int {
        if (rPos >= rom.length) return hPos
        if (hPos >= hiraTarget.length) return 0

        val curHiraChar = hiraTarget[hPos]

        // 目标长音符 `ー` 可被罗马音元音（u / o / a / i / e / -）吸收
        if (curHiraChar == 'ー' && (rom[rPos] == '-' || isAsciiVowel(rom[rPos]) || rom[rPos] == 'h')) {
            val res = matchRomajiAt(rom, rPos + 1, hiraTarget, hPos + 1)
            if (res > 0) return res
        }

        // 促音：双辅音 -> 消费目标 `っ`
        val nextR = rom.getOrNull(rPos + 1)
        if (curHiraChar == 'っ' && nextR != null && !isAsciiVowel(rom[rPos]) && rom[rPos] != 'n' &&
            (rom[rPos] == nextR || (rom[rPos] == 't' && rom.startsWith("tch", rPos)))
        ) {
            val res = matchRomajiAt(rom, rPos + 1, hiraTarget, hPos + 1)
            if (res > 0) return res
        }

        // 拨音 n / nn / n' / m（在 b/p/m 前）
        if (curHiraChar == 'ん') {
            if (rom.startsWith("n'", rPos) || rom.startsWith("nn", rPos)) {
                val res = matchRomajiAt(rom, rPos + 2, hiraTarget, hPos + 1)
                if (res > 0) return res
            }
            if (rom[rPos] == 'n' || rom[rPos] == 'm') {
                val res = matchRomajiAt(rom, rPos + 1, hiraTarget, hPos + 1)
                if (res > 0) return res
            }
        }

        // 枚举所有在 rPos 命中的罗马音键及其候选平假名（含助词 は=wa, を=o, へ=e）
        for (key in sortedRomajiKeys) {
            if (!rom.startsWith(key, rPos)) continue
            for (candHira in romajiToHiraCandidates.getValue(key)) {
                if (hiraTarget.startsWith(candHira, hPos)) {
                    val afterR = rPos + key.length
                    val afterH = hPos + candHira.length
                    val direct = matchRomajiAt(rom, afterR, hiraTarget, afterH)
                    if (direct > 0) return direct
                    // 平文式长音：罗马音如 "tou"/"kyou"/"oo" 对假名 "とう"/"きょう"/"おお" 会自然匹配；
                    // 若罗马音省写了长音（如 "tokyo" 对 "とうきょう"），允许假名侧额外吸收紧随的 'う' 或同元音长音
                    if (key.lastOrNull() == 'o' && hiraTarget.getOrNull(afterH) in setOf('う', 'お', 'ー')) {
                        val longMatch = matchRomajiAt(rom, afterR, hiraTarget, afterH + 1)
                        if (longMatch > 0) return longMatch
                    }
                }
            }
        }
        return 0
    }
}
