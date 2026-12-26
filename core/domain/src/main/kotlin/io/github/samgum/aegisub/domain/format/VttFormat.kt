package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.model.AssScript

/**
 * WebVTT（.vtt）编解码。时间用 `.` 分隔（HH:MM:SS.mmm）。
 * - 读取：跳过 `WEBVTT` 头与 `NOTE`/`STYLE`/`REGION` 块；提示标识行（非数字）作为 Actor；行内设置（`align:` 等）忽略。
 * - 写出：跳过 Comment 行，覆盖标签转为 HTML 行内标记。
 *
 * @author 伤感咩吖
 */
object VttFormat : SubtitleFormat {
    override val name = "vtt"
    override val extensions = listOf(".vtt")

    override fun canRead(content: String): Boolean =
        content.removePrefix("\uFEFF").trimStart().startsWith("WEBVTT", ignoreCase = true)

    override fun read(text: String, options: ReadOptions): AssScript {
        val normalized = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').trimStart('\n', ' ', '\t')
        val body = if (normalized.startsWith("WEBVTT", ignoreCase = true)) {
            normalized.substringAfter('\n', "")
        } else {
            normalized
        }
        val cues = TimedText.splitCues(body).filter { cue ->
            // NOTE / STYLE / REGION 块没有时间轴，不会被切成提示；这里只排除以关键字开头的伪标识
            !(cue.id.startsWith("NOTE", true) || cue.id.startsWith("STYLE", true) || cue.id.startsWith("REGION", true))
        }
        return TimedText.cuesToScript(cues, useCueIdAsActor = true)
    }

    override fun write(script: AssScript, options: WriteOptions): String = buildString {
        appendLine("WEBVTT")
        for (e in script.events) {
            if (e.comment) continue
            appendLine()
            if (e.actor.isNotBlank()) appendLine(e.actor)
            appendLine("${e.start.toSrtString().replace(',', '.')} --> ${e.end.toSrtString().replace(',', '.')}")
            appendLine(TimedText.toHtmlText(e))
        }
    }
}
