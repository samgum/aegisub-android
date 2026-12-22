package io.github.samgum.aegisub.domain.edit

import io.github.samgum.aegisub.domain.model.DialogueBlock

/**
 * Karaoke 音节（复刻桌面 Aegisub Karaoke 模式的逐音节计时）。
 *
 * 一个音节 = 一个含 `\k` / `\ko` / `\kf`（或别名 `\K`）的覆盖块 + 其后到下一个含 `\k` 的覆盖块之前的全部内容。
 * 音节文本中允许夹杂其它覆盖块（如 `{\kf30\c&HFF&}ha{\kf30}ra` 解析为两个音节，第一个音节保留 `\c` 标签）。
 * [centiseconds] 为该音节持续时长（厘秒）。解析/重建可往返；[adjust] 在相邻音节间
 * 挪动时长（拖拽边界），总和守恒、每音节至少 1cs。
 *
 * @author 伤感咩吖
 */
object KaraokeSyllables {

    /** 覆盖块中的卡拉OK标签：`\k`、`\K`/`\kf`、`\ko`，允许与其它标签同处一个 `{...}`。 */
    private val K_TAG_RE = Regex("""\\(ko|[kK]f?)\s*(\d+(?:\.\d+)?)""")
    private val BLOCK_RE = Regex("""\{[^}]*\}""")

    /** 单个音节。[blockInner] 为覆盖块内部原文（不含花括号），重建时只替换其中的 `\k` 时长。 */
    data class Syllable(
        val tag: String,
        val centiseconds: Long,
        val text: String,
        val blockInner: String = "\\$tag$centiseconds",
    ) {
        /** 音节文本去掉覆盖块后的可视文字（对应 karaskel 的 `text_textless` / `text_stripped`）。 */
        val strippedText: String
            get() = DialogueBlock.parse(text).joinToString("") { (it as? DialogueBlock.Plain)?.text ?: "" }
    }

    private data class KBlock(val start: Int, val end: Int, val tag: String, val cs: Long, val inner: String)

    /** 找出文本中所有含卡拉OK标签的覆盖块。 */
    private fun karaokeBlocks(text: String): List<KBlock> = BLOCK_RE.findAll(text).mapNotNull { m ->
        val inner = m.value.substring(1, m.value.length - 1)
        if (inner.startsWith("*")) return@mapNotNull null
        val k = K_TAG_RE.find(inner) ?: return@mapNotNull null
        val tag = when (k.groupValues[1]) { "K" -> "kf"; "k" -> "k"; else -> k.groupValues[1] }
        val cs = (k.groupValues[2].toDoubleOrNull() ?: 0.0).toLong()
        KBlock(m.range.first, m.range.last + 1, tag, cs, inner)
    }.toList()

    /** 解析文本为音节列表；无 karaoke 标签返回空列表。 */
    fun parse(text: String): List<Syllable> {
        val blocks = karaokeBlocks(text)
        if (blocks.isEmpty()) return emptyList()
        return blocks.mapIndexed { idx, b ->
            val textEnd = if (idx + 1 < blocks.size) blocks[idx + 1].start else text.length
            Syllable(b.tag, b.cs, text.substring(b.end, textEnd), b.inner)
        }
    }

    /** 第一个卡拉OK标签之前的文本（无卡拉OK标签时为 null）。 */
    fun leadingText(text: String): String? {
        val first = karaokeBlocks(text).firstOrNull() ?: return null
        return text.substring(0, first.start)
    }

    /** 重建 karaoke 文本。 */
    fun build(syllables: List<Syllable>): String = syllables.joinToString("") {
        val inner = K_TAG_RE.replace(it.blockInner) { m -> "\\${it.tag}${it.centiseconds}" }
        "{$inner}${it.text}"
    }

    /** 全部音节时长总和（厘秒）。 */
    fun total(syllables: List<Syllable>): Long = syllables.sumOf { it.centiseconds }

    /**
     * 在 [boundary]（音节 i 与 i+1 之间，0 基）处挪动 [deltaCs] 厘秒：
     * 正数把时长从 i+1 移给 i，负数反之。每音节钳到 ≥1cs，总和守恒。
     * 任一音节为 0cs 时无法再挪动，原样返回。[boundary] 越界亦原样返回。
     */
    fun adjust(syllables: List<Syllable>, boundary: Int, deltaCs: Long): List<Syllable> {
        if (boundary !in 0 until syllables.size - 1) return syllables
        val a = syllables[boundary]
        val b = syllables[boundary + 1]
        val maxAdd = (b.centiseconds - 1).coerceAtLeast(0L)
        val maxRemove = (a.centiseconds - 1).coerceAtLeast(0L)
        if (maxAdd == 0L && maxRemove == 0L) return syllables
        val clamped = deltaCs.coerceIn(-maxRemove, maxAdd)
        if (clamped == 0L) return syllables
        val result = syllables.toMutableList()
        result[boundary] = a.copy(centiseconds = a.centiseconds + clamped)
        result[boundary + 1] = b.copy(centiseconds = b.centiseconds - clamped)
        return result
    }
}
