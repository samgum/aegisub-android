package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.model.AssScript

/**
 * SubRip（SRT）编解码。
 * - 读取：以时间轴行为界切分提示（空行含空格、缺序号也能正确切开）；
 *   通过栈式 [TimedText.SrtTagParser] 将 `<i>/<b>/<u>/<s>/<font color/face/size>` 与 HTML 实体转为 ASS 标签；多行正文以 `\N` 连接。
 * - 写出：跳过 Comment 行；`\N` 还原为换行；`options.stripTags` 为 false 时导出 HTML 标签与 `<font>`。
 *
 * @author 伤感咩吖
 */
object SrtFormat : SubtitleFormat {
    override val name = "srt"
    override val extensions = listOf(".srt")

    // WebVTT 的每个 cue 也带 "-->"：以 "WEBVTT" 开头的文件交给 VttFormat
    override fun canRead(content: String): Boolean =
        !content.removePrefix("\uFEFF").trimStart().startsWith("WEBVTT", ignoreCase = true) &&
            content.replace("\r\n", "\n").lines().any { it.contains("-->") && TimedText.parseTiming(it) != null }

    override fun read(text: String, options: ReadOptions): AssScript = TimedText.cuesToScript(TimedText.splitCues(text))

    override fun write(script: AssScript, options: WriteOptions): String = buildString {
        var n = 0
        for (e in script.events) {
            if (e.comment) continue
            n++
            appendLine(n)
            appendLine("${e.start.toSrtString()} --> ${e.end.toSrtString()}")
            appendLine(TimedText.toHtmlText(e, stripTags = options.stripTags, allowFontTag = true))
            appendLine()
        }
    }
}
