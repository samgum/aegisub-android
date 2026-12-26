package io.github.samgum.aegisub.feature.editor.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.samgum.aegisub.domain.model.AssColor
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.feature.editor.R
import kotlinx.collections.immutable.ImmutableList

/**
 * 样式助手（1:1 复刻桌面 Aegisub `dialog_styling_assistant.cpp`）：
 * - 支持输入即筛选（Type-ahead Style Filter / Quick-Enter）：输入关键字实时过滤样式列表（精确匹配 > 前缀匹配 > 子串匹配），
 *   按 `Enter` 直接应用排第一位的匹配样式并前进到下一行！
 * - 支持播放音频（Play Audio）与播放视频（Play Video），听声辨人后再选角色样式。
 * - 支持「跳转视频到当前行 (`autoSeek`)」开关，以及「点选即前进（Apply & Next）」与「仅预览（应用样式不前进）」双模式切换。
 *
 * @param event 当前行（被分配样式的对象）
 * @param position 当前行序号（0 基，用于显示「第 N / M 行」）
 * @param total 事件总数
 * @param styles 全部样式
 * @param onAssign 应用样式到当前行并前进到下一行（Apply & Next）
 * @param onPrev 上一行
 * @param onNext 下一行
 * @param onDismiss 关闭助手
 * @param onPreviewStyle 仅在当前行应用/预览样式但不前进（可选回调）
 * @param onPlayAudio 播放当前行音频片段
 * @param onPlayVideo 播放当前行视频片段
 * @param autoSeek 切行时是否自动将视频跳转到当前行
 * @param onAutoSeekChange 切换 [autoSeek] 回调
 *
 * @author 伤感咩吖
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun StylingAssistantSheet(
    event: AssEvent,
    position: Int,
    total: Int,
    styles: ImmutableList<AssStyle>,
    onAssign: (styleName: String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
    onPreviewStyle: ((styleName: String) -> Unit)? = null,
    onPlayAudio: () -> Unit = {},
    onPlayVideo: () -> Unit = {},
    autoSeek: Boolean = true,
    onAutoSeekChange: (Boolean) -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var filterQuery by remember { mutableStateOf("") }
    var previewOnlyMode by rememberSaveable { mutableStateOf(false) }
    var previewedStyleName by remember(event.id, event.style) { mutableStateOf(event.style) }
    var localAutoSeek by remember(autoSeek) { mutableStateOf(autoSeek) }

    val trimmedQuery = filterQuery.trim()
    val filteredStyles: List<AssStyle> = remember(styles, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            styles
        } else {
            styles
                .filter { it.name.contains(trimmedQuery, ignoreCase = true) }
                .sortedWith(
                    compareBy<AssStyle> {
                        when {
                            it.name.equals(trimmedQuery, ignoreCase = true) -> 0
                            it.name.startsWith(trimmedQuery, ignoreCase = true) -> 1
                            else -> 2
                        }
                    },
                )
        }
    }

    val activePreviewStyle: AssStyle? = remember(styles, previewedStyleName, event.style) {
        styles.firstOrNull { it.name == previewedStyleName }
            ?: styles.firstOrNull { it.name == event.style }
    }

    fun triggerPreview(styleName: String) {
        previewedStyleName = styleName
        onPreviewStyle?.invoke(styleName)
    }

    fun triggerApplyAndNext(styleName: String) {
        filterQuery = ""
        previewedStyleName = styleName
        onAssign(styleName)
    }

    fun applyTopMatchAndAdvance() {
        val topMatch = filteredStyles.firstOrNull() ?: return
        triggerApplyAndNext(topMatch.name)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 顶部：标题 + 行导航
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.tool_styling), style = MaterialTheme.typography.titleLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.assistant_line_position, position + 1, total),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(end = 4.dp),
                    )
                    IconButton(onClick = onPrev, enabled = position > 0) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.assistant_prev_line),
                        )
                    }
                    IconButton(onClick = onNext, enabled = position < total - 1) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = stringResource(R.string.assistant_next_line),
                        )
                    }
                }
            }

            // 当前行台词文本与当前样式/角色信息
            val displayText = event.strippedText.ifBlank { stringResource(R.string.styling_empty_line) }
            Text(
                text = displayText,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.styling_current_style, event.style),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (previewedStyleName != event.style) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = MaterialTheme.shapes.extraSmall,
                    ) {
                        Text(
                            text = stringResource(R.string.styling_previewing_badge, previewedStyleName),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                if (event.actor.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.extraSmall,
                    ) {
                        Text(
                            text = stringResource(R.string.assistant_actor_badge, event.actor),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            // 棋盘格实时样式预览条（渲染当前行台词在目标样式下的颜色/描边/阴影/粗斜体效果）
            if (activePreviewStyle != null) {
                StylingLinePreviewBanner(
                    style = activePreviewStyle,
                    sampleText = displayText,
                )
            }

            // 媒体控制与行为切换芯片：播放音频 / 播放视频 / 跳转视频到当前行 / 仅预览 vs 应用并前进
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(
                    onClick = onPlayAudio,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Filled.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.assistant_play_audio), style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onPlayVideo,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Filled.Movie, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.assistant_play_video), style = MaterialTheme.typography.labelMedium)
                }
                FilterChip(
                    selected = localAutoSeek,
                    onClick = {
                        val next = !localAutoSeek
                        localAutoSeek = next
                        onAutoSeekChange(next)
                    },
                    leadingIcon = if (localAutoSeek) {
                        { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else {
                        null
                    },
                    label = { Text(stringResource(R.string.assistant_auto_seek)) },
                )
                FilterChip(
                    selected = previewOnlyMode,
                    onClick = { previewOnlyMode = !previewOnlyMode },
                    leadingIcon = if (previewOnlyMode) {
                        { Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else {
                        null
                    },
                    label = {
                        Text(
                            stringResource(
                                if (previewOnlyMode) R.string.styling_mode_preview_only
                                else R.string.styling_mode_auto_advance,
                            ),
                        )
                    },
                )
            }

            // Type-ahead 样式快速输入/筛选框（按 Enter 直接应用首项匹配样式并跳到下一行）
            if (styles.isNotEmpty()) {
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    label = { Text(stringResource(R.string.styling_filter_label)) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = if (filterQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { filterQuery = "" }) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.styling_filter_clear),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = { applyTopMatchAndAdvance() },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onPreviewKeyEvent { ke ->
                            if (ke.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when {
                                (ke.key == Key.Enter || ke.key == Key.NumPadEnter) &&
                                    !ke.isShiftPressed && !ke.isCtrlPressed && !ke.isAltPressed -> {
                                    applyTopMatchAndAdvance()
                                    true
                                }
                                ke.key == Key.PageUp -> {
                                    if (position > 0) onPrev()
                                    true
                                }
                                ke.key == Key.PageDown -> {
                                    if (position < total - 1) onNext()
                                    true
                                }
                                else -> false
                            }
                        },
                )
            }

            HorizontalDivider()

            Text(
                text = stringResource(
                    if (previewOnlyMode) R.string.styling_hint_preview_mode else R.string.styling_hint,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // 样式列表
            if (styles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.style_list_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (filteredStyles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.styling_filter_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp),
                ) {
                    itemsIndexed(filteredStyles, key = { i, s -> "${s.name}#$i" }) { index, style ->
                        StyleChoiceRow(
                            style = style,
                            selected = style.name == event.style,
                            previewed = style.name == previewedStyleName && previewedStyleName != event.style,
                            isTopQuickMatch = trimmedQuery.isNotEmpty() && index == 0,
                            onRowClick = {
                                if (previewOnlyMode) {
                                    triggerPreview(style.name)
                                } else {
                                    triggerApplyAndNext(style.name)
                                }
                            },
                            onPreviewClick = { triggerPreview(style.name) },
                        )
                    }
                }
            }

            // 预览模式或已选中不同于当前行样式的预览项时，提供显式「应用并下一行」主按钮
            if (styles.isNotEmpty() && (previewOnlyMode || previewedStyleName != event.style)) {
                val targetStyle = previewedStyleName.ifBlank {
                    filteredStyles.firstOrNull()?.name ?: styles.first().name
                }
                Button(
                    onClick = { triggerApplyAndNext(targetStyle) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.styling_apply_next_button, targetStyle))
                }
            }
        }
    }
}

/** 单个样式选项：色块 + 名称 + 字体/字号描述 + 首选徽章 + 独立预览按钮。 */
@Composable
private fun StyleChoiceRow(
    style: AssStyle,
    selected: Boolean,
    previewed: Boolean,
    isTopQuickMatch: Boolean,
    onRowClick: () -> Unit,
    onPreviewClick: () -> Unit,
) {
    val rowBg = when {
        isTopQuickMatch -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        previewed -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
        else -> Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(rowBg)
            .clickable(onClick = onRowClick)
            .padding(vertical = 6.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .background(style.primary.toPreviewComposeColor(), CircleShape)
                .border(
                    width = if (selected || previewed) 2.dp else 1.dp,
                    color = when {
                        selected -> MaterialTheme.colorScheme.primary
                        previewed -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.outline
                    },
                    shape = CircleShape,
                ),
        )
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    style.name,
                    style = if (selected || isTopQuickMatch) MaterialTheme.typography.titleSmall
                    else MaterialTheme.typography.bodyMedium,
                    color = when {
                        selected -> MaterialTheme.colorScheme.primary
                        previewed -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
                if (isTopQuickMatch) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = MaterialTheme.shapes.extraSmall,
                    ) {
                        Text(
                            text = stringResource(R.string.styling_top_match),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Text(
                stringResource(
                    R.string.styling_style_meta,
                    style.font,
                    style.fontSize.toInt(),
                    style.alignment,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (selected) {
            Text("✓", color = MaterialTheme.colorScheme.primary)
        }
        IconButton(
            onClick = onPreviewClick,
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                Icons.Filled.Visibility,
                contentDescription = stringResource(R.string.styling_preview_action),
                tint = if (previewed) MaterialTheme.colorScheme.tertiary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** 紧凑棋盘格字幕样式预览条：用目标 [AssStyle] 实时绘制当前行台词。 */
@Composable
private fun StylingLinePreviewBanner(
    style: AssStyle,
    sampleText: String,
) {
    val measurer = rememberTextMeasurer()
    val singleLineSample = remember(sampleText) {
        sampleText.replace("\\N", " ").replace("\\n", " ").trim().take(60)
    }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(MaterialTheme.shapes.small)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
    ) {
        val cell = 9.dp.toPx()
        val cols = (size.width / cell).toInt() + 1
        val rows = (size.height / cell).toInt() + 1
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val even = (r + c) % 2 == 0
                drawRect(
                    color = if (even) Color(0xFF2B303B) else Color(0xFF1F242D),
                    topLeft = Offset(c * cell, r * cell),
                    size = Size(cell, cell),
                )
            }
        }
        if (singleLineSample.isEmpty()) return@Canvas
        val previewSp = (style.fontSize.coerceIn(14.0, 52.0) * 0.36).sp
        val baseTs = TextStyle(
            fontSize = previewSp,
            fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
        )
        val maxW = (size.width - 12f).toInt().coerceAtLeast(1)
        val maxH = (size.height - 4f).toInt().coerceAtLeast(1)
        val constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxW, maxHeight = maxH)
        val layoutFill = measurer.measure(
            text = singleLineSample,
            style = baseTs.copy(color = style.primary.toPreviewComposeColor()),
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = constraints,
        )
        val layoutOutline = measurer.measure(
            text = singleLineSample,
            style = baseTs.copy(color = style.outline.toPreviewComposeColor()),
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = constraints,
        )
        val layoutShadow = measurer.measure(
            text = singleLineSample,
            style = baseTs.copy(color = style.shadow.toPreviewComposeColor()),
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = constraints,
        )
        val tl = Offset(
            ((size.width - layoutFill.size.width) / 2f).coerceAtLeast(6f),
            ((size.height - layoutFill.size.height) / 2f).coerceAtLeast(2f),
        )
        val shad = style.shadowWidth.toFloat().coerceIn(0f, 5f)
        val bord = style.outlineWidth.toFloat().coerceIn(0f, 5f)
        if (shad > 0.2f) drawText(layoutShadow, topLeft = Offset(tl.x + shad, tl.y + shad))
        if (bord > 0.2f) drawText(layoutOutline, topLeft = tl, drawStyle = Stroke(width = bord * 1.5f))
        drawText(layoutFill, topLeft = tl)
    }
}

/** ASS `&HAABBGGRR` 中 `a` 为透明度（0=不透明，255=全透明）；`AssColor.argb` 已转换好 alpha，亦兼容直接分量转换。 */
private fun AssColor.toPreviewComposeColor(): Color = Color(argb)
