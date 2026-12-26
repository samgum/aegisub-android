package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.DialogueBlock
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList

/**
 * 基于时间轴的文本字幕格式（SRT / WebVTT）共用的解析与导出工具。
 *
 * - 识别 `HH:MM:SS.mmm` / `MM:SS.mmm`（`.`/`,` 皆可，小数 1~3 位），并忽略其后的行内设置（如 VTT 的 `align:start`、SRT 的 `X1:...` 坐标）。
 * - 把 `<i>/<b>/<u>/<s>/<font color>` 等 HTML 行内标记转换为 ASS 覆盖标签；导出时再转回去。
 *
 * @author 伤感咩吖
 */
object TimedText {

    private val timestamp = Regex("""(?<![\d:])(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})(?!\d)""")

    /** 一行里出现的两个时间戳（开始、结束）；不足两个返回 null。 */
    fun parseTiming(line: String): Pair<SubTime, SubTime>? {
        val m = timestamp.findAll(line).toList()
        if (m.size < 2) return null
        return parseTimestamp(m[0]) to parseTimestamp(m[1])
    }

    /** 该行是否为时间轴行（含 "-->" 且带两个时间戳）。 */
    fun isTimingLine(line: String): Boolean = line.contains("-->") && timestamp.findAll(line).take(2).toList().size == 2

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

    /** 一条字幕提示（cue）的内容：正文各行。 */
    data class Cue(val start: SubTime, val end: SubTime, val body: List<String>, val id: String = "")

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
                // 空行结束当前提示；但其后的非空行可能是下一提示的标识行
                if (current != null) {
                    flush()
                    current = null
                }
                pendingId = ""
                continue
            }
            val timing = parseTiming(line)
            if (timing != null && line.contains("-->")) {
                flush()
                current = Cue(timing.first, timing.second, emptyList(), id = pendingId)
                pendingId = ""
                continue
            }
            if (current == null) {
                // 时间轴之前的非空行是提示标识（VTT）或序号（SRT）
                pendingId = line.trim()
            } else {
                body += line
            }
        }
        flush()
        return cues
    }

    private val colorTag = Regex("""<font\s+[^>]*color\s*=\s*["']?([^"'\s>]+)["']?[^>]*>""", RegexOption.IGNORE_CASE)
    private val simpleTag = Regex("""<\s*/?\s*([ibiubus]|em|strong|del|ruby|rt|v|c|lang)\b[^>]*>""", RegexOption.IGNORE_CASE)

    /** HTML 行内标记 → ASS 覆盖标签。 */
    fun htmlToAss(bodyLine: String): String {
        var s = bodyLine.replace(Regex("""<\s*br\s*/?\s*>""", RegexOption.IGNORE_CASE), "\\N")
        s = colorTag.replace(s) { m ->
            val v = m.groupValues[1].trim()
            val hex = v.removePrefix("#")
            val rgb = hex.toLongOrNull(16)?.toInt()
            if (rgb != null && hex.length == 6) {
                val r = (rgb shr 16) and 0xFF; val g = (rgb shr 8) and 0xFF; val b = rgb and 0xFF
                "{\\c&H${"%02X%02X%02X".format(java.util.Locale.US, b, g, r)}&}"
            } else "" // 命名色不转换，仅去掉标签
        }
        s = simpleTag.replace(s) { m ->
            val whole = m.value
            val closing = whole.contains("</")
            when (m.groupValues[1].lowercase()) {
                "i", "em" -> if (closing) "{\\i0}" else "{\\i1}"
                "b", "strong" -> if (closing) "{\\b0}" else "{\\b1}"
                "u" -> if (closing) "{\\u0}" else "{\\u1}"
                "s", "del" -> if (closing) "{\\s0}" else "{\\s1}"
                else -> "" // <v Name> <c.class> <ruby> <rt> <lang> 去掉
            }
        }
        return s.replace(Regex("""</?\s*font\s*>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<[^>]+>"""), "") // 其余未知标签剥离
    }

    /** 把 ASS 事件正文导出为 SRT/VTT 风格：`\N`→换行、`\h`→空格、`{\b\i\u\s}`→HTML 标签，其余标签剥离。 */
    fun toHtmlText(event: AssEvent): String = buildString {
        var b = false; var i = false; var u = false; var s = false
        fun closeIfNeeded() {
            if (s) { append("</s>"); s = false }
            if (u) { append("</u>"); u = false }
            if (i) { append("</i>"); i = false }
            if (b) { append("</b>"); b = false }
        }
        for (block in DialogueBlock.parse(event.text)) {
            when (block) {
                is DialogueBlock.Plain -> append(block.text.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " "))
                is DialogueBlock.Override -> for (tag in block.tags) {
                    val on = tag.rawValue.trim() != "0"
                    when (tag.name.lowercase()) {
                        "b" -> { if (on != b) { if (on) append("<b>") else append("</b>"); b = on } }
                        "i" -> { if (on != i) { if (on) append("<i>") else append("</i>"); i = on } }
                        "u" -> { if (on != u) { if (on) append("<u>") else append("</u>"); u = on } }
                        "s" -> { if (on != s) { if (on) append("<s>") else append("</s>"); s = on } }
                    }
                }
                else -> Unit
            }
        }
        closeIfNeeded()
    }

    /** 纯文本导出：`\N`→换行、`\h`→空格。 */
    fun toPlainText(event: AssEvent): String = event.strippedText
        .replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")

    /** 把切好的提示转为 ASS 事件（正文行以 `\N` 连接，HTML 标记转为 ASS 标签）。 */
    fun cuesToScript(cues: List<Cue>, useCueIdAsActor: Boolean = false): AssScript {
        val events = cues.mapIndexed { idx, cue ->
            val text = cue.body.map { htmlToAss(it.trim()) }.joinToString("\\N")
            val actor = if (useCueIdAsActor && cue.id.isNotEmpty() && cue.id.any { !it.isDigit() }) cue.id else ""
            AssEvent(id = idx.toLong(), row = idx, start = cue.start, end = cue.end, actor = actor, text = text)
        }
        return AssScript.default().withEvents(events.toPersistentList())
    }
}

