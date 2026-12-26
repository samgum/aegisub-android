package io.github.samgum.aegisub.domain.model

import io.github.samgum.aegisub.domain.time.SubTime
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 桌面 Aegisub `libaegisub/ass/string_codec.cpp` 行内字符串转义编解码：
 * 用于 `[Aegisub Extradata]` 的键名与 `e` 型文本值无损转义（转义 `<= 0x1F`、`#`、`,`、`:`、`|` 为 `#XX`）。
 */
object AssInlineStringCodec {
    fun encode(input: String): String {
        if (input.isEmpty()) return ""
        val bytes = input.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder(bytes.size + 8)
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            if (b <= 0x1F || b == 0x23 || b == 0x2C || b == 0x3A || b == 0x7C) {
                sb.append(String.format(Locale.US, "#%02X", b))
                i++
            } else if (b < 0x80) {
                sb.append(b.toChar())
                i++
            } else {
                val seqLen = when {
                    b < 0xE0 -> 2
                    b < 0xF0 -> 3
                    else -> 4
                }.coerceAtMost(bytes.size - i)
                sb.append(String(bytes, i, seqLen, Charsets.UTF_8))
                i += seqLen
            }
        }
        return sb.toString()
    }

    fun decode(input: String): String {
        if (input.isEmpty()) return ""
        val raw = input.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream(raw.size)
        var i = 0
        while (i < raw.size) {
            val b = raw[i].toInt() and 0xFF
            if (b == 0x23 && i + 2 < raw.size) {
                val h1 = Character.digit(raw[i + 1].toInt().toChar(), 16)
                val h2 = Character.digit(raw[i + 2].toInt().toChar(), 16)
                if (h1 >= 0 && h2 >= 0) {
                    out.write((h1 shl 4) or h2)
                    i += 3
                    continue
                }
            }
            out.write(b)
            i++
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }
}

/**
 * ASS 事件行（Dialogue/Comment）。
 *
 * @author 伤感咩吖
 */
data class AssEvent(
    val id: Long = 0L,
    val row: Int = -1,
    val comment: Boolean = false,
    val layer: Int = 0,
    val start: SubTime = SubTime.ZERO,
    val end: SubTime = SubTime.ofMillis(5_000),
    val style: String = "Default",
    val actor: String = "",
    val margins: Margins = Margins.ZERO,
    val effect: String = "",
    val text: String = "",
    val extradata: Map<String, String> = emptyMap(),
) {
    /** 去除所有覆盖标签后的纯文本（绘图块视作空）。首次访问后缓存：网格每一帧都会读取，避免重复解析。 */
    val strippedText: String
        by lazy {
            DialogueBlock.parse(text).joinToString("") {
                when (it) {
                    is DialogueBlock.Plain -> it.text
                    else -> ""
                }
            }
        }

    /** 仿桌面 Aegisub「简化标签」显示模式：把每个 `{...}` 覆盖块替换为 `☼`。 */
    val simplifiedText: String
        by lazy { simplifiedText(DRAWING_PLACEHOLDER) }

    /**
     * 同 [simplifiedText]，但绘图块的占位符由调用方传入（UI 层应传本地化后的字符串资源，
     * domain 层不持有任何界面语言文案）。
     */
    fun simplifiedText(drawingLabel: String): String = DialogueBlock.parse(text).joinToString("") {
        when (it) {
            is DialogueBlock.Plain -> it.text
            is DialogueBlock.Override, is DialogueBlock.Comment -> "☼"
            is DialogueBlock.Drawing -> drawingLabel
        }
    }

    /** 持续时间（毫秒，最小为 0）。 */
    val durationMs: Long
        get() = (end.millis - start.millis).coerceAtLeast(0L)

    /** 可见有效字符数（仿桌面 Aegisub CPS 统计：忽略标签、换行 `\N`/`\n`、硬空格 `\h`、空白与标点）。 */
    val visibleCharCount: Int
        by lazy {
            val clean = strippedText
                .replace("\\N", "")
                .replace("\\n", "")
                .replace("\\h", "")
            var count = 0
            for (ch in clean) {
                if (!ch.isWhitespace() && Character.getType(ch) !in PUNCTUATION_TYPES) {
                    count++
                }
            }
            count
        }

    /** 每秒字符数（CPS，Characters Per Second），对齐桌面 Aegisub 网格 CPS 列。 */
    val cps: Int
        by lazy {
            val dur = durationMs
            if (dur <= 0L) 0 else ((visibleCharCount * 1000.0) / dur).roundToInt()
        }

    /**
     * 序列化为 Dialogue/Comment 行。
     * @param msPrecision true=毫秒（H:MM:SS.mmm，3 位），false=厘秒（H:MM:SS.cc，2 位，ASS 标准）。
     * @param ssa true=SSA v4 写法（`Dialogue: Marked=0,...`，首列 Layer 替换为 Marked）。
     * @param extradataIds 非空时在正文前冠以 `{=id1=id2}` 关联标记（对齐桌面 Aegisub `AssDialogue::GetEntryData`）。
     */
    fun toLine(
        msPrecision: Boolean = false,
        ssa: Boolean = false,
        extradataIds: List<Int> = emptyList(),
    ): String {
        val kind = if (comment) "Comment" else "Dialogue"
        val prefix = if (!ssa && extradataIds.isNotEmpty()) {
            "{=" + extradataIds.joinToString("=") + "}"
        } else {
            ""
        }
        val parts = listOf(
            if (ssa) "Marked=0" else layer.toString(),
            start.toAssString(msPrecision),
            end.toAssString(msPrecision),
            sanitizeField(style),
            sanitizeField(actor),
            margins.left.toString(),
            margins.right.toString(),
            margins.vertical.toString(),
            sanitizeField(effect),
            prefix + serializeText(text),
        )
        return "$kind: " + parts.joinToString(",")
    }

    companion object {
        /** 「简化标签」模式下绘图块的语言无关占位符；UI 显示时应改用 [simplifiedText] 传入本地化标签。 */
        const val DRAWING_PLACEHOLDER = "[drawing]"

        private val EXTRADATA_PREFIX_RE = Regex("""^(?:\{(?:=\d+)+\})+""")
        private val EXTRADATA_ID_RE = Regex("""=(\d+)""")

        /** 字段值中的逗号会破坏 10 列结构，与桌面 Aegisub 一致替换为分号。 */
        fun sanitizeField(value: String): String = value.replace(',', ';')

        /** 事件文本中的真实换行必须写成 `\N`，否则保存后的文件会被截断成多行。 */
        fun serializeText(text: String): String =
            text.replace("\r\n", "\\N").replace("\r", "\\N").replace("\n", "\\N")

        /** 剥离行首 `{=0=1}` 附加数据前缀，返回 `(idList, cleanText)`。 */
        fun extractExtradataPrefix(rawText: String): Pair<List<Int>, String> {
            if (!rawText.startsWith("{=")) return emptyList<Int>() to rawText
            val m = EXTRADATA_PREFIX_RE.find(rawText) ?: return emptyList<Int>() to rawText
            val ids = EXTRADATA_ID_RE.findAll(m.value)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .toList()
            return ids to rawText.substring(m.range.last + 1)
        }

        private val PUNCTUATION_TYPES = setOf(
            Character.CONNECTOR_PUNCTUATION.toInt(),
            Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
            Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt(),
        )

        fun parse(line: String, formatFields: List<String>? = null): AssEvent =
            parseWithExtradataIds(line, formatFields).first

        fun parseWithExtradataIds(line: String, formatFields: List<String>? = null): Pair<AssEvent, List<Int>> {
            val trimmed = line.trimStart().trimEnd('\r', '\n')
            val comment = trimmed.startsWith("Comment:", ignoreCase = true)
            val kind = if (comment) "Comment" else "Dialogue"
            require(trimmed.startsWith("$kind:", ignoreCase = true)) { "Not a Dialogue/Comment line: $line" }
            val body = trimmed.substringAfter(':').let { if (it.startsWith(' ')) it.substring(1) else it }

            val normalizedFields = formatFields?.map { it.trim().lowercase(Locale.ROOT) }?.takeIf { it.size >= 2 }
            if (normalizedFields != null) {
                val raw = body.split(",", limit = normalizedFields.size)
                if (raw.size == normalizedFields.size) {
                    fun field(vararg names: String): String? {
                        for (nm in names) {
                            val idx = normalizedFields.indexOf(nm)
                            if (idx >= 0) {
                                return if (idx == normalizedFields.lastIndex) raw[idx] else raw[idx].trim()
                            }
                        }
                        return null
                    }
                    val layerStr = field("layer", "marked") ?: "0"
                    val layerVal = if (layerStr.startsWith("marked=", ignoreCase = true)) 0 else (layerStr.toIntOrNull() ?: 0)
                    val startVal = field("start")?.let { SubTime.parseAss(it) } ?: SubTime.ZERO
                    val endVal = field("end")?.let { SubTime.parseAss(it) } ?: startVal
                    val styleVal = field("style")?.ifEmpty { "Default" } ?: "Default"
                    val actorVal = field("name", "actor") ?: ""
                    val ml = field("marginl")?.toIntOrNull() ?: 0
                    val mr = field("marginr")?.toIntOrNull() ?: 0
                    val mv = field("marginv", "margint")?.toIntOrNull() ?: 0
                    val effectVal = field("effect") ?: ""
                    val rawText = field("text") ?: ""
                    val (extraIds, cleanText) = extractExtradataPrefix(rawText)
                    return AssEvent(
                        comment = comment,
                        layer = layerVal,
                        start = startVal,
                        end = endVal,
                        style = styleVal,
                        actor = actorVal,
                        margins = Margins(ml, mr, mv),
                        effect = effectVal,
                        text = cleanText,
                    ) to extraIds
                }
            }

            val raw = body.split(",", limit = 10)
            require(raw.size == 10) { "Invalid Dialogue line: expected 10 fields, got ${raw.size}" }
            val f = raw.mapIndexed { i, s -> if (i < 9) s.trim() else s }
            val layerVal = if (f[0].startsWith("marked=", ignoreCase = true)) 0 else (f[0].toIntOrNull() ?: 0)
            val (extraIds, cleanText) = extractExtradataPrefix(f[9])
            return AssEvent(
                comment = comment,
                layer = layerVal,
                start = SubTime.parseAss(f[1]),
                end = SubTime.parseAss(f[2]),
                style = f[3],
                actor = f[4],
                margins = Margins(f[5].toIntOrNull() ?: 0, f[6].toIntOrNull() ?: 0, f[7].toIntOrNull() ?: 0),
                effect = f[8],
                text = cleanText,
            ) to extraIds
        }
    }
}
