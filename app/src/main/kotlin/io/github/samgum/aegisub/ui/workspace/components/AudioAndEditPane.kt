package io.github.samgum.aegisub.ui.workspace.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.filled.AdsClick
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatClear
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.domain.audio.SpectrogramData
import io.github.samgum.aegisub.domain.audio.Waveform
import io.github.samgum.aegisub.domain.edit.VisualTags
import io.github.samgum.aegisub.domain.model.AssColor
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.Margins
import io.github.samgum.aegisub.domain.sgmy.SubtitleOverflowDetector
import io.github.samgum.aegisub.feature.preview.PlaybackState
import io.github.samgum.aegisub.feature.preview.components.AegisubAudioBox
import io.github.samgum.aegisub.ui.input.CommitTextField
import io.github.samgum.aegisub.ui.input.InputParse
import io.github.samgum.aegisub.ui.theme.LocalIsDarkTheme
import java.util.Locale

private val DETAIL_FIELD_KEYS = setOf("start", "end", "layer", "actor", "effect", "marginL", "marginR", "marginV")

private fun leadingTagBlockEnd(text: String): Int {
    var idx = 0
    while (idx < text.length && text[idx] == '{') {
        val close = text.indexOf('}', idx + 1)
        if (close < 0) break
        idx = close + 1
    }
    return idx
}

private fun mapOffsetAcrossEdit(oldText: String, newText: String, offset: Int): Int {
    val pos = offset.coerceIn(0, oldText.length)
    val oldLead = leadingTagBlockEnd(oldText)
    val newLead = leadingTagBlockEnd(newText)
    val delta = newText.length - oldText.length
    if (pos >= oldLead && oldText.substring(oldLead) == newText.substring(newLead)) {
        return (pos + delta).coerceAtLeast(newLead).coerceIn(0, newText.length)
    }
    var prefix = 0
    val minLen = minOf(oldText.length, newText.length)
    while (prefix < minLen && oldText[prefix] == newText[prefix]) prefix++
    if (pos <= prefix) {
        return if (pos == 0 && oldLead == 0 && newLead > 0) newLead else pos
    }
    var oldEnd = oldText.length
    var newEnd = newText.length
    while (oldEnd > prefix && newEnd > prefix && oldText[oldEnd - 1] == newText[newEnd - 1]) {
        oldEnd--
        newEnd--
    }
    return if (pos >= oldEnd) {
        (pos + delta).coerceIn(0, newText.length)
    } else {
        newEnd.coerceIn(0, newText.length)
    }
}

/**
 * 音频打轴操作台：清爽的主打轴按钮 + 次级试听菜单 + 可捏合/滚轮缩放波形频谱画布。
 *
 * @author 伤感咩吖
 */
@Composable
fun AudioTimingDeck(
    waveform: Waveform?,
    spectrogram: SpectrogramData?,
    events: List<AssEvent>,
    activeEvent: AssEvent?,
    playback: PlaybackState,
    keyframesMs: List<Long>,
    snapToKeyframes: Boolean,
    audioHeight: Dp = 132.dp,
    onSelectPrev: () -> Unit,
    onSelectNext: () -> Unit,
    onSetStartToPos: () -> Unit,
    onSetEndToPos: () -> Unit,
    onPlayActiveLine: () -> Unit,
    onPlayBefore: () -> Unit,
    onPlayAfter: () -> Unit,
    onPlayFirst500: () -> Unit,
    onPlayLast500: () -> Unit,
    onAddLeadIn: () -> Unit,
    onAddLeadOut: () -> Unit,
    onCommitAndNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onCommitTimes: (Long, Long, Long) -> Unit,
    onCommitKaraokeText: (Long, String) -> Unit,
    modifier: Modifier = Modifier,
    autoScroll: Boolean = true,
    onAutoScrollChange: ((Boolean) -> Unit)? = null,
    autoCommit: Boolean = true,
    onAutoCommitChange: ((Boolean) -> Unit)? = null,
    autoNextOnCommit: Boolean = false,
    onAutoNextOnCommitChange: ((Boolean) -> Unit)? = null,
    amplitudeScale: Float = 1f,
    onAmplitudeScaleChange: ((Float) -> Unit)? = null,
    onPlayStop: () -> Unit = {},
    onPlayToEnd: () -> Unit = {},
    onTimingCommittedAdvanceNext: () -> Unit = {},
) {
    var showSpectrogram by remember { mutableStateOf(false) }
    var karaokeMode by remember { mutableStateOf(false) }
    var localAutoScroll by remember { mutableStateOf(autoScroll) }
    var localAutoCommit by remember { mutableStateOf(autoCommit) }
    var localAutoNext by remember { mutableStateOf(autoNextOnCommit) }
    var localAmplitude by remember { mutableFloatStateOf(amplitudeScale) }
    var windowSpanMs by remember { mutableLongStateOf(10_000L) }
    var moreTimingMenu by remember { mutableStateOf(false) }

    var commitTrigger by remember { mutableIntStateOf(0) }
    var goToTrigger by remember { mutableIntStateOf(0) }
    var hasPendingTiming by remember { mutableStateOf(false) }

    val effectiveAutoScroll = if (onAutoScrollChange != null) autoScroll else localAutoScroll
    val effectiveAutoCommit = if (onAutoCommitChange != null) autoCommit else localAutoCommit
    val effectiveAutoNext = if (onAutoNextOnCommitChange != null) autoNextOnCommit else localAutoNext
    val effectiveAmplitude = if (onAmplitudeScaleChange != null) amplitudeScale else localAmplitude

    fun updateAutoScroll(next: Boolean) {
        localAutoScroll = next
        onAutoScrollChange?.invoke(next)
    }

    fun updateAutoCommit(next: Boolean) {
        localAutoCommit = next
        onAutoCommitChange?.invoke(next)
    }

    fun updateAutoNext(next: Boolean) {
        localAutoNext = next
        onAutoNextOnCommitChange?.invoke(next)
    }

    fun cycleAmplitudeGain() {
        val steps = floatArrayOf(0.5f, 1f, 2f, 3f)
        val curIdx = steps.indexOfFirst { kotlin.math.abs(it - effectiveAmplitude) < 0.1f }
        val next = steps[(curIdx + 1) % steps.size]
        localAmplitude = next
        onAmplitudeScaleChange?.invoke(next)
    }

    val ampLabel = when {
        kotlin.math.abs(effectiveAmplitude - 0.5f) < 0.1f -> "0.5×"
        kotlin.math.abs(effectiveAmplitude - 1f) < 0.1f -> "1×"
        kotlin.math.abs(effectiveAmplitude - 2f) < 0.1f -> "2×"
        kotlin.math.abs(effectiveAmplitude - 3f) < 0.1f -> "3×"
        else -> "%.1f×".format(Locale.US, effectiveAmplitude)
    }

    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        // 整洁易读的桌面级打轴控制条（主切点/停止/定位/播至末尾/自动卷屏/自动提交/增益全齐；次级试听收纳进菜单；缩放控件固定在右侧）
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = onSelectPrev, modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = stringResource(R.string.edit_prev_line), modifier = Modifier.size(19.dp))
                }

                Button(
                    onClick = onSetStartToPos,
                    enabled = activeEvent != null,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                    modifier = Modifier.height(32.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Text(stringResource(R.string.edit_set_start), style = MaterialTheme.typography.labelMedium, color = Color.White)
                }

                FilledTonalButton(
                    onClick = onPlayActiveLine,
                    enabled = activeEvent != null,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(2.dp))
                    Text(stringResource(R.string.edit_play_line), style = MaterialTheme.typography.labelMedium)
                }

                FilledTonalButton(
                    onClick = onPlayStop,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(2.dp))
                    Text(stringResource(R.string.audio_p_stop), style = MaterialTheme.typography.labelSmall)
                }

                Button(
                    onClick = onSetEndToPos,
                    enabled = activeEvent != null,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706)),
                    modifier = Modifier.height(32.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Text(stringResource(R.string.edit_set_end), style = MaterialTheme.typography.labelMedium, color = Color.White)
                }

                IconButton(onClick = onSelectNext, modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.Filled.SkipNext, contentDescription = stringResource(R.string.edit_next_line), modifier = Modifier.size(19.dp))
                }

                FilledTonalButton(
                    onClick = { goToTrigger++ },
                    enabled = activeEvent != null,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.Filled.AdsClick, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(3.dp))
                    Text(stringResource(R.string.audio_p_goto_line), style = MaterialTheme.typography.labelSmall)
                }

                FilledTonalButton(
                    onClick = onPlayToEnd,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(2.dp))
                    Text(stringResource(R.string.audio_p_play_to_end), style = MaterialTheme.typography.labelSmall)
                }

                if (!effectiveAutoCommit && hasPendingTiming) {
                    Button(
                        onClick = { commitTrigger++ },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669)),
                        modifier = Modifier.height(30.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                        Spacer(Modifier.width(3.dp))
                        Text(stringResource(R.string.audio_p_commit_now), style = MaterialTheme.typography.labelSmall, color = Color.White)
                    }
                }

                FilterChip(
                    selected = showSpectrogram,
                    onClick = { showSpectrogram = !showSpectrogram },
                    label = { Text(stringResource(if (showSpectrogram) R.string.edit_spectrogram else R.string.edit_waveform), style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.height(30.dp),
                )

                FilterChip(
                    selected = karaokeMode,
                    onClick = { karaokeMode = !karaokeMode },
                    label = { Text(stringResource(R.string.edit_karaoke_split), style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.height(30.dp),
                )

                FilterChip(
                    selected = kotlin.math.abs(effectiveAmplitude - 1f) > 0.05f,
                    onClick = { cycleAmplitudeGain() },
                    label = { Text(stringResource(R.string.audio_p_amp_gain, ampLabel), style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.height(30.dp),
                )

                FilterChip(
                    selected = effectiveAutoScroll,
                    onClick = { updateAutoScroll(!effectiveAutoScroll) },
                    label = { Text(stringResource(R.string.audio_p_auto_scroll), style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.height(30.dp),
                )

                FilterChip(
                    selected = effectiveAutoCommit,
                    onClick = { updateAutoCommit(!effectiveAutoCommit) },
                    label = { Text(stringResource(R.string.audio_p_auto_commit), style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.height(30.dp),
                )

                FilterChip(
                    selected = effectiveAutoNext,
                    onClick = { updateAutoNext(!effectiveAutoNext) },
                    label = { Text(stringResource(R.string.audio_p_auto_next), style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.height(30.dp),
                )

                Box {
                    IconButton(
                        onClick = { moreTimingMenu = true },
                        modifier = Modifier.size(30.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(Icons.Filled.MoreHoriz, contentDescription = stringResource(R.string.edit_more_timing), modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = moreTimingMenu, onDismissRequest = { moreTimingMenu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.edit_add_lead_in)) }, onClick = { moreTimingMenu = false; onAddLeadIn() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.edit_add_lead_out)) }, onClick = { moreTimingMenu = false; onAddLeadOut() })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text(stringResource(R.string.edit_play_first_half_sec)) }, onClick = { moreTimingMenu = false; onPlayFirst500() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.edit_play_last_half_sec)) }, onClick = { moreTimingMenu = false; onPlayLast500() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.edit_play_before_cut)) }, onClick = { moreTimingMenu = false; onPlayBefore() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.edit_play_after_cut)) }, onClick = { moreTimingMenu = false; onPlayAfter() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.audio_p_play_to_end)) }, onClick = { moreTimingMenu = false; onPlayToEnd() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.audio_p_stop)) }, onClick = { moreTimingMenu = false; onPlayStop() })
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(if (effectiveAutoScroll) R.string.edit_autoscroll_on else R.string.edit_autoscroll_off)) },
                            onClick = { updateAutoScroll(!effectiveAutoScroll); moreTimingMenu = false },
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconButton(
                    onClick = { windowSpanMs = (windowSpanMs * 2 / 3).coerceAtLeast(2_000L) },
                    modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.Filled.ZoomIn, contentDescription = stringResource(R.string.edit_zoom_in_time), modifier = Modifier.size(16.dp))
                }
                Text(
                    "${windowSpanMs / 1000}s",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(
                    onClick = { windowSpanMs = (windowSpanMs * 3 / 2).coerceAtMost(60_000L) },
                    modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.Filled.ZoomOut, contentDescription = stringResource(R.string.edit_zoom_out_time), modifier = Modifier.size(16.dp))
                }
            }
        }

        AegisubAudioBox(
            waveform = waveform,
            spectrogram = spectrogram,
            showSpectrogram = showSpectrogram,
            events = events,
            selectedEventId = activeEvent?.id,
            positionMs = playback.positionMs,
            durationMs = playback.durationMs,
            windowDurationMs = windowSpanMs,
            autoScroll = effectiveAutoScroll,
            snapToKeyframes = snapToKeyframes,
            keyframesMs = keyframesMs,
            karaokeMode = karaokeMode,
            onSeek = onSeek,
            onCommitTimes = onCommitTimes,
            onCommitKaraokeText = onCommitKaraokeText,
            onWindowDurationChange = { windowSpanMs = it },
            modifier = Modifier.fillMaxWidth().height(audioHeight),
            amplitudeScale = effectiveAmplitude,
            autoCommit = effectiveAutoCommit,
            commitTrigger = commitTrigger,
            goToTrigger = goToTrigger,
            onTimingCommittedByUser = { if (effectiveAutoNext) onTimingCommittedAdvanceNext() },
            onPendingTimingStateChange = { hasPendingTiming = it },
        )
    }
}

/**
 * 清爽直观的字幕编辑框（按需展开详细属性与格式条，完美兼容外接物理键盘回车提交与焦点隔离）。
 */
@Composable
fun AegisubSubsEditBox(
    event: AssEvent?,
    styles: List<AssStyle>,
    overflowResult: SubtitleOverflowDetector.OverflowResult?,
    aiEnabled: Boolean,
    compactMode: Boolean = false,
    onCommentChange: (Boolean) -> Unit,
    onStyleChange: (String) -> Unit,
    onActorChange: (String) -> Unit,
    onEffectChange: (String) -> Unit,
    onLayerChange: (Int) -> Unit,
    onTimesChange: (Long, Long) -> Unit,
    onNudgeStart: (Long) -> Unit,
    onNudgeEnd: (Long) -> Unit,
    onMarginsChange: (Margins) -> Unit,
    onTextChange: (String) -> Unit,
    onSetInlineColor: (Int, AssColor) -> Unit,
    onCommitAndNext: () -> Unit,
    onOpenAiAnalysis: () -> Unit,
    onInputFocusChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (event == null) {
        Box(modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.edit_select_line_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
        return
    }

    val focusedFields = remember { HashSet<String>() }
    fun updateFieldFocus(field: String, focused: Boolean) {
        val changed = if (focused) focusedFields.add(field) else focusedFields.remove(field)
        if (changed) onInputFocusChanged(focusedFields.isNotEmpty())
    }
    DisposableEffect(Unit) {
        onDispose {
            if (focusedFields.isNotEmpty()) {
                focusedFields.clear()
                onInputFocusChanged(false)
            }
        }
    }

    var showDetailFields by remember { mutableStateOf(!compactMode) }
    var showFormatStrip by remember { mutableStateOf(!compactMode) }
    var styleDropdownOpen by remember { mutableStateOf(false) }
    var pickingColorSlot by remember { mutableIntStateOf(0) }

    // 结束时间早于开始时间：底层仍按原逻辑钳制（end = start + 1ms），这里保留错误提示
    var endBeforeStart by remember(event.id) { mutableStateOf(false) }
    val invalidTimeText = stringResource(R.string.edit_invalid_time)
    val endBeforeStartText = stringResource(R.string.edit_end_before_start)
    val layerNegativeText = stringResource(R.string.edit_layer_negative)
    val metaLabelStyle = MaterialTheme.typography.labelSmall
    val metaTextStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)

    val baseStyle = styles.firstOrNull { it.name == event.style } ?: AssStyle()

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 顶部简洁状态与开关栏（右侧关键按钮固定，左侧属性可横向滚动）
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box {
                        FilterChip(
                            selected = true,
                            onClick = { styleDropdownOpen = true },
                            label = { Text(event.style, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.height(28.dp),
                        )
                        DropdownMenu(expanded = styleDropdownOpen, onDismissRequest = { styleDropdownOpen = false }) {
                            styles.forEach { st ->
                                DropdownMenuItem(
                                    text = { Text(st.name) },
                                    onClick = { onStyleChange(st.name); styleDropdownOpen = false },
                                )
                            }
                        }
                    }

                    Text(
                        "${event.start.toAssString(false)} – ${event.end.toAssString(false)} (${"%.1f".format(Locale.US, event.durationMs / 1000.0)}s)",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    FilterChip(
                        selected = event.comment,
                        onClick = { onCommentChange(!event.comment) },
                        label = { Text(stringResource(R.string.edit_comment), style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.height(28.dp),
                    )

                    if (compactMode) {
                        IconButton(
                            onClick = { showDetailFields = !showDetailFields },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                Icons.Filled.Tune,
                                contentDescription = stringResource(R.string.edit_timing_margins_props),
                                tint = if (showDetailFields) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        IconButton(
                            onClick = { showFormatStrip = !showFormatStrip },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                Icons.Filled.FormatSize,
                                contentDescription = stringResource(R.string.edit_text_format_color),
                                tint = if (showFormatStrip) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                // 字数与溢出提示（仅正常显示精简字数，溢出时变红）
                val isOver = overflowResult?.isOverflowing == true
                val highCps = overflowResult?.isHighCps == true
                if (event.visibleCharCount > 0 || isOver) {
                    Surface(
                        color = when {
                            isOver -> MaterialTheme.colorScheme.errorContainer
                            highCps -> MaterialTheme.colorScheme.tertiaryContainer
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        shape = MaterialTheme.shapes.extraSmall,
                    ) {
                        val infoText = when {
                            isOver -> stringResource(R.string.edit_chars_overflow, event.visibleCharCount)
                            highCps -> stringResource(R.string.edit_chars_high_cps, event.visibleCharCount, event.cps)
                            else -> stringResource(R.string.edit_chars, event.visibleCharCount)
                        }
                        Text(
                            text = infoText,
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                isOver -> MaterialTheme.colorScheme.onErrorContainer
                                highCps -> MaterialTheme.colorScheme.onTertiaryContainer
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }

                if (aiEnabled) {
                    IconButton(
                        onClick = onOpenAiAnalysis,
                        modifier = Modifier.size(30.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            Icons.Filled.AutoAwesome,
                            contentDescription = stringResource(R.string.edit_ai_polish),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Button(
                    onClick = onCommitAndNext,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardReturn, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.edit_next_line), style = MaterialTheme.typography.labelSmall)
                }
            }

            // 详细时间微调与层/说话人/边距面板（桌面常驻，手机按需展开）
            if (showDetailFields) {
                key(event.id) {
                    DisposableEffect(Unit) {
                        onDispose {
                            if (focusedFields.removeAll(DETAIL_FIELD_KEYS)) {
                                onInputFocusChanged(focusedFields.isNotEmpty())
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // 时间字段：保留原始键入文本，仅在 IME Done / 失焦时解析提交；非法格式显示错误而不改写输入
                        CommitTextField(
                            value = event.start.toAssString(false),
                            onCommit = { raw ->
                                val s = InputParse.timeMs(raw) ?: return@CommitTextField false
                                onTimesChange(s, event.end.millis)
                                endBeforeStart = event.end.millis < s
                                true
                            },
                            label = { Text(stringResource(R.string.edit_start), style = metaLabelStyle) },
                            invalidText = invalidTimeText,
                            keyboardType = KeyboardType.Ascii,
                            textStyle = metaTextStyle,
                            modifier = Modifier.width(100.dp).onFocusChanged { updateFieldFocus("start", it.isFocused) },
                        )
                        SmallToolbarChip("-50ms") { onNudgeStart(-50L) }
                        SmallToolbarChip("+50ms") { onNudgeStart(50L) }

                        CommitTextField(
                            value = event.end.toAssString(false),
                            onCommit = { raw ->
                                val e = InputParse.timeMs(raw) ?: return@CommitTextField false
                                endBeforeStart = e < event.start.millis
                                onTimesChange(event.start.millis, e)
                                true
                            },
                            label = { Text(stringResource(R.string.edit_end), style = metaLabelStyle) },
                            invalidText = invalidTimeText,
                            errorText = if (endBeforeStart) endBeforeStartText else null,
                            keyboardType = KeyboardType.Ascii,
                            textStyle = metaTextStyle,
                            modifier = Modifier.width(100.dp).onFocusChanged { updateFieldFocus("end", it.isFocused) },
                        )
                        SmallToolbarChip("-50ms") { onNudgeEnd(-50L) }
                        SmallToolbarChip("+50ms") { onNudgeEnd(50L) }

                        // 层号：允许键入 "-" 与多位数，提交时才解析；负数报错（底层会钳制为 0，这里明确提示）
                        CommitTextField(
                            value = event.layer.toString(),
                            onCommit = { raw ->
                                val v = InputParse.int(raw) ?: return@CommitTextField false
                                v >= 0 && run { onLayerChange(v); true }
                            },
                            label = { Text(stringResource(R.string.edit_layer), style = metaLabelStyle) },
                            invalidText = layerNegativeText,
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Done,
                            textStyle = metaTextStyle,
                            modifier = Modifier.width(68.dp).onFocusChanged { updateFieldFocus("layer", it.isFocused) },
                        )
                        CompactMetaField(
                            label = stringResource(R.string.edit_actor),
                            value = event.actor,
                            width = 92.dp,
                            onFocusChanged = { updateFieldFocus("actor", it) },
                            onValueChange = onActorChange,
                        )
                        CompactMetaField(
                            label = stringResource(R.string.edit_effect),
                            value = event.effect,
                            width = 92.dp,
                            onFocusChanged = { updateFieldFocus("effect", it) },
                            onValueChange = onEffectChange,
                        )
                        // 边距：ASS 允许负值，"-" 必须能在首次键入后保留；提交时才解析
                        val invalidNumberText = stringResource(R.string.input_invalid_number)
                        CommitTextField(
                            value = event.margins.left.toString(),
                            onCommit = { raw -> InputParse.int(raw)?.let { onMarginsChange(event.margins.copy(left = it)); true } ?: false },
                            label = { Text(stringResource(R.string.edit_margin_left), style = metaLabelStyle) },
                            invalidText = invalidNumberText,
                            keyboardType = KeyboardType.Decimal,
                            textStyle = metaTextStyle,
                            modifier = Modifier.width(60.dp).onFocusChanged { updateFieldFocus("marginL", it.isFocused) },
                        )
                        CommitTextField(
                            value = event.margins.right.toString(),
                            onCommit = { raw -> InputParse.int(raw)?.let { onMarginsChange(event.margins.copy(right = it)); true } ?: false },
                            label = { Text(stringResource(R.string.edit_margin_right), style = metaLabelStyle) },
                            invalidText = invalidNumberText,
                            keyboardType = KeyboardType.Decimal,
                            textStyle = metaTextStyle,
                            modifier = Modifier.width(60.dp).onFocusChanged { updateFieldFocus("marginR", it.isFocused) },
                        )
                        CommitTextField(
                            value = event.margins.vertical.toString(),
                            onCommit = { raw -> InputParse.int(raw)?.let { onMarginsChange(event.margins.copy(vertical = it)); true } ?: false },
                            label = { Text(stringResource(R.string.edit_margin_vertical), style = metaLabelStyle) },
                            invalidText = invalidNumberText,
                            keyboardType = KeyboardType.Decimal,
                            textStyle = metaTextStyle,
                            modifier = Modifier.width(60.dp).onFocusChanged { updateFieldFocus("marginV", it.isFocused) },
                        )
                    }
                }
            }

            // 台词状态与标签编辑辅助（与异步 Flow 回显隔离，避免快速键入丢字或打断中日韩输入法组词）
            val darkTheme = LocalIsDarkTheme.current
            var tfv by remember(event.id) { mutableStateOf(TextFieldValue(event.text, TextRange(event.text.length))) }
            var lastDispatchedText by remember(event.id) { mutableStateOf(event.text) }
            var lastExternalText by remember(event.id) { mutableStateOf(event.text) }
            val pendingDispatches = remember(event.id) { ArrayDeque<String>() }

            if (event.text != lastExternalText) {
                lastExternalText = event.text
                val echoIdx = pendingDispatches.indexOf(event.text)
                if (echoIdx >= 0) {
                    repeat(echoIdx + 1) { pendingDispatches.removeFirst() }
                } else if (event.text != lastDispatchedText) {
                    pendingDispatches.clear()
                    val cur = tfv.text
                    val nextText = event.text
                    tfv = TextFieldValue(
                        text = nextText,
                        selection = TextRange(
                            mapOffsetAcrossEdit(cur, nextText, tfv.selection.start),
                            mapOffsetAcrossEdit(cur, nextText, tfv.selection.end),
                        ),
                    )
                    lastDispatchedText = nextText
                }
            }

            fun dispatchLocalText(nextText: String) {
                if (nextText != lastDispatchedText) {
                    lastDispatchedText = nextText
                    if (pendingDispatches.size >= 32) pendingDispatches.removeFirst()
                    pendingDispatches.addLast(nextText)
                    onTextChange(nextText)
                }
            }

            fun insertAtSelection(insert: String) {
                val cur = tfv.text
                val s = tfv.selection.min.coerceIn(0, cur.length)
                val e = tfv.selection.max.coerceIn(0, cur.length)
                val nextText = cur.substring(0, s) + insert + cur.substring(e)
                tfv = TextFieldValue(nextText, TextRange(s + insert.length))
                dispatchLocalText(nextText)
            }

            fun applyTagTransform(transform: (String) -> String) {
                val cur = tfv.text
                val nextText = transform(cur)
                tfv = TextFieldValue(
                    text = nextText,
                    selection = TextRange(
                        mapOffsetAcrossEdit(cur, nextText, tfv.selection.start),
                        mapOffsetAcrossEdit(cur, nextText, tfv.selection.end),
                    ),
                )
                dispatchLocalText(nextText)
            }

            fun toggleInlineFlag(flag: String) {
                val cur = tfv.text
                val s = tfv.selection.min.coerceIn(0, cur.length)
                val e = tfv.selection.max.coerceIn(0, cur.length)
                if (e > s) {
                    // 与桌面 Aegisub 一致：有选区时用 {\x1}…{\x0} 包住选中文本
                    val openTag = "{\\${flag}1}"
                    val closeTag = "{\\${flag}0}"
                    val nextText = cur.substring(0, s) + openTag + cur.substring(s, e) + closeTag + cur.substring(e)
                    tfv = TextFieldValue(nextText, TextRange(s, e + openTag.length + closeTag.length))
                    dispatchLocalText(nextText)
                } else {
                    applyTagTransform { text -> VisualTags.setInlineToggle(text, flag, !text.contains("\\${flag}1")) }
                }
            }

            // 行内格式与颜色条（桌面常驻，手机按需展开）
            if (showFormatStrip) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = { toggleInlineFlag("b") },
                        modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) { Icon(Icons.Filled.FormatBold, contentDescription = stringResource(R.string.edit_bold), modifier = Modifier.size(17.dp)) }

                    IconButton(
                        onClick = { toggleInlineFlag("i") },
                        modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) { Icon(Icons.Filled.FormatItalic, contentDescription = stringResource(R.string.edit_italic), modifier = Modifier.size(17.dp)) }

                    IconButton(
                        onClick = { toggleInlineFlag("u") },
                        modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) { Icon(Icons.Filled.FormatUnderlined, contentDescription = stringResource(R.string.edit_underline), modifier = Modifier.size(17.dp)) }

                    IconButton(
                        onClick = { toggleInlineFlag("s") },
                        modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) { Icon(Icons.Filled.FormatStrikethrough, contentDescription = stringResource(R.string.edit_strikethrough), modifier = Modifier.size(17.dp)) }

                    ColorSlotDot(stringResource(R.string.edit_color_primary), baseStyle.primary) { pickingColorSlot = 1 }
                    ColorSlotDot(stringResource(R.string.edit_color_secondary), baseStyle.secondary) { pickingColorSlot = 2 }
                    ColorSlotDot(stringResource(R.string.edit_color_outline), baseStyle.outline) { pickingColorSlot = 3 }
                    ColorSlotDot(stringResource(R.string.edit_color_shadow), baseStyle.shadow) { pickingColorSlot = 4 }

                    SmallToolbarChip(stringResource(R.string.edit_line_break)) { insertAtSelection("\\N") }
                    SmallToolbarChip(stringResource(R.string.edit_fade)) { applyTagTransform { VisualTags.setFade(it, 200, 200) } }
                    SmallToolbarChip(stringResource(R.string.edit_blur)) { applyTagTransform { VisualTags.setBlur(it, 1.2) } }

                    IconButton(
                        onClick = { applyTagTransform { AssEvent(text = it).strippedText } },
                        modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) { Icon(Icons.Filled.FormatClear, contentDescription = stringResource(R.string.edit_clear_tags), modifier = Modifier.size(17.dp)) }
                }
            }

            // 台词输入框：支持键盘 Enter 提交下一句、Shift+Enter 插入 \N、Ctrl+B/I/U 快捷加粗斜体
            OutlinedTextField(
                value = tfv,
                onValueChange = { incoming ->
                    // 软键盘的回车会插入真实换行；ASS 正文必须是单行，转换为 \N（与桌面 Shift+Enter 一致）
                    val serialized = AssEvent.serializeText(incoming.text)
                    tfv = if (serialized == incoming.text) {
                        incoming
                    } else {
                        val delta = serialized.length - incoming.text.length
                        val nextPos = (incoming.selection.end + delta).coerceIn(0, serialized.length)
                        TextFieldValue(serialized, TextRange(nextPos))
                    }
                    dispatchLocalText(serialized)
                },
                visualTransformation = remember(darkTheme) { AssSyntaxVisualTransformation(darkTheme) },
                textStyle = MaterialTheme.typography.bodyMedium,
                minLines = if (compactMode) 1 else 2,
                maxLines = if (compactMode) 3 else 4,
                placeholder = { Text(stringResource(R.string.edit_input_placeholder)) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { updateFieldFocus("text", it.isFocused) }
                    .onPreviewKeyEvent { ke ->
                        if (ke.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when {
                            (ke.key == Key.Enter || ke.key == Key.NumPadEnter) && !ke.isShiftPressed && !ke.isCtrlPressed -> {
                                onCommitAndNext()
                                true
                            }
                            (ke.key == Key.Enter || ke.key == Key.NumPadEnter) && ke.isShiftPressed -> {
                                insertAtSelection("\\N")
                                true
                            }
                            ke.isCtrlPressed && ke.key == Key.B -> {
                                toggleInlineFlag("b")
                                true
                            }
                            ke.isCtrlPressed && ke.key == Key.I -> {
                                toggleInlineFlag("i")
                                true
                            }
                            ke.isCtrlPressed && ke.key == Key.U -> {
                                toggleInlineFlag("u")
                                true
                            }
                            else -> false
                        }
                    },
            )
        }
    }

    if (pickingColorSlot in 1..4) {
        val initial = when (pickingColorSlot) {
            1 -> baseStyle.primary
            2 -> baseStyle.secondary
            3 -> baseStyle.outline
            else -> baseStyle.shadow
        }
        QuickAssColorDialog(
            slot = pickingColorSlot,
            initial = initial,
            onDismiss = { pickingColorSlot = 0 },
            onApply = { c ->
                onSetInlineColor(pickingColorSlot, c)
                pickingColorSlot = 0
            },
        )
    }
}

@Composable
private fun ColorSlotDot(label: String, color: AssColor, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(MaterialTheme.shapes.extraSmall)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 3.dp),
    ) {
        Box(
            Modifier
                .size(13.dp)
                .clip(CircleShape)
                .background(Color(color.r / 255f, color.g / 255f, color.b / 255f, 1f))
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        )
        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 3.dp))
    }
}

@Composable
private fun SmallToolbarChip(
    label: String,
    highlight: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        color = if (highlight) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .height(28.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
    ) {
        Box(Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = if (highlight) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun CompactMetaField(
    label: String,
    value: String,
    width: Dp,
    onFocusChanged: (Boolean) -> Unit = {},
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        modifier = Modifier.width(width).onFocusChanged { onFocusChanged(it.isFocused) },
    )
}

/**
 * 零偏移 ASS 标签语法高亮器（保持 1:1 字符索引映射，光标零漂移）。
 */
private class AssSyntaxVisualTransformation(darkTheme: Boolean) : VisualTransformation {
    // 浅色主题下沿用桌面 Aegisub 编辑框的配色（深蓝/蓝/洋红/紫），深色主题使用高亮配色
    private val braceStyle = SpanStyle(
        color = if (darkTheme) Color(0xFF94A3B8) else Color(0xFF64748B), fontWeight = FontWeight.Bold,
    )
    private val tagCmdStyle = SpanStyle(
        color = if (darkTheme) Color(0xFF38BDF8) else Color(0xFF1D4ED8), fontWeight = FontWeight.SemiBold,
    )
    private val tagArgStyle = SpanStyle(color = if (darkTheme) Color(0xFFA7F3D0) else Color(0xFF047857))
    private val escapeStyle = SpanStyle(
        color = if (darkTheme) Color(0xFFFBBF24) else Color(0xFFB45309), fontWeight = FontWeight.Bold,
    )

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (raw.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val builder = AnnotatedString.Builder(raw)
        var i = 0
        while (i < raw.length) {
            when {
                raw[i] == '{' -> {
                    val close = raw.indexOf('}', i + 1)
                    val end = if (close < 0) raw.length else close + 1
                    builder.addStyle(braceStyle, i, i + 1)
                    if (close >= 0) builder.addStyle(braceStyle, close, close + 1)
                    val bodyEnd = if (close < 0) raw.length else close
                    if (bodyEnd > i + 1) {
                        builder.addStyle(tagArgStyle, i + 1, bodyEnd)
                        var p = i + 1
                        while (p < bodyEnd) {
                            if (raw[p] == '\\') {
                                val cmdStart = p
                                p++
                                while (p < bodyEnd && (raw[p].isLetter() || (p == cmdStart + 1 && raw[p] in '1'..'4'))) {
                                    p++
                                }
                                builder.addStyle(tagCmdStyle, cmdStart, p)
                            } else {
                                p++
                            }
                        }
                    }
                    i = end
                }
                raw[i] == '\\' && i + 1 < raw.length && (raw[i + 1] == 'N' || raw[i + 1] == 'n' || raw[i + 1] == 'h') -> {
                    builder.addStyle(escapeStyle, i, i + 2)
                    i += 2
                }
                else -> i++
            }
        }
        return TransformedText(builder.toAnnotatedString(), OffsetMapping.Identity)
    }
}

@Composable
private fun QuickAssColorDialog(
    slot: Int,
    initial: AssColor,
    onDismiss: () -> Unit,
    onApply: (AssColor) -> Unit,
) {
    var r by remember { mutableIntStateOf(initial.r) }
    var g by remember { mutableIntStateOf(initial.g) }
    var b by remember { mutableIntStateOf(initial.b) }
    var a by remember { mutableIntStateOf(initial.a) }

    val initialHsv = remember(initial) { rgbToHsv(initial.r, initial.g, initial.b) }
    var hue by remember { androidx.compose.runtime.mutableFloatStateOf(initialHsv[0]) }
    var sat by remember { androidx.compose.runtime.mutableFloatStateOf(initialHsv[1]) }
    var value by remember { androidx.compose.runtime.mutableFloatStateOf(initialHsv[2]) }

    var htmlHex by remember { mutableStateOf("#%02X%02X%02X".format(Locale.US, initial.r, initial.g, initial.b)) }
    var assHex by remember { mutableStateOf(initial.toBgrTagString()) }

    fun syncFromRgb(nr: Int, ng: Int, nb: Int) {
        r = nr.coerceIn(0, 255)
        g = ng.coerceIn(0, 255)
        b = nb.coerceIn(0, 255)
        val hsv = rgbToHsv(r, g, b)
        hue = hsv[0]
        sat = hsv[1]
        value = hsv[2]
        htmlHex = "#%02X%02X%02X".format(Locale.US, r, g, b)
        assHex = AssColor(r, g, b, a).toBgrTagString()
    }

    fun syncFromHsv(nh: Float, ns: Float, nv: Float) {
        hue = nh.coerceIn(0f, 360f)
        sat = ns.coerceIn(0f, 1f)
        value = nv.coerceIn(0f, 1f)
        val (nr, ng, nb) = hsvToRgb(hue, sat, value)
        r = nr; g = ng; b = nb
        htmlHex = "#%02X%02X%02X".format(Locale.US, r, g, b)
        assHex = AssColor(r, g, b, a).toBgrTagString()
    }

    val slotName = when (slot) {
        1 -> stringResource(R.string.edit_color_slot_primary)
        2 -> stringResource(R.string.edit_color_slot_secondary)
        3 -> stringResource(R.string.edit_color_slot_outline)
        else -> stringResource(R.string.edit_color_slot_shadow)
    }

    val swatches = remember {
        listOf(
            AssColor(255, 255, 255),
            AssColor(255, 235, 59),
            AssColor(56, 189, 248),
            AssColor(34, 211, 238),
            AssColor(251, 146, 60),
            AssColor(239, 68, 68),
            AssColor(244, 114, 182),
            AssColor(74, 222, 128),
            AssColor(148, 163, 184),
            AssColor(0, 0, 0),
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_palette_title, slotName)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(Color(0xFF1E293B))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
                ) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(Color(r / 255f, g / 255f, b / 255f, a / 255f)),
                    )
                }

                // 常用色板一键点选
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    swatches.forEach { sw ->
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(sw.r / 255f, sw.g / 255f, sw.b / 255f, 1f))
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { syncFromRgb(sw.r, sw.g, sw.b) },
                        )
                    }
                }

                // HTML #RRGGBB 与 ASS &HBBGGRR& 双向编辑框
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = htmlHex,
                        onValueChange = { raw ->
                            htmlHex = raw
                            val clean = raw.trim().removePrefix("#")
                            if (clean.length == 6) {
                                val parsed = clean.toIntOrNull(16)
                                if (parsed != null) {
                                    syncFromRgb((parsed ushr 16) and 0xFF, (parsed ushr 8) and 0xFF, parsed and 0xFF)
                                    htmlHex = raw
                                }
                            }
                        },
                        label = { Text("HTML #RRGGBB") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = assHex,
                        onValueChange = { raw ->
                            assHex = raw
                            AssColor.parseAssOrNull(raw)?.let { c ->
                                syncFromRgb(c.r, c.g, c.b)
                                assHex = raw
                            }
                        },
                        label = { Text("ASS &HBBGGRR&") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.weight(1f),
                    )
                }

                // HSV 滑杆
                ColorChannelSlider("H", hue, 0f..360f, "${hue.toInt()}°") { syncFromHsv(it, sat, value) }
                ColorChannelSlider("S", sat * 100f, 0f..100f, "${(sat * 100).toInt()}%") { syncFromHsv(hue, it / 100f, value) }
                ColorChannelSlider("V", value * 100f, 0f..100f, "${(value * 100).toInt()}%") { syncFromHsv(hue, sat, it / 100f) }

                HorizontalDivider()

                // RGB + Alpha 滑杆
                ColorChannelSlider("R", r.toFloat(), 0f..255f, "$r") { syncFromRgb(it.toInt(), g, b) }
                ColorChannelSlider("G", g.toFloat(), 0f..255f, "$g") { syncFromRgb(r, it.toInt(), b) }
                ColorChannelSlider("B", b.toFloat(), 0f..255f, "$b") { syncFromRgb(r, g, it.toInt()) }
                ColorChannelSlider(stringResource(R.string.edit_opacity), a.toFloat(), 0f..255f, "$a") { a = it.toInt().coerceIn(0, 255) }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(AssColor(r, g, b, a)) }) { Text(stringResource(R.string.edit_apply_color)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.edit_cancel)) }
        },
    )
}

@Composable
private fun ColorChannelSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    onChange: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(48.dp))
        Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.weight(1f).height(26.dp))
        Text(
            valueLabel,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.width(40.dp),
        )
    }
}

private fun rgbToHsv(r: Int, g: Int, b: Int): FloatArray {
    val rf = r / 255f
    val gf = g / 255f
    val bf = b / 255f
    val maxC = maxOf(rf, gf, bf)
    val minC = minOf(rf, gf, bf)
    val delta = maxC - minC
    val h = when {
        delta == 0f -> 0f
        maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
        maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
        else -> 60f * (((rf - gf) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (maxC == 0f) 0f else delta / maxC
    return floatArrayOf(h, s, maxC)
}

private fun hsvToRgb(h: Float, s: Float, v: Float): Triple<Int, Int, Int> {
    val c = v * s
    val x = c * (1f - kotlin.math.abs(((h / 60f) % 2f) - 1f))
    val m = v - c
    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Triple(
        ((r1 + m) * 255f).toInt().coerceIn(0, 255),
        ((g1 + m) * 255f).toInt().coerceIn(0, 255),
        ((b1 + m) * 255f).toInt().coerceIn(0, 255),
    )
}
