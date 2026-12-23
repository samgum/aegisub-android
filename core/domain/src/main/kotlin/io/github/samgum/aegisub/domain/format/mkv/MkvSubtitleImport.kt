package io.github.samgum.aegisub.domain.format.mkv

import io.github.samgum.aegisub.domain.format.TimedText
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.Margins
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList

/**
 * 把 Matroska 字幕轨的块转换为 ASS 脚本。
 *
 * - `S_TEXT/ASS` / `S_TEXT/SSA`：每块是一行完整的 `[Events]` 行（以 `ReadOrder` 开头，`Start/End` 字段为占位符，以块时间码为准）。
 *   MKV 不携带样式表：脚本里缺少的样式按默认样式补齐，保持样式名不变。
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
    fun toScript(track: MatroskaDemuxer.SubtitleTrack, cues: List<MatroskaDemuxer.Cue>, base: AssScript = AssScript.default()): Result {
        if (!track.isText) {
            return Result(base, 0, cues.size, emptyList(), "Unsupported subtitle codec: ${track.codecId}")
        }
        val events = ArrayList<AssEvent>(cues.size)
        val usedStyles = LinkedHashSet<String>()
        var skipped = 0
        var nextId = 0L

        fun add(style: String, text: String, start: Long, end: Long, comment: Boolean, layer: Int = 0, actor: String = "", margins: Margins = Margins.ZERO, effect: String = "") {
            if (text.isBlank() && !comment) { skipped++; return }
            usedStyles += style
            events += AssEvent(
                id = nextId++, row = events.size, comment = comment, layer = layer,
                start = SubTime.ofMillis(start), end = SubTime.ofMillis(end),
                style = style, actor = actor, margins = margins, effect = effect, text = text,
            )
        }

        when (track.codecId) {
            "S_TEXT/ASS", "S_TEXT/SSA" -> for (cue in cues) {
                // 一个块可能含多行（旧版封装工具），按行各自成一条事件，共享该块时间
                val lines = cue.raw.split('\n').map { it.trimEnd('\r') }.filter { it.isNotBlank() }
                for (line in lines) {
                    val isComment = line.startsWith("Comment:", ignoreCase = true)
                    val body = when {
                        isComment -> line.substringAfter(':').trim()
                        line.startsWith("Dialogue:", ignoreCase = true) -> line.substringAfter(':').trim()
                        else -> line
                    }
                    // 两种存储格式：ReadOrder,Layer,Style,Name,MarginL,MarginR,MarginV,Effect,Text（ffmpeg / 当前规范，9 列）
                    // 或旧规范的 11 列（含占位的 Start,End）。第 0 列必须是整数 ReadOrder。
                    // 先按 11 列试（Start/End 占位列形如 0:00:00.00），否则按 9 列；正文里的逗号由 split limit 保留在最后一列
                    var f = body.split(",", limit = 11).map { it.trim() }
                    val hasTimePlaceholders = f.size == 11 && TIME_PLACEHOLDER.matches(f[2]) && TIME_PLACEHOLDER.matches(f[3])
                    if (!hasTimePlaceholders) f = body.split(",", limit = 9).map { it.trim() }
                    val isStoredLine = f[0].toIntOrNull() != null && f.size >= 9
                    if (!isStoredLine) {
                        // 不符合 MKV SSA 存储格式：按纯文本处理
                        add("Default", body, cue.timeMs, cue.timeMs + cue.durationMs, isComment)
                        continue
                    }
                    val o = if (hasTimePlaceholders) 2 else 0 // Start/End 占位列偏移
                    add(
                        style = f[2 + o].ifBlank { "Default" },
                        text = f[8 + o],
                        start = cue.timeMs,
                        end = cue.timeMs + cue.durationMs,
                        comment = isComment,
                        layer = f[1].toIntOrNull() ?: 0,
                        actor = f[3 + o],
                        margins = Margins(f[4 + o].toIntOrNull() ?: 0, f[5 + o].toIntOrNull() ?: 0, f[6 + o].toIntOrNull() ?: 0),
                        effect = f[7 + o],
                    )
                }
            }
            "S_TEXT/UTF8", "S_TEXT/ASCII", "S_TEXT/USF", "S_TEXT/WEBVTT" -> for (cue in cues) {
                val lines = cue.raw.split('\n').map { it.trimEnd('\r') }
                    .filter { it.isNotBlank() && !it.contains("-->") && !it.startsWith("NOTE", ignoreCase = true) }
                    .map { TimedText.htmlToAss(it.trim()) }
                add("Default", lines.joinToString("\\N"), cue.timeMs, cue.timeMs + cue.durationMs, comment = false)
            }
        }

        val existing = base.styles.map { it.name }.toSet()
        val addedStyles = usedStyles.filter { it !in existing }
        val newStyles = base.styles + addedStyles.map { AssStyle(name = it) }
        val script = base.copy(
            styles = newStyles.toPersistentList(),
            events = events.toPersistentList(),
        )
        return Result(script, events.size, skipped, addedStyles)
    }
}
