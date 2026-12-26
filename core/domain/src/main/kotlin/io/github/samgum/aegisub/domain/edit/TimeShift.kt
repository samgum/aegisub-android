package io.github.samgum.aegisub.domain.edit

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.time.SubTime
import kotlin.math.floor
import kotlin.math.roundToLong

/** 批量平移的作用对象：起止都移 / 仅起始 / 仅结束。 */
enum class ShiftTarget { BOTH, START, END }

typealias ShiftHistoryEntry = TimeShift.ShiftHistoryEntry

/**
 * 批量时间偏移（完整复刻桌面 Aegisub `DialogShiftTimes`）：
 * - 支持毫秒平移 [apply] 与精确帧数平移 [shiftByFrames]（支持恒定帧率 CFR `fps` 与可变帧率 VFR `timecodesMs`）
 * - 支持三种作用范围 [Scope]：`ALL_ROWS`（全部行）、`SELECTED_ROWS`（仅选中行）、`SELECTION_ONWARD`（首个选中行起按行号向后全部行）
 * - 支持可选同步调整行内相对时间标签（`\move`、`\t`、`\fad`、`\fade`）
 * - 支持平移历史记录 [ShiftHistoryEntry] 的纯 JVM 字符串序列化与反序列化（供 `UserSettings.shiftHistoryJson` 持久化）
 *
 * @author 伤感咩吖
 */
object TimeShift {

    enum class Scope {
        ALL_ROWS,
        SELECTED_ROWS,
        SELECTION_ONWARD,
    }

    data class ShiftHistoryEntry(
        val amount: Long,
        val byFrames: Boolean = false,
        val fps: Double = 23.976,
        val target: ShiftTarget = ShiftTarget.BOTH,
        val scope: Scope = Scope.ALL_ROWS,
        val shiftInlineTags: Boolean = false,
        val timestampEpochMs: Long = 0L,
    ) {
        fun formatSummary(): String {
            val sign = if (amount >= 0) "+" else ""
            val unit = if (byFrames) "frames" else "ms"
            return "$sign$amount $unit (${target.name}, ${scope.name})"
        }

        companion object {
            fun serialize(entries: List<ShiftHistoryEntry>, maxEntries: Int = 50): String =
                serializeHistory(entries, maxEntries)

            fun deserialize(raw: String): List<ShiftHistoryEntry> =
                deserializeHistory(raw)
        }
    }

    fun serializeHistory(entries: List<ShiftHistoryEntry>, maxEntries: Int = 50): String {
        val capped = entries.take(maxEntries.coerceAtLeast(1))
        if (capped.isEmpty()) return ""
        return capped.joinToString("\n") { e ->
            listOf(
                e.amount.toString(),
                if (e.byFrames) "1" else "0",
                e.fps.toString(),
                e.target.name,
                e.scope.name,
                if (e.shiftInlineTags) "1" else "0",
                e.timestampEpochMs.toString(),
            ).joinToString("\t")
        }
    }

    fun deserializeHistory(raw: String): List<ShiftHistoryEntry> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
        val out = ArrayList<ShiftHistoryEntry>()
        for (line in trimmed.lineSequence()) {
            val clean = line.trim()
            if (clean.isEmpty() || clean == "[" || clean == "]") continue
            val cols = clean.split('\t')
            if (cols.size < 5) continue
            val amount = cols[0].toLongOrNull() ?: continue
            val byFrames = cols[1] == "1" || cols[1].equals("true", ignoreCase = true)
            val fps = cols[2].toDoubleOrNull() ?: 23.976
            val target = runCatching { ShiftTarget.valueOf(cols[3]) }.getOrDefault(ShiftTarget.BOTH)
            val scope = runCatching { Scope.valueOf(cols[4]) }.getOrDefault(Scope.ALL_ROWS)
            val shiftInline = cols.getOrNull(5)?.let { it == "1" || it.equals("true", ignoreCase = true) } ?: false
            val epochMs = cols.getOrNull(6)?.toLongOrNull() ?: 0L
            out += ShiftHistoryEntry(
                amount = amount,
                byFrames = byFrames,
                fps = fps,
                target = target,
                scope = scope,
                shiftInlineTags = shiftInline,
                timestampEpochMs = epochMs,
            )
        }
        return out
    }

    fun appendHistory(raw: String, entry: ShiftHistoryEntry, maxEntries: Int = 50): String {
        val updated = listOf(entry) + deserializeHistory(raw)
        return serializeHistory(updated, maxEntries)
    }

    private fun shouldShiftRow(
        index: Int,
        event: AssEvent,
        fromStart: SubTime?,
        scope: Scope,
        selectedIds: Set<Long>,
        firstSelectedIndex: Int,
    ): Boolean {
        if (fromStart != null && event.start < fromStart) return false
        return when (scope) {
            Scope.ALL_ROWS -> true
            Scope.SELECTED_ROWS -> event.id in selectedIds
            Scope.SELECTION_ONWARD -> firstSelectedIndex >= 0 && index >= firstSelectedIndex
        }
    }

    @JvmOverloads
    fun apply(
        events: List<AssEvent>,
        deltaMs: Long,
        target: ShiftTarget = ShiftTarget.BOTH,
        fromStart: SubTime? = null,
        scope: Scope = Scope.ALL_ROWS,
        selectedIds: Set<Long> = emptySet(),
        shiftInlineTags: Boolean = false,
    ): List<AssEvent> {
        val firstSelectedIndex = if (scope == Scope.SELECTION_ONWARD) {
            events.indexOfFirst { it.id in selectedIds }
        } else {
            -1
        }
        val deltaMicros = deltaMs * 1_000L
        return events.mapIndexed { idx, e ->
            if (!shouldShiftRow(idx, e, fromStart, scope, selectedIds, firstSelectedIndex)) return@mapIndexed e

            val rawNewStart = if (target != ShiftTarget.END) SubTime.ofMicros(e.start.micros + deltaMicros) else e.start
            val rawNewEnd = if (target != ShiftTarget.START) SubTime.ofMicros(e.end.micros + deltaMicros) else e.end
            val (finalStart, finalEnd) = if (rawNewEnd.millis <= rawNewStart.millis) {
                if (target == ShiftTarget.START) {
                    rawNewStart to SubTime.ofMicros(rawNewStart.micros + 1_000L)
                } else {
                    SubTime.ofMicros((rawNewEnd.micros - 1_000L).coerceAtLeast(0L)) to rawNewEnd
                }
            } else {
                rawNewStart to rawNewEnd
            }

            val updatedText = if (shiftInlineTags) {
                adjustInlineTagsForShift(
                    text = e.text,
                    oldStartMs = e.start.millis,
                    oldEndMs = e.end.millis,
                    newStartMs = finalStart.millis,
                    newEndMs = finalEnd.millis,
                    requestedDeltaMs = deltaMs,
                    target = target,
                )
            } else {
                e.text
            }
            e.copy(start = finalStart, end = finalEnd, text = updatedText)
        }
    }

    /** 按精确视频帧数平移字幕（支持 CFR 恒定帧率与 VFR 时间码表）。 */
    @JvmOverloads
    fun shiftByFrames(
        events: List<AssEvent>,
        deltaFrames: Int,
        fps: Double = 23.976,
        timecodesMs: List<Long> = emptyList(),
        target: ShiftTarget = ShiftTarget.BOTH,
        scope: Scope = Scope.ALL_ROWS,
        selectedIds: Set<Long> = emptySet(),
        shiftInlineTags: Boolean = false,
    ): List<AssEvent> {
        if (deltaFrames == 0 || events.isEmpty()) return events
        val safeFps = if (fps > 0.0) fps else 23.976
        val firstSelectedIndex = if (scope == Scope.SELECTION_ONWARD) {
            events.indexOfFirst { it.id in selectedIds }
        } else {
            -1
        }

        return events.mapIndexed { idx, e ->
            if (!shouldShiftRow(idx, e, null, scope, selectedIds, firstSelectedIndex)) return@mapIndexed e

            val oldStartMs = e.start.millis
            val oldEndMs = e.end.millis
            val shiftedStartMs = if (target != ShiftTarget.END) {
                val startFrame = frameAtMs(oldStartMs, safeFps, timecodesMs)
                msAtFrame((startFrame + deltaFrames).coerceAtLeast(0), safeFps, timecodesMs)
            } else {
                oldStartMs
            }
            val shiftedEndMs = if (target != ShiftTarget.START) {
                val endFrame = frameAtMs(oldEndMs, safeFps, timecodesMs)
                msAtFrame((endFrame + deltaFrames).coerceAtLeast(0), safeFps, timecodesMs)
            } else {
                oldEndMs
            }

            val (finalStartMs, finalEndMs) = if (shiftedEndMs <= shiftedStartMs) {
                if (target == ShiftTarget.START) {
                    shiftedStartMs to (shiftedStartMs + 1L)
                } else {
                    (shiftedEndMs - 1L).coerceAtLeast(0L) to shiftedEndMs
                }
            } else {
                shiftedStartMs to shiftedEndMs
            }

            val updatedText = if (shiftInlineTags) {
                adjustInlineTagsForShift(
                    text = e.text,
                    oldStartMs = oldStartMs,
                    oldEndMs = oldEndMs,
                    newStartMs = finalStartMs,
                    newEndMs = finalEndMs,
                    requestedDeltaMs = finalStartMs - oldStartMs,
                    target = target,
                )
            } else {
                e.text
            }
            e.copy(
                start = SubTime.ofMillis(finalStartMs),
                end = SubTime.ofMillis(finalEndMs),
                text = updatedText,
            )
        }
    }

    /** 将首个选中行的起始（或结束）对齐到当前视频帧，并联动平移全部选中行。 */
    @JvmOverloads
    fun shiftToCurrentFrame(
        events: List<AssEvent>,
        selectedIds: Set<Long>,
        currentMs: Long,
        alignStart: Boolean = true,
        fps: Double = 23.976,
        timecodesMs: List<Long> = emptyList(),
    ): List<AssEvent> = io.github.samgum.aegisub.domain.edit.shiftToCurrentFrame(
        events = events,
        selectedIds = selectedIds,
        currentMs = currentMs,
        alignStart = alignStart,
        fps = fps,
        timecodesMs = timecodesMs,
    )

    internal fun frameAtMs(ms: Long, fps: Double, timecodesMs: List<Long>): Int {
        val safeMs = ms.coerceAtLeast(0L)
        if (timecodesMs.size >= 2) {
            if (safeMs <= timecodesMs.first()) return 0
            if (safeMs >= timecodesMs.last()) {
                val avgStep = (timecodesMs.last() - timecodesMs.first()).coerceAtLeast(1L).toDouble() / (timecodesMs.size - 1)
                val extra = ((safeMs - timecodesMs.last()) / avgStep).roundToLong().toInt()
                return (timecodesMs.lastIndex + extra).coerceAtLeast(0)
            }
            var lo = 0
            var hi = timecodesMs.lastIndex
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (timecodesMs[mid] <= safeMs) lo = mid else hi = mid - 1
            }
            return lo
        }
        val safeFps = if (fps > 0.0) fps else 23.976
        // +0.5ms 消除整数毫秒四舍五入造成的边界帧下取整漂移（如 23.976fps 下第 24 帧 = 1001ms）
        return floor(((safeMs + 0.5) * safeFps) / 1_000.0).toInt().coerceAtLeast(0)
    }

    internal fun msAtFrame(frame: Int, fps: Double, timecodesMs: List<Long>): Long {
        val safeFrame = frame.coerceAtLeast(0)
        if (timecodesMs.size >= 2) {
            if (safeFrame < timecodesMs.size) return timecodesMs[safeFrame].coerceAtLeast(0L)
            val avgStep = (timecodesMs.last() - timecodesMs.first()).coerceAtLeast(1L).toDouble() / (timecodesMs.size - 1)
            return (timecodesMs.last() + (safeFrame - timecodesMs.lastIndex) * avgStep).roundToLong().coerceAtLeast(0L)
        }
        val safeFps = if (fps > 0.0) fps else 23.976
        return ((safeFrame * 1_000.0) / safeFps).roundToLong().coerceAtLeast(0L)
    }

    private val move6Re = Regex("""\\move\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)""")
    private val tTimedRe = Regex("""\\t\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,""")
    private val fadRe = Regex("""\\fad\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)""")
    private val fade7Re = Regex("""\\fade\(\s*(-?\d+)\s*,\s*(-?\d+)\s*,\s*(-?\d+)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)""")

    /** 直接按给定毫秒偏移量调整行内 `\move(x1,y1,x2,y2,t1,t2)`、`\t(t1,t2,...)`、`\fad(in,out)`、`\fade(...)` 的时间参数。 */
    fun shiftInlineTimeTags(
        text: String,
        relStartDeltaMs: Long,
        fadeInDeltaMs: Long = relStartDeltaMs,
        fadeOutDeltaMs: Long = 0L,
    ): String {
        if (!text.contains('\\')) return text
        var out = text
        if (relStartDeltaMs != 0L) {
            out = move6Re.replace(out) { m ->
                val g = m.groupValues
                val t1 = (g[5].toDouble().roundToLong() + relStartDeltaMs).coerceAtLeast(0L)
                val t2 = (g[6].toDouble().roundToLong() + relStartDeltaMs).coerceAtLeast(t1)
                "\\move(${g[1]},${g[2]},${g[3]},${g[4]},$t1,$t2)"
            }
            out = tTimedRe.replace(out) { m ->
                val t1 = (m.groupValues[1].toDouble().roundToLong() + relStartDeltaMs).coerceAtLeast(0L)
                val t2 = (m.groupValues[2].toDouble().roundToLong() + relStartDeltaMs).coerceAtLeast(t1)
                "\\t($t1,$t2,"
            }
            out = fade7Re.replace(out) { m ->
                val g = m.groupValues
                val t1 = (g[4].toDouble().roundToLong() + relStartDeltaMs).coerceAtLeast(0L)
                val t2 = (g[5].toDouble().roundToLong() + relStartDeltaMs).coerceAtLeast(t1)
                val t3 = (g[6].toDouble().roundToLong() + relStartDeltaMs).coerceAtLeast(t2)
                val t4 = (g[7].toDouble().roundToLong() + relStartDeltaMs).coerceAtLeast(t3)
                "\\fade(${g[1]},${g[2]},${g[3]},$t1,$t2,$t3,$t4)"
            }
        }
        if (fadeInDeltaMs != 0L || fadeOutDeltaMs != 0L) {
            out = fadRe.replace(out) { m ->
                val fin = (m.groupValues[1].toDouble().roundToLong() + fadeInDeltaMs).coerceAtLeast(0L)
                val fout = (m.groupValues[2].toDouble().roundToLong() + fadeOutDeltaMs).coerceAtLeast(0L)
                "\\fad($fin,$fout)"
            }
        }
        return out
    }

    private fun adjustInlineTagsForShift(
        text: String,
        oldStartMs: Long,
        oldEndMs: Long,
        newStartMs: Long,
        newEndMs: Long,
        requestedDeltaMs: Long,
        target: ShiftTarget,
    ): String {
        if (!text.contains('\\')) return text
        val dStart = newStartMs - oldStartMs
        val dEnd = newEndMs - oldEndMs
        return when (target) {
            ShiftTarget.START -> shiftInlineTimeTags(
                text = text,
                relStartDeltaMs = -dStart,
                fadeInDeltaMs = -dStart,
                fadeOutDeltaMs = 0L,
            )
            ShiftTarget.END -> shiftInlineTimeTags(
                text = text,
                relStartDeltaMs = 0L,
                fadeInDeltaMs = 0L,
                fadeOutDeltaMs = dEnd,
            )
            ShiftTarget.BOTH -> {
                val clampedDiff = requestedDeltaMs - dStart
                if (clampedDiff != 0L) {
                    shiftInlineTimeTags(
                        text = text,
                        relStartDeltaMs = clampedDiff,
                        fadeInDeltaMs = clampedDiff,
                        fadeOutDeltaMs = 0L,
                    )
                } else {
                    text
                }
            }
        }
    }
}
