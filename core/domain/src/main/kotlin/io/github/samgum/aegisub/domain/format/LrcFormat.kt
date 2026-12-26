package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.edit.KaraokeSyllables
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.time.LrcTimeFormat
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList
import java.util.Locale

/**
 * LRC 歌词编解码（完整复刻 samgum/Aegisub SGMY `subtitle_format_lrc.cpp`）：
 * - 支持 `[mm:ss]`、`[mm:ss.x]`、`[mm:ss.xx]`、`[mm:ss.xxx]`、`[mm:ss:xx]`、`[mm:ss:xxx]` 全部时间变体
 * - 支持同一行前置多个时间标签展开
 * - 支持 `[offset:+/-ms]` 全局时间偏移
 * - 支持空时间标签 `[mm:ss.xx]` 作为间奏清屏结束点（终止前序歌词而不生成空白废行）
 * - 支持双语同时间戳行前瞻（`[00:01.00]原文` + `[00:01.00]译文` 共享下一异时行作为结束时间，绝不把首轨截断为 500ms）
 * - 支持 `[ti:]` / `[ar:]` / `[al:]` / `[by:]` 与 ASS `[Script Info]` (`Title` / `Artist` / `Album` / `Creator`) 双向映射
 * - 支持增强型 LRC（Enhanced / A2 word-level `<mm:ss.xx>`）逐字时间标签与多行 `\N` 展开导出
 *
 * @author 伤感咩吖
 */
object LrcFormat : SubtitleFormat {
    override val name = "lrc"
    override val extensions = listOf(".lrc")

    private val bracketTagRe = Regex("""\[([^\[\]]+)]""")
    private val metadataTagRe = Regex("""^([a-z_]+):(.*)$""", RegexOption.IGNORE_CASE)

    private data class ParsedLrcLine(
        var startMs: Long,
        var endMarkerMs: Long = -1L,
        val plainText: String = "",
        val syllables: MutableList<Pair<Long, String>> = mutableListOf(),
        val hasSyllables: Boolean = false,
        val isClearMarker: Boolean = false,
    )

    override fun canRead(content: String): Boolean =
        content.removePrefix("\uFEFF").lineSequence().any { line ->
            bracketTagRe.findAll(line).any { parseLrcTimestampMs(it.groupValues[1]) != null }
        }

    /** 解析 `mm:ss` / `mm:ss.xx` / `mm:ss.xxx` / `mm:ss:xx` / `mm:ss:xxx` 返回毫秒，非法返回 null。 */
    internal fun parseLrcTimestampMs(rawBody: String): Long? {
        val body = rawBody.trim()
        val firstColon = body.indexOf(':')
        if (firstColon <= 0) return null
        val minStr = body.substring(0, firstColon)
        val minutes = minStr.toLongOrNull() ?: return null
        if (minutes !in 0L..599L || minStr.any { !it.isDigit() }) return null

        val rest = body.substring(firstColon + 1)
        val sepIdx = rest.indexOfFirst { it == '.' || it == ':' }
        val secStr = if (sepIdx < 0) rest else rest.substring(0, sepIdx)
        val seconds = secStr.toLongOrNull() ?: return null
        if (seconds !in 0..59 || secStr.isEmpty() || secStr.any { !it.isDigit() }) return null

        var fracMs = 0L
        if (sepIdx >= 0) {
            val fracStr = rest.substring(sepIdx + 1)
            if (fracStr.isEmpty() || fracStr.length > 3 || fracStr.any { !it.isDigit() }) return null
            val frac = fracStr.toLongOrNull() ?: return null
            fracMs = when (fracStr.length) {
                1 -> frac * 100L
                2 -> frac * 10L
                else -> frac
            }
        }
        return (minutes * 60L + seconds) * 1000L + fracMs
    }

    private fun mergeLrcMetadataIntoInfo(baseInfo: List<AssInfo>, parsedMeta: List<AssInfo>): List<AssInfo> {
        val out = LinkedHashMap<String, AssInfo>()
        for (item in baseInfo) out[item.key] = item
        for (m in parsedMeta) {
            out[m.key] = m
            when (m.key.lowercase(Locale.ROOT)) {
                "ti" -> if ("Title" !in out && m.value.isNotEmpty()) out["Title"] = AssInfo("Title", m.value)
                "ar" -> if ("Artist" !in out && m.value.isNotEmpty()) out["Artist"] = AssInfo("Artist", m.value)
                "al" -> if ("Album" !in out && m.value.isNotEmpty()) out["Album"] = AssInfo("Album", m.value)
                "by" -> if ("Creator" !in out && m.value.isNotEmpty()) out["Creator"] = AssInfo("Creator", m.value)
            }
        }
        return out.values.toList()
    }

    override fun read(text: String, options: ReadOptions): AssScript {
        val info = mutableListOf<AssInfo>()
        val timedLines = mutableListOf<ParsedLrcLine>()
        val untimedLines = mutableListOf<String>()
        var offsetMs = 0L

        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (!line.startsWith("[")) {
                untimedLines += line
                continue
            }

            val timestamps = mutableListOf<Long>()
            var pos = 0
            while (pos < line.length && line[pos] == '[') {
                val close = line.indexOf(']', pos + 1)
                if (close < 0) break
                val tagBody = line.substring(pos + 1, close).trim()
                val ts = parseLrcTimestampMs(tagBody)
                if (ts != null) {
                    timestamps += ts
                } else {
                    val meta = metadataTagRe.matchEntire(tagBody)
                    if (meta != null) {
                        val key = meta.groupValues[1].trim()
                        val value = meta.groupValues[2].trim()
                        if (key.equals("offset", ignoreCase = true)) {
                            value.removePrefix("+").trim().toLongOrNull()?.let { offsetMs = it }
                        } else {
                            info += AssInfo(key, value)
                        }
                    }
                }
                pos = close + 1
            }

            if (timestamps.isEmpty()) continue
            val remainder = line.substring(pos).trim()

            // 解析增强型 LRC 行内 <mm:ss.xx> 音节标记
            val syllables = mutableListOf<Pair<Long, String>>()
            var hasSyllables = false
            var endMarkerMs = -1L
            var scan = 0
            var lastSylMs = timestamps.first()
            val pending = StringBuilder()

            while (scan < remainder.length) {
                val lt = remainder.indexOf('<', scan)
                val gt = if (lt >= 0) remainder.indexOf('>', lt + 1) else -1
                if (lt < 0 || gt < 0) {
                    pending.append(remainder.substring(scan))
                    break
                }
                val wordTs = parseLrcTimestampMs(remainder.substring(lt + 1, gt))
                if (wordTs == null) {
                    pending.append(remainder.substring(scan, gt + 1))
                    scan = gt + 1
                    continue
                }
                pending.append(remainder.substring(scan, lt))
                if (pending.isNotEmpty()) {
                    syllables += lastSylMs to pending.toString()
                    pending.setLength(0)
                }
                lastSylMs = wordTs
                hasSyllables = true
                scan = gt + 1
            }

            val tail = pending.toString().trimEnd('\r')
            if (hasSyllables && tail.isNotBlank()) {
                syllables += lastSylMs to tail
            } else if (hasSyllables && tail.isBlank()) {
                endMarkerMs = lastSylMs
            }

            for (ts in timestamps) {
                val delta = ts - timestamps.first()
                if (hasSyllables) {
                    if (syllables.any { it.second.isNotBlank() }) {
                        timedLines += ParsedLrcLine(
                            startMs = ts,
                            endMarkerMs = if (endMarkerMs < 0) -1L else endMarkerMs + delta,
                            syllables = syllables.map { (t, s) -> (t + delta) to s }.toMutableList(),
                            hasSyllables = true,
                        )
                    }
                } else {
                    if (remainder.isNotBlank()) {
                        timedLines += ParsedLrcLine(
                            startMs = ts,
                            plainText = remainder.replace("\r", ""),
                        )
                    } else {
                        // 空时间戳行（如 [00:03.00]）：作为间奏清屏结束标记终止上一行，本身不输出为空字幕
                        timedLines += ParsedLrcLine(
                            startMs = ts,
                            isClearMarker = true,
                        )
                    }
                }
            }
        }

        val mergedInfo = mergeLrcMetadataIntoInfo(AssScript.default().info, info).toPersistentList()

        if (timedLines.none { !it.isClearMarker } && untimedLines.isNotEmpty()) {
            val events = untimedLines.mapIndexed { idx, lyric ->
                AssEvent(
                    id = idx.toLong(),
                    row = idx,
                    start = SubTime.ZERO,
                    end = SubTime.ZERO,
                    text = lyric,
                )
            }
            return AssScript.default().copy(info = mergedInfo).withEvents(events.toPersistentList())
        }

        fun adjust(ms: Long): Long = (ms - offsetMs).coerceIn(0L, 35_999_990L)
        for (item in timedLines) {
            item.startMs = adjust(item.startMs)
            if (item.endMarkerMs >= 0) item.endMarkerMs = adjust(item.endMarkerMs)
            for (i in item.syllables.indices) {
                item.syllables[i] = adjust(item.syllables[i].first) to item.syllables[i].second
            }
        }

        // Java/Kotlin TimSort 为稳定排序：同时间戳双语行保持原文件先后顺序
        timedLines.sortBy { it.startMs }

        fun karaokeCs(ms: Long): Long = (ms + 5L) / 10L

        val events = ArrayList<AssEvent>(timedLines.size)
        for (idx in timedLines.indices) {
            val cur = timedLines[idx]
            if (cur.isClearMarker) continue

            // 前瞻查找下一个严格大于当前 startMs 的时间点（支持同时间戳双语/多轨歌词 + 清屏标记）
            var nextDistinctStart: Long? = null
            for (j in (idx + 1) until timedLines.size) {
                if (timedLines[j].startMs > cur.startMs) {
                    nextDistinctStart = timedLines[j].startMs
                    break
                }
            }

            var endMs = nextDistinctStart ?: (cur.startMs + 5_000L)
            if (cur.endMarkerMs >= 0L) endMs = cur.endMarkerMs
            if (nextDistinctStart != null && endMs > nextDistinctStart) {
                endMs = nextDistinctStart
            }
            if (endMs <= cur.startMs) endMs = cur.startMs + 500L

            val assText = if (cur.hasSyllables && cur.syllables.isNotEmpty()) {
                buildString {
                    var elapsedCs = 0L
                    for (s in cur.syllables.indices) {
                        val (sylStart, sylWord) = cur.syllables[s]
                        val segBegin = sylStart.coerceIn(cur.startMs, endMs)
                        val beginCs = karaokeCs(segBegin - cur.startMs)
                        if (beginCs > elapsedCs) {
                            append("{\\k").append(beginCs - elapsedCs).append("}")
                            elapsedCs = beginCs
                        }
                        val rawSegEnd = if (s + 1 < cur.syllables.size) cur.syllables[s + 1].first else endMs
                        val endCs = karaokeCs(rawSegEnd.coerceIn(segBegin, endMs) - cur.startMs)
                        val durCs = (endCs - elapsedCs).coerceAtLeast(0L)
                        append("{\\kf").append(durCs).append("}").append(sylWord)
                        elapsedCs += durCs
                    }
                }
            } else {
                cur.plainText
            }

            val eventId = events.size.toLong()
            events += AssEvent(
                id = eventId,
                row = events.size,
                start = SubTime.ofMillis(cur.startMs),
                end = SubTime.ofMillis(endMs),
                text = assText,
            )
        }

        return AssScript.default().copy(info = mergedInfo).withEvents(events.toPersistentList())
    }

    override fun write(script: AssScript, options: WriteOptions): String {
        val fmt = when (options.timePrecision) {
            TimePrecision.THREE_MS -> LrcTimeFormat.XXX
            TimePrecision.TWO_MS -> LrcTimeFormat.XX
            TimePrecision.AUTO -> LrcTimeFormat.XX
        }
        val directLrcMetaKeys = setOf("ti", "ar", "al", "by", "re", "ve", "au", "length")
        val emittedTags = LinkedHashSet<String>()

        return buildString {
            fun emitMeta(tag: String, value: String?) {
                val cleanVal = value?.trim().orEmpty()
                if (cleanVal.isEmpty()) return
                val lower = tag.lowercase(Locale.ROOT)
                if (emittedTags.add(lower)) {
                    appendLine("[$tag:$cleanVal]")
                }
            }

            // 1. 优先写出原始 LRC 元数据键；若脚本仅含 ASS 标准 Script Info 字段则自动映射为 [ti:]/[ar:]/[al:]/[by:]
            val hasAssScriptType = script.info.any { it.key.equals("ScriptType", ignoreCase = true) }
            for (info in script.info) {
                val lower = info.key.lowercase(Locale.ROOT)
                if (lower in directLrcMetaKeys || !hasAssScriptType) {
                    emitMeta(info.key, info.value)
                }
            }
            emitMeta("ti", script.getScriptInfo("Title"))
            emitMeta("ar", script.getScriptInfo("Artist") ?: script.getScriptInfo("Original Script"))
            emitMeta("al", script.getScriptInfo("Album"))
            emitMeta("by", script.getScriptInfo("Creator") ?: script.getScriptInfo("Script Updated By"))

            val dialogueEvents = script.events.filter { !it.comment }
            val allUntimed = dialogueEvents.isNotEmpty() &&
                dialogueEvents.all { it.start.micros == 0L && it.end.micros == 0L }

            for (event in dialogueEvents) {
                if (allUntimed) {
                    val subLines = event.strippedText.replace("\r\n", "\n").replace("\\N", "\n").replace("\\n", "\n").split('\n')
                    subLines.forEach { appendLine(it) }
                    continue
                }
                val syllables = if (options.stripTags) emptyList() else KaraokeSyllables.parse(event.text)
                if (syllables.isNotEmpty()) {
                    append(event.start.toLrcString(fmt))
                    var cursorMs = event.start.millis
                    for (syl in syllables) {
                        if (syl.text.isNotEmpty()) {
                            val cleanWord = syl.strippedText.replace("\\N", " ").replace("\\n", " ")
                            val wordTag = SubTime.ofMillis(cursorMs).toLrcString(fmt)
                                .removePrefix("[").removeSuffix("]")
                            append("<").append(wordTag).append(">").append(cleanWord)
                        }
                        cursorMs += syl.centiseconds * 10L
                    }
                    val endTag = SubTime.ofMillis(cursorMs).toLrcString(fmt)
                        .removePrefix("[").removeSuffix("]")
                    append("<").append(endTag).append(">")
                    appendLine()
                } else {
                    val tsPrefix = event.start.toLrcString(fmt)
                    val subLines = event.strippedText
                        .replace("\r\n", "\n")
                        .replace("\\N", "\n")
                        .replace("\\n", "\n")
                        .split('\n')
                    for (sub in subLines) {
                        appendLine("$tsPrefix$sub")
                    }
                }
            }
        }
    }
}
