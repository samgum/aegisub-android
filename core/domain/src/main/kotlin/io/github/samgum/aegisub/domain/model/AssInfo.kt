package io.github.samgum.aegisub.domain.model

/**
 * `[Script Info]` 段的一行。
 * - 键值行：`Key: Value`，[key] / [value] 可编辑，写出时重新拼装。
 * - 原样行（以 `;` 开头的注释、无冒号的行等）：[raw] 保存整行文本，写出时逐字节保留。
 */
data class AssInfo(val key: String, val value: String, val raw: String? = null) {
    fun toLine(): String = raw ?: "$key: $value"

    companion object {
        /** 解析 `Key: Value`；非键值行返回 null（段头除外，调用方不应传入段头）。 */
        fun parse(line: String): AssInfo? {
            val idx = line.indexOf(':')
            if (idx <= 0) return null
            val k = line.substring(0, idx).trim()
            val v = line.substring(idx + 1).trim()
            if (k.isEmpty() || k.startsWith("[")) return null
            return AssInfo(k, v)
        }

        /** `[Script Info]` 中需要原样保留的行（`;` 注释、无冒号的自由文本）。 */
        fun rawLine(line: String): AssInfo = AssInfo(key = ";", value = line, raw = line)

        /** 判断该行是否应作为原样行保留而不是键值对。 */
        fun isVerbatimLine(line: String): Boolean = line.startsWith(";") || !line.contains(':')
    }
}
