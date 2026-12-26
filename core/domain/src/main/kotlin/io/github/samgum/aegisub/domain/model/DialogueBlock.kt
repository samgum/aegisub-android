package io.github.samgum.aegisub.domain.model

/** 单个覆盖标签：\name 后跟原样值（带括号参数也保留为 rawValue）。
 *  @author 伤感咩吖
 */
data class AssOverrideTag(val name: String, val rawValue: String = "") {
    override fun toString(): String = if (rawValue.isEmpty()) "\\$name" else "\\$name$rawValue"
}

/** 对话文本块。Plain/Override/Comment/Drawing。
 *  将 ASS 事件文本切分为结构化的块序列，并支持重建原始文本。
 *  @author 伤感咩吖
 */
sealed interface DialogueBlock {
    val text: String

    /** 纯文本段。 */
    data class Plain(override val text: String) : DialogueBlock

    /** 注释块，以 {*} 或空 {} 标记。 */
    data class Comment(override val text: String) : DialogueBlock

    /** 覆盖标签块，包含一个或多个 [AssOverrideTag]，以及首个 `\` 之前可能存在的注释前缀。 */
    data class Override(val tags: List<AssOverrideTag>, val prefix: String = "") : DialogueBlock {
        override val text: String get() = "{" + prefix + tags.joinToString("") { it.toString() } + "}"
    }

    /** 绘图指令块。 */
    data class Drawing(override val text: String, val scale: Int) : DialogueBlock

    companion object {
        /** 把事件文本切成块。空覆盖块 `{}`、`{*...}` 或不含 `\` 的 `{comment}` 视为 Comment；跟踪 `\p<scale>` 状态以产出 Drawing 块。 */
        fun parse(text: String): List<DialogueBlock> {
            val blocks = mutableListOf<DialogueBlock>()
            var i = 0
            var plainStart = 0
            var drawingScale = 0
            fun emitText(seg: String) {
                if (seg.isEmpty()) return
                blocks += if (drawingScale > 0) Drawing(seg, drawingScale) else Plain(seg)
            }
            while (i < text.length) {
                if (text[i] == '{') {
                    // 先收集前面的纯文本/绘图指令
                    if (i > plainStart) emitText(text.substring(plainStart, i))
                    // 找到对应的闭合括号
                    val end = text.indexOf('}', i + 1)
                    val close = if (end < 0) text.length else end + 1
                    val inner = text.substring(i + 1, if (end < 0) text.length else end)
                    val block = parseOverrideBlock(inner)
                    blocks += block
                    if (block is Override) {
                        for (tag in block.tags) {
                            when (tag.name) {
                                "p" -> drawingScale = tag.rawValue.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
                                "r" -> drawingScale = 0
                            }
                        }
                    }
                    i = close
                    plainStart = i
                } else {
                    i++
                }
            }
            // 收集末尾的纯文本/绘图指令
            if (plainStart < text.length) emitText(text.substring(plainStart))
            return blocks
        }

        /** 解析花括号内部内容，决定是 Comment 还是 Override。 */
        private fun parseOverrideBlock(inner: String): DialogueBlock {
            // 空块、以 * 开头的块、或不含任何反斜杠的块视为注释
            if (inner.isEmpty() || inner.startsWith("*")) return Comment(inner)
            val firstSlash = inner.indexOf('\\')
            if (firstSlash < 0) return Comment(inner)

            val prefix = inner.substring(0, firstSlash)
            val tags = mutableListOf<AssOverrideTag>()
            var i = firstSlash
            while (i < inner.length) {
                i++ // 跳过 '\'
                val start = i
                var parenDepth = 0
                while (i < inner.length) {
                    val c = inner[i]
                    when {
                        c == '(' -> parenDepth++
                        c == ')' && parenDepth > 0 -> parenDepth--
                        c == '\\' && parenDepth == 0 -> break
                    }
                    i++
                }
                if (i == start) continue
                val seg = inner.substring(start, i)
                val nameEnd = parseTagNameEnd(seg)
                tags += AssOverrideTag(seg.substring(0, nameEnd), seg.substring(nameEnd))
            }
            return if (tags.isEmpty()) Comment(inner) else Override(tags, prefix)
        }

        /** 解析标签名结束位置：支持 `\1c..\4c` / `\1a..\4a`、`\fn<字体名>`、`\r<样式名>` 与常规 ASCII 字母标签名。 */
        private fun parseTagNameEnd(seg: String): Int {
            if (seg.length >= 2 && seg[0] in '1'..'4' && (seg[1] == 'c' || seg[1] == 'a')) return 2
            if (seg.startsWith("fn")) return 2
            if (seg.startsWith("r") && !seg.startsWith("rnd")) return 1
            return seg.indexOfFirst { it !in 'a'..'z' && it !in 'A'..'Z' }.let { if (it < 0) seg.length else it }
        }

        /** 由块列表重建文本（与原文本在合法输入上一致）。 */
        fun toText(blocks: List<DialogueBlock>): String = buildString {
            blocks.forEach { b ->
                when (b) {
                    is Plain -> append(b.text)
                    is Comment -> append("{").append(b.text).append("}")
                    is Override -> append(b.text)
                    is Drawing -> append(b.text)
                }
            }
        }
    }
}
