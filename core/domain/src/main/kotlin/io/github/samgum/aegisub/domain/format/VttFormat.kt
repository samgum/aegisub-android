package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.edit.VisualTags
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import kotlinx.collections.immutable.toPersistentList
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * WebVTT（`.vtt`）编解码（W3C WebVTT 规范对齐）：
 * - 读取：完整跳过 `WEBVTT` 头部元数据及 `NOTE` / `STYLE` / `REGION` 非提示块（即使内部出现 `-->` 或多行 CSS）；
 *   提取 `<v Speaker>` / `<v.class Speaker>` 语音标签为 `AssEvent.actor`（回退使用非数字提示标识）；
 *   解析 `align:` / `line:` / `position:` 提示设置为 ASS `\an1..9` 与 `\pos(x,y)`。
 * - 写出：跳过 Comment 行，将 `\an1..9` 与 `\pos(x,y)` 导出为 WebVTT 提示设置，`actor` 导出为 `<v Actor>` 或提示标识。
 *
 * @author 伤感咩吖
 */
object VttFormat : SubtitleFormat {
    override val name = "vtt"
    override val extensions = listOf(".vtt")

    private const val DEFAULT_PLAY_RES_X = 384
    private const val DEFAULT_PLAY_RES_Y = 288

    private val voiceTagRe = Regex("""<v(?:\.[^\s>]+)*\s+([^>]+)>""", RegexOption.IGNORE_CASE)
    private val nonCueBlockStartRe = Regex("""^(?:NOTE|STYLE|REGION)(?:$|\s)""", RegexOption.IGNORE_CASE)

    override fun canRead(content: String): Boolean =
        content.removePrefix("\uFEFF").trimStart().startsWith("WEBVTT", ignoreCase = true)

    override fun read(text: String, options: ReadOptions): AssScript {
        val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var i = 0
        // 跳过前导空白与 WEBVTT 首行及其紧随的头部元数据（若紧随时间轴行则立即进入 cue 解析）
        while (i < lines.size && lines[i].isBlank()) i++
        if (i < lines.size && lines[i].trimStart().startsWith("WEBVTT", ignoreCase = true)) {
            i++
            while (i < lines.size && lines[i].isNotBlank() && !TimedText.isTimingLine(lines[i])) {
                i++
            }
        }

        // 预过滤 NOTE / STYLE / REGION 块（直到下一个空行结束）
        val cleanedCueLines = ArrayList<String>(lines.size)
        var inNonCueBlock = false
        var atBlockStart = true
        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank()) {
                inNonCueBlock = false
                atBlockStart = true
                cleanedCueLines += ""
                i++
                continue
            }
            if (inNonCueBlock) {
                i++
                continue
            }
            if (atBlockStart && nonCueBlockStartRe.containsMatchIn(line.trimStart())) {
                inNonCueBlock = true
                atBlockStart = false
                i++
                continue
            }
            atBlockStart = false
            cleanedCueLines += line
            i++
        }

        val cues = TimedText.splitCues(cleanedCueLines.joinToString("\n"))
        val parser = TimedText.SrtTagParser()
        val events = cues.mapIndexed { idx, cue ->
            val rawJoined = cue.body.joinToString("\n")
            val voiceActor = voiceTagRe.find(rawJoined)?.groupValues?.get(1)?.trim().orEmpty()
            val actor = when {
                voiceActor.isNotEmpty() -> TimedText.decodeHtmlEntities(voiceActor)
                cue.id.isNotEmpty() && cue.id.any { !it.isDigit() } -> cue.id
                else -> ""
            }
            var assText = parser.parseCueLines(cue.body)
            val settingTags = parseVttSettingsToAssTags(cue.settings, DEFAULT_PLAY_RES_X, DEFAULT_PLAY_RES_Y)
            if (settingTags.isNotEmpty()) {
                assText = VisualTags.insertTag(assText, settingTags)
            }
            AssEvent(
                id = idx.toLong(),
                row = idx,
                start = cue.start,
                end = cue.end,
                actor = actor,
                text = assText,
            )
        }
        return AssScript.default().withEvents(events.toPersistentList())
    }

    private fun parseVttSettingsToAssTags(settings: String, playResX: Int, playResY: Int): String {
        if (settings.isBlank()) return ""
        var hCol: Int? = null // 0=left, 1=center, 2=right
        var vRow: Int? = null // 0=bottom, 1=middle, 2=top
        var posPctX: Double? = null
        var linePctY: Double? = null

        for (token in settings.split(Regex("\\s+"))) {
            val colon = token.indexOf(':')
            if (colon <= 0) continue
            val key = token.substring(0, colon).lowercase(Locale.ROOT)
            val rawVal = token.substring(colon + 1)
            val mainVal = rawVal.substringBefore(',').lowercase(Locale.ROOT)
            when (key) {
                "align" -> {
                    hCol = when (mainVal) {
                        "start", "left" -> 0
                        "center", "middle" -> 1
                        "end", "right" -> 2
                        else -> hCol
                    }
                }
                "line" -> {
                    if (mainVal.endsWith("%")) {
                        val pct = mainVal.removeSuffix("%").toDoubleOrNull()?.coerceIn(0.0, 100.0)
                        if (pct != null) {
                            linePctY = pct
                            vRow = when {
                                pct <= 33.34 -> 2
                                pct < 66.66 -> 1
                                else -> 0
                            }
                        }
                    } else {
                        val lineNum = mainVal.toDoubleOrNull()
                        if (lineNum != null) {
                            vRow = if (lineNum >= 0.0) 2 else 0
                        }
                    }
                }
                "position" -> {
                    if (mainVal.endsWith("%")) {
                        val pct = mainVal.removeSuffix("%").toDoubleOrNull()?.coerceIn(0.0, 100.0)
                        if (pct != null) {
                            posPctX = pct
                            if (hCol == null) {
                                hCol = when {
                                    pct <= 33.34 -> 0
                                    pct >= 66.66 -> 2
                                    else -> 1
                                }
                            }
                        }
                    }
                }
            }
        }

        if (hCol == null && vRow == null && posPctX == null && linePctY == null) return ""
        val finalCol = hCol ?: 1
        val finalRow = vRow ?: 0
        val an = finalRow * 3 + finalCol + 1
        return buildString {
            if (an in 1..9 && (an != 2 || hCol != null || vRow != null)) {
                append("\\an").append(an)
            }
            if (posPctX != null && linePctY != null) {
                val x = ((posPctX / 100.0) * playResX).roundToInt()
                val y = ((linePctY / 100.0) * playResY).roundToInt()
                append("\\pos(").append(x).append(',').append(y).append(')')
            }
        }
    }

    private fun formatPct(pct: Double): String {
        val clamped = pct.coerceIn(0.0, 100.0)
        val rounded = clamped.roundToInt()
        return if (abs(clamped - rounded) < 0.05) rounded.toString()
        else String.format(Locale.US, "%.1f", clamped).trimEnd('0').trimEnd('.')
    }

    private fun buildVttSettingsFromEvent(e: AssEvent, playResX: Int, playResY: Int): String {
        val an = VisualTags.getAlignment(e.text)
        val pos = VisualTags.getPos(e.text)
        if (an == null && pos == null) return ""

        val parts = mutableListOf<String>()
        if (an != null && an in 1..9) {
            when ((an - 1) % 3) {
                0 -> parts += "align:start"
                2 -> parts += "align:end"
                1 -> if (an != 2) parts += "align:center"
            }
            if (pos == null) {
                when ((an - 1) / 3) {
                    2 -> parts += "line:10%"
                    1 -> parts += "line:50%"
                }
            }
        }
        if (pos != null) {
            val px = (pos.first * 100.0) / playResX.coerceAtLeast(1)
            val py = (pos.second * 100.0) / playResY.coerceAtLeast(1)
            parts += "line:${formatPct(py)}%"
            parts += "position:${formatPct(px)}%"
        }
        return parts.joinToString(" ")
    }

    override fun write(script: AssScript, options: WriteOptions): String = buildString {
        val playResX = script.getScriptInfo("PlayResX")?.toIntOrNull()?.takeIf { it > 0 } ?: DEFAULT_PLAY_RES_X
        val playResY = script.getScriptInfo("PlayResY")?.toIntOrNull()?.takeIf { it > 0 } ?: DEFAULT_PLAY_RES_Y
        appendLine("WEBVTT")
        for (e in script.events) {
            if (e.comment) continue
            appendLine()
            val settings = if (options.stripTags) "" else buildVttSettingsFromEvent(e, playResX, playResY)
            val timingLine = "${e.start.toSrtString().replace(',', '.')} --> ${e.end.toSrtString().replace(',', '.')}"
            if (settings.isNotEmpty()) appendLine("$timingLine $settings") else appendLine(timingLine)
            val html = TimedText.toHtmlText(e, stripTags = options.stripTags, allowFontTag = false)
            if (e.actor.isNotBlank() && !options.stripTags) {
                appendLine("<v ${e.actor}>$html</v>")
            } else {
                appendLine(html)
            }
        }
    }
}
