package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.model.AssColor
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.DialogueBlock
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList
import java.util.Locale

/**
 * 基于时间轴的文本字幕格式（SRT / WebVTT）共用的解析与导出工具
 * （含完整复刻桌面 Aegisub `srt_tag_parser.cpp` 的栈式 HTML / SubRip 标签解析器）。
 *
 * - 识别 `HH:MM:SS.mmm` / `MM:SS.mmm`（`.`/`,` 皆可，小数 1~3 位），并提取其后的行内设置（如 VTT `align:`/`line:`/`position:`）。
 * - 栈式 `<font color/face/size>` 解析：`</font>` 自动恢复外层颜色/字体/字号或输出 `{\c}`/`{\fn}`/`{\fs}` 复位；
 *   支持 `#RRGGBB`、`#RGB` 短十六进制、CSS 标准命名色与 HTML 实体反转义（`&amp;`、`&lt;`、`&#x...;` 等）。
 * - 导出 `toHtmlText` 正确处理 `{\b}`/`{\b0}`/`{\b400}`/`{\b700}`/`{\r}` 闭合状态，并在 `!stripTags` 时导出 `<font color/face/size>`。
 *
 * @author 伤感咩吖
 */
object TimedText {

    private val timestamp = Regex("""(?<![\d:])(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})(?!\d)""")
    private val attrRegex = Regex("""([a-zA-Z_][a-zA-Z0-9_-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""")
    private val entityRegex = Regex("""&(?:#x([0-9a-fA-F]{1,6})|#(\d{1,7})|([a-zA-Z][a-zA-Z0-9]{1,15}));""")
    private val trailingVoiceOnlyRe = Regex("""^\s*<v\b[^>]*>[^<]*</v>\s*$""", RegexOption.IGNORE_CASE)

    private val CSS_NAMED_COLORS: Map<String, Int> = mapOf(
        "black" to 0x000000,
        "silver" to 0xC0C0C0,
        "gray" to 0x808080,
        "grey" to 0x808080,
        "white" to 0xFFFFFF,
        "maroon" to 0x800000,
        "red" to 0xFF0000,
        "purple" to 0x800080,
        "fuchsia" to 0xFF00FF,
        "magenta" to 0xFF00FF,
        "green" to 0x008000,
        "lime" to 0x00FF00,
        "olive" to 0x808000,
        "yellow" to 0xFFFF00,
        "navy" to 0x000080,
        "blue" to 0x0000FF,
        "teal" to 0x008080,
        "aqua" to 0x00FFFF,
        "cyan" to 0x00FFFF,
        "orange" to 0xFFA500,
        "pink" to 0xFFC0CB,
        "gold" to 0xFFD700,
        "coral" to 0xFF7F50,
        "tomato" to 0xFF6347,
        "salmon" to 0xFA8072,
        "violet" to 0xEE82EE,
        "indigo" to 0x4B0082,
        "brown" to 0xA52A2A,
        "skyblue" to 0x87CEEB,
        "deepskyblue" to 0x00BFFF,
        "lightgreen" to 0x90EE90,
        "lightblue" to 0xADD8E6,
        "lightgray" to 0xD3D3D3,
        "lightgrey" to 0xD3D3D3,
        "darkgray" to 0xA9A9A9,
        "darkgrey" to 0xA9A9A9,
        "crimson" to 0xDC143C,
        "khaki" to 0xF0E68C,
        "plum" to 0xDDA0DD,
        "turquoise" to 0x40E0D0,
    )

    /** 一行里出现的两个时间戳（开始、结束）；不足两个返回 null。 */
    fun parseTiming(line: String): Pair<SubTime, SubTime>? =
        parseTimingWithSettings(line)?.let { it.first to it.second }

    /** 解析时间轴行，返回 `(start, end, trailingSettings)`。 */
    fun parseTimingWithSettings(line: String): Triple<SubTime, SubTime, String>? {
        if (!line.contains("-->")) return null
        val m = timestamp.findAll(line).toList()
        if (m.size < 2) return null
        val arrowIdx = line.indexOf("-->")
        if (m[0].range.first > arrowIdx || m[1].range.first < arrowIdx) {
            // 确保第一个时间戳在 --> 之前、第二个在 --> 之后
            val before = m.lastOrNull { it.range.last < arrowIdx } ?: return null
            val after = m.firstOrNull { it.range.first > arrowIdx } ?: return null
            val settings = line.substring(after.range.last + 1).trim()
            return Triple(parseTimestamp(before), parseTimestamp(after), settings)
        }
        val settings = line.substring(m[1].range.last + 1).trim()
        return Triple(parseTimestamp(m[0]), parseTimestamp(m[1]), settings)
    }

    /** 该行是否为时间轴行（含 "-->" 且带两个时间戳）。 */
    fun isTimingLine(line: String): Boolean = parseTimingWithSettings(line) != null

    private fun parseTimestamp(m: MatchResult): SubTime {
        val h = m.groupValues[1].toLongOrNull() ?: 0L
        val min = m.groupValues[2].toLong()
        val s = m.groupValues[3].toLong()
        val frac = m.groupValues[4]
        val ms = when (frac.length) {
            1 -> frac.toLong() * 100
            2 -> frac.toLong() * 10
            else -> frac.take(3).toLong()
        }
        return SubTime.ofMillis(((h * 60 + min) * 60 + s) * 1000 + ms)
    }

    /** 一条字幕提示（cue）的内容：正文各行、标识与时间轴尾部设置。 */
    data class Cue(
        val start: SubTime,
        val end: SubTime,
        val body: List<String>,
        val id: String = "",
        val settings: String = "",
    )

    /**
     * 按时间轴行切分字幕块：遇到新的时间轴行即开始新提示，因此空行里带空格、缺失序号、连在一起的提示都能正确切开。
     */
    fun splitCues(text: String): List<Cue> {
        val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val cues = mutableListOf<Cue>()
        var current: Cue? = null
        var pendingId = ""
        val body = mutableListOf<String>()

        fun flush() {
            val c = current
            if (c != null) cues += c.copy(body = body.toList())
            body.clear()
        }

        for (raw in lines) {
            val line = raw.trimEnd()
            if (line.isBlank()) {
                if (current != null) {
                    flush()
                    current = null
                }
                pendingId = ""
                continue
            }
            val timing = parseTimingWithSettings(line)
            if (timing != null) {
                flush()
                current = Cue(timing.first, timing.second, emptyList(), id = pendingId, settings = timing.third)
                pendingId = ""
                continue
            }
            if (current == null) {
                pendingId = line.trim()
            } else {
                body += line
            }
        }
        flush()
        return cues
    }

    /** 解析 HTML / CSS 颜色值（`#RRGGBB`、`#RGB`、无 `#` 6位十六进制、CSS 命名色）为 ASS `&HBBGGRR&` 标签值。 */
    fun parseHtmlColorToAssBgr(rawColor: String): String? {
        val trimmed = rawColor.trim()
        if (trimmed.isEmpty()) return null
        CSS_NAMED_COLORS[trimmed.lowercase(Locale.ROOT)]?.let { rgb ->
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            return "&H%02X%02X%02X&".format(Locale.US, b, g, r)
        }
        val hasHash = trimmed.startsWith("#")
        val hex = trimmed.removePrefix("#").removePrefix("0x").removePrefix("0X")
        return when {
            hex.length == 3 && hasHash && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } -> {
                val r = hex[0].digitToInt(16) * 17
                val g = hex[1].digitToInt(16) * 17
                val b = hex[2].digitToInt(16) * 17
                "&H%02X%02X%02X&".format(Locale.US, b, g, r)
            }
            hex.length == 6 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } -> {
                val rgb = hex.toInt(16)
                val r = (rgb shr 16) and 0xFF
                val g = (rgb shr 8) and 0xFF
                val b = rgb and 0xFF
                "&H%02X%02X%02X&".format(Locale.US, b, g, r)
            }
            else -> null
        }
    }

    /** 反转义 HTML / XML 字符实体。 */
    fun decodeHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        return entityRegex.replace(input) { m ->
            val hex = m.groupValues[1]
            val dec = m.groupValues[2]
            val named = m.groupValues[3]
            when {
                hex.isNotEmpty() -> {
                    val cp = hex.toIntOrNull(16)
                    if (cp != null && cp in 1..0x10FFFF) String(Character.toChars(cp)) else m.value
                }
                dec.isNotEmpty() -> {
                    val cp = dec.toIntOrNull()
                    if (cp != null && cp in 1..0x10FFFF) String(Character.toChars(cp)) else m.value
                }
                else -> when (named) {
                    "amp", "AMP" -> "&"
                    "lt", "LT" -> "<"
                    "gt", "GT" -> ">"
                    "quot", "QUOT" -> "\""
                    "apos", "APOS" -> "'"
                    "nbsp", "NBSP" -> "\\h"
                    "lrm", "LRM" -> "\u200E"
                    "rlm", "RLM" -> "\u200F"
                    "ndash" -> "\u2013"
                    "mdash" -> "\u2014"
                    "hellip" -> "\u2026"
                    "lsquo" -> "\u2018"
                    "rsquo" -> "\u2019"
                    "ldquo" -> "\u201C"
                    "rdquo" -> "\u201D"
                    else -> m.value
                }
            }
        }
    }

    /**
     * 复刻桌面 Aegisub `SrtTagParser`：
     * 维护 `<font>` 属性栈（`color`, `face`, `size`），支持跨行连续状态、`{i}/{b}/{u}/{s}` SubRip 花括号标签与 HTML 实体解码。
     */
    class SrtTagParser {
        private data class FontState(
            val colorBgr: String? = null,
            val face: String? = null,
            val size: String? = null,
        )

        private val fontStack = ArrayDeque<FontState>()
        private var activeFont = FontState()

        fun parseCueLines(lines: List<String>): String {
            fontStack.clear()
            activeFont = FontState()
            val joined = lines.joinToString("\n") { it.trim() }
            return parseMarkup(joined)
        }

        fun parseLine(line: String): String {
            fontStack.clear()
            activeFont = FontState()
            return parseMarkup(line)
        }

        private fun hasVisibleTextAfter(src: String, fromIdx: Int): Boolean {
            if (fromIdx >= src.length) return false
            val rem = src.substring(fromIdx)
            if (trailingVoiceOnlyRe.matches(rem)) return false
            val stripped = rem.replace(Regex("""<[^>]*>"""), "").replace(Regex("""\{/?[biusBIUS]\}"""), "")
            return stripped.any { !it.isWhitespace() }
        }

        private fun appendAssTags(out: StringBuilder, tags: List<String>) {
            if (tags.isEmpty()) return
            val joined = tags.joinToString("")
            // 若输出末尾恰好是 `}`（非注释块），直接合并进同一个覆盖块
            if (out.isNotEmpty() && out.last() == '}') {
                val openIdx = out.lastIndexOf('{')
                if (openIdx >= 0 && openIdx + 1 < out.length && out[openIdx + 1] == '\\') {
                    out.setLength(out.length - 1)
                    out.append(joined).append('}')
                    return
                }
            }
            out.append('{').append(joined).append('}')
        }

        private fun parseMarkup(src: String): String {
            val out = StringBuilder(src.length + 16)
            var i = 0
            while (i < src.length) {
                val ch = src[i]
                if (ch == '\n') {
                    out.append("\\N")
                    i++
                    continue
                }
                if (ch == '{') {
                    // SubRip 扩展花括号标签 {i} {/i} {b} {/b} {u} {/u} {s} {/s}（保留原生 ASS {\...} 标签不动）
                    val closeBrace = src.indexOf('}', i + 1)
                    if (closeBrace > i + 1) {
                        val inner = src.substring(i + 1, closeBrace).trim()
                        val subRipTag = when (inner.lowercase(Locale.ROOT)) {
                            "i" -> "\\i1"
                            "/i" -> "\\i0"
                            "b" -> "\\b1"
                            "/b" -> "\\b0"
                            "u" -> "\\u1"
                            "/u" -> "\\u0"
                            "s" -> "\\s1"
                            "/s" -> "\\s0"
                            "y:i" -> "\\i1"
                            "y:b" -> "\\b1"
                            "y:u" -> "\\u1"
                            "y:s" -> "\\s1"
                            else -> null
                        }
                        if (subRipTag != null) {
                            appendAssTags(out, listOf(subRipTag))
                            i = closeBrace + 1
                            continue
                        }
                        if (inner.startsWith("\\")) {
                            out.append(src, i, closeBrace + 1)
                            i = closeBrace + 1
                            continue
                        }
                    }
                }
                if (ch == '<') {
                    val gt = src.indexOf('>', i + 1)
                    if (gt > i) {
                        val rawTag = src.substring(i + 1, gt).trim()
                        if (handleHtmlTag(rawTag, src, gt + 1, out)) {
                            i = gt + 1
                            continue
                        }
                    }
                }

                // 收集纯文本直到下一个 '<'、'{' 或 '\n'
                val nextStart = i
                i++
                while (i < src.length && src[i] != '<' && src[i] != '{' && src[i] != '\n') {
                    i++
                }
                out.append(decodeHtmlEntities(src.substring(nextStart, i)))
            }
            return out.toString()
        }

        private fun handleHtmlTag(rawTag: String, fullSrc: String, afterTagIdx: Int, out: StringBuilder): Boolean {
            if (rawTag.isEmpty()) return false
            // WebVTT 行内时间戳 <00:01.500>：剥离而不误当未知文本
            if (rawTag[0].isDigit() && rawTag.contains(':')) return true

            val isClosing = rawTag.startsWith("/")
            val body = (if (isClosing) rawTag.substring(1) else rawTag).trim().removeSuffix("/").trim()
            if (body.isEmpty()) return false

            val nameEnd = body.indexOfFirst { it.isWhitespace() || it == '.' }
            val tagName = (if (nameEnd < 0) body else body.substring(0, nameEnd)).lowercase(Locale.ROOT)
            val rest = if (nameEnd < 0) "" else body.substring(nameEnd)

            when (tagName) {
                "br" -> {
                    if (!isClosing) out.append("\\N")
                    return true
                }
                "i", "em" -> {
                    appendAssTags(out, listOf(if (isClosing) "\\i0" else "\\i1"))
                    return true
                }
                "b", "strong" -> {
                    appendAssTags(out, listOf(if (isClosing) "\\b0" else "\\b1"))
                    return true
                }
                "u" -> {
                    appendAssTags(out, listOf(if (isClosing) "\\u0" else "\\u1"))
                    return true
                }
                "s", "strike", "del" -> {
                    appendAssTags(out, listOf(if (isClosing) "\\s0" else "\\s1"))
                    return true
                }
                "font" -> {
                    if (!isClosing) {
                        fontStack.addLast(activeFont)
                        var newColor = activeFont.colorBgr
                        var newFace = activeFont.face
                        var newSize = activeFont.size
                        for (m in attrRegex.findAll(rest)) {
                            val k = m.groupValues[1].lowercase(Locale.ROOT)
                            val v = (m.groups[2]?.value ?: m.groups[3]?.value ?: m.groups[4]?.value ?: "").trim()
                            when (k) {
                                "color" -> parseHtmlColorToAssBgr(v)?.let { newColor = it }
                                "face" -> if (v.isNotEmpty()) newFace = v
                                "size" -> {
                                    val num = v.removePrefix("+").toDoubleOrNull()?.takeIf { it > 0.0 }
                                    if (num != null) {
                                        newSize = if (num % 1.0 == 0.0) num.toInt().toString() else num.toString()
                                    }
                                }
                            }
                        }
                        val nextState = FontState(newColor, newFace, newSize)
                        val tags = mutableListOf<String>()
                        if (nextState.face != activeFont.face && nextState.face != null) tags += "\\fn${nextState.face}"
                        if (nextState.size != activeFont.size && nextState.size != null) tags += "\\fs${nextState.size}"
                        if (nextState.colorBgr != activeFont.colorBgr && nextState.colorBgr != null) tags += "\\c${nextState.colorBgr}"
                        activeFont = nextState
                        appendAssTags(out, tags)
                    } else if (fontStack.isNotEmpty()) {
                        val prev = fontStack.removeLast()
                        val hasFollowingText = hasVisibleTextAfter(fullSrc, afterTagIdx)
                        val tags = mutableListOf<String>()
                        if (prev.face != activeFont.face) {
                            if (prev.face != null) tags += "\\fn${prev.face}"
                            else if (hasFollowingText) tags += "\\fn"
                        }
                        if (prev.size != activeFont.size) {
                            if (prev.size != null) tags += "\\fs${prev.size}"
                            else if (hasFollowingText) tags += "\\fs"
                        }
                        if (prev.colorBgr != activeFont.colorBgr) {
                            if (prev.colorBgr != null) tags += "\\c${prev.colorBgr}"
                            else if (hasFollowingText) tags += "\\c"
                        }
                        activeFont = prev
                        appendAssTags(out, tags)
                    }
                    return true
                }
                "c" -> {
                    // WebVTT <c.yellow> / </c> 颜色类名支持
                    if (!isClosing && rest.startsWith(".")) {
                        val classes = rest.split('.').filter { it.isNotEmpty() }
                        val matchedBgr = classes.firstNotNullOfOrNull { cls ->
                            parseHtmlColorToAssBgr(cls.removePrefix("bg_"))
                        }
                        fontStack.addLast(activeFont)
                        if (matchedBgr != null && matchedBgr != activeFont.colorBgr) {
                            activeFont = activeFont.copy(colorBgr = matchedBgr)
                            appendAssTags(out, listOf("\\c$matchedBgr"))
                        }
                    } else if (isClosing && fontStack.isNotEmpty()) {
                        val prev = fontStack.removeLast()
                        if (prev.colorBgr != activeFont.colorBgr) {
                            if (prev.colorBgr != null) appendAssTags(out, listOf("\\c${prev.colorBgr}"))
                            else if (hasVisibleTextAfter(fullSrc, afterTagIdx)) appendAssTags(out, listOf("\\c"))
                        }
                        activeFont = prev
                    }
                    return true
                }
                "v", "ruby", "rt", "rp", "lang", "span", "p", "div" -> return true
                else -> {
                    // 未知 HTML 标签（首字符为字母）统一剥离
                    return tagName.firstOrNull()?.isLetter() == true
                }
            }
        }
    }

    /** HTML 行内标记 → ASS 覆盖标签。 */
    fun htmlToAss(bodyLine: String): String = SrtTagParser().parseLine(bodyLine)

    /**
     * 把 ASS 事件正文导出为 SRT/VTT 风格：
     * - `\N`/`\n`→换行、`\h`→空格；
     * - `stripTags = true` 时剥离全部标签仅输出纯文本；
     * - `stripTags = false` 时：`{\b\i\u\s}`（含空参数复位 `{\b}` 与字重 `{\b400}`/`{\b700}`）→ HTML 标签，
     *   `{\c}`/`{\1c}`/`{\fn}`/`{\fs}` → `<font color/face/size>`（在 `allowFontTag = true` 时）。
     */
    @JvmOverloads
    fun toHtmlText(
        event: AssEvent,
        stripTags: Boolean = false,
        allowFontTag: Boolean = true,
    ): String {
        if (stripTags) return toPlainText(event)
        return buildString {
            var curB = false
            var curI = false
            var curU = false
            var curS = false
            var curColorHex: String? = null
            var curFace: String? = null
            var curSize: String? = null

            var wantB = false
            var wantI = false
            var wantU = false
            var wantS = false
            var wantColorHex: String? = null
            var wantFace: String? = null
            var wantSize: String? = null

            fun hasFont(color: String?, face: String?, size: String?): Boolean =
                allowFontTag && (color != null || face != null || size != null)

            fun closeFontIfOpen() {
                if (hasFont(curColorHex, curFace, curSize)) {
                    append("</font>")
                    curColorHex = null
                    curFace = null
                    curSize = null
                }
            }

            fun closeAllOpen() {
                closeFontIfOpen()
                if (curS) { append("</s>"); curS = false }
                if (curU) { append("</u>"); curU = false }
                if (curI) { append("</i>"); curI = false }
                if (curB) { append("</b>"); curB = false }
            }

            fun syncTagsBeforeText() {
                val fontChanged = allowFontTag &&
                    (curColorHex != wantColorHex || curFace != wantFace || curSize != wantSize)
                // 若外层 b/i/u/s 需要关闭，先把内层 <font> 及更内层标签按 LIFO 顺序关闭
                if ((curB && !wantB) || (curI && !wantI) || (curU && !wantU) || (curS && !wantS) || fontChanged) {
                    closeFontIfOpen()
                }
                if (curB && !wantB) {
                    if (curS) { append("</s>"); curS = false }
                    if (curU) { append("</u>"); curU = false }
                    if (curI) { append("</i>"); curI = false }
                    append("</b>"); curB = false
                }
                if (curI && !wantI) {
                    if (curS) { append("</s>"); curS = false }
                    if (curU) { append("</u>"); curU = false }
                    append("</i>"); curI = false
                }
                if (curU && !wantU) {
                    if (curS) { append("</s>"); curS = false }
                    append("</u>"); curU = false
                }
                if (curS && !wantS) {
                    append("</s>"); curS = false
                }

                if (!curB && wantB) { append("<b>"); curB = true }
                if (!curI && wantI) { append("<i>"); curI = true }
                if (!curU && wantU) { append("<u>"); curU = true }
                if (!curS && wantS) { append("<s>"); curS = true }

                if (hasFont(wantColorHex, wantFace, wantSize) &&
                    !hasFont(curColorHex, curFace, curSize)
                ) {
                    append("<font")
                    if (wantFace != null) append(" face=\"").append(wantFace).append('"')
                    if (wantSize != null) append(" size=\"").append(wantSize).append('"')
                    if (wantColorHex != null) append(" color=\"").append(wantColorHex).append('"')
                    append(">")
                    curFace = wantFace
                    curSize = wantSize
                    curColorHex = wantColorHex
                }
            }

            for (block in DialogueBlock.parse(event.text)) {
                when (block) {
                    is DialogueBlock.Plain -> {
                        val plain = block.text.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
                        if (plain.isNotEmpty()) {
                            syncTagsBeforeText()
                            append(plain)
                        }
                    }
                    is DialogueBlock.Override -> for (tag in block.tags) {
                        val v = tag.rawValue.trim()
                        when (tag.name.lowercase(Locale.ROOT)) {
                            "r" -> {
                                wantB = false; wantI = false; wantU = false; wantS = false
                                wantColorHex = null; wantFace = null; wantSize = null
                            }
                            "b" -> {
                                wantB = when {
                                    v.isEmpty() || v == "0" -> false
                                    v == "1" -> true
                                    else -> (v.toIntOrNull() ?: 0) >= 600
                                }
                            }
                            "i" -> wantI = v == "1" || (v.toIntOrNull() ?: 0) > 0
                            "u" -> wantU = v == "1" || (v.toIntOrNull() ?: 0) > 0
                            "s" -> wantS = v == "1" || (v.toIntOrNull() ?: 0) > 0
                            "c", "1c" -> {
                                wantColorHex = if (v.isEmpty()) {
                                    null
                                } else {
                                    AssColor.parseAssOrNull(v)?.let { c ->
                                        String.format(Locale.US, "#%02X%02X%02X", c.r, c.g, c.b)
                                    }
                                }
                            }
                            "fn" -> wantFace = v.ifEmpty { null }
                            "fs" -> {
                                val num = v.toDoubleOrNull()?.takeIf { it > 0.0 }
                                wantSize = num?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }
                            }
                        }
                    }
                    else -> Unit
                }
            }
            closeAllOpen()
        }
    }

    /** 纯文本导出：`\N`→换行、`\h`→空格。 */
    fun toPlainText(event: AssEvent): String = event.strippedText
        .replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")

    /** 把切好的提示转为 ASS 事件（跨行共享 `<font>` 栈状态，HTML 标记转为 ASS 标签）。 */
    fun cuesToScript(cues: List<Cue>, useCueIdAsActor: Boolean = false): AssScript {
        val parser = SrtTagParser()
        val events = cues.mapIndexed { idx, cue ->
            val text = parser.parseCueLines(cue.body)
            val actor = if (useCueIdAsActor && cue.id.isNotEmpty() && cue.id.any { !it.isDigit() }) cue.id else ""
            AssEvent(id = idx.toLong(), row = idx, start = cue.start, end = cue.end, actor = actor, text = text)
        }
        return AssScript.default().withEvents(events.toPersistentList())
    }
}
