package io.github.samgum.aegisub.domain.sgmy

/**
 * SGMY 确定性 ASS 标签与转义保护器（复刻 samgum/Aegisub `dialog_ai_translate.cpp` & `dialog_ai_review.cpp`）：
 * - [protect]：将 `{...}` 覆盖/注释块与 `\N`、`\n`、`\h` 转义序列替换为 `⟦0⟧`, `⟦1⟧`, ... 占位符，防止大模型破坏特效标签
 * - [restore]：剥离 `<think>...</think>` 思考块与 Markdown 代码围栏，确定性还原全部 `⟦i⟧` 占位符，并在弱模型丢弃行首 `{...}` 标签时自动补回
 *
 * @author 伤感咩吖
 */
object AssTagProtector {

    data class ProtectedLine(
        val maskedText: String,
        val placeholders: List<String>,
        val leadingTags: String = "",
    )

    private val PLACEHOLDER_REGEX = Regex("""⟦\s*(\d+)\s*⟧""")
    private val LEADING_PLACEHOLDER_REGEX = Regex("""^⟦\s*(\d+)\s*⟧""")

    fun protect(assText: String): ProtectedLine {
        if (assText.isEmpty()) return ProtectedLine("", emptyList(), "")
        val placeholders = mutableListOf<String>()
        val masked = StringBuilder(assText.length + 16)
        val leading = StringBuilder()
        var seenPlain = false
        var i = 0
        while (i < assText.length) {
            val ch = assText[i]
            if (ch == '{') {
                val close = assText.indexOf('}', i + 1)
                if (close >= 0) {
                    val token = assText.substring(i, close + 1)
                    val idx = placeholders.size
                    placeholders += token
                    masked.append('⟦').append(idx).append('⟧')
                    if (!seenPlain) leading.append(token)
                    i = close + 1
                    continue
                }
            }
            if (ch == '\\' && i + 1 < assText.length) {
                val next = assText[i + 1]
                if (next == 'N' || next == 'n' || next == 'h') {
                    val token = assText.substring(i, i + 2)
                    val idx = placeholders.size
                    placeholders += token
                    masked.append('⟦').append(idx).append('⟧')
                    seenPlain = true
                    i += 2
                    continue
                }
            }
            if (!ch.isWhitespace()) seenPlain = true
            masked.append(ch)
            i++
        }
        return ProtectedLine(
            maskedText = masked.toString(),
            placeholders = placeholders,
            leadingTags = leading.toString(),
        )
    }

    fun restore(aiOutput: String, protectedLine: ProtectedLine): String {
        var cleaned = stripMarkdownFences(stripThinkBlocks(aiOutput))
        if (protectedLine.placeholders.isNotEmpty()) {
            cleaned = PLACEHOLDER_REGEX.replace(cleaned) { match ->
                val idx = match.groupValues[1].toIntOrNull()
                if (idx != null && idx in protectedLine.placeholders.indices) {
                    protectedLine.placeholders[idx]
                } else {
                    match.value
                }
            }
        }
        cleaned = cleaned
            .replace("\r\n", "\\N")
            .replace("\r", "\\N")
            .replace("\n", "\\N")
            .trim()

        // 若大模型漏掉了行首 {...} 定位/特效标签块，按原序安全补回缺失的前导标签块
        val leadingBlocks = extractLeadingOverrideBlocks(protectedLine)
        if (leadingBlocks.isNotEmpty()) {
            val missingPrefix = StringBuilder()
            for (block in leadingBlocks) {
                if (!cleaned.contains(block)) {
                    missingPrefix.append(block)
                }
            }
            if (missingPrefix.isNotEmpty()) {
                cleaned = missingPrefix.append(cleaned).toString()
            }
        }
        return cleaned
    }

    private fun extractLeadingOverrideBlocks(protectedLine: ProtectedLine): List<String> {
        val blocks = mutableListOf<String>()
        var rest = protectedLine.maskedText.trimStart()
        while (rest.isNotEmpty()) {
            val m = LEADING_PLACEHOLDER_REGEX.find(rest) ?: break
            val idx = m.groupValues[1].toIntOrNull() ?: break
            val token = protectedLine.placeholders.getOrNull(idx) ?: break
            if (!token.startsWith("{") || !token.endsWith("}")) break
            blocks += token
            rest = rest.substring(m.range.last + 1).trimStart()
        }
        if (blocks.isEmpty() && protectedLine.leadingTags.startsWith("{") && protectedLine.leadingTags.endsWith("}")) {
            var pos = 0
            val lt = protectedLine.leadingTags
            while (pos < lt.length && lt[pos] == '{') {
                val end = lt.indexOf('}', pos + 1)
                if (end < 0) break
                blocks += lt.substring(pos, end + 1)
                pos = end + 1
            }
        }
        return blocks
    }

    /** 剥离推理模型输出的 `<think>...</think>` 块（含无起始标签但带 `</think>` 尾标的情况）。 */
    fun stripThinkBlocks(text: String): String {
        if (text.isEmpty()) return ""
        var current = text
        while (true) {
            val open = current.indexOf("<think>", ignoreCase = true)
            if (open < 0) break
            val close = current.indexOf("</think>", startIndex = open + 7, ignoreCase = true)
            current = if (close >= 0) {
                current.removeRange(open, close + 8)
            } else {
                current.substring(0, open)
            }
        }
        val strayClose = current.indexOf("</think>", ignoreCase = true)
        if (strayClose >= 0) {
            current = current.substring(strayClose + 8)
        }
        return current.trim()
    }

    /** 剥离大模型常见的 ```json ... ``` 或 ``` ... ``` 代码围栏。 */
    fun stripMarkdownFences(text: String): String {
        var s = text.trim()
        if (s.startsWith("```")) {
            val firstNl = s.indexOf('\n')
            s = if (firstNl >= 0) s.substring(firstNl + 1) else s.removePrefix("```")
            val lastFence = s.lastIndexOf("```")
            if (lastFence >= 0) {
                s = s.substring(0, lastFence)
            }
        }
        return s.trim()
    }
}
