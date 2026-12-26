package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.edit.VisualTags
import io.github.samgum.aegisub.domain.model.AssColor
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.DialogueBlock
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * MicroDVD (`.sub`) 帧时间码字幕格式（完整复刻桌面 Aegisub `subtitle_format_microdvd.cpp`）：
 * - 同时支持 `{startFrame}{endFrame}Line1|Line2` 与 `[startFrame][endFrame]Line1|Line2`
 * - 支持首行 `{1}{1}<fps>` / `{0}{0}<fps>` 帧率头读写（优先遵循显式传入的 `options.fps`）
 * - 支持 MicroDVD 整行标签（大写 `Y/C/S/F/P`）与单子行标签（小写 `y/c/s/f`，跨 `|` 自动复位）和 ASS 标签双向转换：
 *   `{Y:i/b/u/s}` / `{y:i/b/u/s}`、`{C:$BBGGRR}` / `{c:$BBGGRR}`、`{S:size}` / `{s:size}`、
 *   `{F:font}` / `{f:font}`、`{P:x,y}` ⇄ `\i/\b/\u/\s`、`\c&HBBGGRR&`、`\fs`、`\fn`、`\pos(x,y)`。
 *
 * @author 伤感咩吖
 */
object MicroDvdFormat : SubtitleFormat {
    override val name = "sub"
    override val extensions = listOf(".sub")

    private val LINE_RE = Regex("""^(?:\{(\d+)\}\{(\d+)\}|\[(\d+)\]\[(\d+)\])(.*)$""")
    private val TAG_PREFIX_RE = Regex("""^\{([YyCcSsFfPp]):([^}]*)\}""")
    private const val DEFAULT_FPS = 23.976

    override fun canRead(content: String): Boolean =
        content.removePrefix("\uFEFF").lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?.let { LINE_RE.matches(it) } == true

    private data class MicroStyleState(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val strikeout: Boolean = false,
        val bgrHex: String? = null,
        val fontSize: String? = null,
        val fontName: String? = null,
        val pos: Pair<Int, Int>? = null,
    )

    override fun read(text: String, options: ReadOptions): AssScript {
        val explicitFps = options.fps?.takeIf { it.isFinite() && it in 1.0..240.0 }
        var fps = explicitFps ?: DEFAULT_FPS
        val events = mutableListOf<AssEvent>()
        var nextId = 0L

        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            val m = LINE_RE.matchEntire(raw.trim()) ?: continue
            val fStartStr = m.groupValues[1].ifEmpty { m.groupValues[3] }
            val fEndStr = m.groupValues[2].ifEmpty { m.groupValues[4] }
            val fStart = fStartStr.toLongOrNull() ?: continue
            val fEnd = fEndStr.toLongOrNull() ?: continue
            val body = m.groupValues[5]

            if (nextId == 0L && ((fStart == 1L && fEnd == 1L) || (fStart == 0L && fEnd == 0L))) {
                val strippedHeader = stripLeadingMicroTags(body).trim()
                val declaredFps = strippedHeader.replace(',', '.').toDoubleOrNull()
                if (declaredFps != null && declaredFps in 1.0..240.0) {
                    if (explicitFps == null) fps = declaredFps
                    continue
                }
            }

            val startMs = ((fStart * 1000.0) / fps).roundToLong()
            val endMs = ((fEnd * 1000.0) / fps).roundToLong()
            val assText = microBodyToAss(body)
            events += AssEvent(
                id = nextId,
                row = nextId.toInt(),
                start = SubTime.ofMillis(startMs),
                end = SubTime.ofMillis(endMs.coerceAtLeast(startMs)),
                text = assText,
            )
            nextId++
        }
        return AssScript.default().withEvents(events.toPersistentList())
    }

    private fun stripLeadingMicroTags(s: String): String {
        var cur = s
        while (true) {
            val m = TAG_PREFIX_RE.find(cur) ?: break
            cur = cur.substring(m.range.last + 1)
        }
        return cur
    }

    private fun normalizeMicroBgr(raw: String): String? {
        val clean = raw.trim()
            .removePrefix("$")
            .removePrefix("#")
            .removePrefix("&H")
            .removePrefix("&h")
            .removeSuffix("&")
            .trim()
        if (clean.isEmpty() || clean.length > 6 || clean.any { !it.isDigit() && it.lowercaseChar() !in 'a'..'f' }) {
            return null
        }
        return clean.padStart(6, '0').uppercase(Locale.US)
    }

    private fun microBodyToAss(rawBody: String): String {
        val sublines = rawBody.split('|')
        var globalState = MicroStyleState()
        var currentState = MicroStyleState()
        val out = StringBuilder()

        for ((subIdx, rawSub) in sublines.withIndex()) {
            var rem = rawSub
            var localState = globalState
            while (true) {
                val m = TAG_PREFIX_RE.find(rem) ?: break
                val key = m.groupValues[1][0]
                val value = m.groupValues[2].trim()
                val isGlobal = key.isUpperCase()
                when (key.lowercaseChar()) {
                    'y' -> {
                        val lower = value.lowercase(Locale.ROOT)
                        val b = 'b' in lower
                        val i = 'i' in lower
                        val u = 'u' in lower
                        val s = 's' in lower
                        if (isGlobal) {
                            globalState = globalState.copy(
                                bold = globalState.bold || b,
                                italic = globalState.italic || i,
                                underline = globalState.underline || u,
                                strikeout = globalState.strikeout || s,
                            )
                        }
                        localState = localState.copy(
                            bold = localState.bold || b,
                            italic = localState.italic || i,
                            underline = localState.underline || u,
                            strikeout = localState.strikeout || s,
                        )
                    }
                    'c' -> {
                        val bgr = normalizeMicroBgr(value)
                        if (bgr != null) {
                            if (isGlobal) globalState = globalState.copy(bgrHex = bgr)
                            localState = localState.copy(bgrHex = bgr)
                        }
                    }
                    's' -> {
                        val sz = value.toDoubleOrNull()?.takeIf { it > 0.0 }
                        if (sz != null) {
                            val fmtSz = if (sz % 1.0 == 0.0) sz.toInt().toString() else sz.toString()
                            if (isGlobal) globalState = globalState.copy(fontSize = fmtSz)
                            localState = localState.copy(fontSize = fmtSz)
                        }
                    }
                    'f' -> {
                        if (value.isNotEmpty()) {
                            if (isGlobal) globalState = globalState.copy(fontName = value)
                            localState = localState.copy(fontName = value)
                        }
                    }
                    'p' -> {
                        val parts = value.split(',').map { it.trim() }
                        val px = parts.getOrNull(0)?.toDoubleOrNull()?.roundToInt()
                        val py = parts.getOrNull(1)?.toDoubleOrNull()?.roundToInt()
                        if (px != null && py != null) {
                            globalState = globalState.copy(pos = px to py)
                            localState = localState.copy(pos = px to py)
                        }
                    }
                }
                rem = rem.substring(m.range.last + 1)
            }

            if (subIdx > 0) out.append("\\N")

            val tags = mutableListOf<String>()
            if (subIdx == 0 && localState.pos != null) {
                tags += "\\pos(${localState.pos.first},${localState.pos.second})"
            }
            if (localState.bold != currentState.bold) tags += "\\b${if (localState.bold) 1 else 0}"
            if (localState.italic != currentState.italic) tags += "\\i${if (localState.italic) 1 else 0}"
            if (localState.underline != currentState.underline) tags += "\\u${if (localState.underline) 1 else 0}"
            if (localState.strikeout != currentState.strikeout) tags += "\\s${if (localState.strikeout) 1 else 0}"
            if (localState.bgrHex != currentState.bgrHex) {
                tags += if (localState.bgrHex != null) "\\c&H${localState.bgrHex}&" else "\\c"
            }
            if (localState.fontName != currentState.fontName) {
                tags += if (localState.fontName != null) "\\fn${localState.fontName}" else "\\fn"
            }
            if (localState.fontSize != currentState.fontSize) {
                tags += if (localState.fontSize != null) "\\fs${localState.fontSize}" else "\\fs"
            }

            if (tags.isNotEmpty()) {
                out.append('{').append(tags.joinToString("")).append('}')
            }
            out.append(rem)
            currentState = localState.copy(pos = globalState.pos)
        }
        return out.toString()
    }

    private fun formatFpsHeader(fps: Double): String {
        val rounded = fps.roundToInt()
        return if (abs(fps - rounded) < 1e-6) rounded.toString()
        else String.format(Locale.US, "%.3f", fps).trimEnd('0').trimEnd('.')
    }

    override fun write(script: AssScript, options: WriteOptions): String = buildString {
        val fps = options.fps?.takeIf { it.isFinite() && it in 1.0..240.0 } ?: DEFAULT_FPS
        appendLine("{1}{1}${formatFpsHeader(fps)}")
        for (event in script.events) {
            if (event.comment) continue
            val fStart = ((event.start.millis * fps) / 1000.0).roundToLong()
            val fEnd = ((event.end.millis * fps) / 1000.0).roundToLong()
            val body = if (options.stripTags) {
                event.strippedText.replace("\\N", "|").replace("\\n", "|").replace("\n", "|")
            } else {
                assToMicroBody(event.text)
            }
            appendLine("{$fStart}{$fEnd}$body")
        }
    }

    private data class SublineStyled(
        val text: String,
        val state: MicroStyleState,
    )

    private fun assToMicroBody(assText: String): String {
        val pos = VisualTags.getPos(assText)
        var cur = MicroStyleState()
        val sublines = mutableListOf<SublineStyled>()
        val curBuf = StringBuilder()
        var sublineStyle: MicroStyleState? = null

        fun flushSubline() {
            sublines += SublineStyled(curBuf.toString(), sublineStyle ?: cur)
            curBuf.setLength(0)
            sublineStyle = null
        }

        for (block in DialogueBlock.parse(assText)) {
            when (block) {
                is DialogueBlock.Override -> {
                    for (tag in block.tags) {
                        val v = tag.rawValue.trim()
                        when (tag.name.lowercase(Locale.ROOT)) {
                            "r" -> cur = MicroStyleState()
                            "b" -> {
                                val on = when {
                                    v.isEmpty() || v == "0" -> false
                                    v == "1" -> true
                                    else -> (v.toIntOrNull() ?: 0) >= 600
                                }
                                cur = cur.copy(bold = on)
                            }
                            "i" -> cur = cur.copy(italic = v == "1" || (v.toIntOrNull() ?: 0) > 0)
                            "u" -> cur = cur.copy(underline = v == "1" || (v.toIntOrNull() ?: 0) > 0)
                            "s" -> cur = cur.copy(strikeout = v == "1" || (v.toIntOrNull() ?: 0) > 0)
                            "c", "1c" -> {
                                if (v.isEmpty()) {
                                    cur = cur.copy(bgrHex = null)
                                } else {
                                    val col = AssColor.parseAssOrNull(v)
                                    if (col != null) {
                                        cur = cur.copy(
                                            bgrHex = String.format(Locale.US, "%02X%02X%02X", col.b, col.g, col.r),
                                        )
                                    }
                                }
                            }
                            "fn" -> cur = cur.copy(fontName = v.ifEmpty { null })
                            "fs" -> {
                                val sz = v.toDoubleOrNull()?.takeIf { it > 0.0 }
                                cur = cur.copy(
                                    fontSize = sz?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() },
                                )
                            }
                        }
                    }
                }
                is DialogueBlock.Plain -> {
                    val normalized = block.text.replace("\r\n", "\n").replace("\\N", "\n").replace("\\n", "\n")
                    val parts = normalized.split('\n')
                    for ((idx, part) in parts.withIndex()) {
                        if (idx > 0) flushSubline()
                        if (part.isNotEmpty() && sublineStyle == null) {
                            sublineStyle = cur
                        }
                        curBuf.append(part)
                    }
                }
                else -> Unit
            }
        }
        flushSubline()

        if (sublines.isEmpty()) return ""

        val allBold = sublines.all { it.state.bold }
        val allItalic = sublines.all { it.state.italic }
        val allUnderline = sublines.all { it.state.underline }
        val allStrikeout = sublines.all { it.state.strikeout }
        val commonColor = sublines.first().state.bgrHex?.takeIf { c -> sublines.all { it.state.bgrHex == c } }
        val commonFont = sublines.first().state.fontName?.takeIf { f -> sublines.all { it.state.fontName == f } }
        val commonSize = sublines.first().state.fontSize?.takeIf { s -> sublines.all { it.state.fontSize == s } }

        val globalPrefix = buildString {
            if (pos != null) append("{P:${pos.first},${pos.second}}")
            val yFlags = buildString {
                if (allBold) append('b')
                if (allItalic) append('i')
                if (allUnderline) append('u')
                if (allStrikeout) append('s')
            }
            if (yFlags.isNotEmpty()) append("{Y:$yFlags}")
            if (commonColor != null) append("{C:\$$commonColor}")
            if (commonFont != null) append("{F:$commonFont}")
            if (commonSize != null) append("{S:$commonSize}")
        }

        val renderedSublines = sublines.mapIndexed { idx, sub ->
            buildString {
                if (idx == 0) append(globalPrefix)
                val st = sub.state
                val localY = buildString {
                    if (st.bold && !allBold) append('b')
                    if (st.italic && !allItalic) append('i')
                    if (st.underline && !allUnderline) append('u')
                    if (st.strikeout && !allStrikeout) append('s')
                }
                if (localY.isNotEmpty()) append("{y:$localY}")
                if (st.bgrHex != null && st.bgrHex != commonColor) append("{c:\$${st.bgrHex}}")
                if (st.fontName != null && st.fontName != commonFont) append("{f:${st.fontName}}")
                if (st.fontSize != null && st.fontSize != commonSize) append("{s:${st.fontSize}}")
                append(sub.text)
            }
        }
        return renderedSublines.joinToString("|")
    }
}
