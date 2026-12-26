package io.github.samgum.aegisub.domain.format.mkv

import io.github.samgum.aegisub.domain.format.AssFormat
import io.github.samgum.aegisub.domain.format.SsaFormat
import io.github.samgum.aegisub.domain.format.TimedText
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInlineStringCodec
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.AssUuCodec
import io.github.samgum.aegisub.domain.model.Margins
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList

/**
 * 把 Matroska 字幕轨的块转换为 ASS 脚本（完整复刻桌面 Aegisub `subtitle_format_mkv.cpp`）：
 *
 * - `S_TEXT/ASS` / `S_TEXT/SSA`：
 *   - 若 `track.codecPrivate` 非空，直接交由 [AssFormat] / [SsaFormat] 解析以 100% 无损保留 `[Script Info]`、
 *     `[V4+ Styles]`、`[Aegisub Project Garbage]` 与 `[Aegisub Extradata]`；脚本中未定义的引用样式再按默认样式补齐。
 *   - 每个块为 `ReadOrder,Layer,Style,Name,MarginL,MarginR,MarginV,Effect,Text`（或带占位 Start,End 的 11 列）；
 *     严格保留 `Text` 列的首尾有意空格，不对其 `.trim()`。
 *   - 同一时间点并发出现的多个 ASS 块按 `ReadOrder` 升序排列，还原原脚本叠层顺序。
 * - `S_TEXT/UTF8`（SRT）与 `S_TEXT/WEBVTT`：块内多行以 `\N` 连接，HTML 行内标记转为 ASS 标签。
 * - 位图字幕轨无法转换，返回空结果并给出原因。
 *
 * @author 伤感咩吖
 */
object MkvSubtitleImport {

    data class Result(
        val script: AssScript,
        val importedLines: Int,
        val skippedBlocks: Int,
        val addedStyles: List<String>,
        val warning: String? = null,
    )

    private val TIME_PLACEHOLDER = Regex("""\d{1,2}:\d{2}:\d{2}[.,]\d{1,3}""")
    private val EXTRADATA_DATA_RE = Regex("""^Data:\s*(\d+),([^,]*),([eu])(.*)$""")

    private data class AssRecord(
        val readOrder: Int,
        val seq: Int,
        val startMs: Long,
        val endMs: Long,
        val comment: Boolean,
        val layer: Int,
        val style: String,
        val actor: String,
        val margins: Margins,
        val effect: String,
        val text: String,
        val extradata: Map<String, String>,
    )

    private fun parseExtradataTable(headerText: String): Map<Int, Pair<String, String>> {
        if (!headerText.contains("[Aegisub Extradata]", ignoreCase = true)) return emptyMap()
        val table = LinkedHashMap<Int, Pair<String, String>>()
        var inExtra = false
        for (raw in headerText.lineSequence()) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length > 2) {
                inExtra = trimmed.equals("[Aegisub Extradata]", ignoreCase = true)
                continue
            }
            if (!inExtra) continue
            val m = EXTRADATA_DATA_RE.matchEntire(raw.trimEnd('\r', '\n').trimStart()) ?: continue
            val id = m.groupValues[1].toIntOrNull() ?: continue
            val key = AssInlineStringCodec.decode(m.groupValues[2])
            val value = when (m.groupValues[3]) {
                "e" -> AssInlineStringCodec.decode(m.groupValues[4])
                "u" -> AssUuCodec.decode(m.groupValues[4]).toString(Charsets.UTF_8)
                else -> ""
            }
            table[id] = key to value
        }
        return table
    }

    fun toScript(
        track: MatroskaDemuxer.SubtitleTrack,
        cues: List<MatroskaDemuxer.Cue>,
        base: AssScript = AssScript.default(),
    ): Result {
        if (!track.isText) {
            return Result(base, 0, cues.size, emptyList(), "Unsupported subtitle codec: ${track.codecId}")
        }

        val isAssOrSsa = track.codecId == "S_TEXT/ASS" || track.codecId == "S_TEXT/SSA"
        val headerText = if (isAssOrSsa && track.codecPrivate.isNotEmpty()) {
            track.codecPrivate.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        } else {
            ""
        }
        val headerScript: AssScript? = if (headerText.isNotBlank()) {
            runCatching {
                if (track.codecId == "S_TEXT/SSA") SsaFormat.read(headerText)
                else AssFormat.read(headerText)
            }.getOrNull()
        } else {
            null
        }
        val extradataTable = if (headerText.isNotBlank()) parseExtradataTable(headerText) else emptyMap()

        val events = ArrayList<AssEvent>(cues.size)
        val usedStyles = LinkedHashSet<String>()
        var skipped = 0

        when (track.codecId) {
            "S_TEXT/ASS", "S_TEXT/SSA" -> {
                val records = ArrayList<AssRecord>(cues.size)
                var seq = 0
                for (cue in cues) {
                    val lines = cue.raw.split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
                    if (lines.isEmpty()) {
                        skipped++
                        continue
                    }
                    for (line in lines) {
                        val probe = line.trimStart()
                        val isComment = probe.startsWith("Comment:", ignoreCase = true)
                        val isDialogue = !isComment && probe.startsWith("Dialogue:", ignoreCase = true)
                        val body = when {
                            isComment || isDialogue -> probe.substringAfter(':').let {
                                if (it.startsWith(' ')) it.substring(1) else it.trimStart()
                            }
                            else -> line
                        }

                        // 仅对前 N-1 个元数据列做 trim，严禁对末尾 Text 列做 trim 以保留首尾有意空格！
                        val raw11 = body.split(",", limit = 11)
                        val hasTimePlaceholders = raw11.size == 11 &&
                            TIME_PLACEHOLDER.matches(raw11[2].trim()) &&
                            TIME_PLACEHOLDER.matches(raw11[3].trim())
                        val cols = if (hasTimePlaceholders) raw11 else body.split(",", limit = 9)
                        val readOrder = cols[0].trim().toIntOrNull()
                        val isStoredLine = readOrder != null && cols.size >= 9

                        if (!isStoredLine) {
                            if (body.isEmpty() && !isComment) {
                                skipped++
                            } else {
                                usedStyles += "Default"
                                records += AssRecord(
                                    readOrder = Int.MAX_VALUE,
                                    seq = seq++,
                                    startMs = cue.timeMs,
                                    endMs = cue.timeMs + cue.durationMs,
                                    comment = isComment,
                                    layer = 0,
                                    style = "Default",
                                    actor = "",
                                    margins = Margins.ZERO,
                                    effect = "",
                                    text = body,
                                    extradata = emptyMap(),
                                )
                            }
                            continue
                        }

                        val o = if (hasTimePlaceholders) 2 else 0
                        val styleName = cols[2 + o].trim().ifBlank { "Default" }
                        val rawTextCol = cols[8 + o]
                        val (extraIds, cleanText) = AssEvent.extractExtradataPrefix(rawTextCol)
                        if (cleanText.isEmpty() && !isComment) {
                            skipped++
                            continue
                        }
                        val resolvedExtra = if (extraIds.isEmpty() || extradataTable.isEmpty()) {
                            emptyMap()
                        } else {
                            val map = LinkedHashMap<String, String>()
                            for (eid in extraIds) {
                                val pair = extradataTable[eid] ?: continue
                                map[pair.first] = pair.second
                            }
                            map
                        }
                        usedStyles += styleName
                        records += AssRecord(
                            readOrder = readOrder!!,
                            seq = seq++,
                            startMs = cue.timeMs,
                            endMs = cue.timeMs + cue.durationMs,
                            comment = isComment,
                            layer = cols[1].trim().toIntOrNull() ?: 0,
                            style = styleName,
                            actor = cols[3 + o].trim(),
                            margins = Margins(
                                cols[4 + o].trim().toIntOrNull() ?: 0,
                                cols[5 + o].trim().toIntOrNull() ?: 0,
                                cols[6 + o].trim().toIntOrNull() ?: 0,
                            ),
                            effect = cols[7 + o].trim(),
                            text = cleanText,
                            extradata = resolvedExtra,
                        )
                    }
                }

                // 按时间升序排列，同一时间戳的并发块按原始 ReadOrder 升序还原叠层顺序
                records.sortWith(
                    compareBy<AssRecord> { it.startMs }
                        .thenBy { it.readOrder }
                        .thenBy { it.seq },
                )

                for ((idx, rec) in records.withIndex()) {
                    events += AssEvent(
                        id = idx.toLong(),
                        row = idx,
                        comment = rec.comment,
                        layer = rec.layer,
                        start = SubTime.ofMillis(rec.startMs),
                        end = SubTime.ofMillis(rec.endMs),
                        style = rec.style,
                        actor = rec.actor,
                        margins = rec.margins,
                        effect = rec.effect,
                        text = rec.text,
                        extradata = rec.extradata,
                    )
                }
            }
            "S_TEXT/UTF8", "S_TEXT/ASCII", "S_TEXT/USF", "S_TEXT/WEBVTT" -> {
                val parser = TimedText.SrtTagParser()
                for (cue in cues) {
                    val lines = cue.raw.split('\n').map { it.trimEnd('\r') }
                        .filter { it.isNotBlank() && !it.contains("-->") && !it.startsWith("NOTE", ignoreCase = true) }
                    val text = parser.parseCueLines(lines)
                    if (text.isBlank()) {
                        skipped++
                        continue
                    }
                    usedStyles += "Default"
                    val idx = events.size
                    events += AssEvent(
                        id = idx.toLong(),
                        row = idx,
                        comment = false,
                        start = SubTime.ofMillis(cue.timeMs),
                        end = SubTime.ofMillis(cue.timeMs + cue.durationMs),
                        style = "Default",
                        text = text,
                    )
                }
            }
        }

        val baseStyleNames = base.styles.map { it.name }.toSet()
        val stylePool = LinkedHashMap<String, AssStyle>()
        if (headerScript != null && headerScript.styles.isNotEmpty()) {
            for (st in headerScript.styles) stylePool[st.name] = st
            // 若事件引用了 base 中的默认样式且 CodecPrivate 未包含，补入 base 样式
            for (st in base.styles) {
                if (st.name in usedStyles && st.name !in stylePool) stylePool[st.name] = st
            }
        } else {
            for (st in base.styles) stylePool[st.name] = st
        }
        for (used in usedStyles) {
            if (used !in stylePool) stylePool[used] = AssStyle(name = used)
        }

        val finalStyles = stylePool.values.toList()
        val addedStyles = finalStyles.map { it.name }.filter { it !in baseStyleNames }
        val finalInfo = if (headerScript != null && headerScript.info.isNotEmpty()) headerScript.info else base.info
        val finalAttachments = if (headerScript != null && headerScript.attachments.isNotEmpty()) {
            (base.attachments + headerScript.attachments).toPersistentList()
        } else {
            base.attachments
        }
        val finalProps = if (headerScript != null && headerScript.properties.isNotEmpty()) {
            base.properties + headerScript.properties
        } else {
            base.properties
        }

        val script = base.copy(
            info = finalInfo.toPersistentList(),
            styles = finalStyles.toPersistentList(),
            events = events.toPersistentList(),
            attachments = finalAttachments,
            properties = finalProps,
        )
        return Result(script, events.size, skipped, addedStyles)
    }
}
