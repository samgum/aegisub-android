package io.github.samgum.aegisub.domain.edit

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.time.SubTime
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * 变换帧率（完整复刻桌面 Aegisub 导出过滤器 "Transform Framerate"，`src/export_framerate.cpp`）：
 *
 * - 语义是**保持帧号不变**：字幕按输入帧率/时间码打轴时第 N 帧开始，变换到输出帧率/时间码后仍在第 N 帧开始。
 * - 同时支持恒定帧率（CFR `fromFps` / `toFps`）与可变帧率（VFR `inputTimecodesMs` / `outputTimecodesMs`）任意组合转换，
 *   以及 `reverse = true` 一键反向换算（如 VFR ⇄ CFR 双向同步）。
 * - 起始时间按厘秒截断，结束时间按厘秒向上取整（避免时长被压缩为 0）；
 *   行内相对时间一并变换：`\fad`、`\move(x1,y1,x2,y2,t1,t2)`、`\fade`、`\t`、`\k/\ko/\kf`。
 *
 * @author 伤感咩吖
 */
object FramerateConverter {

    fun rescale(events: List<AssEvent>, fromFps: Double, toFps: Double): List<AssEvent> =
        rescale(events, fromFps, toFps, emptyList(), emptyList(), reverse = false)

    fun rescale(
        events: List<AssEvent>,
        fromFps: Double,
        toFps: Double,
        inputTimecodesMs: List<Long> = emptyList(),
        outputTimecodesMs: List<Long> = emptyList(),
        reverse: Boolean = false,
    ): List<AssEvent> {
        require(fromFps > 0.0) { "fromFps 必须为正数，当前 $fromFps" }
        require(toFps > 0.0) { "toFps 必须为正数，当前 $toFps" }
        if (events.isEmpty()) return events

        val effInFps = if (reverse) toFps else fromFps
        val effOutFps = if (reverse) fromFps else toFps
        val effInTcs = if (reverse) outputTimecodesMs else inputTimecodesMs
        val effOutTcs = if (reverse) inputTimecodesMs else outputTimecodesMs

        val hasVfr = effInTcs.size >= 2 || effOutTcs.size >= 2
        if (!hasVfr && effInFps == effOutFps) return events

        val convertFn: (Long) -> Long = if (!hasVfr) {
            val factor = effInFps / effOutFps
            { ms: Long -> (ms * factor).toLong() }
        } else {
            { ms: Long ->
                val frame = TimeShift.frameAtMs(ms, effInFps, effInTcs)
                TimeShift.msAtFrame(frame, effOutFps, effOutTcs)
            }
        }

        return events.map { e ->
            val newStart = truncCs(convertFn(e.start.millis))
            val newEnd = truncCs(convertFn(e.end.millis) + 9L)
            e.copy(
                start = SubTime.ofMillis(newStart),
                end = SubTime.ofMillis(maxOf(newEnd, newStart + 10L)),
                text = transformTags(e, newStart, newEnd, convertFn),
            )
        }
    }

    private fun truncCs(ms: Long): Long = (ms / 10L) * 10L

    /** 与上游 `TransformTimeTags` 的 KARAOKE 分支一致：逐个 \k 累计换算。 */
    private fun transformTags(
        e: AssEvent,
        newStart: Long,
        newEnd: Long,
        convertMs: (Long) -> Long,
    ): String {
        if (!e.text.contains('\\')) return e.text
        val oldStart = e.start.millis
        var oldK = 0L
        var newK = 0L

        fun convStart(relMs: Long): Long {
            val v = convertMs(truncCs(oldStart) + relMs) - newStart
            return if (v == 0L && relMs != 0L) 1L else v
        }

        fun convEnd(relMs: Long): Long = newEnd - convertMs(truncCs(e.end.millis) - relMs)

        val kRe = Regex("""\\(ko|[kK]f?)(\d+)""")
        var text = kRe.replace(e.text) { m ->
            val cs = m.groupValues[2].toLong()
            val startCs = oldStart / 10L + oldK + cs
            val value = (convertMs(startCs * 10L) - newStart) / 10L - newK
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
