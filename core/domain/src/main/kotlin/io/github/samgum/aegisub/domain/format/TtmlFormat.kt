package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.edit.KaraokeSyllables
import io.github.samgum.aegisub.domain.edit.ScriptInfoOps
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToLong

/**
 * TTML (Timed Text Markup Language) / DFXP 字幕与 Apple Music 逐词歌词编解码
 * （完整复刻 samgum/Aegisub SGMY `subtitle_format_ttml.cpp` 并支持富元数据双向导出）：
 * - 支持带长 XML 声明 / 注释 / DOCTYPE 前导的 `canRead` 嗅探
 * - 支持时钟时间（`HH:MM:SS.mmm`、`MM:SS.mmm`、`SS.mmm`）与偏移时间（`ms`、`s`、`m`、`h`）
 * - 支持 `<head>` 中的 `<ttm:title>`、`<ttm:agent xml:id="...">` ↔ `AssEvent.actor`
 * - 支持 `<iTunesMetadata>` 中的 `<translations>` 与 `<transliterations>` 按 `itunes:key` 关联导入
 * - 支持 `<div itunes:songPart="...">` 段落标记
 * - 支持 `<span ttm:role="x-bg">` 内嵌多层逐词 `<span>`（`hasTimedChildSpan` 递归展开）拆分为并行和声行
 *
 * @author 伤感咩吖
 */
object TtmlFormat : SubtitleFormat {
    override val name = "ttml"
    override val extensions = listOf(".ttml", ".dfxp")

    private val ROOT_TT_RE = Regex("""<(?:[a-zA-Z0-9_-]+:)?tt(?:\s|>|/)""")

    private data class TtmlSegment(
        val beginMs: Long,
        val endMs: Long,
        val text: String,
        val bg: Boolean = false,
    )

    private data class TtmlParagraph(
        val beginMs: Long,
        val endMs: Long,
        val text: String,
        val actor: String = "",
        val effect: String = "",
    )

    override fun canRead(content: String): Boolean {
        val trimmed = content.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (!trimmed.startsWith("<")) return false
        return ROOT_TT_RE.containsMatchIn(trimmed.take(8192))
    }

    /** 解析 TTML 时钟或偏移时间为毫秒；非法返回 -1L。 */
    internal fun parseTtmlTimeMs(raw: String): Long {
        val value = raw.trim()
        if (value.isEmpty() || value.length >= 64) return -1L

        val lastChar = value.last()
        if (!lastChar.isDigit()) {
            val (numStr, scale) = when {
                value.endsWith("ms") -> value.dropLast(2) to 1.0
                value.endsWith("s") -> value.dropLast(1) to 1_000.0
                value.endsWith("m") -> value.dropLast(1) to 60_000.0
                value.endsWith("h") -> value.dropLast(1) to 3_600_000.0
                else -> return -1L
            }
            val amount = numStr.toDoubleOrNull() ?: return -1L
            if (!amount.isFinite() || amount < 0.0) return -1L
            val msDouble = amount * scale
            if (!msDouble.isFinite() || msDouble < 0.0 || msDouble > 35_999_990.0) return -1L
            return msDouble.roundToLong()
        }

        val normalized = value.replace(',', '.')
        val parts = normalized.split(':')
        val totalMsDouble = when (parts.size) {
            1 -> {
                val sec = parts[0].toDoubleOrNull() ?: return -1L
                if (!sec.isFinite() || sec < 0.0) return -1L
                sec * 1_000.0
            }
            2 -> {
                val min = parts[0].toLongOrNull() ?: return -1L
                val sec = parts[1].toDoubleOrNull() ?: return -1L
                if (min < 0 || !sec.isFinite() || sec < 0.0 || sec >= 60.0) return -1L
                (min * 60.0 + sec) * 1_000.0
            }
            3 -> {
                val hr = parts[0].toLongOrNull() ?: return -1L
                val min = parts[1].toLongOrNull() ?: return -1L
                val sec = parts[2].toDoubleOrNull() ?: return -1L
                if (hr < 0 || min !in 0..59 || !sec.isFinite() || sec < 0.0 || sec >= 60.0) return -1L
                (hr * 3_600.0 + min * 60.0 + sec) * 1_000.0
            }
            else -> return -1L
        }
        if (!totalMsDouble.isFinite() || totalMsDouble < 0.0 || totalMsDouble > 35_999_990.0) return -1L
        return totalMsDouble.roundToLong()
    }

    private fun localName(node: Node): String {
        val raw = node.localName ?: node.nodeName ?: ""
        return raw.substringAfter(':')
    }

    private fun attrByLocalName(el: Element, target: String): String? {
        val map = el.attributes ?: return null
        for (i in 0 until map.length) {
            val item = map.item(i)
            val name = (item.localName ?: item.nodeName ?: "").substringAfter(':')
            if (name == target) return item.nodeValue
        }
        return null
    }

    private fun collectVisibleText(node: Node): String = buildString {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            when (child.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> append(child.nodeValue ?: "")
                Node.ELEMENT_NODE -> {
                    if (localName(child) == "br") append("\\N")
                    else append(collectVisibleText(child))
                }
            }
        }
    }

    /** 检查 `<span ttm:role="x-bg" begin="...">` 内部是否还嵌套了带时间码的子 `<span>`。 */
    private fun hasTimedChildSpan(parent: Element): Boolean {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeType == Node.ELEMENT_NODE) {
                val childEl = child as Element
                if (localName(childEl) == "span" && attrByLocalName(childEl, "begin") != null) {
                    return true
                }
                if (hasTimedChildSpan(childEl)) return true
            }
        }
        return false
    }

    private fun buildParagraphContent(
        parent: Node,
        plain: StringBuilder,
        segments: MutableList<TtmlSegment>,
        bgVoice: Boolean = false,
    ) {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            when (node.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    val rawContent = node.nodeValue ?: ""
                    if (rawContent.isBlank() && (rawContent.contains('\n') || rawContent.contains('\r'))) {
                        // Ignore pure XML formatting indentation/newlines between elements
                    } else {
                        val content = if (rawContent.contains('\n') || rawContent.contains('\r')) {
                            rawContent.replace(Regex("""\s*[\r\n]+\s*"""), " ")
                        } else {
                            rawContent
                        }
                        if (segments.isNotEmpty()) {
                            val last = segments.removeAt(segments.lastIndex)
                            segments += last.copy(text = last.text + content)
                        } else {
                            plain.append(content)
                        }
                    }
                }
                Node.ELEMENT_NODE -> {
                    val el = node as Element
                    when (localName(el)) {
                        "br" -> {
                            if (segments.isNotEmpty()) {
                                val last = segments.removeAt(segments.lastIndex)
                                segments += last.copy(text = last.text + "\\N")
                            } else {
                                plain.append("\\N")
                            }
                        }
                        "span" -> {
                            val beginAttr = attrByLocalName(el, "begin")
                            val endAttr = attrByLocalName(el, "end")
                            val roleAttr = attrByLocalName(el, "role") ?: ""
                            // x-translation / x-roman 行内辅助标注若直接嵌在 <p> 中，不混入主唱逐词链
                            if (roleAttr == "x-translation" || roleAttr == "x-roman") continue
                            val isBg = bgVoice || roleAttr.startsWith("x-bg")
                            if (hasTimedChildSpan(el)) {
                                buildParagraphContent(el, plain, segments, isBg)
                            } else {
                                val spanText = collectVisibleText(el)
                                val spanBegin = if (beginAttr != null) parseTtmlTimeMs(beginAttr) else -1L
                                val spanEnd = if (endAttr != null) parseTtmlTimeMs(endAttr) else -1L
                                if (spanBegin >= 0L && spanText.isNotEmpty()) {
                                    segments += TtmlSegment(spanBegin, spanEnd, spanText, isBg)
                                } else if (spanText.isNotEmpty()) {
                                    buildParagraphContent(el, plain, segments, isBg)
                                }
                            }
                        }
                        else -> buildParagraphContent(el, plain, segments, bgVoice)
                    }
                }
            }
        }
    }

    private data class AuxTextEntry(
        val lang: String,
        val kind: String, // "translation" | "transliteration"
        val element: Element,
    )

    override fun read(text: String, options: ReadOptions): AssScript {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(text.trimStart('\uFEFF'))))
        val root = doc.documentElement ?: error("Invalid TTML: missing root element")
        require(localName(root) == "tt") { "Invalid TTML: root element is not <tt>" }

        var titleValue: String? = null
        val agentMap = LinkedHashMap<String, String>()
        val auxByKey = LinkedHashMap<String, MutableList<AuxTextEntry>>()

        fun parseHeadNode(node: Node) {
            if (node.nodeType != Node.ELEMENT_NODE) return
            val el = node as Element
            when (localName(el)) {
                "title" -> {
                    val t = collectVisibleText(el).trim()
                    if (t.isNotEmpty() && titleValue == null) titleValue = t
                    return
                }
                "agent" -> {
                    val id = attrByLocalName(el, "id")?.trim().orEmpty()
                    if (id.isNotEmpty()) {
                        var agentName = ""
                        val ch = el.childNodes
                        for (i in 0 until ch.length) {
                            val c = ch.item(i)
                            if (c.nodeType == Node.ELEMENT_NODE && localName(c) == "name") {
                                val nm = collectVisibleText(c).trim()
                                if (nm.isNotEmpty()) {
                                    agentName = nm
                                    break
                                }
                            }
                        }
                        if (agentName.isEmpty()) agentName = collectVisibleText(el).trim()
                        agentMap[id] = agentName.ifEmpty { id }
                    }
                    return
                }
                "translation", "transliteration" -> {
                    val kind = localName(el)
                    val lang = attrByLocalName(el, "lang")?.trim().orEmpty()
                    val ch = el.childNodes
                    for (i in 0 until ch.length) {
                        val c = ch.item(i)
                        if (c.nodeType == Node.ELEMENT_NODE && localName(c) == "text") {
                            val textEl = c as Element
                            val forKey = attrByLocalName(textEl, "for")?.trim().orEmpty()
                            if (forKey.isNotEmpty()) {
                                auxByKey.getOrPut(forKey) { mutableListOf() } += AuxTextEntry(lang, kind, textEl)
                            }
                        }
                    }
                    return
                }
            }
            val children = el.childNodes
            for (i in 0 until children.length) parseHeadNode(children.item(i))
        }

        val rootChildren = root.childNodes
        for (i in 0 until rootChildren.length) {
            val child = rootChildren.item(i)
            if (child.nodeType == Node.ELEMENT_NODE && localName(child) == "head") {
                parseHeadNode(child)
            }
        }

        val paragraphs = mutableListOf<TtmlParagraph>()

        fun karaokeCs(ms: Long): Long = (ms + 5L) / 10L

        fun buildKaraokeChain(segs: List<TtmlSegment>, lineBegin: Long, lineEnd: Long): String = buildString {
            var elapsedCs = 0L
            for (s in segs.indices) {
                val seg = segs[s]
                val segBegin = seg.beginMs.coerceIn(lineBegin, lineEnd)
                val beginCs = karaokeCs(segBegin - lineBegin)
                if (beginCs > elapsedCs) {
                    append("{\\k").append(beginCs - elapsedCs).append("}")
                    elapsedCs = beginCs
                }
                var segEnd = if (seg.endMs > seg.beginMs) seg.endMs else lineEnd
                if (s + 1 < segs.size) segEnd = minOf(segEnd, segs[s + 1].beginMs)
                val endCs = karaokeCs(segEnd.coerceIn(segBegin, lineEnd) - lineBegin)
                val durCs = (endCs - elapsedCs).coerceAtLeast(0L)
                append("{\\kf").append(durCs).append("}").append(seg.text)
                elapsedCs += durCs
            }
        }

        fun renderAuxElement(el: Element, fallbackBegin: Long, fallbackEnd: Long): Pair<Pair<Long, Long>, String>? {
            val plain = StringBuilder()
            val segs = mutableListOf<TtmlSegment>()
            buildParagraphContent(el, plain, segs)
            val preamble = plain.toString().trimStart()
            return if (segs.isNotEmpty()) {
                val sorted = segs.sortedBy { it.beginMs }
                val b = if (fallbackEnd > fallbackBegin) fallbackBegin else sorted.first().beginMs
                val e = if (fallbackEnd > b) {
                    fallbackEnd
                } else {
                    sorted.maxOf { if (it.endMs > it.beginMs) it.endMs else it.beginMs + 500L }.coerceAtLeast(b)
                }
                val txt = (preamble + buildKaraokeChain(sorted, b, e)).trim()
                if (txt.isEmpty()) null else (b to e) to txt
            } else {
                val txt = preamble.trim()
                if (txt.isEmpty()) null else (fallbackBegin to fallbackEnd) to txt
            }
        }

        fun walkBody(node: Node, inheritedSongPart: String, inheritedAgent: String) {
            if (node.nodeType != Node.ELEMENT_NODE) return
            val el = node as Element
            val tag = localName(el)
            if (tag == "head") return

            val curSongPart = attrByLocalName(el, "songPart")?.trim()?.takeIf { it.isNotEmpty() } ?: inheritedSongPart
            val curAgentId = attrByLocalName(el, "agent")?.trim()?.takeIf { it.isNotEmpty() } ?: inheritedAgent

            if (tag == "p") {
                val beginAttr = attrByLocalName(el, "begin")
                val endAttr = attrByLocalName(el, "end")
                val durAttr = attrByLocalName(el, "dur")
                val itunesKey = attrByLocalName(el, "key")?.trim().orEmpty()
                val actorName = if (curAgentId.isNotEmpty()) (agentMap[curAgentId] ?: curAgentId) else ""

                var beginMs = if (beginAttr != null) parseTtmlTimeMs(beginAttr) else -1L
                val paragraphTimed = beginMs >= 0L
                if (!paragraphTimed && beginAttr != null) return
                if (!paragraphTimed) beginMs = 0L

                var endMs = when {
                    endAttr != null -> parseTtmlTimeMs(endAttr).takeIf { it >= 0L } ?: beginMs
                    durAttr != null -> {
                        val dur = parseTtmlTimeMs(durAttr)
                        if (dur >= 0L) beginMs + dur else beginMs
                    }
                    else -> beginMs
                }
                if (endMs < beginMs) endMs = beginMs

                val plain = StringBuilder()
                val segments = mutableListOf<TtmlSegment>()
                buildParagraphContent(el, plain, segments)
                val preamble = plain.toString().trimStart()

                if (segments.isNotEmpty()) {
                    val sortedSegs = segments.sortedBy { it.beginMs }
                    if (endMs <= beginMs) {
                        if (!paragraphTimed) beginMs = sortedSegs.first().beginMs
                        endMs = sortedSegs.maxOf { s ->
                            if (s.endMs > s.beginMs) s.endMs else s.beginMs + 500L
                        }.coerceAtLeast(beginMs)
                    }

                    val (bgSegs, leadSegs) = sortedSegs.partition { it.bg }
                    val leadLastEnd = leadSegs.maxOfOrNull { if (it.endMs > it.beginMs) it.endMs else it.beginMs } ?: 0L
                    if (bgSegs.isNotEmpty() && leadSegs.isNotEmpty() && bgSegs.first().beginMs < leadLastEnd) {
                        val leadText = (preamble + buildKaraokeChain(leadSegs, beginMs, endMs)).trim()
                        val harmonyStart = maxOf(beginMs, bgSegs.first().beginMs)
                        val harmonyEnd = maxOf(endMs, harmonyStart)
                        val harmonyText = buildKaraokeChain(bgSegs, harmonyStart, harmonyEnd).trim()
                        if (leadText.isNotEmpty()) {
                            paragraphs += TtmlParagraph(beginMs, endMs, leadText, actor = actorName, effect = curSongPart)
                        }
                        if (harmonyText.isNotEmpty()) {
                            paragraphs += TtmlParagraph(harmonyStart, harmonyEnd, harmonyText, actor = actorName, effect = curSongPart)
                        }
                    } else {
                        val fullText = (preamble + buildKaraokeChain(sortedSegs, beginMs, endMs)).trim()
                        if (fullText.isNotEmpty()) {
                            paragraphs += TtmlParagraph(beginMs, endMs, fullText, actor = actorName, effect = curSongPart)
                        }
                    }
                } else {
                    val textBody = preamble.trim()
                    if (textBody.isNotEmpty()) {
                        paragraphs += TtmlParagraph(beginMs, endMs, textBody, actor = actorName, effect = curSongPart)
                    }
                }

                // 展开该行关联的 <iTunesMetadata> 翻译与罗马音音译
                if (itunesKey.isNotEmpty()) {
                    for (aux in auxByKey[itunesKey].orEmpty()) {
                        val rendered = renderAuxElement(aux.element, beginMs, endMs) ?: continue
                        val (times, auxText) = rendered
                        val eff = if (aux.lang.isNotEmpty()) "${aux.kind}:${aux.lang}" else aux.kind
                        paragraphs += TtmlParagraph(
                            beginMs = times.first,
                            endMs = times.second,
                            text = auxText,
                            actor = actorName,
                            effect = eff,
                        )
                    }
                }
                return
            }

            val children = el.childNodes
            for (i in 0 until children.length) {
                walkBody(children.item(i), curSongPart, curAgentId)
            }
        }

        walkBody(root, "", "")

        val sorted = paragraphs.sortedBy { it.beginMs }
        val events = sorted.mapIndexed { idx, p ->
            AssEvent(
                id = idx.toLong(),
                row = idx,
                start = SubTime.ofMillis(p.beginMs.coerceAtLeast(0L)),
                end = SubTime.ofMillis(p.endMs.coerceAtLeast(p.beginMs.coerceAtLeast(0L))),
                actor = p.actor,
                effect = p.effect,
                text = p.text,
            )
        }

        val defaultScript = AssScript.default()
        val finalInfo: List<AssInfo> = if (!titleValue.isNullOrEmpty()) {
            ScriptInfoOps.set(defaultScript.info, "Title", titleValue!!)
        } else {
            defaultScript.info
        }
        return defaultScript.copy(info = finalInfo.toPersistentList()).withEvents(events.toPersistentList())
    }

    private fun formatTtmlClock(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val h = safe / 3_600_000L
        val m = (safe % 3_600_000L) / 60_000L
        val s = (safe % 60_000L) / 1_000L
        val millis = safe % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", h, m, s, millis)
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun songPartOf(effect: String): String {
        val trimmed = effect.trim()
        if (trimmed.isEmpty()) return ""
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower == "fx" || lower == "karaoke" || lower == "x-bg" ||
            lower.startsWith("translation") || lower.startsWith("transliteration") ||
            lower.startsWith("template") || lower.startsWith("code")
        ) {
            return ""
        }
        return trimmed
    }

    override fun write(script: AssScript, options: WriteOptions): String = buildString {
        val dialogueEvents = script.events.filter { !it.comment }
        val title = (script.getScriptInfo("Title") ?: script.getScriptInfo("ti"))?.trim().orEmpty()
        val distinctActors = dialogueEvents.map { it.actor.trim() }.filter { it.isNotEmpty() }.distinct()
        val actorToId = distinctActors.mapIndexed { idx, name -> name to "v${idx + 1}" }.toMap()

        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" xmlns:itunes="http://music.apple.com/lyric-ttml-internal">""")
        if (title.isNotEmpty() || actorToId.isNotEmpty()) {
            appendLine("  <head>")
            appendLine("    <metadata>")
            if (title.isNotEmpty()) {
                appendLine("""      <ttm:title>${escapeXml(title)}</ttm:title>""")
            }
            for ((actorName, agentId) in actorToId) {
                appendLine("""      <ttm:agent xml:id="$agentId" type="person"><ttm:name type="full">${escapeXml(actorName)}</ttm:name></ttm:agent>""")
            }
            appendLine("    </metadata>")
            appendLine("  </head>")
        }
        appendLine("  <body>")

        // 按连续的 songPart 分组生成 <div itunes:songPart="..."> 或 <div>
        val groups = mutableListOf<Pair<String, MutableList<AssEvent>>>()
        for (ev in dialogueEvents) {
            val part = songPartOf(ev.effect)
            if (groups.isEmpty() || groups.last().first != part) {
                groups += part to mutableListOf(ev)
            } else {
                groups.last().second += ev
            }
        }
        if (groups.isEmpty()) {
            appendLine("    <div>")
            appendLine("    </div>")
        } else {
            for ((part, evList) in groups) {
                if (part.isNotEmpty()) {
                    appendLine("""    <div itunes:songPart="${escapeXml(part)}">""")
                } else {
                    appendLine("    <div>")
                }
                for (event in evList) {
                    val startAttr = formatTtmlClock(event.start.millis)
                    val endAttr = formatTtmlClock(event.end.millis)
                    val agentId = actorToId[event.actor.trim()]
                    val agentAttr = if (agentId != null) """ ttm:agent="$agentId"""" else ""
                    val syllables = if (options.stripTags) emptyList() else KaraokeSyllables.parse(event.text)
                    if (syllables.isNotEmpty()) {
                        append("""      <p begin="$startAttr" end="$endAttr"$agentAttr>""")
                        var cursorMs = event.start.millis
                        for (syl in syllables) {
                            val durMs = syl.centiseconds * 10L
                            val segEnd = (cursorMs + durMs).coerceAtMost(event.end.millis.coerceAtLeast(cursorMs))
                            if (syl.text.isNotEmpty()) {
                                val encoded = escapeXml(syl.strippedText).replace("\\N", "<br/>").replace("\\n", "<br/>")
                                append("""<span begin="${formatTtmlClock(cursorMs)}" end="${formatTtmlClock(segEnd)}">$encoded</span>""")
                            }
                            cursorMs += durMs
                        }
                        appendLine("</p>")
                    } else {
                        val body = escapeXml(event.strippedText).replace("\\N", "<br/>").replace("\\n", "<br/>")
                        appendLine("""      <p begin="$startAttr" end="$endAttr"$agentAttr>$body</p>""")
                    }
                }
                appendLine("    </div>")
            }
        }
        appendLine("  </body>")
        appendLine("</tt>")
    }
}
