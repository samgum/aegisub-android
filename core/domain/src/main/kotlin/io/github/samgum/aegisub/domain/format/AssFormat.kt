package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.model.AssAttachment
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssInlineStringCodec
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.AssUuCodec
import io.github.samgum.aegisub.domain.model.AttachmentGroup
import kotlinx.collections.immutable.toPersistentList

/**
 * ASS (V4+) / SSA (V4) 编解码（支持 `[Script Info]`、`[Aegisub Project Garbage]`、`[V4+ Styles]`、
 * `[Fonts]` / `[Graphics]`、`[Events]` 自定义 `Format:` 列顺序及 `[Aegisub Extradata]` 无损往返）。
 *
 * @author 伤感咩吖
 */
class AssFormatBase(private val ssaMode: Boolean = false) : SubtitleFormat {
    override val name: String = if (ssaMode) "ssa" else "ass"
    override val extensions: List<String> = if (ssaMode) listOf(".ssa") else listOf(".ass")

    override fun canRead(content: String): Boolean =
        content.contains("[Script Info]", ignoreCase = true)

    private enum class Section {
        INFO,
        PROJECT_GARBAGE,
        STYLES,
        STYLES_SSA,
        EVENTS,
        FONTS,
        GRAPHICS,
        EXTRADATA,
        OTHER,
    }

    private val extradataLineRe = Regex("""^Data:\s*(\d+),([^,]*),([eu])(.*)$""")

    override fun read(text: String, options: ReadOptions): AssScript {
        val info = mutableListOf<AssInfo>()
        val properties = LinkedHashMap<String, String>()
        val styles = mutableListOf<AssStyle>()
        val rawEvents = mutableListOf<Pair<AssEvent, List<Int>>>()
        val attachments = mutableListOf<AssAttachment>()
        val extradataTable = LinkedHashMap<Int, Pair<String, String>>()

        var section = Section.INFO
        var eventIdx = 0L
        var pendingAttName: String? = null
        var pendingAttGroup: AttachmentGroup? = null
        val pendingAttData = StringBuilder()
        var styleFormatFields: List<String>? = null
        var eventFormatFields: List<String>? = null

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
            val sanitizedRaw = raw.replace('\u0000', '\uFFFD')
            val line = sanitizedRaw.trim()
            if (line.isEmpty()) continue

            val knownSection = when (line.lowercase()) {
                "[script info]" -> Section.INFO
                "[aegisub project garbage]" -> Section.PROJECT_GARBAGE
                "[v4+ styles]", "[v4 styles+]" -> Section.STYLES
                "[v4 styles]" -> Section.STYLES_SSA
                "[events]" -> Section.EVENTS
                "[fonts]" -> Section.FONTS
                "[graphics]" -> Section.GRAPHICS
                "[aegisub extradata]" -> Section.EXTRADATA
                else -> null
            }
            val inAttachmentSection = section == Section.FONTS || section == Section.GRAPHICS
            val isSectionHeader = line.startsWith("[") && line.endsWith("]") && line.length > 2
            val looksLikeUuData = line.length <= 80 && line.all { it.code in 33..96 }

            if (knownSection != null || (isSectionHeader && !(inAttachmentSection && pendingAttName != null && looksLikeUuData))) {
                flushAttachment()
                styleFormatFields = null
                eventFormatFields = null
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
                                runCatching { AssStyle.parse(line, ssa = false, formatFields = null) }.getOrNull()
                            }
                            parsed?.let { styles += it }
                        }
                    }
                }
                Section.EVENTS -> {
                    when {
                        line.startsWith("Format:", ignoreCase = true) ->
                            eventFormatFields = line.substringAfter(':').split(',').map { it.trim() }
                        line.startsWith("Dialogue:", ignoreCase = true) ||
                            line.startsWith("Comment:", ignoreCase = true) -> {
                            val parsed = runCatching {
                                AssEvent.parseWithExtradataIds(sanitizedRaw, eventFormatFields)
                            }.getOrElse {
                                runCatching { AssEvent.parseWithExtradataIds(sanitizedRaw, null) }.getOrNull()
                            }
                            parsed?.let { (ev, extraIds) ->
                                rawEvents += ev.copy(id = eventIdx++, row = rawEvents.size) to extraIds
                            }
                        }
                    }
                }
                Section.INFO -> {
                    if (AssInfo.isVerbatimLine(line)) {
                        info += AssInfo.rawLine(sanitizedRaw.trimEnd('\r', '\n'))
                    } else if (!line.startsWith("Collisions:", ignoreCase = true)) {
                        AssInfo.parse(line)?.let { info += it }
                    } else {
                        AssInfo.parse(line)?.let { info += it }
                    }
                }
                Section.PROJECT_GARBAGE -> {
                    if (!line.startsWith(";")) {
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            val k = line.substring(0, colon).trim()
                            val v = line.substring(colon + 1).trimStart()
                            if (k.isNotEmpty()) properties[k] = v
                        }
                    }
                }
                Section.EXTRADATA -> {
                    val m = extradataLineRe.matchEntire(sanitizedRaw.trimEnd('\r', '\n').trimStart())
                    if (m != null) {
                        val id = m.groupValues[1].toIntOrNull()
                        if (id != null) {
                            val key = AssInlineStringCodec.decode(m.groupValues[2])
                            val mode = m.groupValues[3]
                            val payload = m.groupValues[4]
                            val decodedValue = when (mode) {
                                "e" -> AssInlineStringCodec.decode(payload)
                                "u" -> AssUuCodec.decode(payload).toString(Charsets.UTF_8)
                                else -> ""
                            }
                            extradataTable[id] = key to decodedValue
                        }
                    }
                }
                Section.OTHER -> Unit
            }
        }
        flushAttachment()

        val resolvedEvents = if (extradataTable.isEmpty()) {
            rawEvents.map { it.first }
        } else {
            rawEvents.map { (ev, ids) ->
                if (ids.isEmpty()) {
                    ev
                } else {
                    val map = LinkedHashMap<String, String>()
                    for (extraId in ids) {
                        val entry = extradataTable[extraId] ?: continue
                        map[entry.first] = entry.second
                    }
                    if (map.isEmpty()) ev else ev.copy(extradata = map)
                }
            }
        }

        return AssScript(
            info = info.toPersistentList(),
            styles = styles.toPersistentList(),
            events = resolvedEvents.toPersistentList(),
            attachments = attachments.toPersistentList(),
            properties = if (properties.isEmpty()) emptyMap() else properties,
        )
    }

    override fun write(script: AssScript, options: WriteOptions): String = buildString {
        val scriptType = if (ssaMode) "v4.00" else "v4.00+"
        val msPrecision = options.timePrecision == TimePrecision.THREE_MS

        appendLine("[Script Info]")
        val infoLines = script.info.toMutableList()
        val scriptTypeIdx = infoLines.indexOfFirst { it.key.equals("ScriptType", true) }
        if (scriptTypeIdx >= 0) {
            infoLines[scriptTypeIdx] = AssInfo("ScriptType", scriptType)
        } else {
            infoLines.add(0, AssInfo("ScriptType", scriptType))
        }
        infoLines.forEach { appendLine(it.toLine()) }

        if (!ssaMode && script.properties.isNotEmpty()) {
            appendLine()
            appendLine("[Aegisub Project Garbage]")
            for ((k, v) in script.properties) {
                if (k.isNotBlank() && v.isNotEmpty()) {
                    append(k.trim()).append(": ").appendLine(v)
                }
            }
        }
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

        val extradataPool = LinkedHashMap<Pair<String, String>, Int>()
        val eventExtradataIds = Array<List<Int>>(script.events.size) { idx ->
            val ev = script.events[idx]
            if (ssaMode || ev.extradata.isEmpty()) {
                emptyList()
            } else {
                ev.extradata.map { (k, v) ->
                    extradataPool.getOrPut(k to v) { extradataPool.size }
                }.sorted()
            }
        }

        appendLine()
        appendLine("[Events]")
        if (ssaMode) {
            appendLine("Format: Marked, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
        } else {
            appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
        }
        script.events.forEachIndexed { idx, ev ->
            appendLine(ev.toLine(msPrecision, ssa = ssaMode, extradataIds = eventExtradataIds[idx]))
        }

        if (!ssaMode && extradataPool.isNotEmpty()) {
            appendLine()
            appendLine("[Aegisub Extradata]")
            for ((pair, id) in extradataPool) {
                val (key, value) = pair
                val encodedKey = AssInlineStringCodec.encode(key)
                val encodedVal = AssInlineStringCodec.encode(value)
                val rawBytes = value.toByteArray(Charsets.UTF_8)
                append("Data: ").append(id).append(',').append(encodedKey).append(',')
                if (4L * rawBytes.size < 3L * encodedVal.toByteArray(Charsets.UTF_8).size) {
                    append('u').appendLine(AssUuCodec.encode(rawBytes, insertLineBreaks = false))
                } else {
                    append('e').appendLine(encodedVal)
                }
            }
        }
    }
}

object AssFormat : SubtitleFormat by AssFormatBase(ssaMode = false)
object SsaFormat : SubtitleFormat by AssFormatBase(ssaMode = true)
