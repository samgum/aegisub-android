package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.model.AssAttachment
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.AttachmentGroup
import kotlinx.collections.immutable.toPersistentList

/**
 * ASS (V4+) / SSA (V4) 编解码（支持 `[Script Info]`、`[V4+ Styles]`、`[Events]` 以及 `[Fonts]` / `[Graphics]` 内嵌附件无损往返）。
 *
 * 解析要点（对齐 Aegisub `ass_parser.cpp`）：
 * - 附件段内的 UUEncoded 数据行先于段头判断：数据字符集（33..96）包含 `[` 与 `]`，一行 80 字符的数据完全可能以 `[` 开头、`]` 结尾。
 * - `[V4 Styles]` 的样式按 SSA v4 的 18 列布局解释（十进制颜色、SSA Alignment 编号），`Format:` 行存在时按字段名取值。
 * - 正文（Dialogue 第 10 列）不做 trim，首尾空格原样保留。
 *
 * @author 伤感咩吖
 */
class AssFormatBase(private val ssaMode: Boolean = false) : SubtitleFormat {
    override val name: String = if (ssaMode) "ssa" else "ass"
    override val extensions: List<String> = if (ssaMode) listOf(".ssa") else listOf(".ass")

    override fun canRead(content: String): Boolean =
        content.contains("[Script Info]", ignoreCase = true)

    private enum class Section { INFO, STYLES, STYLES_SSA, EVENTS, FONTS, GRAPHICS, OTHER }

    override fun read(text: String, options: ReadOptions): AssScript {
        val info = mutableListOf<AssInfo>()
        val styles = mutableListOf<AssStyle>()
        val events = mutableListOf<AssEvent>()
        val attachments = mutableListOf<AssAttachment>()

        var section = Section.INFO
        var eventIdx = 0L
        var pendingAttName: String? = null
        var pendingAttGroup: AttachmentGroup? = null
        val pendingAttData = StringBuilder()
        var styleFormatFields: List<String>? = null

        fun flushAttachment() {
            val name = pendingAttName
            val grp = pendingAttGroup
            if (name != null && grp != null && pendingAttData.isNotEmpty()) {
                attachments += AssAttachment(name, grp, pendingAttData.toString().trimEnd('\r', '\n'))
            }
            pendingAttName = null
            pendingAttGroup = null
            pendingAttData.setLength(0)
        }

        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue

            val knownSection = when (line.lowercase()) {
                "[script info]" -> Section.INFO
                "[v4+ styles]", "[v4 styles+]" -> Section.STYLES
                "[v4 styles]" -> Section.STYLES_SSA
                "[events]" -> Section.EVENTS
                "[fonts]" -> Section.FONTS
                "[graphics]" -> Section.GRAPHICS
                else -> null
            }
            val inAttachmentSection = section == Section.FONTS || section == Section.GRAPHICS
            val isSectionHeader = line.startsWith("[") && line.endsWith("]") && line.length > 2
            // 附件数据行可能形如 "[q!A...z]"：未知段头若符合 UUEncode 数据行格式则按数据处理；已知标准段头始终切换段落。
            val looksLikeUuData = line.length <= 80 && line.all { it.code in 33..96 }

            if (knownSection != null || (isSectionHeader && !(inAttachmentSection && pendingAttName != null && looksLikeUuData))) {
                flushAttachment()
                styleFormatFields = null
                section = knownSection ?: Section.OTHER
                continue
            }

            when (section) {
                Section.FONTS, Section.GRAPHICS -> {
                    val grp = if (section == Section.FONTS) AttachmentGroup.FONT else AttachmentGroup.GRAPHIC
                    if (line.startsWith("fontname:", ignoreCase = true) || line.startsWith("filename:", ignoreCase = true)) {
                        flushAttachment()
                        pendingAttName = line.substringAfter(':').trim()
                        pendingAttGroup = grp
                    } else if (pendingAttName != null) {
                        if (pendingAttData.isNotEmpty()) pendingAttData.append('\n')
                        pendingAttData.append(line)
                    }
                }
                Section.STYLES, Section.STYLES_SSA -> {
                    when {
                        line.startsWith("Format:", ignoreCase = true) ->
                            styleFormatFields = line.substringAfter(':').split(',').map { it.trim() }
                        line.startsWith("Style:", ignoreCase = true) -> {
                            val parsed = runCatching {
                                AssStyle.parse(line, ssa = section == Section.STYLES_SSA, formatFields = styleFormatFields)
                            }.getOrElse {
                                // Format 行与实际列数不符时退回按位置解析，尽量不丢样式
                                runCatching { AssStyle.parse(line, ssa = false, formatFields = null) }.getOrNull()
                            }
                            parsed?.let { styles += it }
                        }
                    }
                }
                Section.EVENTS -> {
                    when {
                        line.startsWith("Dialogue:", ignoreCase = true) ||
                            line.startsWith("Comment:", ignoreCase = true) ->
                            runCatching { AssEvent.parse(raw) }
                                .getOrNull()
                                ?.let { events += it.copy(id = eventIdx++, row = events.size) }
                    }
                }
                Section.INFO -> {
                    if (AssInfo.isVerbatimLine(line)) {
                        info += AssInfo.rawLine(raw.trimEnd('\r', '\n'))
                    } else {
                        AssInfo.parse(line)?.let { info += it }
                    }
                }
                Section.OTHER -> Unit
            }
        }
        flushAttachment()

        return AssScript(
            info = info.toPersistentList(),
            styles = styles.toPersistentList(),
            events = events.toPersistentList(),
            attachments = attachments.toPersistentList(),
        )
    }

    override fun write(script: AssScript, options: WriteOptions): String = buildString {
        val scriptType = if (ssaMode) "v4.00" else "v4.00+"
        val msPrecision = options.timePrecision == TimePrecision.THREE_MS

        appendLine("[Script Info]")
        val infoLines = script.info.toMutableList()
        val scriptTypeIdx = infoLines.indexOfFirst { it.key.equals("ScriptType", true) }
        if (scriptTypeIdx >= 0) {
            // 以当前格式的类型为准，避免把 .ass 另存为 .ssa 后仍写着 v4.00+
            infoLines[scriptTypeIdx] = AssInfo("ScriptType", scriptType)
        } else {
            infoLines.add(0, AssInfo("ScriptType", scriptType))
        }
        infoLines.forEach { appendLine(it.toLine()) }
        appendLine()

        appendLine(if (ssaMode) "[V4 Styles]" else "[V4+ Styles]")
        if (ssaMode) {
            appendLine("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, TertiaryColour, OutlineColour, Bold, Italic, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, AlphaLevel, Encoding")
        } else {
            appendLine("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding")
        }
        (if (script.styles.isEmpty()) listOf(AssStyle()) else script.styles).forEach {
            appendLine(if (ssaMode) it.toSsaStyleLine() else it.toStyleLine())
        }

        // 与 Aegisub 的写出顺序一致：[Fonts] / [Graphics] 位于 [Events] 之前
        val fonts = script.attachments.filter { it.group == AttachmentGroup.FONT }
        if (fonts.isNotEmpty()) {
            appendLine()
            appendLine("[Fonts]")
            fonts.forEach { appendLine(it.toAssLines()) }
        }

        val graphics = script.attachments.filter { it.group == AttachmentGroup.GRAPHIC }
        if (graphics.isNotEmpty()) {
            appendLine()
            appendLine("[Graphics]")
            graphics.forEach { appendLine(it.toAssLines()) }
        }

        appendLine()
        appendLine("[Events]")
        if (ssaMode) {
            appendLine("Format: Marked, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
        } else {
            appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
        }
        script.events.forEach { appendLine(it.toLine(msPrecision, ssa = ssaMode)) }
    }
}

object AssFormat : SubtitleFormat by AssFormatBase(ssaMode = false)
object SsaFormat : SubtitleFormat by AssFormatBase(ssaMode = true)
