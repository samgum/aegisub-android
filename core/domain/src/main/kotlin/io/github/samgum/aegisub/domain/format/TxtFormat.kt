package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList

/**
 * 纯文本（TXT）编解码（复刻桌面 Aegisub `subtitle_format_txt.cpp`）：
 * - 逐行生成顺序事件，支持通过 [ReadOptions.actorSeparator] / [ReadOptions.commentStarter] / [ReadOptions.includeBlankLines]
 *   解析 `说话人: 台词` 与 `# 注释行`，以及在导出时还原说话人前缀与注释前缀。
 * - `canWrite` 显式排除 `.encore.txt` 与 `.transtation.txt` 复合扩展名。
 *
 * @author 伤感咩吖
 */
object TxtFormat : SubtitleFormat {
    override val name = "txt"
    override val extensions = listOf(".txt")
    private const val lineDurationMs = 2_000L

    override fun canWrite(fileName: String): Boolean =
        fileName.endsWith(".txt", ignoreCase = true) &&
            !fileName.endsWith(".encore.txt", ignoreCase = true) &&
            !fileName.endsWith(".transtation.txt", ignoreCase = true)

    override fun canRead(content: String): Boolean {
        val cleaned = content.removePrefix("\uFEFF")
        // 纯文本兜底：不含任何已知结构化字幕格式标记
        return cleaned.isNotBlank() &&
            !cleaned.contains("[Script Info]", true) &&
            !cleaned.contains("-->", true) &&
            !cleaned.contains(Regex("""^\[\d{2}:\d{2}[.:]""", RegexOption.MULTILINE)) &&
            !MicroDvdFormat.canRead(content) &&
            !TranStationFormat.canRead(content) &&
            !EncoreFormat.canRead(content) &&
            !TtmlFormat.canRead(content) &&
            !TtxtFormat.canRead(content) &&
            !Ebu3264Format.canRead(content)
    }

    override fun read(text: String, options: ReadOptions): AssScript {
        val actorSep = options.actorSeparator
        val commentPrefix = options.commentStarter
        val includeBlanks = options.includeBlankLines

        val events = ArrayList<AssEvent>()
        var timedIdx = 0L
        for (raw in text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').lineSequence()) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                if (includeBlanks) {
                    events += AssEvent(
                        id = events.size.toLong(),
                        row = events.size,
                        comment = true,
                        start = SubTime.ZERO,
                        end = SubTime.ZERO,
                        text = "",
                    )
                }
                continue
            }

            val isComment = commentPrefix.isNotEmpty() && trimmed.startsWith(commentPrefix)
            var actor = ""
            var dialogueText = if (isComment) {
                trimmed.removePrefix(commentPrefix).trimStart()
            } else {
                trimmed
            }
            if (!isComment && actorSep.isNotEmpty()) {
                val sepIdx = dialogueText.indexOf(actorSep)
                if (sepIdx > 0) {
                    val candidateActor = dialogueText.substring(0, sepIdx).trim()
                    if (candidateActor.isNotEmpty()) {
                        actor = candidateActor
                        dialogueText = dialogueText.substring(sepIdx + actorSep.length).trimStart()
                    }
                }
            }

            val start = if (isComment) SubTime.ZERO else SubTime.ofMillis(timedIdx * lineDurationMs)
            val end = if (isComment) SubTime.ZERO else start + SubTime.ofMillis(lineDurationMs)
            if (!isComment) timedIdx++

            events += AssEvent(
                id = events.size.toLong(),
                row = events.size,
                comment = isComment,
                start = start,
                end = end,
                actor = actor,
                text = dialogueText,
            )
        }
        return AssScript(events = events.toPersistentList())
    }

    fun read(
        text: String,
        actorSeparator: String,
        commentStarter: String = "#",
        includeBlankLines: Boolean = false,
    ): AssScript = read(
        text,
        ReadOptions(
            actorSeparator = actorSeparator,
            commentStarter = commentStarter,
            includeBlankLines = includeBlankLines,
        ),
    )

    override fun write(script: AssScript, options: WriteOptions): String {
        val actorSep = options.actorSeparator
        val commentPrefix = options.commentStarter
        val lines = ArrayList<String>(script.events.size)
        for (ev in script.events) {
            val plain = TimedText.toPlainText(ev)
            if (ev.comment) {
                if (commentPrefix.isNotEmpty()) {
                    lines += if (plain.isEmpty()) "" else "$commentPrefix$plain"
                } else if (script.events.all { it.comment }) {
                    lines += plain
                }
            } else {
                if (ev.actor.isNotBlank() && actorSep.isNotEmpty()) {
                    val sepOut = if (actorSep.endsWith(' ')) actorSep else "$actorSep "
                    lines += "${ev.actor}$sepOut$plain"
                } else {
                    lines += plain
                }
            }
        }
        return lines.joinToString("\n")
    }

    fun write(
        script: AssScript,
        actorSeparator: String,
        commentStarter: String = "",
    ): String = write(
        script,
        WriteOptions(
            actorSeparator = actorSeparator,
            commentStarter = commentStarter,
        ),
    )
}
