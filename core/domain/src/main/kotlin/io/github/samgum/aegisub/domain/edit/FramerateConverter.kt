package io.github.samgum.aegisub.domain.edit

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.time.SubTime
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * 变换帧率（复刻桌面 Aegisub 的导出过滤器 "Transform Framerate"，`src/export_framerate.cpp`）。
 *
 * 语义是**保持帧号不变**：字幕按 `fromFps` 打轴时第 N 帧开始，换成 `toFps` 的视频后仍是第 N 帧开始。
 * 因此时间按 `fromFps / toFps` 缩放（24fps → 25fps 时 24000ms 变为 23040ms，即第 576 帧），
 * 而不是把时长拉长。起始时间按厘秒截断，结束时间按厘秒向上取整（避免时长被压缩为 0）。
 *
 * 行内相对时间一并变换：`\fad`（结束侧按行尾换算）、`\move(x1,y1,x2,y2,t1,t2)`（t2 按行尾换算）、`\fade`、`\t`、`\k/\ko/\kf`。
 *
 * @author 伤感咩吖
 */
object FramerateConverter {
    fun rescale(events: List<AssEvent>, fromFps: Double, toFps: Double): List<AssEvent> {
        require(fromFps > 0.0) { "fromFps 必须为正数，当前 $fromFps" }
        require(toFps > 0.0) { "toFps 必须为正数，当前 $toFps" }
        if (fromFps == toFps) return events
        val factor = fromFps / toFps
        return events.map { e ->
            val newStart = truncCs(convertMs(e.start.millis, factor))
            val newEnd = truncCs(convertMs(e.end.millis, factor) + 9)
            e.copy(
                start = SubTime.ofMillis(newStart),
                end = SubTime.ofMillis(maxOf(newEnd, newStart + 10)),
                text = transformTags(e, newStart, newEnd, factor),
            )
        }
    }

    private fun convertMs(ms: Long, factor: Double): Long = (ms * factor).toLong()

    private fun truncCs(ms: Long): Long = (ms / 10) * 10

    /** 与上游 `TransformTimeTags` 的 KARAOKE 分支一致：逐个 \k 累计换算。 */
    private fun transformTags(e: AssEvent, newStart: Long, newEnd: Long, factor: Double): String {
        if (!e.text.contains('\\')) return e.text
        val oldStart = e.start.millis
        var oldK = 0L
        var newK = 0L

        fun convStart(relMs: Long): Long {
            val v = convertMs(truncCs(oldStart) + relMs, factor) - newStart
            return if (v == 0L && relMs != 0L) 1L else v
        }

        fun convEnd(relMs: Long): Long = newEnd - convertMs(truncCs(e.end.millis) - relMs, factor)

        val kRe = Regex("""\\(ko|[kK]f?)(\d+)""")
        var text = kRe.replace(e.text) { m ->
            val cs = m.groupValues[2].toLong()
            val startCs = oldStart / 10 + oldK + cs
            val value = (convertMs(startCs * 10, factor) - newStart) / 10 - newK
            oldK += cs
            newK += value
            "\\" + m.groupValues[1] + value.coerceAtLeast(0L)
        }
        text = Regex("""\\fad\((\d+)\s*,\s*(\d+)\)""").replace(text) { m ->
            "\\fad(${convStart(m.groupValues[1].toLong())},${convEnd(m.groupValues[2].toLong())})"
        }
        text = Regex("""\\fade\(([^)]*)\)""").replace(text) { m ->
            val p = m.groupValues[1].split(',').map { it.trim() }
            if (p.size == 7) {
                val t1 = p[3].toDoubleOrNull()?.roundToLong() ?: return@replace m.value
                val t2 = p[4].toDoubleOrNull()?.roundToLong() ?: return@replace m.value
                val t3 = p[5].toDoubleOrNull()?.roundToLong() ?: return@replace m.value
                val t4 = p[6].toDoubleOrNull()?.roundToLong() ?: return@replace m.value
                "\\fade(${p[0]},${p[1]},${p[2]},${convStart(t1)},${convStart(t2)},${convStart(t3)},${convStart(t4)})"
            } else m.value
        }
        text = Regex("""\\move\(([^)]*)\)""").replace(text) { m ->
            val p = m.groupValues[1].split(',').map { it.trim() }
            if (p.size == 6) {
                val t1 = p[4].toDoubleOrNull()?.roundToLong() ?: return@replace m.value
                val t2 = p[5].toDoubleOrNull()?.roundToLong() ?: return@replace m.value
                "\\move(${p[0]},${p[1]},${p[2]},${p[3]},${convStart(t1)},${convEnd(t2)})"
            } else m.value
        }
        text = Regex("""\\t\((\d+)\s*,\s*(\d+)\s*,""").replace(text) { m ->
            "\\t(${convStart(m.groupValues[1].toLong())},${convStart(m.groupValues[2].toLong())},"
        }
        return text
    }

    /** 旧版"等比拉长"语义的便捷入口（仅供需要按比例缩放时长的调用方使用）。 */
    fun stretch(events: List<AssEvent>, fromFps: Double, toFps: Double): List<AssEvent> {
        require(fromFps > 0.0 && toFps > 0.0)
        val factor = toFps / fromFps
        return events.map { e ->
            e.copy(
                start = SubTime.ofMicros((e.start.micros * factor).toLong()),
                end = SubTime.ofMicros((e.end.micros * factor).toLong()),
            )
        }
    }

    /** 把毫秒时间换算为给定帧率下的帧号（起始帧，向下取整）。 */
    fun frameAt(ms: Long, fps: Double): Long = floor(ms * fps / 1000.0).toLong()

    /** 常见帧率预设（含 NTSC 分数帧率），供 UI 选用。 */
    val PRESETS: List<Pair<String, Double>> = listOf(
        "23.976" to 23.976,
        "24" to 24.0,
        "25" to 25.0,
        "29.97" to 29.97,
        "30" to 30.0,
        "50" to 50.0,
        "59.94" to 59.94,
        "60" to 60.0,
    )
}
