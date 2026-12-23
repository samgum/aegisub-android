package io.github.samgum.aegisub.domain.model

import io.github.samgum.aegisub.domain.time.SubTime
import kotlin.math.roundToInt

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
) {
    /** 去除所有覆盖标签后的纯文本（绘图块视作空）。首次访问后缓存：网格每一帧都会读取，避免重复解析。 */
    val strippedText: String
        by lazy { DialogueBlock.parse(text).joinToString("") {
            when (it) {
                is DialogueBlock.Plain -> it.text
                else -> ""
            }
        } }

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
     */
    fun toLine(msPrecision: Boolean = false, ssa: Boolean = false): String {
        val kind = if (comment) "Comment" else "Dialogue"
        val parts = listOf(
            if (ssa) "Marked=0" else layer.toString(), start.toAssString(msPrecision), end.toAssString(msPrecision),
            sanitizeField(style), sanitizeField(actor),
            margins.left.toString(), margins.right.toString(), margins.vertical.toString(), sanitizeField(effect),
            serializeText(text),
        )
        return "$kind: " + parts.joinToString(",")
    }

    companion object {
        /** 「简化标签」模式下绘图块的语言无关占位符；UI 显示时应改用 [simplifiedText] 传入本地化标签。 */
        const val DRAWING_PLACEHOLDER = "[drawing]"

        /** 字段值中的逗号会破坏 10 列结构，与桌面 Aegisub 一致替换为分号。 */
        fun sanitizeField(value: String): String = value.replace(',', ';')

        /** 事件文本中的真实换行必须写成 `\N`，否则保存后的文件会被截断成多行。 */
        fun serializeText(text: String): String =
            text.replace("\r\n", "\\N").replace("\r", "\\N").replace("\n", "\\N")
        private val PUNCTUATION_TYPES = setOf(
            Character.CONNECTOR_PUNCTUATION.toInt(),
            Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
            Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt(),
        )

        fun parse(line: String): AssEvent {
            // 只去掉行首空白与行尾换行符：正文（第 10 列）的首尾空格必须原样保留，与桌面 Aegisub 一致。
            val trimmed = line.trimStart().trimEnd('\r', '\n')
            val comment = trimmed.startsWith("Comment:", ignoreCase = true)
            val kind = if (comment) "Comment" else "Dialogue"
            require(trimmed.startsWith("$kind:", ignoreCase = true)) { "Not a Dialogue/Comment line: $line" }
            val body = trimmed.substringAfter(":").trimStart()
            // 前 9 字段按逗号切并去空白，第 10 个（文本）保留全部（含逗号、首尾空格）
            val raw = body.split(",", limit = 10)
            require(raw.size == 10) { "Invalid Dialogue line: expected 10 fields, got ${raw.size}" }
            val f = raw.mapIndexed { i, s -> if (i < 9) s.trim() else s }
            return AssEvent(
                comment = comment,
                layer = f[0].toIntOrNull() ?: 0,
                start = SubTime.parseAss(f[1]),
                end = SubTime.parseAss(f[2]),
                style = f[3],
                actor = f[4],
                margins = Margins(f[5].toIntOrNull() ?: 0, f[6].toIntOrNull() ?: 0, f[7].toIntOrNull() ?: 0),
                effect = f[8],
                text = f[9],
            )
        }
    }
}
