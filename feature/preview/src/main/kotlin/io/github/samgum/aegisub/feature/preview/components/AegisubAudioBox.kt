package io.github.samgum.aegisub.feature.preview.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.samgum.aegisub.domain.audio.Spectrogram
import io.github.samgum.aegisub.domain.audio.SpectrogramData
import io.github.samgum.aegisub.domain.audio.Waveform
import io.github.samgum.aegisub.domain.edit.KaraokeGenerator
import io.github.samgum.aegisub.domain.edit.KaraokeMode
import io.github.samgum.aegisub.domain.edit.KaraokeSyllables
import io.github.samgum.aegisub.domain.edit.KeyframesIo
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.DialogueBlock
import io.github.samgum.aegisub.feature.preview.R
import io.github.samgum.aegisub.feature.preview.audio.packedSpectrogram
import io.github.samgum.aegisub.feature.preview.audio.rmsPeaks
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 可缩放高分辨率音频波形 / 流式 FFT 频谱打轴画布（完整对齐桌面 Aegisub Audio Box + AudioKaraoke）：
 * - 波形模式：5 ms/桶外层峰值包络 + 高亮内层 RMS 均方根能量核（对齐 `audio_renderer_waveform.cpp`），支持 `amplitudeScale` 纵向增益
 * - 频谱模式：流式 96-bin 紧凑频谱直写复用 `android.graphics.Bitmap` 像素缓冲 + 桌面级 Magma/Fire 感知热力图，60fps 零矩形堆叠卡顿
 * - 关键帧吸附：按当前缩放窗口动态换算 `~12.dp` 像素比例吸附半径，精准对齐桌面 `audio/snap/distance`
 * - 自动提交与暂存（`autoCommit`）：关闭自动提交时支持琥珀/翠绿虚线暂存起止时间、内置 **提交 ✓ / 还原 ✕** 胶囊与外部触发器提交
 * - 桌面级 `AudioKaraoke` 逐字符音节切分栏（`34.dp`）：点击字符间竖线即可自由切分/合并音节（即使原行无任何 `\k` 标签也能按字数比例自动赋时），支持 `\k` / `\kf` / `\ko` 标签一键切换
 *
 * @author 伤感咩吖
 */
@Composable
fun AegisubAudioBox(
    waveform: Waveform?,
    spectrogram: SpectrogramData?,
    showSpectrogram: Boolean,
    events: List<AssEvent>,
    selectedEventId: Long?,
    positionMs: Long,
    durationMs: Long,
    windowDurationMs: Long = 10_000L,
    autoScroll: Boolean = true,
    snapToKeyframes: Boolean = true,
    keyframesMs: List<Long> = emptyList(),
    karaokeMode: Boolean = false,
    onSeek: (Long) -> Unit,
    onCommitTimes: (eventId: Long, newStartMs: Long, newEndMs: Long) -> Unit,
    onCommitKaraokeText: (eventId: Long, newText: String) -> Unit = { _, _ -> },
    onWindowDurationChange: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
    rmsPeaks: FloatArray? = null,
    packedSpectrogram: Spectrogram.PackedSpectrogram? = null,
    amplitudeScale: Float = 1f,
    autoCommit: Boolean = true,
    commitTrigger: Int = 0,
    revertTrigger: Int = 0,
    goToTrigger: Int = 0,
    onTimingCommittedByUser: () -> Unit = {},
    onPendingTimingStateChange: (Boolean) -> Unit = {},
) {
    val measurer = rememberTextMeasurer()
    val safeTotalMs = maxOf(durationMs, waveform?.durationMs ?: 0L, spectrogram?.durationMs ?: 0L, 10_000L)
    val visibleSpanMs = windowDurationMs.coerceIn(500L, safeTotalMs.coerceAtLeast(2_000L))
    val clampedAmpScale = amplitudeScale.coerceIn(0.25f, 4.0f)

    val effectiveRms = remember(rmsPeaks, waveform) {
        rmsPeaks?.takeIf { it.isNotEmpty() } ?: waveform?.rmsPeaks?.takeIf { it.isNotEmpty() }
    }
    val effectivePackedSpec = remember(packedSpectrogram, spectrogram) {
        packedSpectrogram ?: spectrogram?.packedSpectrogram
    }
    val specBitmapCache = remember { SpectrogramBitmapCache() }
    val specBitmapPaint = remember { android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG) }
    val specDstRect = remember { android.graphics.RectF() }

    var windowStartMs by remember { mutableLongStateOf(0L) }
    val selectedEvent = remember(events, selectedEventId) {
        events.firstOrNull { it.id == selectedEventId }
    }

    // autoCommit == false 时的暂存起止时间状态
    var stagedEventId by remember { mutableStateOf<Long?>(null) }
    var stagedStartMs by remember { mutableLongStateOf(0L) }
    var stagedEndMs by remember { mutableLongStateOf(0L) }

    val density = LocalDensity.current
    val handleHitPx = with(density) { 22.dp.toPx() }
    val snapDistancePx = with(density) { 12.dp.toPx() }

    // 保持最新状态引用，防止手势协程闭包捕获旧视口或过期回调
    val curWindowStart by rememberUpdatedState(windowStartMs)
    val curSpan by rememberUpdatedState(visibleSpanMs)
    val curTotal by rememberUpdatedState(safeTotalMs)
    val curSelected by rememberUpdatedState(selectedEvent)
    val curSnap by rememberUpdatedState(snapToKeyframes)
    val curKeyframes by rememberUpdatedState(keyframesMs)
    val curKaraokeMode by rememberUpdatedState(karaokeMode)
    val curAutoCommit by rememberUpdatedState(autoCommit)
    val curOnSeek by rememberUpdatedState(onSeek)
    val curOnCommitTimes by rememberUpdatedState(onCommitTimes)
    val curOnCommitKaraokeText by rememberUpdatedState(onCommitKaraokeText)
    val curOnWindowDurationChange by rememberUpdatedState(onWindowDurationChange)
    val curOnTimingCommittedByUser by rememberUpdatedState(onTimingCommittedByUser)
    val curOnPendingTimingStateChange by rememberUpdatedState(onPendingTimingStateChange)

    fun computeSnapThresholdMs(canvasWidthPx: Int, spanMs: Long): Long {
        if (canvasWidthPx <= 0) return 140L
        return ((snapDistancePx / canvasWidthPx.toFloat()) * spanMs.toFloat()).roundToLong().coerceIn(8L, 1_500L)
    }

    fun applyOrStageTiming(
        eventId: Long,
        newStartMs: Long,
        newEndMs: Long,
        advanceEligible: Boolean,
    ) {
        if (curAutoCommit) {
            if (stagedEventId != null) {
                stagedEventId = null
                curOnPendingTimingStateChange(false)
            }
            curOnCommitTimes(eventId, newStartMs, newEndMs)
            if (advanceEligible) {
                curOnTimingCommittedByUser()
            }
        } else {
            stagedEventId = eventId
            stagedStartMs = newStartMs
            stagedEndMs = newEndMs
            curOnPendingTimingStateChange(true)
        }
    }

    fun commitPendingTiming() {
        val id = stagedEventId ?: return
        val s = stagedStartMs
        val e = stagedEndMs
        stagedEventId = null
        curOnPendingTimingStateChange(false)
        curOnCommitTimes(id, s, e)
        curOnTimingCommittedByUser()
    }

    fun revertPendingTiming() {
        if (stagedEventId != null) {
            stagedEventId = null
            curOnPendingTimingStateChange(false)
        }
    }

    LaunchedEffect(visibleSpanMs, safeTotalMs) {
        val maxStart = (safeTotalMs - visibleSpanMs).coerceAtLeast(0L)
        if (windowStartMs > maxStart) {
            windowStartMs = maxStart
        }
    }

    // 切换选中行时严格遵守 autoScroll 开关；仅当 autoScroll 为 true 或外部点击 GoTo（goToTrigger 递增）时跳转视口
    var lastGoToTrigger by remember { mutableIntStateOf(goToTrigger) }
    LaunchedEffect(selectedEventId, goToTrigger) {
        val forceGoTo = goToTrigger != lastGoToTrigger
        lastGoToTrigger = goToTrigger
        if (autoScroll || forceGoTo) {
            selectedEvent?.let { ev ->
                if (forceGoTo || ev.start.millis < windowStartMs || ev.start.millis > windowStartMs + visibleSpanMs) {
                    windowStartMs = (ev.start.millis - visibleSpanMs / 4).coerceIn(0L, (safeTotalMs - visibleSpanMs).coerceAtLeast(0L))
                }
            }
        }
    }

    LaunchedEffect(positionMs, autoScroll, visibleSpanMs) {
        if (autoScroll) {
            val rightMargin = windowStartMs + (visibleSpanMs * 85 / 100)
            if (positionMs < windowStartMs || positionMs > rightMargin) {
                windowStartMs = (positionMs - visibleSpanMs / 5).coerceIn(0L, (safeTotalMs - visibleSpanMs).coerceAtLeast(0L))
            }
        }
    }

    var lastRevertTrigger by remember { mutableIntStateOf(revertTrigger) }
    LaunchedEffect(selectedEventId, autoCommit, revertTrigger) {
        val reverted = revertTrigger != lastRevertTrigger
        lastRevertTrigger = revertTrigger
        if (autoCommit || reverted || (stagedEventId != null && stagedEventId != selectedEventId)) {
            revertPendingTiming()
        }
    }

    var lastCommitTrigger by remember { mutableIntStateOf(commitTrigger) }
    LaunchedEffect(commitTrigger) {
        if (commitTrigger != lastCommitTrigger) {
            lastCommitTrigger = commitTrigger
            if (!autoCommit && stagedEventId != null) {
                commitPendingTiming()
            }
        }
    }

    var dragKind by remember { mutableStateOf<AudioDragKind?>(null) }
    var liveStartMs by remember { mutableLongStateOf(0L) }
    var liveEndMs by remember { mutableLongStateOf(0L) }
    var liveSyllables by remember { mutableStateOf<List<KaraokeSyllables.Syllable>>(emptyList()) }
    var dragAccumPx by remember { mutableFloatStateOf(0f) }

    val bgDark = Color(0xFF10141C)
    val rulerBg = Color(0xFF181F2C)
    val waveIdle = Color(0xFF22C55E).copy(alpha = 0.50f)
    val waveActive = Color(0xFF4ADE80).copy(alpha = 0.85f)
    val waveRmsIdle = Color(0xFF86EFAC).copy(alpha = 0.82f)
    val waveRmsActive = Color(0xFFDCFCE7)
    val activeShade = Color(0x3338BDF8)
    val pendingShade = Color(0x2810B981)
    val neighborShade = Color(0x2094A3B8)
    val startLineColor = Color(0xFFEF4444)
    val endLineColor = Color(0xFFF59E0B)
    val pendingStartColor = Color(0xFF10B981)
    val pendingEndColor = Color(0xFFFBBF24)
    val keyframeColor = Color(0x99EC4899)
    val playheadColor = Color(0xFFFFFFFF)
    val karaokeLineColor = Color(0xFFFACC15)

    val hasPendingForSelected = !autoCommit && selectedEvent != null && stagedEventId == selectedEvent.id

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(bgDark),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerHoverIcon(PointerIcon.Crosshair)
                // 鼠标滚轮平移/缩放 + 鼠标右键设终点 + Shift左键设起点 + 触控双指捏合缩放
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            if (size.width <= 0) continue

                            if (ev.type == PointerEventType.Scroll) {
                                val delta = ev.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                                val scrollAmt = if (abs(delta.x) > abs(delta.y)) delta.x else delta.y
                                if (ev.keyboardModifiers.isCtrlPressed || ev.keyboardModifiers.isShiftPressed) {
                                    val factor = if (scrollAmt > 0f) 1.22f else 0.82f
                                    val nextSpan = (curSpan * factor).roundToLong().coerceIn(500L, 60_000L)
                                    curOnWindowDurationChange(nextSpan)
                                } else {
                                    val shiftMs = ((scrollAmt * 0.14f) * curSpan).roundToLong()
                                    windowStartMs = (curWindowStart + shiftMs).coerceIn(0L, (curTotal - curSpan).coerceAtLeast(0L))
                                }
                                ev.changes.forEach { it.consume() }
                            } else if (ev.type == PointerEventType.Press) {
                                val pos = ev.changes.firstOrNull()?.position ?: continue
                                val clickedMs = (curWindowStart + ((pos.x / size.width) * curSpan).roundToLong()).coerceIn(0L, curTotal)
                                val targetEv = curSelected
                                val snapThreshold = computeSnapThresholdMs(size.width, curSpan)
                                if (ev.buttons.isSecondaryPressed && targetEv != null) {
                                    val snapped = if (curSnap) KeyframesIo.snapToNearest(clickedMs, curKeyframes, snapThreshold) else clickedMs
                                    val baseStart = if (!curAutoCommit && stagedEventId == targetEv.id) stagedStartMs else targetEv.start.millis
                                    val startMs = baseStart.coerceIn(0L, curTotal)
                                    val minEnd = (startMs + 20L).coerceAtMost(curTotal)
                                    applyOrStageTiming(
                                        eventId = targetEv.id,
                                        newStartMs = startMs,
                                        newEndMs = snapped.coerceIn(minEnd, curTotal),
                                        advanceEligible = true,
                                    )
                                    ev.changes.forEach { it.consume() }
                                } else if (ev.keyboardModifiers.isShiftPressed && targetEv != null) {
                                    val snapped = if (curSnap) KeyframesIo.snapToNearest(clickedMs, curKeyframes, snapThreshold) else clickedMs
                                    val baseEnd = if (!curAutoCommit && stagedEventId == targetEv.id) stagedEndMs else targetEv.end.millis
                                    val minDur = if (curTotal >= 20L) 20L else 0L
                                    val maxStart = (curTotal - minDur).coerceAtLeast(0L)
                                    val newStart = snapped.coerceIn(0L, maxStart)
                                    val newEnd = baseEnd.coerceIn((newStart + minDur).coerceAtMost(curTotal), curTotal)
                                    applyOrStageTiming(
                                        eventId = targetEv.id,
                                        newStartMs = newStart,
                                        newEndMs = newEnd,
                                        advanceEligible = false,
                                    )
                                    ev.changes.forEach { it.consume() }
                                }
                            } else if (ev.changes.size >= 2) {
                                val zoom = ev.calculateZoom()
                                if (zoom != 1f && zoom > 0.1f) {
                                    val nextSpan = (curSpan / zoom).roundToLong().coerceIn(500L, 60_000L)
                                    curOnWindowDurationChange(nextSpan)
                                    ev.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (size.width <= 0) return@detectTapGestures
                        val tappedMs = curWindowStart + ((offset.x / size.width) * curSpan).roundToLong()
                        curOnSeek(tappedMs.coerceIn(0L, curTotal))
                    }
                }
                // 只消费横向拖动：纵向滑动交给外层编辑区滚动
                .pointerInput(Unit) {
                    detectHorizontalOnlyDragGestures(
                        onDragStart = { offset ->
                            if (size.width <= 0) return@detectHorizontalOnlyDragGestures
                            dragAccumPx = 0f
                            val ev = curSelected
                            val winStart = curWindowStart
                            val span = curSpan
                            if (ev != null) {
                                val effStart = if (!curAutoCommit && stagedEventId == ev.id) stagedStartMs else ev.start.millis
                                val effEnd = if (!curAutoCommit && stagedEventId == ev.id) stagedEndMs else ev.end.millis
                                val sX = ((effStart - winStart).toFloat() / span) * size.width
                                val eX = ((effEnd - winStart).toFloat() / span) * size.width

                                if (curKaraokeMode) {
                                    val parsed = KaraokeSyllables.parse(ev.text)
                                    if (parsed.size >= 2) {
                                        var accCs = 0L
                                        var hitBoundary = -1
                                        for (b in 0 until parsed.size - 1) {
                                            accCs += parsed[b].centiseconds
                                            val bMs = effStart + accCs * 10L
                                            val bX = ((bMs - winStart).toFloat() / span) * size.width
                                            if (abs(offset.x - bX) <= handleHitPx) {
                                                hitBoundary = b
                                                break
                                            }
                                        }
                                        if (hitBoundary >= 0) {
                                            liveSyllables = parsed
                                            val leading = KaraokeSyllables.leadingText(ev.text).orEmpty()
                                            dragKind = AudioDragKind.KaraokeBoundary(ev.id, hitBoundary, leading)
                                            return@detectHorizontalOnlyDragGestures
                                        }
                                    }
                                }

                                when {
                                    abs(offset.x - sX) <= handleHitPx -> {
                                        liveStartMs = effStart
                                        liveEndMs = effEnd
                                        dragKind = AudioDragKind.StartHandle(ev.id)
                                    }
                                    abs(offset.x - eX) <= handleHitPx -> {
                                        liveStartMs = effStart
                                        liveEndMs = effEnd
                                        dragKind = AudioDragKind.EndHandle(ev.id)
                                    }
                                    offset.x in sX..eX && offset.y > size.height * 0.68f -> {
                                        liveStartMs = effStart
                                        liveEndMs = effEnd
                                        dragKind = AudioDragKind.MoveEvent(ev.id)
                                    }
                                    else -> dragKind = AudioDragKind.PanViewport
                                }
                            } else {
                                dragKind = AudioDragKind.PanViewport
                            }
                        },
                        onDragEnd = {
                            val snapThreshold = computeSnapThresholdMs(size.width, curSpan)
                            when (val k = dragKind) {
                                is AudioDragKind.StartHandle -> {
                                    val snapped = if (curSnap) KeyframesIo.snapToNearest(liveStartMs, curKeyframes, snapThreshold) else liveStartMs
                                    val clampedEnd = liveEndMs.coerceIn(0L, curTotal)
                                    val maxStart = (clampedEnd - 20L).coerceAtLeast(0L)
                                    applyOrStageTiming(
                                        eventId = k.eventId,
                                        newStartMs = snapped.coerceIn(0L, maxStart),
                                        newEndMs = clampedEnd,
                                        advanceEligible = false,
                                    )
                                }
                                is AudioDragKind.EndHandle -> {
                                    val snapped = if (curSnap) KeyframesIo.snapToNearest(liveEndMs, curKeyframes, snapThreshold) else liveEndMs
                                    val clampedStart = liveStartMs.coerceIn(0L, curTotal)
                                    val minEnd = (clampedStart + 20L).coerceAtMost(curTotal)
                                    applyOrStageTiming(
                                        eventId = k.eventId,
                                        newStartMs = clampedStart,
                                        newEndMs = snapped.coerceIn(minEnd, curTotal),
                                        advanceEligible = true,
                                    )
                                }
                                is AudioDragKind.MoveEvent -> {
                                    applyOrStageTiming(
                                        eventId = k.eventId,
                                        newStartMs = liveStartMs.coerceAtLeast(0L),
                                        newEndMs = liveEndMs.coerceAtLeast(liveStartMs),
                                        advanceEligible = false,
                                    )
                                }
                                is AudioDragKind.KaraokeBoundary -> {
                                    if (liveSyllables.isNotEmpty()) {
                                        val leading = curSelected
                                            ?.takeIf { it.id == k.eventId }
                                            ?.let { KaraokeSyllables.leadingText(it.text) }
                                            ?: k.leadingText
                                        curOnCommitKaraokeText(k.eventId, leading + KaraokeSyllables.build(liveSyllables))
                                    }
                                }
                                else -> Unit
                            }
                            dragKind = null
                        },
                        onDragCancel = { dragKind = null },
                    ) { change, dragAmount ->
                        change.consume()
                        if (size.width <= 0) return@detectHorizontalOnlyDragGestures
                        val deltaMs = ((dragAmount / size.width) * curSpan).roundToLong()
                        when (val k = dragKind) {
                            is AudioDragKind.StartHandle -> {
                                liveStartMs = (liveStartMs + deltaMs).coerceIn(0L, (liveEndMs - 20L).coerceAtLeast(0L))
                            }
                            is AudioDragKind.EndHandle -> {
                                liveEndMs = (liveEndMs + deltaMs).coerceIn((liveStartMs + 20L).coerceAtMost(curTotal), curTotal)
                            }
                            is AudioDragKind.MoveEvent -> {
                                val dur = liveEndMs - liveStartMs
                                val ns = (liveStartMs + deltaMs).coerceIn(0L, (curTotal - dur).coerceAtLeast(0L))
                                liveStartMs = ns
                                liveEndMs = ns + dur
                            }
                            is AudioDragKind.KaraokeBoundary -> {
                                dragAccumPx += dragAmount
                                val csStepPx = (10f / curSpan.toFloat()) * size.width
                                if (csStepPx > 0.05f && abs(dragAccumPx) >= csStepPx) {
                                    val deltaCs = (dragAccumPx / csStepPx).toLong()
                                    if (deltaCs != 0L) {
                                        liveSyllables = KaraokeSyllables.adjust(liveSyllables, k.boundaryIndex, deltaCs)
                                        dragAccumPx -= deltaCs * csStepPx
                                    }
                                }
                            }
                            AudioDragKind.PanViewport, null -> {
                                windowStartMs = (curWindowStart - deltaMs).coerceIn(0L, (curTotal - curSpan).coerceAtLeast(0L))
                            }
                        }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                if (w <= 1f || h <= 1f) return@Canvas

                val rulerH = 20.dp.toPx().coerceAtMost(h * 0.25f)
                val bodyTop = rulerH
                val bodyH = (h - rulerH).coerceAtLeast(1f)
                val midY = bodyTop + bodyH / 2f
                val windowEndMs = windowStartMs + visibleSpanMs

                fun msToX(ms: Long): Float = ((ms - windowStartMs).toFloat() / visibleSpanMs.toFloat()) * w

                drawRect(rulerBg, topLeft = Offset.Zero, size = Size(w, rulerH))
                val tickStepMs = when {
                    visibleSpanMs <= 1_500L -> 200L
                    visibleSpanMs <= 4_000L -> 500L
                    visibleSpanMs <= 12_000L -> 1_000L
                    visibleSpanMs <= 30_000L -> 2_000L
                    else -> 5_000L
                }
                val firstTick = (windowStartMs / tickStepMs) * tickStepMs
                var tMs = firstTick
                val labelStyle = TextStyle(color = Color(0xFF94A3B8), fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                while (tMs <= windowEndMs) {
                    if (tMs >= windowStartMs) {
                        val tx = msToX(tMs)
                        drawLine(Color(0xFF475569), Offset(tx, rulerH * 0.55f), Offset(tx, rulerH), strokeWidth = 1f)
                        drawLine(Color(0x1694A3B8), Offset(tx, bodyTop), Offset(tx, h), strokeWidth = 1f)
                        val sec = tMs / 1000
                        val tenth = (tMs % 1000) / 100
                        val txt = "%d:%02d.%d".format(sec / 60, sec % 60, tenth)
                        val m = measurer.measure(txt, style = labelStyle)
                        if (tx + m.size.width + 4f < w) {
                            drawText(m, topLeft = Offset(tx + 3f, 2f))
                        }
                    }
                    tMs += tickStepMs
                }

                if (showSpectrogram && effectivePackedSpec != null && effectivePackedSpec.columns > 0 && effectivePackedSpec.bins > 0) {
                    // 高分辨率流式紧凑频谱：缓存/复用 Bitmap + Magma/Fire LUT 像素直刷，零 drawRect 堆叠
                    val bmp = specBitmapCache.renderOrReuse(
                        packed = effectivePackedSpec,
                        windowStartMs = windowStartMs,
                        visibleSpanMs = visibleSpanMs,
                        ampScale = clampedAmpScale,
                        targetWidthPx = w.toInt(),
                        targetHeightPx = bodyH.toInt(),
                    )
                    drawIntoCanvas { canvas ->
                        specDstRect.set(0f, bodyTop, w, h)
                        canvas.nativeCanvas.drawBitmap(bmp, null, specDstRect, specBitmapPaint)
                    }
                } else if (showSpectrogram && spectrogram != null && spectrogram.frames.isNotEmpty()) {
                    // 回退：旧版粗粒度 SpectrogramData
                    val frames = spectrogram.frames
                    val totalDur = max(spectrogram.durationMs, safeTotalMs).toFloat()
                    val fStart = (((windowStartMs / totalDur) * frames.size).toInt() - 1).coerceAtLeast(0)
                    val fEnd = (((windowEndMs / totalDur) * frames.size).toInt() + 1).coerceAtMost(frames.size - 1)
                    if (fEnd >= fStart) {
                        val cols = (fEnd - fStart + 1).coerceAtLeast(1)
                        val colW = w / cols
                        for (fi in fStart..fEnd) {
                            val bins = frames[fi]
                            if (bins.isEmpty()) continue
                            val x = ((fi - fStart).toFloat() / cols) * w
                            val binH = bodyH / bins.size
                            for (bi in bins.indices) {
                                val mag = (bins[bi] * clampedAmpScale).coerceIn(0f, 1f)
                                if (mag < 0.03f) continue
                                val col = spectrogramPalette(mag)
                                val y = h - (bi + 1) * binH
                                drawRect(col, topLeft = Offset(x, y), size = Size(colW + 1f, binH + 0.5f))
                            }
                        }
                    }
                } else {
                    // 波形模式：绘制外层 Peak 包络 + 高亮内层 RMS 核心（对齐桌面 audio_renderer_waveform.cpp）
                    drawLine(Color(0x3364748B), Offset(0f, midY), Offset(w, midY), strokeWidth = 1f)
                    val peaks = waveform?.peaks
                    if (peaks != null && peaks.isNotEmpty()) {
                        val wfTotal = max(waveform.durationMs, safeTotalMs).toDouble()
                        val cols = w.toInt().coerceIn(64, 1400)
                        val barW = w / cols
                        val strokeW = max(1.0f, barW * 0.92f)
                        val isTimingDrag = dragKind is AudioDragKind.StartHandle ||
                            dragKind is AudioDragKind.EndHandle ||
                            dragKind is AudioDragKind.MoveEvent
                        val selS = when {
                            isTimingDrag -> liveStartMs
                            hasPendingForSelected -> stagedStartMs
                            else -> selectedEvent?.start?.millis ?: -1L
                        }
                        val selE = when {
                            isTimingDrag -> liveEndMs
                            hasPendingForSelected -> stagedEndMs
                            else -> selectedEvent?.end?.millis ?: -1L
                        }
                        val rmsArr = effectiveRms
                        val maxHalfH = bodyH * 0.47f

                        for (c in 0 until cols) {
                            val ms0 = windowStartMs + (c.toDouble() / cols * visibleSpanMs)
                            val ms1 = windowStartMs + ((c + 1).toDouble() / cols * visibleSpanMs)
                            val idx0 = ((ms0 / wfTotal) * peaks.size).toInt().coerceIn(0, peaks.lastIndex)
                            val idx1 = ((ms1 / wfTotal) * peaks.size).toInt().coerceIn(idx0, peaks.lastIndex)
                            var pMax = 0f
                            for (pi in idx0..idx1) {
                                val v = peaks[pi]
                                if (v > pMax) pMax = v
                            }
                            val peakNorm = (pMax * clampedAmpScale).coerceIn(0f, 1f)
                            val peakBarH = peakNorm * maxHalfH
                            if (peakBarH <= 0.4f) continue

                            val x = c * barW + barW * 0.5f
                            val midMs = ((ms0 + ms1) * 0.5).toLong()
                            val inSel = midMs in selS..selE

                            drawLine(
                                color = if (inSel) waveActive else waveIdle,
                                start = Offset(x, midY - peakBarH),
                                end = Offset(x, midY + peakBarH),
                                strokeWidth = strokeW,
                            )

                            if (rmsArr != null && rmsArr.isNotEmpty()) {
                                val rIdx0 = ((ms0 / wfTotal) * rmsArr.size).toInt().coerceIn(0, rmsArr.lastIndex)
                                val rIdx1 = ((ms1 / wfTotal) * rmsArr.size).toInt().coerceIn(rIdx0, rmsArr.lastIndex)
                                var rSum = 0f
                                var rMax = 0f
                                for (ri in rIdx0..rIdx1) {
                                    val rv = rmsArr[ri]
                                    rSum += rv
                                    if (rv > rMax) rMax = rv
                                }
                                val rCnt = (rIdx1 - rIdx0 + 1).coerceAtLeast(1)
                                val rCombined = (rSum / rCnt) * 0.65f + rMax * 0.35f
                                val rmsNorm = (rCombined * clampedAmpScale).coerceIn(0f, peakNorm)
                                val rmsBarH = rmsNorm * maxHalfH
                                if (rmsBarH > 0.5f) {
                                    drawLine(
                                        color = if (inSel) waveRmsActive else waveRmsIdle,
                                        start = Offset(x, midY - rmsBarH),
                                        end = Offset(x, midY + rmsBarH),
                                        strokeWidth = strokeW,
                                    )
                                }
                            }
                        }
                    }
                }

                if (keyframesMs.isNotEmpty()) {
                    val kfDash = PathEffect.dashPathEffect(floatArrayOf(6f, 5f), 0f)
                    for (kf in keyframesMs) {
                        if (kf in windowStartMs..windowEndMs) {
                            val kx = msToX(kf)
                            drawLine(keyframeColor, Offset(kx, bodyTop), Offset(kx, h), strokeWidth = 1.5f, pathEffect = kfDash)
                        }
                    }
                }

                val pendingDash = PathEffect.dashPathEffect(floatArrayOf(9f, 5f), 0f)

                events.forEach { ev ->
                    if (ev.comment) return@forEach
                    val isSel = ev.id == selectedEventId
                    val isTimingDrag = isSel && (
                        dragKind is AudioDragKind.StartHandle ||
                            dragKind is AudioDragKind.EndHandle ||
                            dragKind is AudioDragKind.MoveEvent
                        )
                    val isPendingSel = isSel && hasPendingForSelected

                    val sMs = when {
                        isTimingDrag -> liveStartMs
                        isPendingSel -> stagedStartMs
                        else -> ev.start.millis
                    }
                    val eMs = when {
                        isTimingDrag -> liveEndMs
                        isPendingSel -> stagedEndMs
                        else -> ev.end.millis
                    }

                    // 当处于 autoCommit=false 暂存态时，先淡色勾勒原始已提交边界作为对照
                    if (isPendingSel || (isTimingDrag && !autoCommit)) {
                        val origS = ev.start.millis
                        val origE = ev.end.millis
                        if (origE >= windowStartMs && origS <= windowEndMs) {
                            val oLeft = msToX(origS).coerceIn(-4f, w + 4f)
                            val oRight = msToX(origE).coerceIn(-4f, w + 4f)
                            drawLine(startLineColor.copy(alpha = 0.35f), Offset(oLeft, bodyTop), Offset(oLeft, h), strokeWidth = 1.5f)
                            drawLine(endLineColor.copy(alpha = 0.35f), Offset(oRight, bodyTop), Offset(oRight, h), strokeWidth = 1.5f)
                        }
                    }

                    if (eMs < windowStartMs || sMs > windowEndMs) return@forEach

                    val left = msToX(sMs).coerceIn(-4f, w + 4f)
                    val right = msToX(eMs).coerceIn(-4f, w + 4f)
                    val boxW = (right - left).coerceAtLeast(2f)

                    if (isSel) {
                        val showAsPending = isPendingSel || (isTimingDrag && !autoCommit)
                        drawRect(if (showAsPending) pendingShade else activeShade, topLeft = Offset(left, bodyTop), size = Size(boxW, bodyH))
                        drawRect(
                            color = if (showAsPending) Color(0x4D10B981) else Color(0x4D38BDF8),
                            topLeft = Offset(left, h - 14.dp.toPx()),
                            size = Size(boxW, 14.dp.toPx()),
                        )
                        val sCol = if (showAsPending) pendingStartColor else startLineColor
                        val eCol = if (showAsPending) pendingEndColor else endLineColor
                        val lineEffect = if (showAsPending) pendingDash else null

                        drawLine(sCol, Offset(left, bodyTop), Offset(left, h), strokeWidth = 3f, pathEffect = lineEffect)
                        drawRect(sCol, topLeft = Offset(left, bodyTop), size = Size(8.dp.toPx(), 12.dp.toPx()))
                        drawLine(eCol, Offset(right, bodyTop), Offset(right, h), strokeWidth = 3f, pathEffect = lineEffect)
                        drawRect(eCol, topLeft = Offset(right - 8.dp.toPx(), bodyTop), size = Size(8.dp.toPx(), 12.dp.toPx()))

                        if (karaokeMode) {
                            val syls = if (dragKind is AudioDragKind.KaraokeBoundary && liveSyllables.isNotEmpty()) {
                                liveSyllables
                            } else {
                                KaraokeSyllables.parse(ev.text)
                            }
                            if (syls.isNotEmpty()) {
                                val kDash = PathEffect.dashPathEffect(floatArrayOf(7f, 4f), 0f)
                                val sylTextStyle = TextStyle(color = karaokeLineColor, fontSize = 10.sp)
                                var curSylMs = sMs
                                syls.forEachIndexed { idx, syl ->
                                    val nextSylMs = curSylMs + syl.centiseconds * 10L
                                    val sx = msToX(curSylMs)
                                    val visSyl = syl.strippedText.ifEmpty { syl.text }
                                    if (visSyl.isNotBlank() && sx in 0f..(w - 16f)) {
                                        val m = measurer.measure(visSyl.take(6), style = sylTextStyle)
                                        drawText(m, topLeft = Offset(sx + 4f, bodyTop + 14.dp.toPx()))
                                    }
                                    if (idx < syls.lastIndex && nextSylMs in windowStartMs..windowEndMs) {
                                        val bx = msToX(nextSylMs)
                                        drawLine(karaokeLineColor, Offset(bx, bodyTop), Offset(bx, h), strokeWidth = 2.2f, pathEffect = kDash)
                                    }
                                    curSylMs = nextSylMs
                                }
                            }
                        }
                    } else {
                        drawRect(neighborShade, topLeft = Offset(left, h - 18.dp.toPx()), size = Size(boxW, 18.dp.toPx()))
                        drawRect(Color(0x4494A3B8), topLeft = Offset(left, h - 18.dp.toPx()), size = Size(boxW, 18.dp.toPx()), style = Stroke(width = 1f))
                    }
                }

                if (positionMs in windowStartMs..windowEndMs) {
                    val px = msToX(positionMs)
                    drawLine(playheadColor, Offset(px, 0f), Offset(px, h), strokeWidth = 2f)
                    drawCircle(playheadColor, radius = 4f, center = Offset(px, rulerH / 2f))
                }
            }

            // autoCommit == false 且存在未提交暂存变更时，在波形右上角显示内置「提交 ✓ / 还原 ✕」快捷胶囊
            if (hasPendingForSelected) {
                Surface(
                    color = Color(0xE60F172A),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 23.dp, end = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(Color(0xFF059669))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { commitPendingTiming() }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.audio_commit_pending),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(Color(0xFF334155))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { revertPendingTiming() }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.audio_revert_pending),
                                color = Color(0xFFFCA5A5),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }

        // 桌面 Aegisub AudioKaraoke 逐字符音节切分栏（34.dp）
        if (karaokeMode && selectedEvent != null) {
            KaraokeCharacterSplitBar(
                event = selectedEvent,
                effectiveDurationMs = if (hasPendingForSelected) {
                    (stagedEndMs - stagedStartMs).coerceAtLeast(20L)
                } else {
                    (selectedEvent.end.millis - selectedEvent.start.millis).coerceAtLeast(20L)
                },
                onCommitKaraokeText = { newText ->
                    onCommitKaraokeText(selectedEvent.id, newText)
                },
            )
        }
    }
}

/**
 * 复刻桌面 Aegisub `AudioKaraoke` 的 34.dp 逐字符单元格音节切分条：
 * - 展示 `selectedEvent.strippedText` 每一个可见字符与字符之间的可点按竖向分割线
 * - 点击分割线即可切分或合并音节——即便原行不含任何 `\k` 标签，也会保留句首排版标签并按字符长度比例自动均分整句时长
 * - 左侧提供 `\k` / `\kf` / `\ko` 标签类型胶囊，右侧提供一键全切/合并按钮
 */
@Composable
private fun KaraokeCharacterSplitBar(
    event: AssEvent,
    effectiveDurationMs: Long,
    onCommitKaraokeText: (String) -> Unit,
) {
    val parsed = remember(event.text) { KaraokeSyllables.parse(event.text) }
    var activeKTag by remember { mutableStateOf("kf") }
    LaunchedEffect(event.id, parsed.firstOrNull()?.tag) {
        parsed.firstOrNull()?.tag?.let { activeKTag = it }
    }

    val stripped = event.strippedText
    val totalCs = (effectiveDurationMs / 10L).coerceAtLeast(1L)

    // 计算当前每个音节覆盖的字符区间 [startChar, endChar) 与全部激活的切分点集合
    val splitInfo = remember(event.text, stripped) {
        computeKaraokeCharSplits(event.text, stripped, parsed)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(Color(0xFF151C28))
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // \k / \kf / \ko 标签切换芯片
        Box(
            modifier = Modifier
                .clip(MaterialTheme.shapes.extraSmall)
                .background(Color(0xFF1E293B))
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable {
                    val nextTag = when (activeKTag) {
                        "k" -> "kf"
                        "kf" -> "ko"
                        else -> "k"
                    }
                    activeKTag = nextTag
                    if (parsed.isNotEmpty()) {
                        val leading = KaraokeSyllables.leadingText(event.text).orEmpty()
                        val switched = parsed.map { it.copy(tag = nextTag) }
                        onCommitKaraokeText(leading + KaraokeSyllables.build(switched))
                    }
                }
                .padding(horizontal = 7.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "\\$activeKTag",
                color = Color(0xFFFACC15),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
        }

        if (stripped.isEmpty()) {
            Text(
                text = stringResource(R.string.subtitle_no_text),
                color = Color(0xFF64748B),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.weight(1f),
            )
        } else {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (i in stripped.indices) {
                    val sylOrd = splitInfo.syllableIndexPerChar.getOrElse(i) { 0 }
                    val cellBg = if (sylOrd % 2 == 0) Color(0xFF1E293B) else Color(0xFF263449)
                    val ch = stripped[i]
                    val displayChar = if (ch == ' ' || ch == '\u00A0') "␣" else ch.toString()

                    Box(
                        modifier = Modifier
                            .widthIn(min = 22.dp)
                            .fillMaxHeight()
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(cellBg)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = displayChar,
                            color = if (ch.isWhitespace()) Color(0xFF64748B) else Color(0xFFF8FAFC),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                        )
                    }

                    if (i < stripped.lastIndex) {
                        val splitBoundary = i + 1
                        val isSplit = splitBoundary in splitInfo.activeSplits
                        Box(
                            modifier = Modifier
                                .width(14.dp)
                                .fillMaxHeight()
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    val updatedText = toggleKaraokeSplitAtChar(
                                        rawText = event.text,
                                        stripped = stripped,
                                        parsed = parsed,
                                        splitCharIndex = splitBoundary,
                                        totalCs = totalCs,
                                        tagType = activeKTag,
                                    )
                                    onCommitKaraokeText(updatedText)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(Modifier.fillMaxSize()) {
                                val cx = size.width / 2f
                                if (isSplit) {
                                    drawLine(
                                        color = Color(0xFFFACC15),
                                        start = Offset(cx, 1.dp.toPx()),
                                        end = Offset(cx, size.height - 1.dp.toPx()),
                                        strokeWidth = 2.4.dp.toPx(),
                                    )
                                    drawCircle(Color(0xFFFACC15), radius = 2.4.dp.toPx(), center = Offset(cx, 2.5.dp.toPx()))
                                    drawCircle(Color(0xFFFACC15), radius = 2.4.dp.toPx(), center = Offset(cx, size.height - 2.5.dp.toPx()))
                                } else {
                                    drawLine(
                                        color = Color(0x6694A3B8),
                                        start = Offset(cx, 4.dp.toPx()),
                                        end = Offset(cx, size.height - 4.dp.toPx()),
                                        strokeWidth = 1.dp.toPx(),
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f), 0f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 右侧一键自动切分 / 合并复位胶囊
            val hasMultipleSyls = parsed.size > 1
            Box(
                modifier = Modifier
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(if (hasMultipleSyls) Color(0xFF334155) else Color(0xFF0369A1))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable {
                        if (hasMultipleSyls) {
                            val prefix = extractLeadingNonKaraokeTags(event.text)
                            onCommitKaraokeText(prefix + stripped)
                        } else {
                            val prefix = extractLeadingNonKaraokeTags(event.text)
                            val mode = if (stripped.any { it.isWhitespace() }) KaraokeMode.BY_WORD else KaraokeMode.BY_CHAR
                            val generated = KaraokeGenerator.generate(
                                text = stripped,
                                durationMicros = effectiveDurationMs * 1_000L,
                                mode = mode,
                                useKf = activeKTag == "kf",
                            )
                            val finalBody = if (activeKTag == "ko") {
                                generated.replace("{\\k", "{\\ko")
                            } else generated
                            if (finalBody.isNotEmpty()) {
                                onCommitKaraokeText(prefix + finalBody)
                            }
                        }
                    }
                    .padding(horizontal = 7.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(
                        if (hasMultipleSyls) R.string.audio_karaoke_reset else R.string.audio_karaoke_auto_split,
                    ),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

private data class KaraokeCharSplitState(
    val activeSplits: Set<Int>,
    val syllableIndexPerChar: IntArray,
)

private fun computeKaraokeCharSplits(
    rawText: String,
    stripped: String,
    parsed: List<KaraokeSyllables.Syllable>,
): KaraokeCharSplitState {
    if (stripped.isEmpty() || parsed.size <= 1) {
        return KaraokeCharSplitState(emptySet(), IntArray(stripped.length))
    }
    val leadingRaw = KaraokeSyllables.leadingText(rawText).orEmpty()
    val leadPlainLen = if (leadingRaw.isEmpty()) 0 else AssEvent(text = leadingRaw).strippedText.length
    val splits = HashSet<Int>(parsed.size)
    val charSylMap = IntArray(stripped.length)
    var cursor = leadPlainLen
    parsed.forEachIndexed { idx, syl ->
        val len = syl.strippedText.length
        for (c in cursor until (cursor + len).coerceAtMost(stripped.length)) {
            if (c >= 0) charSylMap[c] = idx
        }
        cursor += len
        if (idx < parsed.lastIndex && cursor in 1 until stripped.length) {
            splits += cursor
        }
    }
    return KaraokeCharSplitState(splits, charSylMap)
}

private val INLINE_K_STRIP_RE = Regex("""\\(?:ko|[kK]f?)\s*\d+(?:\.\d+)?""")

private fun extractLeadingNonKaraokeTags(rawText: String): String {
    val blocks = DialogueBlock.parse(rawText)
    val sb = StringBuilder()
    for (b in blocks) {
        when (b) {
            is DialogueBlock.Plain, is DialogueBlock.Drawing -> break
            is DialogueBlock.Comment -> sb.append('{').append(b.text).append('}')
            is DialogueBlock.Override -> {
                val nonKTags = b.tags.filterNot { t ->
                    t.name == "k" || t.name == "kf" || t.name == "ko" || t.name == "K"
                }
                if (nonKTags.isNotEmpty()) {
                    sb.append(DialogueBlock.Override(nonKTags, b.prefix).text)
                }
            }
        }
    }
    return sb.toString()
}

private fun splitRawSegmentAtVisibleOffset(rawSegment: String, visibleOffset: Int): Pair<String, String> {
    if (visibleOffset <= 0) return "" to rawSegment
    val blocks = DialogueBlock.parse(rawSegment)
    val left = StringBuilder()
    val right = StringBuilder()
    var rem = visibleOffset
    var splitDone = false
    for (b in blocks) {
        if (splitDone) {
            right.append(
                when (b) {
                    is DialogueBlock.Plain -> b.text
                    is DialogueBlock.Comment -> "{${b.text}}"
                    is DialogueBlock.Override -> b.text
                    is DialogueBlock.Drawing -> b.text
                },
            )
            continue
        }
        when (b) {
            is DialogueBlock.Plain -> {
                if (rem >= b.text.length) {
                    left.append(b.text)
                    rem -= b.text.length
                    if (rem == 0) splitDone = true
                } else {
                    left.append(b.text.substring(0, rem))
                    right.append(b.text.substring(rem))
                    rem = 0
                    splitDone = true
                }
            }
            is DialogueBlock.Comment -> left.append('{').append(b.text).append('}')
            is DialogueBlock.Override -> left.append(b.text)
            is DialogueBlock.Drawing -> left.append(b.text)
        }
    }
    return left.toString() to right.toString()
}

private fun toggleKaraokeSplitAtChar(
    rawText: String,
    stripped: String,
    parsed: List<KaraokeSyllables.Syllable>,
    splitCharIndex: Int,
    totalCs: Long,
    tagType: String,
): String {
    val n = stripped.length
    if (n < 2 || splitCharIndex !in 1 until n) return rawText

    // 情况 1：原行完全没有 \k 标签 —— 保留句首排版标签，按字符比例自动赋时切分为两个音节
    if (parsed.isEmpty()) {
        val leadingTags = extractLeadingNonKaraokeTags(rawText)
        val safeTotal = totalCs.coerceAtLeast(2L)
        val cs1 = ((safeTotal * splitCharIndex + n / 2) / n).coerceIn(1L, safeTotal - 1L)
        val cs2 = (safeTotal - cs1).coerceAtLeast(1L)
        val leftTxt = stripped.substring(0, splitCharIndex)
        val rightTxt = stripped.substring(splitCharIndex)
        return "$leadingTags{\\$tagType$cs1}$leftTxt{\\$tagType$cs2}$rightTxt"
    }

    val leadingRaw = KaraokeSyllables.leadingText(rawText).orEmpty()
    val leadPlain = if (leadingRaw.isEmpty()) "" else AssEvent(text = leadingRaw).strippedText
    // 若首段存在未纳入 \k 的前导纯文本，先将其规范化并入首音节再切分
    val normalizedSyls: List<KaraokeSyllables.Syllable>
    val normalizedLeading: String
    if (leadPlain.isNotEmpty()) {
        normalizedLeading = extractLeadingNonKaraokeTags(leadingRaw)
        val first = parsed.first()
        normalizedSyls = listOf(first.copy(text = leadPlain + first.text)) + parsed.drop(1)
    } else {
        normalizedLeading = leadingRaw
        normalizedSyls = parsed
    }

    var cursor = 0
    val mut = normalizedSyls.toMutableList()
    for (idx in mut.indices) {
        val syl = mut[idx]
        val visLen = syl.strippedText.length
        val startChar = cursor
        val endChar = cursor + visLen

        // 情况 2：点击已有音节边界 -> 合并相邻两个音节（时长相加守恒，保留内联非 \k 样式标签）
        if (splitCharIndex == endChar && idx + 1 < mut.size) {
            val nextSyl = mut[idx + 1]
            val remNextTags = INLINE_K_STRIP_RE.replace(nextSyl.blockInner, "").trim()
            val preservedMidTag = if (remNextTags.isNotEmpty()) "{$remNextTags}" else ""
            val merged = syl.copy(
                centiseconds = (syl.centiseconds + nextSyl.centiseconds).coerceAtLeast(1L),
                text = syl.text + preservedMidTag + nextSyl.text,
            )
            mut[idx] = merged
            mut.removeAt(idx + 1)
            return normalizedLeading + KaraokeSyllables.build(mut)
        }

        // 情况 3：点击某个音节内部 -> 将该音节按可见字符比例一分为二，其余音节已打好的时长分毫不改
        if (splitCharIndex in (startChar + 1) until endChar && visLen >= 2) {
            val localOffset = splitCharIndex - startChar
            val (leftRaw, rightRaw) = splitRawSegmentAtVisibleOffset(syl.text, localOffset)
            val origCs = syl.centiseconds.coerceAtLeast(2L)
            val leftCs = if (syl.centiseconds >= 2L) {
                ((origCs * localOffset + visLen / 2) / visLen).coerceIn(1L, origCs - 1L)
            } else 1L
            val rightCs = if (syl.centiseconds >= 2L) (origCs - leftCs).coerceAtLeast(1L) else 1L
            val sylTag = syl.tag.ifEmpty { tagType }
            val leftSyl = syl.copy(tag = sylTag, centiseconds = leftCs, text = leftRaw)
            val rightSyl = KaraokeSyllables.Syllable(
                tag = sylTag,
                centiseconds = rightCs,
                text = rightRaw,
                blockInner = "\\$sylTag$rightCs",
            )
            mut[idx] = leftSyl
            mut.add(idx + 1, rightSyl)
            return normalizedLeading + KaraokeSyllables.build(mut)
        }

        cursor = endChar
    }
    return rawText
}

/**
 * 高分辨率频谱位图复用缓存：
 * 仅当 `[windowStartMs, visibleSpanMs, ampScale, packed, 像素宽高]` 变化时更新 `IntArray` 像素缓冲并写入复用的 [android.graphics.Bitmap]；
 * 播放头在静止视口内推进时直接零计算绘制缓存位图，稳定保持 60/120fps。
 */
private class SpectrogramBitmapCache {
    private var bitmap: android.graphics.Bitmap? = null
    private var pixels: IntArray = IntArray(0)
    private var lastPacked: Spectrogram.PackedSpectrogram? = null
    private var lastStartMs: Long = Long.MIN_VALUE
    private var lastSpanMs: Long = Long.MIN_VALUE
    private var lastAmpScale: Float = Float.NaN
    private var lastW: Int = -1
    private var lastH: Int = -1

    fun renderOrReuse(
        packed: Spectrogram.PackedSpectrogram,
        windowStartMs: Long,
        visibleSpanMs: Long,
        ampScale: Float,
        targetWidthPx: Int,
        targetHeightPx: Int,
    ): android.graphics.Bitmap {
        val bmpW = targetWidthPx.coerceIn(64, 960)
        val bmpH = min(targetHeightPx.coerceAtLeast(32), packed.bins * 2).coerceIn(32, 192)

        val existing = bitmap
        if (existing != null &&
            !existing.isRecycled &&
            packed === lastPacked &&
            windowStartMs == lastStartMs &&
            visibleSpanMs == lastSpanMs &&
            ampScale == lastAmpScale &&
            bmpW == lastW &&
            bmpH == lastH
        ) {
            return existing
        }

        val bmp = if (existing != null && !existing.isRecycled && existing.width == bmpW && existing.height == bmpH) {
            existing
        } else {
            android.graphics.Bitmap.createBitmap(bmpW, bmpH, android.graphics.Bitmap.Config.ARGB_8888).also {
                bitmap = it
            }
        }

        val needed = bmpW * bmpH
        if (pixels.size < needed) {
            pixels = IntArray(needed)
        }
        val buf = pixels
        val mags = packed.magnitudes
        val totalCols = packed.columns
        val totalBins = packed.bins
        val hopMs = packed.hopMs.coerceAtLeast(0.5f)
        val gain = ampScale.pow(0.75f)
        val bgArgb = MAGMA_ARGB_LUT[0]

        // 预计算每一行对应的低/高频 bin 与线性插值权重（底行为低频 bin 0，顶行为高频）
        val rowBin0 = IntArray(bmpH)
        val rowBin1 = IntArray(bmpH)
        val rowFrac = IntArray(bmpH) // 0..256 定点权重
        val denomY = (bmpH - 1).coerceAtLeast(1).toFloat()
        for (y in 0 until bmpH) {
            val bf = ((bmpH - 1 - y).toFloat() / denomY) * (totalBins - 1)
            val b0 = bf.toInt().coerceIn(0, totalBins - 1)
            rowBin0[y] = b0
            rowBin1[y] = (b0 + 1).coerceAtMost(totalBins - 1)
            rowFrac[y] = ((bf - b0) * 256f).toInt().coerceIn(0, 256)
        }

        val gainFixed = (gain * 256f).roundToInt().coerceAtLeast(1)

        for (x in 0 until bmpW) {
            val t0 = windowStartMs + (x.toDouble() / bmpW * visibleSpanMs)
            val t1 = windowStartMs + ((x + 1).toDouble() / bmpW * visibleSpanMs)
            val c0 = (t0 / hopMs).toInt()
            val c1 = (t1 / hopMs).toInt().coerceAtLeast(c0)

            if (c1 < 0 || c0 >= totalCols) {
                for (y in 0 until bmpH) {
                    buf[y * bmpW + x] = bgArgb
                }
                continue
            }

            val cs = c0.coerceIn(0, totalCols - 1)
            val ce = c1.coerceIn(cs, totalCols - 1)
            val stride = ((ce - cs) / 32).coerceAtLeast(1)

            for (y in 0 until bmpH) {
                val b0 = rowBin0[y]
                val b1 = rowBin1[y]
                val w1 = rowFrac[y]
                var maxV0 = 0
                var maxV1 = 0
                var c = cs
                while (c <= ce) {
                    val base = c * totalBins
                    val v0 = mags[base + b0].toInt() and 0xFF
                    if (v0 > maxV0) maxV0 = v0
                    val v1 = mags[base + b1].toInt() and 0xFF
                    if (v1 > maxV1) maxV1 = v1
                    c += stride
                }
                val interp = ((maxV0 * (256 - w1) + maxV1 * w1) ushr 8)
                val scaled = ((interp * gainFixed) ushr 8).coerceIn(0, 255)
                buf[y * bmpW + x] = MAGMA_ARGB_LUT[scaled]
            }
        }

        bmp.setPixels(buf, 0, bmpW, 0, 0, bmpW, bmpH)
        lastPacked = packed
        lastStartMs = windowStartMs
        lastSpanMs = visibleSpanMs
        lastAmpScale = ampScale
        lastW = bmpW
        lastH = bmpH
        return bmp
    }
}

/** 对标桌面 Aegisub 频谱热力图的 256 级感知均匀 Magma/Fire ARGB 查找表（零浮点逐像素开销）。 */
private val MAGMA_ARGB_LUT: IntArray = IntArray(256) { idx ->
    val v = idx / 255f
    val r: Float
    val g: Float
    val b: Float
    when {
        v < 0.22f -> {
            val t = v / 0.22f
            r = 0.06f + 0.14f * t
            g = 0.07f + 0.02f * t
            b = 0.11f + 0.28f * t
        }
        v < 0.48f -> {
            val t = (v - 0.22f) / 0.26f
            r = 0.20f + 0.36f * t
            g = 0.09f + 0.07f * t
            b = 0.39f + 0.13f * t
        }
        v < 0.74f -> {
            val t = (v - 0.48f) / 0.26f
            r = 0.56f + 0.38f * t
            g = 0.16f + 0.29f * t
            b = 0.52f - 0.28f * t
        }
        else -> {
            val t = (v - 0.74f) / 0.26f
            r = 0.94f + 0.06f * t
            g = 0.45f + 0.53f * t
            b = 0.24f + 0.48f * t
        }
    }
    val ri = (r * 255f).roundToInt().coerceIn(0, 255)
    val gi = (g * 255f).roundToInt().coerceIn(0, 255)
    val bi = (b * 255f).roundToInt().coerceIn(0, 255)
    (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
}

private sealed interface AudioDragKind {
    data class StartHandle(val eventId: Long) : AudioDragKind
    data class EndHandle(val eventId: Long) : AudioDragKind
    data class MoveEvent(val eventId: Long) : AudioDragKind
    data class KaraokeBoundary(val eventId: Long, val boundaryIndex: Int, val leadingText: String) : AudioDragKind
    data object PanViewport : AudioDragKind
}

private fun spectrogramPalette(v: Float): Color = Color(MAGMA_ARGB_LUT[(v.coerceIn(0f, 1f) * 255f).roundToInt()])

/**
 * 只在手势明显是"横向拖动"时才接管的拖动检测：纵向（或接近纵向）的滑动完全不消费，
 * 原样交给外层的 verticalScroll，这样波形区上下滑动仍然能滚动"音频 + 编辑框"整列。
 */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectHorizontalOnlyDragGestures(
    onDragStart: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onDrag: (androidx.compose.ui.input.pointer.PointerInputChange, Float) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        val slop = viewConfiguration.touchSlop
        var horizontal: Boolean? = null
        var lastX = down.position.x
        while (true) {
            val event = awaitPointerEvent()
            if (event.changes.size > 1) {
                if (horizontal == true) onDragCancel()
                return@awaitEachGesture
            }
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (change.isConsumed) {
                if (horizontal == true) onDragCancel()
                return@awaitEachGesture
            }
            if (!change.pressed) {
                if (horizontal == true) onDragEnd()
                return@awaitEachGesture
            }
            val dx = change.position.x - down.position.x
            val dy = change.position.y - down.position.y
            if (horizontal == null) {
                if (abs(dy) > slop && abs(dy) >= abs(dx)) return@awaitEachGesture
                if (abs(dx) > slop && abs(dx) > abs(dy) * 1.2f) {
                    horizontal = true
                    change.consume()
                    lastX = change.position.x
                    onDragStart(down.position)
                }
            } else {
                change.consume()
                onDrag(change, change.position.x - lastX)
                lastX = change.position.x
            }
        }
        if (horizontal == true) onDragCancel()
    }
}
