package io.github.samgum.aegisub.ui.workspace.dialogs

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.data.ai.AiAnalysisService
import io.github.samgum.aegisub.data.ai.PlatformChineseTransliterator
import io.github.samgum.aegisub.data.collab.CollabSessionController
import io.github.samgum.aegisub.data.settings.UserSettings
import io.github.samgum.aegisub.domain.collab.CollabChatMessage
import io.github.samgum.aegisub.domain.collab.CollabPeer
import io.github.samgum.aegisub.domain.collab.CollabRole
import io.github.samgum.aegisub.domain.collab.CollabTarget
import io.github.samgum.aegisub.domain.collab.normalizeRoomCode
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.sgmy.ChineseConverter
import io.github.samgum.aegisub.domain.sgmy.FixCommonErrors
import io.github.samgum.aegisub.domain.sgmy.FuriganaAnnotator
import io.github.samgum.aegisub.domain.sgmy.LrcTtmlWorkbench
import io.github.samgum.aegisub.domain.sgmy.LyricScrollGenerator
import io.github.samgum.aegisub.domain.sgmy.PairedPunctuationChecker
import io.github.samgum.aegisub.domain.sgmy.StitchTimings
import io.github.samgum.aegisub.domain.sgmy.StyleOverlapChecker
import io.github.samgum.aegisub.domain.sgmy.SubtitleTextCleaner
import io.github.samgum.aegisub.ui.input.InputParse
import io.github.samgum.aegisub.ui.workspace.WorkspaceUiState
import io.github.samgum.aegisub.ui.workspace.WorkspaceViewModel
import io.github.samgum.aegisub.ui.workspace.components.WorkspaceDialogType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private const val MAX_WHISPER_AUDIO_BYTES = 25 * 1024 * 1024

/**
 * `samgum/Aegisub` (SGMY) 全部独家专业工具对话框集合：
 * 1. 修复常见错误 (`DialogFixCommonErrors`)
 * 2. 音乐滚动歌词生成器 (`DialogLyricScroll`)
 * 3. 简繁中文互转（全 6 种 OpenCC 地区标准 `s2t/t2s/s2twp/tw2sp/s2hk/hk2s`）
 * 4. 字幕文本清理 (`Subtitle Text Cleanup`)
 * 5. 配对标点检查 (`Paired Punctuation Checker`)
 * 6. 日语汉字假名注音 (`Furigana Annotator`)
 * 7. 时间缝合器 (`Stitch Timings`)
 * 8. 同样式时间重叠检查 (`Style Overlap Checker`)
 * 9. SGMY AI 字幕工作站（单句分析/翻译/润色 + 模型拉取 + 多行批量翻译 + 多行智能校对 + Whisper 语音打轴）
 * 10. LRC / TTML 歌词与双语工作台 (`SgmyLyricsWorkbenchDialog`)
 * 11. SGMY 实时多人协同编辑 (`SgmyCollabDialog`)
 *
 * @author 伤感咩吖
 */
@Composable
fun SgmyFixCommonErrorsDialog(
    selectedIds: Set<Long>,
    onApply: (FixCommonErrors.Config) -> FixCommonErrors.Result,
    onDismiss: () -> Unit,
) {
    var fixOverlaps by remember { mutableStateOf(true) }
    var fixShortGaps by remember { mutableStateOf(true) }
    var fixShortDur by remember { mutableStateOf(true) }
    var fixLongDur by remember { mutableStateOf(false) }
    var stripTrailing by remember { mutableStateOf(true) }
    var removeEmpty by remember { mutableStateOf(false) }
    var selectedOnly by remember { mutableStateOf(selectedIds.isNotEmpty()) }

    var minGapText by remember { mutableStateOf("100") }
    var minDurText by remember { mutableStateOf("1000") }
    var maxDurText by remember { mutableStateOf("7000") }
    var lastResult by remember { mutableStateOf<FixCommonErrors.Result?>(null) }
    // 原先非法输入悄悄回退到 100/1000/7000ms；现在标红并禁用应用（含“最短 > 最长”）
    val minGapValid = (InputParse.long(minGapText) ?: -1L) >= 0L
    val minDurValid = (InputParse.long(minDurText) ?: -1L) >= 100L
    val maxDurValid = (InputParse.long(maxDurText) ?: -1L) >= 500L
    val durOrderValid = (InputParse.long(minDurText) ?: 0L) <= (InputParse.long(maxDurText) ?: 0L)
    val allValid = minGapValid && minDurValid && maxDurValid && durOrderValid
    val invalidNumberText = stringResource(R.string.input_invalid_number)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_fix_errors_title)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SgmyCheckRow(stringResource(R.string.dlg_fix_errors_opt_overlaps), fixOverlaps) { fixOverlaps = it }
                SgmyCheckRow(stringResource(R.string.dlg_fix_errors_opt_short_gaps), fixShortGaps) { fixShortGaps = it }
                SgmyCheckRow(stringResource(R.string.dlg_fix_errors_opt_short_dur), fixShortDur) { fixShortDur = it }
                SgmyCheckRow(stringResource(R.string.dlg_fix_errors_opt_long_dur), fixLongDur) { fixLongDur = it }
                SgmyCheckRow(stringResource(R.string.dlg_fix_errors_opt_trailing), stripTrailing) { stripTrailing = it }
                SgmyCheckRow(stringResource(R.string.dlg_fix_errors_opt_empty), removeEmpty) { removeEmpty = it }

                if (selectedIds.isNotEmpty()) {
                    SgmyCheckRow(stringResource(R.string.dlg_fix_errors_selected_only, selectedIds.size), selectedOnly) { selectedOnly = it }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = minGapText,
                        onValueChange = { minGapText = it },
                        label = { Text(stringResource(R.string.dlg_fix_errors_min_gap)) },
                        singleLine = true,
                        isError = !minGapValid,
                        supportingText = if (!minGapValid) ({ Text(invalidNumberText) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = minDurText,
                        onValueChange = { minDurText = it },
                        label = { Text(stringResource(R.string.dlg_fix_errors_min_dur)) },
                        singleLine = true,
                        isError = !minDurValid || !durOrderValid,
                        supportingText = if (!minDurValid) ({ Text(invalidNumberText) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = maxDurText,
                        onValueChange = { maxDurText = it },
                        label = { Text(stringResource(R.string.dlg_fix_errors_max_dur)) },
                        singleLine = true,
                        isError = !maxDurValid || !durOrderValid,
                        supportingText = if (!maxDurValid) ({ Text(invalidNumberText) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        modifier = Modifier.weight(1f),
                    )
                }

                lastResult?.let { res ->
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.dlg_fix_errors_report_title), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.dlg_fix_errors_report_line1, res.overlapsTrimmed, res.shortGapsFixed), style = MaterialTheme.typography.bodySmall)
                            Text(stringResource(R.string.dlg_fix_errors_report_line2, res.shortDurationsExtended, res.longDurationsTrimmed), style = MaterialTheme.typography.bodySmall)
                            Text(stringResource(R.string.dlg_fix_errors_report_line3, res.trailingSpacesStripped, res.emptyLinesRemoved), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cfg = FixCommonErrors.Config(
                        fixOverlaps = fixOverlaps,
                        fixShortGaps = fixShortGaps,
                        fixShortDurations = fixShortDur,
                        fixLongDurations = fixLongDur,
                        removeEmptyLines = removeEmpty,
                        stripTrailingWhitespace = stripTrailing,
                        minGapMs = InputParse.long(minGapText) ?: 100L,
                        minDurationMs = InputParse.long(minDurText) ?: 1_000L,
                        maxDurationMs = InputParse.long(maxDurText) ?: 7_000L,
                        selectedIds = if (selectedOnly) selectedIds else emptySet(),
                    )
                    lastResult = onApply(cfg)
                },
                enabled = allValid,
            ) { Text(stringResource(R.string.dlg_fix_errors_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_close)) } },
    )
}

@Composable
fun SgmyLyricScrollDialog(
    selectedIds: Set<Long>,
    onGenerate: (LyricScrollGenerator.Settings) -> LyricScrollGenerator.Result,
    onDismiss: () -> Unit,
) {
    var preset by remember { mutableStateOf(LyricScrollGenerator.ResolutionPreset.FHD_1080P) }
    var presetMenu by remember { mutableStateOf(false) }
    var bilingual by remember { mutableStateOf(false) }
    var align by remember { mutableStateOf(LyricScrollGenerator.HorizontalAlign.CENTER) }
    var sourceAction by remember { mutableStateOf(LyricScrollGenerator.SourceAction.COMMENT_HIDE) }
    var animate by remember { mutableStateOf(true) }
    var clearPrev by remember { mutableStateOf(true) }
    var selectedOnly by remember { mutableStateOf(selectedIds.isNotEmpty()) }
    var neighborsText by remember { mutableStateOf("3") }
    var transitionMsText by remember { mutableStateOf("550") }
    var customWText by remember { mutableStateOf("1920") }
    var customHText by remember { mutableStateOf("1080") }
    // 自定义分辨率仅在 CUSTOM 预设下参与校验；非法值不再悄悄回退
    val customWValid = (InputParse.int(customWText) ?: 0) >= 16
    val customHValid = (InputParse.int(customHText) ?: 0) >= 16
    val neighborsValid = (InputParse.int(neighborsText) ?: 0) in 1..6
    val transitionValid = (InputParse.int(transitionMsText) ?: 0) in 100..2000
    val allValid = (preset != LyricScrollGenerator.ResolutionPreset.CUSTOM || (customWValid && customHValid)) &&
        neighborsValid && transitionValid
    val invalidNumberText = stringResource(R.string.input_invalid_number)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_lyric_scroll_title)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.dlg_lyric_scroll_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // 分辨率预设选择
                Box {
                    OutlinedButton(onClick = { presetMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.dlg_lyric_scroll_preset, preset.labelRes()))
                    }
                    DropdownMenu(expanded = presetMenu, onDismissRequest = { presetMenu = false }) {
                        LyricScrollGenerator.ResolutionPreset.entries.forEach { p ->
                            DropdownMenuItem(
                                text = { Text(p.labelRes()) },
                                onClick = { preset = p; presetMenu = false },
                            )
                        }
                    }
                }

                if (preset == LyricScrollGenerator.ResolutionPreset.CUSTOM) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = customWText,
                            onValueChange = { customWText = it },
                            label = { Text(stringResource(R.string.dlg_lyric_scroll_width_px)) },
                            singleLine = true,
                            isError = !customWValid,
                            supportingText = if (!customWValid) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = customHText,
                            onValueChange = { customHText = it },
                            label = { Text(stringResource(R.string.dlg_lyric_scroll_height_px)) },
                            singleLine = true,
                            isError = !customHValid,
                            supportingText = if (!customHValid) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // 单语 / 双语模式
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = !bilingual, onClick = { bilingual = false }, label = { Text(stringResource(R.string.dlg_lyric_scroll_mode_single)) })
                    FilterChip(selected = bilingual, onClick = { bilingual = true }, label = { Text(stringResource(R.string.dlg_lyric_scroll_mode_bilingual)) })
                }

                // 水平对齐
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = align == LyricScrollGenerator.HorizontalAlign.LEFT,
                        onClick = { align = LyricScrollGenerator.HorizontalAlign.LEFT },
                        label = { Text(stringResource(R.string.dlg_lyric_scroll_align_left)) },
                    )
                    FilterChip(
                        selected = align == LyricScrollGenerator.HorizontalAlign.CENTER,
                        onClick = { align = LyricScrollGenerator.HorizontalAlign.CENTER },
                        label = { Text(stringResource(R.string.dlg_lyric_scroll_align_center)) },
                    )
                    FilterChip(
                        selected = align == LyricScrollGenerator.HorizontalAlign.RIGHT,
                        onClick = { align = LyricScrollGenerator.HorizontalAlign.RIGHT },
                        label = { Text(stringResource(R.string.dlg_lyric_scroll_align_right)) },
                    )
                }

                // 原歌词处理方式
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(
                        selected = sourceAction == LyricScrollGenerator.SourceAction.COMMENT_HIDE,
                        onClick = { sourceAction = LyricScrollGenerator.SourceAction.COMMENT_HIDE },
                        label = { Text(stringResource(R.string.dlg_lyric_scroll_source_comment)) },
                    )
                    FilterChip(
                        selected = sourceAction == LyricScrollGenerator.SourceAction.KEEP,
                        onClick = { sourceAction = LyricScrollGenerator.SourceAction.KEEP },
                        label = { Text(stringResource(R.string.dlg_lyric_scroll_source_keep)) },
                    )
                    FilterChip(
                        selected = sourceAction == LyricScrollGenerator.SourceAction.DELETE,
                        onClick = { sourceAction = LyricScrollGenerator.SourceAction.DELETE },
                        label = { Text(stringResource(R.string.dlg_lyric_scroll_source_delete)) },
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = neighborsText,
                        onValueChange = { neighborsText = it },
                        label = { Text(stringResource(R.string.dlg_lyric_scroll_neighbors)) },
                        singleLine = true,
                        isError = !neighborsValid,
                        supportingText = if (!neighborsValid) ({ Text(stringResource(R.string.input_invalid_int_range, 1, 6)) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = transitionMsText,
                        onValueChange = { transitionMsText = it },
                        label = { Text(stringResource(R.string.dlg_lyric_scroll_transition)) },
                        singleLine = true,
                        isError = !transitionValid,
                        supportingText = if (!transitionValid) ({ Text(stringResource(R.string.input_invalid_int_range, 100, 2000)) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        modifier = Modifier.weight(1f),
                    )
                }

                SgmyCheckRow(stringResource(R.string.dlg_lyric_scroll_animate), animate) { animate = it }
                SgmyCheckRow(stringResource(R.string.dlg_lyric_scroll_clear_prev), clearPrev) { clearPrev = it }
                if (selectedIds.isNotEmpty()) {
                    SgmyCheckRow(stringResource(R.string.dlg_lyric_scroll_selected_only, selectedIds.size), selectedOnly) { selectedOnly = it }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val settings = LyricScrollGenerator.Settings(
                        selectedOnly = selectedOnly && selectedIds.isNotEmpty(),
                        sourceAction = sourceAction,
                        languageMode = if (bilingual) LyricScrollGenerator.LanguageMode.BILINGUAL else LyricScrollGenerator.LanguageMode.SINGLE,
                        clearPrevious = clearPrev,
                        animate = animate,
                        resolutionPreset = preset,
                        customWidth = InputParse.int(customWText) ?: 1920,
                        customHeight = InputParse.int(customHText) ?: 1080,
                        horizontalAlign = align,
                        visibleNeighborLines = InputParse.int(neighborsText) ?: 3,
                        transitionMs = InputParse.int(transitionMsText) ?: 550,
                    )
                    onGenerate(settings)
                    onDismiss()
                },
                enabled = allValid,
            ) { Text(stringResource(R.string.dlg_lyric_scroll_generate)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
fun SgmyCjkToolsDialog(
    initialTab: WorkspaceDialogType,
    script: AssScript,
    selectedIds: Set<Long>,
    onSwitchDialog: (WorkspaceDialogType) -> Unit,
    onChineseConvert: (ChineseConverter.Config) -> ChineseConverter.Result,
    onTextCleanup: (SubtitleTextCleaner.Config) -> SubtitleTextCleaner.Stats,
    onCheckPairs: (Boolean, String?) -> PairedPunctuationChecker.Report,
    onApplyFurigana: (String, FuriganaAnnotator.Config) -> FuriganaAnnotator.Result,
    onJumpToEvent: (Long) -> Unit,
    onDismiss: () -> Unit,
    onApplyVariant: ((ChineseConverter.Variant, String?) -> Unit)? = null,
) {
    val styleNames = remember(script.styles) { listOf("") + script.styles.map { it.name } }
    var styleFilter by remember { mutableStateOf("") }
    var styleMenu by remember { mutableStateOf(false) }
    var selectedOnly by remember { mutableStateOf(selectedIds.isNotEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.dlg_cjk_title))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FilterChip(
                        selected = initialTab == WorkspaceDialogType.SGMY_CHINESE_CONVERT,
                        onClick = { onSwitchDialog(WorkspaceDialogType.SGMY_CHINESE_CONVERT) },
                        label = { Text(stringResource(R.string.dlg_cjk_tab_convert)) },
                    )
                    FilterChip(
                        selected = initialTab == WorkspaceDialogType.SGMY_TEXT_CLEANUP,
                        onClick = { onSwitchDialog(WorkspaceDialogType.SGMY_TEXT_CLEANUP) },
                        label = { Text(stringResource(R.string.dlg_cjk_tab_cleanup)) },
                    )
                    FilterChip(
                        selected = initialTab == WorkspaceDialogType.SGMY_PAIR_CHECK,
                        onClick = { onSwitchDialog(WorkspaceDialogType.SGMY_PAIR_CHECK) },
                        label = { Text(stringResource(R.string.dlg_cjk_tab_pairs)) },
                    )
                    FilterChip(
                        selected = initialTab == WorkspaceDialogType.SGMY_FURIGANA,
                        onClick = { onSwitchDialog(WorkspaceDialogType.SGMY_FURIGANA) },
                        label = { Text(stringResource(R.string.dlg_cjk_tab_furigana)) },
                    )
                }
            }
        },
        text = {
            when (initialTab) {
                WorkspaceDialogType.SGMY_CHINESE_CONVERT -> {
                    var selectedVariant by remember { mutableStateOf(ChineseConverter.Variant.S2T) }
                    var convRes by remember { mutableStateOf<ChineseConverter.Result?>(null) }
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.dlg_cjk_convert_desc), style = MaterialTheme.typography.bodySmall)

                        // 全部 6 种 OpenCC 地区标准与词汇转换变体
                        ChineseConverter.Variant.entries.chunked(2).forEach { rowVariants ->
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                rowVariants.forEach { variant ->
                                    FilterChip(
                                        selected = selectedVariant == variant,
                                        onClick = { selectedVariant = variant },
                                        label = { Text(variant.labelText(), style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }
                        }

                        StyleFilterDropdown(styleNames, styleFilter, styleMenu, { styleMenu = it }) { styleFilter = it; styleMenu = false }
                        if (selectedIds.isNotEmpty()) {
                            SgmyCheckRow(stringResource(R.string.dlg_cjk_convert_selected_only, selectedIds.size), selectedOnly) { selectedOnly = it }
                        }
                        Button(
                            onClick = {
                                val styleOrNull = styleFilter.ifBlank { null }
                                val cfg = ChineseConverter.Config(
                                    direction = if (selectedVariant.isToTraditional) {
                                        ChineseConverter.Direction.TO_TRADITIONAL
                                    } else {
                                        ChineseConverter.Direction.TO_SIMPLIFIED
                                    },
                                    selectedIds = if (selectedOnly) selectedIds else emptySet(),
                                    styleFilter = styleOrNull,
                                    variant = selectedVariant,
                                )
                                if (onApplyVariant != null) {
                                    onApplyVariant(selectedVariant, styleOrNull)
                                    convRes = ChineseConverter.apply(script.events, cfg, PlatformChineseTransliterator::convert)
                                } else {
                                    convRes = onChineseConvert(cfg)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.dlg_cjk_convert_run)) }
                        convRes?.let { r ->
                            Text(
                                stringResource(R.string.dlg_cjk_convert_done, r.checkedLines, r.changedLines, r.changedPlainSegments),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }

                WorkspaceDialogType.SGMY_TEXT_CLEANUP -> {
                    var commas by remember { mutableStateOf(true) }
                    var periods by remember { mutableStateOf(true) }
                    var smartQuotes by remember { mutableStateOf(false) }
                    var fixDoubleSpaces by remember { mutableStateOf(true) }
                    var cleanStats by remember { mutableStateOf<SubtitleTextCleaner.Stats?>(null) }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SgmyCheckRow(stringResource(R.string.dlg_cjk_cleanup_commas), commas) { commas = it }
                        SgmyCheckRow(stringResource(R.string.dlg_cjk_cleanup_periods), periods) { periods = it }
                        SgmyCheckRow(stringResource(R.string.dlg_cjk_cleanup_quotes), smartQuotes) { smartQuotes = it }
                        SgmyCheckRow(stringResource(R.string.dlg_cjk_cleanup_spaces), fixDoubleSpaces) { fixDoubleSpaces = it }
                        if (selectedIds.isNotEmpty()) {
                            SgmyCheckRow(stringResource(R.string.dlg_cjk_cleanup_selected_only, selectedIds.size), selectedOnly) { selectedOnly = it }
                        }
                        Button(
                            onClick = {
                                cleanStats = onTextCleanup(
                                    SubtitleTextCleaner.Config(
                                        replaceChineseCommas = commas,
                                        cleanChinesePeriods = periods,
                                        replaceSmartQuotes = smartQuotes,
                                        checkDoubleSpaces = true,
                                        fixDoubleSpaces = fixDoubleSpaces,
                                        selectedIds = if (selectedOnly) selectedIds else emptySet(),
                                    ),
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.dlg_cjk_cleanup_run)) }
                        cleanStats?.let { st ->
                            Text(
                                stringResource(R.string.dlg_cjk_cleanup_done, st.checkedLines, st.changedLines, st.commaReplacements, st.periodsRemoved, st.periodsSpaced, st.doubleSpaceRunsFixed),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                WorkspaceDialogType.SGMY_PAIR_CHECK -> {
                    val report = remember(script.events, selectedOnly, styleFilter) {
                        onCheckPairs(selectedOnly && selectedIds.isNotEmpty(), styleFilter.ifBlank { null })
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StyleFilterDropdown(styleNames, styleFilter, styleMenu, { styleMenu = it }) { styleFilter = it; styleMenu = false }
                        if (report.ok) {
                            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                                Text(
                                    stringResource(R.string.dlg_cjk_pairs_ok, report.checkedLines),
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        } else {
                            Text(stringResource(R.string.dlg_cjk_pairs_issues, report.issues.size), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                                items(report.issues, key = { it.eventId }) { issue ->
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                onJumpToEvent(issue.eventId)
                                                onDismiss()
                                            }
                                            .padding(vertical = 6.dp),
                                    ) {
                                        Text("#${issue.rowNumber}  ${issue.textPreview}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                        issue.messages.indices.forEach { i ->
                                            val m = issue.details.getOrNull(i)?.let { d ->
                                                when (d.kind) {
                                                    PairedPunctuationChecker.IssueKind.STRAY_CLOSE -> stringResource(R.string.dlg_cjk_pairs_stray_close, d.position + 1, d.symbol)
                                                    PairedPunctuationChecker.IssueKind.UNCLOSED -> stringResource(R.string.dlg_cjk_pairs_unclosed, d.position + 1, d.symbol)
                                                    PairedPunctuationChecker.IssueKind.ASCII_DOUBLE_QUOTE -> stringResource(R.string.dlg_cjk_pairs_ascii_double)
                                                    PairedPunctuationChecker.IssueKind.ASCII_SINGLE_QUOTE -> stringResource(R.string.dlg_cjk_pairs_ascii_single)
                                                }
                                            } ?: issue.messages[i]
                                            Text("  • $m", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                        }
                                        HorizontalDivider(Modifier.padding(top = 4.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    // SGMY_FURIGANA 日语汉字假名注音
                    var position by remember { mutableStateOf(FuriganaAnnotator.Position.ABOVE) }
                    var kanaMode by remember { mutableStateOf(FuriganaAnnotator.KanaMode.HIRAGANA) }
                    var sizePct by remember { mutableStateOf("55") }
                    val sizeValid = (InputParse.int(sizePct) ?: 0) in 25..100
                    var readingsText by remember(script.events, styleFilter, selectedOnly, kanaMode) {
                        mutableStateOf(
                            FuriganaAnnotator.buildReadingTemplate(
                                events = script.events,
                                selectedIds = if (selectedOnly) selectedIds else emptySet(),
                                styleFilter = styleFilter.ifBlank { null },
                                kanaMode = kanaMode,
                            ),
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(stringResource(R.string.dlg_cjk_furigana_hint), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = position == FuriganaAnnotator.Position.ABOVE,
                                onClick = { position = FuriganaAnnotator.Position.ABOVE },
                                label = { Text(stringResource(R.string.dlg_cjk_furigana_above)) },
                            )
                            FilterChip(
                                selected = position == FuriganaAnnotator.Position.BELOW,
                                onClick = { position = FuriganaAnnotator.Position.BELOW },
                                label = { Text(stringResource(R.string.dlg_cjk_furigana_below)) },
                            )
                            FilterChip(
                                selected = kanaMode == FuriganaAnnotator.KanaMode.HIRAGANA,
                                onClick = { kanaMode = FuriganaAnnotator.KanaMode.HIRAGANA },
                                label = { Text(stringResource(R.string.dlg_cjk_furigana_hiragana)) },
                            )
                            FilterChip(
                                selected = kanaMode == FuriganaAnnotator.KanaMode.KATAKANA,
                                onClick = { kanaMode = FuriganaAnnotator.KanaMode.KATAKANA },
                                label = { Text(stringResource(R.string.dlg_cjk_furigana_katakana)) },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = sizePct,
                                onValueChange = { sizePct = it },
                                label = { Text(stringResource(R.string.dlg_cjk_furigana_size)) },
                                singleLine = true,
                                isError = !sizeValid,
                                supportingText = if (!sizeValid) ({ Text(stringResource(R.string.input_invalid_int_range, 25, 100)) }) else null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                modifier = Modifier.width(120.dp),
                            )
                            Box(Modifier.weight(1f)) {
                                StyleFilterDropdown(styleNames, styleFilter, styleMenu, { styleMenu = it }) { styleFilter = it; styleMenu = false }
                            }
                        }
                        OutlinedTextField(
                            value = readingsText,
                            onValueChange = { readingsText = it },
                            label = { Text(stringResource(R.string.dlg_cjk_furigana_map)) },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            minLines = 6,
                            maxLines = 10,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                onApplyFurigana(
                                    readingsText,
                                    FuriganaAnnotator.Config(
                                        position = position,
                                        kanaMode = kanaMode,
                                        sizePercent = InputParse.int(sizePct) ?: 55,
                                        selectedIds = if (selectedOnly) selectedIds else emptySet(),
                                        styleFilter = styleFilter.ifBlank { null },
                                    ),
                                )
                                onDismiss()
                            },
                            enabled = sizeValid,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.dlg_cjk_furigana_apply)) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_done)) }
        },
    )
}

@Composable
fun SgmyTimingToolsDialog(
    initialTab: WorkspaceDialogType,
    selectedIds: Set<Long>,
    onSwitchDialog: (WorkspaceDialogType) -> Unit,
    onApplyStitch: (StitchTimings.Config) -> Int,
    onAnalyzeOverlaps: () -> StyleOverlapChecker.Report,
    onJumpToEvent: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.dlg_timing_title))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = initialTab == WorkspaceDialogType.SGMY_STITCH_TIMINGS,
                        onClick = { onSwitchDialog(WorkspaceDialogType.SGMY_STITCH_TIMINGS) },
                        label = { Text(stringResource(R.string.dlg_timing_tab_stitch)) },
                    )
                    FilterChip(
                        selected = initialTab == WorkspaceDialogType.SGMY_STYLE_OVERLAP,
                        onClick = { onSwitchDialog(WorkspaceDialogType.SGMY_STYLE_OVERLAP) },
                        label = { Text(stringResource(R.string.dlg_timing_tab_overlap)) },
                    )
                }
            }
        },
        text = {
            if (initialTab == WorkspaceDialogType.SGMY_STITCH_TIMINGS) {
                var anchor by remember { mutableStateOf(StitchTimings.Anchor.PREVIOUS_LINE_END) }
                var unitMode by remember { mutableStateOf(StitchTimings.UnitMode.TIME_MS) }
                var maxGapText by remember { mutableStateOf("250") }
                var selectedOnly by remember { mutableStateOf(selectedIds.isNotEmpty()) }
                val maxGapValid = (InputParse.long(maxGapText) ?: -1L) >= 0L
                val invalidNumberText = stringResource(R.string.input_invalid_number)

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.dlg_timing_stitch_desc), style = MaterialTheme.typography.bodySmall)
                    FilterChip(
                        selected = anchor == StitchTimings.Anchor.PREVIOUS_LINE_END,
                        onClick = { anchor = StitchTimings.Anchor.PREVIOUS_LINE_END },
                        label = { Text(stringResource(R.string.dlg_timing_anchor_prev)) },
                    )
                    FilterChip(
                        selected = anchor == StitchTimings.Anchor.NEXT_LINE_START,
                        onClick = { anchor = StitchTimings.Anchor.NEXT_LINE_START },
                        label = { Text(stringResource(R.string.dlg_timing_anchor_next)) },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = unitMode == StitchTimings.UnitMode.TIME_MS,
                            onClick = { unitMode = StitchTimings.UnitMode.TIME_MS },
                            label = { Text(stringResource(R.string.dlg_timing_unit_ms)) },
                        )
                        FilterChip(
                            selected = unitMode == StitchTimings.UnitMode.FRAMES,
                            onClick = { unitMode = StitchTimings.UnitMode.FRAMES },
                            label = { Text(stringResource(R.string.dlg_timing_unit_frames)) },
                        )
                    }
                    OutlinedTextField(
                        value = maxGapText,
                        onValueChange = { maxGapText = it },
                        label = { Text(stringResource(R.string.dlg_timing_max_gap)) },
                        singleLine = true,
                        isError = !maxGapValid,
                        supportingText = if (!maxGapValid) ({ Text(invalidNumberText) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (selectedIds.isNotEmpty()) {
                        SgmyCheckRow(stringResource(R.string.dlg_timing_selected_only, selectedIds.size), selectedOnly) { selectedOnly = it }
                    }
                    Button(
                        onClick = {
                            onApplyStitch(
                                StitchTimings.Config(
                                    anchor = anchor,
                                    unitMode = unitMode,
                                    maxGapMs = InputParse.long(maxGapText) ?: 250L,
                                    selectedIds = if (selectedOnly) selectedIds else emptySet(),
                                ),
                            )
                            onDismiss()
                        },
                        enabled = maxGapValid,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.dlg_timing_run)) }
                }
            } else {
                val report = remember { onAnalyzeOverlaps() }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!report.hasAnyIssue) {
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                            Text(stringResource(R.string.dlg_timing_overlap_ok), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                            items(report.styles, key = { it.styleName }) { st ->
                                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                    Text(
                                        stringResource(R.string.dlg_timing_overlap_style, st.styleName, st.totalLines),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (st.hasIssues) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        stringResource(R.string.dlg_timing_overlap_stats, st.exactSameTimePairs, st.sameStartPairs, st.sameEndPairs, st.crossingOverlapPairs),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                    st.crossingExamples.forEach { pair ->
                                        TextButton(
                                            onClick = {
                                                onJumpToEvent(pair.firstEventId)
                                                onDismiss()
                                            },
                                        ) {
                                            Text(stringResource(R.string.dlg_timing_overlap_locate, pair.firstRowNumber, pair.secondRowNumber))
                                        }
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_close)) } },
    )
}

private enum class SgmyAiWorkstationMode {
    GRAMMAR_ANALYSIS,
    TRANSLATE_LINE,
    POLISH_SUBTITLE,
    BATCH_TRANSLATE,
    BATCH_REVIEW,
    WHISPER_ASR,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SgmyAiAnalysisSheet(
    activeEvent: AssEvent?,
    allEvents: List<AssEvent>,
    settings: UserSettings,
    viewModel: WorkspaceViewModel,
    onDismiss: () -> Unit,
    selectedIds: Set<Long> = emptySet(),
    onApplyEvents: ((List<AssEvent>) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val vmUiState by viewModel.uiState.collectAsStateWithLifecycle()
    val effectiveSelectedIds = remember(selectedIds, vmUiState) {
        if (selectedIds.isNotEmpty()) selectedIds
        else (vmUiState as? WorkspaceUiState.Ready)?.selectedIds.orEmpty()
    }

    val requestFailedText = stringResource(R.string.dlg_ai_request_failed)
    val noApiKeyText = stringResource(R.string.dlg_ai_err_no_api_key)
    val emptyLineText = stringResource(R.string.dlg_ai_err_empty_line)
    val emptyResponseText = stringResource(R.string.dlg_ai_err_empty_response)
    val writtenBackText = stringResource(R.string.dlg_ai_written_back)
    val appliedBannerText = stringResource(R.string.sgmy_p_ai_applied_banner)
    val cancelledText = stringResource(R.string.sgmy_p_ai_cancelled)
    val whisperTooLargeText = stringResource(R.string.sgmy_p_ai_whisper_too_large)
    val whisperReadErrText = stringResource(R.string.sgmy_p_ai_whisper_read_err)

    var workstationMode by remember { mutableStateOf(SgmyAiWorkstationMode.GRAMMAR_ANALYSIS) }
    var showConfig by remember {
        mutableStateOf(viewModel.aiService.sessionApiKey.isBlank() && !AiAnalysisService.isLocalEndpoint(settings.aiBaseUrl))
    }
    var providerIdx by remember { mutableIntStateOf(settings.aiProviderIndex) }
    var providerMenu by remember { mutableStateOf(false) }
    var baseUrl by remember { mutableStateOf(settings.aiBaseUrl) }
    var model by remember { mutableStateOf(settings.aiModel) }
    var apiKey by remember { mutableStateOf(viewModel.aiService.sessionApiKey) }
    var targetLang by remember { mutableStateOf(settings.aiTargetLang) }
    var temperature by remember { mutableFloatStateOf(settings.aiTemperature) }

    // Fetch Models 状态
    var fetchingModels by remember { mutableStateOf(false) }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelDropdownOpen by remember { mutableStateOf(false) }

    // 单句任务状态
    var singleLoading by remember { mutableStateOf(false) }
    var outputText by remember(activeEvent?.id) { mutableStateOf("") }
    var errorText by remember(activeEvent?.id) { mutableStateOf<String?>(null) }
    val currentActiveEventId by rememberUpdatedState(activeEvent?.id)

    // 多行批量翻译 / 校对共享范围与进度状态
    var batchSelectedOnly by remember(effectiveSelectedIds.isNotEmpty()) {
        mutableStateOf(effectiveSelectedIds.isNotEmpty())
    }
    var batchRunning by remember { mutableStateOf(false) }
    var batchDone by remember { mutableIntStateOf(0) }
    var batchTotal by remember { mutableIntStateOf(0) }
    var activeBatchJob by remember { mutableStateOf<Job?>(null) }
    val cancelFlag = remember { AtomicBoolean(false) }

    DisposableEffect(Unit) {
        onDispose {
            cancelFlag.set(true)
            activeBatchJob?.cancel()
        }
    }

    // 多行批量翻译配置与结果
    var batchSourceLang by remember { mutableStateOf("Auto-detect") }
    var batchGlossary by remember { mutableStateOf("") }
    var batchInstructions by remember { mutableStateOf("") }
    var batchPreserveTags by remember { mutableStateOf(true) }
    var batchMergeMode by remember { mutableStateOf(AiAnalysisService.BatchMergeMode.REPLACE) }
    var batchTranslateResult by remember { mutableStateOf<AiAnalysisService.BatchTranslateResult?>(null) }

    // 多行智能校对结果与勾选集合
    var reviewInstructions by remember { mutableStateOf("") }
    var reviewExecuted by remember { mutableStateOf(false) }
    var reviewIssues by remember { mutableStateOf<List<AiAnalysisService.AiReviewIssue>>(emptyList()) }
    var checkedReviewIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    // Whisper 语音打轴状态
    var whisperFileName by remember { mutableStateOf("") }
    var whisperAudioBytes by remember { mutableStateOf<ByteArray?>(null) }
    var whisperModel by remember { mutableStateOf("whisper-1") }
    var whisperLang by remember { mutableStateOf("") }
    var whisperPrompt by remember { mutableStateOf("") }
    var whisperOffsetText by remember { mutableStateOf("0") }
    var whisperWordKaraoke by remember { mutableStateOf(true) }
    var whisperLoading by remember { mutableStateOf(false) }
    var whisperEvents by remember { mutableStateOf<List<AssEvent>>(emptyList()) }

    val pickWhisperAudioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            errorText = null
            scope.launch {
                val loaded = runCatching {
                    withContext(Dispatchers.IO) {
                        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "audio.wav"
                        var declaredSize = -1L
                        context.contentResolver.query(
                            uri,
                            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                            null,
                            null,
                            null,
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                                    displayName = cursor.getString(nameIdx).ifBlank { displayName }
                                }
                                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                                    declaredSize = cursor.getLong(sizeIdx)
                                }
                            }
                        }
                        if (declaredSize > MAX_WHISPER_AUDIO_BYTES) {
                            throw IllegalStateException("TOO_LARGE")
                        }
                        val input = context.contentResolver.openInputStream(uri)
                            ?: throw IllegalStateException("READ_ERROR")
                        val bytes = input.use { stream ->
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(16 * 1024)
                            var totalRead = 0
                            while (true) {
                                val n = stream.read(buf)
                                if (n < 0) break
                                totalRead += n
                                if (totalRead > MAX_WHISPER_AUDIO_BYTES) {
                                    throw IllegalStateException("TOO_LARGE")
                                }
                                out.write(buf, 0, n)
                            }
                            out.toByteArray()
                        }
                        displayName to bytes
                    }
                }
                loaded.onSuccess { (name, bytes) ->
                    whisperFileName = name
                    whisperAudioBytes = bytes
                    whisperEvents = emptyList()
                }.onFailure { err ->
                    whisperAudioBytes = null
                    errorText = if (err.message == "TOO_LARGE") whisperTooLargeText else whisperReadErrText
                }
            }
        }
    }

    fun formatAiError(t: Throwable): String {
        if (t is CancellationException || cancelFlag.get()) return cancelledText
        return when ((t as? AiAnalysisService.AiTaskException)?.kind) {
            AiAnalysisService.ErrorKind.NO_API_KEY -> noApiKeyText
            AiAnalysisService.ErrorKind.EMPTY_INPUT -> emptyLineText
            AiAnalysisService.ErrorKind.EMPTY_RESPONSE -> emptyResponseText
            null -> t.message ?: requestFailedText
        }
    }

    fun buildEffectiveSettings(): UserSettings = settings.copy(
        aiProviderIndex = providerIdx,
        aiBaseUrl = baseUrl,
        aiModel = model,
        aiTargetLang = targetLang,
        aiTemperature = temperature,
    )

    fun applyEventsToWorkspace(newEvents: List<AssEvent>, isAppendWhisper: Boolean = false) {
        if (onApplyEvents != null) {
            onApplyEvents(newEvents)
            viewModel.postBanner(appliedBannerText)
            return
        }
        if (!isAppendWhisper && newEvents.size == allEvents.size &&
            newEvents.indices.all { newEvents[it].id == allEvents[it].id }
        ) {
            val updates = buildMap {
                for (i in newEvents.indices) {
                    if (newEvents[i].text != allEvents[i].text) {
                        put(newEvents[i].id, newEvents[i].text)
                    }
                }
            }
            viewModel.updateEventsTextBatch(updates)
        } else if (isAppendWhisper) {
            val appended = newEvents.drop(allEvents.size)
            val assLines = appended.joinToString("\n") { it.toLine(msPrecision = true) }
            if (assLines.isNotBlank()) viewModel.pasteAssOrTextLines(assLines)
        } else {
            val assLines = newEvents.joinToString("\n") { it.toLine(msPrecision = true) }
            viewModel.selectAll()
            viewModel.deleteTargetLines()
            if (assLines.isNotBlank()) viewModel.pasteAssOrTextLines(assLines)
        }
        viewModel.postBanner(appliedBannerText)
    }

    val contextNeighbors = remember(activeEvent?.id, allEvents) {
        if (activeEvent == null) emptyList()
        else {
            val idx = allEvents.indexOfFirst { it.id == activeEvent.id }
            if (idx < 0) emptyList()
            else ((idx - 2).coerceAtLeast(0)..(idx + 2).coerceAtMost(allEvents.lastIndex))
                .filter { it != idx }
                .map { allEvents[it].strippedText }
                .filter { it.isNotBlank() }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.sgmy_p_ai_workstation_title), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { showConfig = !showConfig }) {
                    Text(if (showConfig) stringResource(R.string.dlg_ai_hide_config) else stringResource(R.string.dlg_ai_show_config))
                }
            }

            if (showConfig) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.small) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box {
                            OutlinedButton(onClick = { providerMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                val pName = AiAnalysisService.PRESETS.getOrNull(providerIdx)?.let {
                                    stringResource(aiProviderPresetLabelRes(providerIdx))
                                } ?: stringResource(R.string.dlg_ai_provider_custom)
                                Text(stringResource(R.string.dlg_ai_provider_preset, pName))
                            }
                            DropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false }) {
                                AiAnalysisService.PRESETS.forEachIndexed { idx, preset ->
                                    DropdownMenuItem(
                                        text = { Text("${stringResource(aiProviderPresetLabelRes(idx))} (${preset.defaultModel})") },
                                        onClick = {
                                            providerIdx = idx
                                            baseUrl = preset.baseUrl
                                            model = preset.defaultModel
                                            providerMenu = false
                                        },
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            label = { Text(stringResource(R.string.dlg_ai_base_url)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                OutlinedTextField(
                                    value = model,
                                    onValueChange = { model = it },
                                    label = { Text(stringResource(R.string.dlg_ai_model)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                DropdownMenu(expanded = modelDropdownOpen, onDismissRequest = { modelDropdownOpen = false }) {
                                    fetchedModels.forEach { mId ->
                                        DropdownMenuItem(
                                            text = { Text(mId, fontFamily = FontFamily.Monospace) },
                                            onClick = {
                                                model = mId
                                                modelDropdownOpen = false
                                            },
                                        )
                                    }
                                }
                            }
                            OutlinedButton(
                                enabled = !fetchingModels,
                                onClick = {
                                    viewModel.aiService.sessionApiKey = apiKey.trim()
                                    fetchingModels = true
                                    errorText = null
                                    scope.launch {
                                        val res = viewModel.aiService.fetchModels(
                                            settings = buildEffectiveSettings(),
                                            overrideApiKey = apiKey,
                                        )
                                        fetchingModels = false
                                        res.onSuccess { list ->
                                            fetchedModels = list
                                            if (list.isNotEmpty()) modelDropdownOpen = true
                                        }.onFailure { t ->
                                            errorText = formatAiError(t)
                                        }
                                    }
                                },
                            ) {
                                if (fetchingModels) {
                                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(
                                    stringResource(
                                        if (fetchingModels) R.string.sgmy_p_ai_fetching_models else R.string.sgmy_p_ai_fetch_models,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }

                        if (fetchedModels.isNotEmpty()) {
                            Text(
                                stringResource(R.string.sgmy_p_ai_models_loaded, fetchedModels.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                fetchedModels.forEach { mId ->
                                    FilterChip(
                                        selected = model == mId,
                                        onClick = { model = mId },
                                        label = { Text(mId, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)) },
                                    )
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = targetLang,
                                onValueChange = { targetLang = it },
                                label = { Text(stringResource(R.string.dlg_ai_target_lang)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
                                modifier = Modifier.weight(1f),
                            )
                        }

                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text(stringResource(R.string.dlg_ai_api_key)) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Button(
                            onClick = {
                                viewModel.saveAiSettings(
                                    enabled = settings.aiEnabled,
                                    providerIndex = providerIdx,
                                    baseUrl = baseUrl,
                                    model = model,
                                    apiKey = apiKey,
                                    targetLang = targetLang,
                                    temperature = temperature,
                                    maxTokens = settings.aiMaxTokens,
                                    thinking = settings.aiThinking,
                                    cacheSession = settings.aiCacheSession,
                                )
                                showConfig = false
                            },
                            modifier = Modifier.align(Alignment.End),
                        ) { Text(stringResource(R.string.dlg_ai_save_config)) }
                    }
                }
            }

            // 6 大工作站模式切换栏（保留原 3 个单句模式 + 新增批量翻译 / 批量校对 / Whisper 语音打轴）
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = workstationMode == SgmyAiWorkstationMode.GRAMMAR_ANALYSIS,
                    onClick = { workstationMode = SgmyAiWorkstationMode.GRAMMAR_ANALYSIS; errorText = null },
                    label = { Text(stringResource(R.string.dlg_ai_mode_grammar)) },
                )
                FilterChip(
                    selected = workstationMode == SgmyAiWorkstationMode.TRANSLATE_LINE,
                    onClick = { workstationMode = SgmyAiWorkstationMode.TRANSLATE_LINE; errorText = null },
                    label = { Text(stringResource(R.string.dlg_ai_mode_translate)) },
                )
                FilterChip(
                    selected = workstationMode == SgmyAiWorkstationMode.POLISH_SUBTITLE,
                    onClick = { workstationMode = SgmyAiWorkstationMode.POLISH_SUBTITLE; errorText = null },
                    label = { Text(stringResource(R.string.dlg_ai_mode_polish)) },
                )
                FilterChip(
                    selected = workstationMode == SgmyAiWorkstationMode.BATCH_TRANSLATE,
                    onClick = { workstationMode = SgmyAiWorkstationMode.BATCH_TRANSLATE; errorText = null },
                    label = { Text(stringResource(R.string.sgmy_p_ai_tab_batch_trans)) },
                )
                FilterChip(
                    selected = workstationMode == SgmyAiWorkstationMode.BATCH_REVIEW,
                    onClick = { workstationMode = SgmyAiWorkstationMode.BATCH_REVIEW; errorText = null },
                    label = { Text(stringResource(R.string.sgmy_p_ai_tab_batch_review)) },
                )
                FilterChip(
                    selected = workstationMode == SgmyAiWorkstationMode.WHISPER_ASR,
                    onClick = { workstationMode = SgmyAiWorkstationMode.WHISPER_ASR; errorText = null },
                    label = { Text(stringResource(R.string.sgmy_p_ai_tab_whisper)) },
                )
            }

            when (workstationMode) {
                SgmyAiWorkstationMode.GRAMMAR_ANALYSIS,
                SgmyAiWorkstationMode.TRANSLATE_LINE,
                SgmyAiWorkstationMode.POLISH_SUBTITLE,
                -> {
                    val singleTaskMode = when (workstationMode) {
                        SgmyAiWorkstationMode.GRAMMAR_ANALYSIS -> AiAnalysisService.TaskMode.GRAMMAR_ANALYSIS
                        SgmyAiWorkstationMode.TRANSLATE_LINE -> AiAnalysisService.TaskMode.TRANSLATE_LINE
                        else -> AiAnalysisService.TaskMode.POLISH_SUBTITLE
                    }

                    Text(
                        stringResource(R.string.dlg_ai_current_line, activeEvent?.text ?: stringResource(R.string.dlg_ai_no_line_selected)),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !singleLoading && activeEvent != null,
                            onClick = {
                                val ev = activeEvent ?: return@Button
                                viewModel.aiService.sessionApiKey = apiKey.trim()
                                singleLoading = true
                                errorText = null
                                scope.launch {
                                    val res = viewModel.aiService.runTask(
                                        subtitleText = ev.text,
                                        contextLines = contextNeighbors,
                                        mode = singleTaskMode,
                                        settings = buildEffectiveSettings(),
                                        overrideApiKey = apiKey,
                                    )
                                    singleLoading = false
                                    if (currentActiveEventId == ev.id) {
                                        res.onSuccess { outputText = it }
                                            .onFailure { t -> errorText = formatAiError(t) }
                                    }
                                }
                            },
                        ) {
                            if (singleLoading) {
                                CircularProgressIndicator(Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (singleLoading) stringResource(R.string.dlg_ai_loading) else stringResource(R.string.dlg_ai_start))
                        }

                        val canWriteBack = singleTaskMode != AiAnalysisService.TaskMode.GRAMMAR_ANALYSIS
                        if (canWriteBack && outputText.isNotBlank() && activeEvent != null) {
                            OutlinedButton(
                                onClick = {
                                    val sanitized = outputText.trim().replace("\r\n", "\n").replace("\r", "\n").replace("\n", "\\N")
                                    viewModel.updateEventText(activeEvent.id, sanitized)
                                    viewModel.postBanner(writtenBackText)
                                },
                            ) { Text(stringResource(R.string.dlg_ai_write_back)) }
                        }
                    }

                    if (outputText.isNotBlank()) {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small) {
                            Text(
                                outputText,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                            )
                        }
                    }
                }

                SgmyAiWorkstationMode.BATCH_TRANSLATE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (effectiveSelectedIds.isNotEmpty()) {
                            FilterChip(
                                selected = batchSelectedOnly,
                                onClick = { batchSelectedOnly = true },
                                label = { Text(stringResource(R.string.sgmy_p_ai_scope_selected, effectiveSelectedIds.size)) },
                            )
                        }
                        FilterChip(
                            selected = !batchSelectedOnly || effectiveSelectedIds.isEmpty(),
                            onClick = { batchSelectedOnly = false },
                            label = { Text(stringResource(R.string.sgmy_p_ai_scope_all, allEvents.size)) },
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = batchSourceLang,
                            onValueChange = { batchSourceLang = it },
                            label = { Text(stringResource(R.string.sgmy_p_ai_source_lang)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = targetLang,
                            onValueChange = { targetLang = it },
                            label = { Text(stringResource(R.string.dlg_ai_target_lang)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    OutlinedTextField(
                        value = batchGlossary,
                        onValueChange = { batchGlossary = it },
                        label = { Text(stringResource(R.string.sgmy_p_ai_glossary)) },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = batchInstructions,
                        onValueChange = { batchInstructions = it },
                        label = { Text(stringResource(R.string.sgmy_p_ai_instructions)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = batchMergeMode == AiAnalysisService.BatchMergeMode.REPLACE,
                            onClick = { batchMergeMode = AiAnalysisService.BatchMergeMode.REPLACE },
                            label = { Text(stringResource(R.string.sgmy_p_ai_merge_replace)) },
                        )
                        FilterChip(
                            selected = batchMergeMode == AiAnalysisService.BatchMergeMode.BILINGUAL_BOTTOM,
                            onClick = { batchMergeMode = AiAnalysisService.BatchMergeMode.BILINGUAL_BOTTOM },
                            label = { Text(stringResource(R.string.sgmy_p_ai_merge_bi_bottom)) },
                        )
                        FilterChip(
                            selected = batchMergeMode == AiAnalysisService.BatchMergeMode.BILINGUAL_TOP,
                            onClick = { batchMergeMode = AiAnalysisService.BatchMergeMode.BILINGUAL_TOP },
                            label = { Text(stringResource(R.string.sgmy_p_ai_merge_bi_top)) },
                        )
                        FilterChip(
                            selected = batchMergeMode == AiAnalysisService.BatchMergeMode.DUPLICATE_TRACK,
                            onClick = { batchMergeMode = AiAnalysisService.BatchMergeMode.DUPLICATE_TRACK },
                            label = { Text(stringResource(R.string.sgmy_p_ai_merge_dup_track)) },
                        )
                    }

                    SgmyCheckRow(stringResource(R.string.sgmy_p_ai_preserve_tags), batchPreserveTags) { batchPreserveTags = it }

                    if (batchRunning) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(
                                progress = {
                                    if (batchTotal > 0) (batchDone.toFloat() / batchTotal.toFloat()).coerceIn(0f, 1f) else 0f
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                stringResource(R.string.sgmy_p_ai_progress, batchDone, batchTotal),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !batchRunning && allEvents.isNotEmpty(),
                            onClick = {
                                viewModel.aiService.sessionApiKey = apiKey.trim()
                                errorText = null
                                batchTranslateResult = null
                                cancelFlag.set(false)
                                batchDone = 0
                                batchTotal = 0
                                batchRunning = true
                                val scopeIds = if (batchSelectedOnly && effectiveSelectedIds.isNotEmpty()) effectiveSelectedIds else emptySet()
                                activeBatchJob = scope.launch {
                                    val res = viewModel.aiService.translateBatch(
                                        events = allEvents,
                                        settings = buildEffectiveSettings(),
                                        options = AiAnalysisService.BatchTranslateOptions(
                                            sourceLang = batchSourceLang.ifBlank { "Auto-detect" },
                                            targetLang = targetLang,
                                            glossary = batchGlossary,
                                            instructions = batchInstructions,
                                            mergeMode = batchMergeMode,
                                            selectedIds = scopeIds,
                                            preserveAssTags = batchPreserveTags,
                                        ),
                                        overrideApiKey = apiKey,
                                        onProgress = { d, tot ->
                                            scope.launch {
                                                batchDone = d
                                                batchTotal = tot
                                            }
                                        },
                                        isCancelled = { cancelFlag.get() },
                                    )
                                    batchRunning = false
                                    res.onSuccess { r -> batchTranslateResult = r }
                                        .onFailure { t -> errorText = formatAiError(t) }
                                }
                            },
                        ) {
                            Text(stringResource(R.string.sgmy_p_ai_run_batch_trans))
                        }

                        if (batchRunning) {
                            OutlinedButton(
                                onClick = {
                                    cancelFlag.set(true)
                                    activeBatchJob?.cancel()
                                    batchRunning = false
                                    errorText = cancelledText
                                },
                            ) {
                                Text(stringResource(R.string.sgmy_p_ai_cancel))
                            }
                        }
                    }

                    batchTranslateResult?.let { res ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    stringResource(R.string.sgmy_p_ai_batch_trans_done, res.translatedCount, res.skippedCount),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                res.events.filter { !it.comment && it.strippedText.isNotBlank() }.take(4).forEachIndexed { i, ev ->
                                    Text(
                                        "#${i + 1}  ${ev.text}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        maxLines = 2,
                                    )
                                }
                                Button(
                                    onClick = {
                                        applyEventsToWorkspace(res.events)
                                        batchTranslateResult = null
                                    },
                                    enabled = res.translatedCount > 0,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(stringResource(R.string.sgmy_p_ai_apply_to_script))
                                }
                            }
                        }
                    }
                }

                SgmyAiWorkstationMode.BATCH_REVIEW -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (effectiveSelectedIds.isNotEmpty()) {
                            FilterChip(
                                selected = batchSelectedOnly,
                                onClick = { batchSelectedOnly = true },
                                label = { Text(stringResource(R.string.sgmy_p_ai_scope_selected, effectiveSelectedIds.size)) },
                            )
                        }
                        FilterChip(
                            selected = !batchSelectedOnly || effectiveSelectedIds.isEmpty(),
                            onClick = { batchSelectedOnly = false },
                            label = { Text(stringResource(R.string.sgmy_p_ai_scope_all, allEvents.size)) },
                        )
                    }

                    OutlinedTextField(
                        value = reviewInstructions,
                        onValueChange = { reviewInstructions = it },
                        label = { Text(stringResource(R.string.sgmy_p_ai_instructions)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (batchRunning) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(
                                progress = {
                                    if (batchTotal > 0) (batchDone.toFloat() / batchTotal.toFloat()).coerceIn(0f, 1f) else 0f
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                stringResource(R.string.sgmy_p_ai_progress, batchDone, batchTotal),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !batchRunning && allEvents.isNotEmpty(),
                            onClick = {
                                viewModel.aiService.sessionApiKey = apiKey.trim()
                                errorText = null
                                reviewExecuted = false
                                reviewIssues = emptyList()
                                checkedReviewIds = emptySet()
                                cancelFlag.set(false)
                                batchDone = 0
                                batchTotal = 0
                                batchRunning = true
                                val scopeIds = if (batchSelectedOnly && effectiveSelectedIds.isNotEmpty()) effectiveSelectedIds else emptySet()
                                activeBatchJob = scope.launch {
                                    val res = viewModel.aiService.reviewBatch(
                                        events = allEvents,
                                        settings = buildEffectiveSettings(),
                                        options = AiAnalysisService.BatchReviewOptions(
                                            language = targetLang,
                                            instructions = reviewInstructions,
                                            selectedIds = scopeIds,
                                        ),
                                        overrideApiKey = apiKey,
                                        onProgress = { d, tot ->
                                            scope.launch {
                                                batchDone = d
                                                batchTotal = tot
                                            }
                                        },
                                        isCancelled = { cancelFlag.get() },
                                    )
                                    batchRunning = false
                                    res.onSuccess { list ->
                                        reviewExecuted = true
                                        reviewIssues = list
                                        checkedReviewIds = list.map { it.eventId }.toSet()
                                    }.onFailure { t ->
                                        errorText = formatAiError(t)
                                    }
                                }
                            },
                        ) {
                            Text(stringResource(R.string.sgmy_p_ai_run_batch_review))
                        }

                        if (batchRunning) {
                            OutlinedButton(
                                onClick = {
                                    cancelFlag.set(true)
                                    activeBatchJob?.cancel()
                                    batchRunning = false
                                    errorText = cancelledText
                                },
                            ) {
                                Text(stringResource(R.string.sgmy_p_ai_cancel))
                            }
                        }
                    }

                    if (reviewExecuted && reviewIssues.isEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                stringResource(R.string.sgmy_p_ai_review_no_issues),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    } else if (reviewIssues.isNotEmpty()) {
                        Text(
                            stringResource(R.string.sgmy_p_ai_review_found, reviewIssues.size, checkedReviewIds.size),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = checkedReviewIds.isNotEmpty(),
                                onClick = {
                                    val accepted = reviewIssues.filter { it.eventId in checkedReviewIds }
                                    val updated = viewModel.aiService.applyReviewIssues(allEvents, accepted)
                                    applyEventsToWorkspace(updated)
                                    reviewIssues = reviewIssues.filterNot { it.eventId in checkedReviewIds }
                                    checkedReviewIds = emptySet()
                                },
                            ) {
                                Text(stringResource(R.string.sgmy_p_ai_review_apply_selected, checkedReviewIds.size))
                            }
                            OutlinedButton(
                                onClick = {
                                    val updated = viewModel.aiService.applyReviewIssues(allEvents, reviewIssues)
                                    applyEventsToWorkspace(updated)
                                    reviewIssues = emptyList()
                                    checkedReviewIds = emptySet()
                                },
                            ) {
                                Text(stringResource(R.string.sgmy_p_ai_review_apply_all, reviewIssues.size))
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            reviewIssues.forEach { issue ->
                                val isChecked = issue.eventId in checkedReviewIds
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            checkedReviewIds = if (isChecked) checkedReviewIds - issue.eventId else checkedReviewIds + issue.eventId
                                        },
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(
                                                checked = isChecked,
                                                onCheckedChange = { checked ->
                                                    checkedReviewIds = if (checked) checkedReviewIds + issue.eventId else checkedReviewIds - issue.eventId
                                                },
                                            )
                                            Text(
                                                stringResource(R.string.sgmy_p_ai_review_row, issue.rowNumber),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                        Text(
                                            stringResource(R.string.sgmy_p_ai_review_orig, issue.originalText),
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                        Text(
                                            stringResource(R.string.sgmy_p_ai_review_sugg, issue.suggestedText),
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        if (issue.reason.isNotBlank()) {
                                            Text(
                                                issue.reason,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SgmyAiWorkstationMode.WHISPER_ASR -> {
                    val offsetMsVal = InputParse.long(whisperOffsetText)
                    val offsetValid = offsetMsVal != null
                    val invalidNumberText = stringResource(R.string.input_invalid_number)

                    OutlinedButton(
                        onClick = {
                            pickWhisperAudioLauncher.launch(
                                arrayOf("audio/*", "audio/mpeg", "audio/wav", "audio/mp4", "audio/aac", "audio/flac", "audio/ogg", "*/*"),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.sgmy_p_ai_whisper_pick))
                    }

                    whisperAudioBytes?.let { bytes ->
                        Text(
                            stringResource(R.string.sgmy_p_ai_whisper_file_info, whisperFileName, (bytes.size / 1024).coerceAtLeast(1)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = whisperModel,
                            onValueChange = { whisperModel = it },
                            label = { Text(stringResource(R.string.sgmy_p_ai_whisper_model)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = whisperLang,
                            onValueChange = { whisperLang = it },
                            label = { Text(stringResource(R.string.sgmy_p_ai_whisper_lang)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = whisperPrompt,
                            onValueChange = { whisperPrompt = it },
                            label = { Text(stringResource(R.string.sgmy_p_ai_whisper_prompt)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = whisperOffsetText,
                            onValueChange = { whisperOffsetText = it },
                            label = { Text(stringResource(R.string.sgmy_p_ai_whisper_offset)) },
                            singleLine = true,
                            isError = !offsetValid,
                            supportingText = if (!offsetValid) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                            modifier = Modifier.width(128.dp),
                        )
                    }

                    SgmyCheckRow(stringResource(R.string.sgmy_p_ai_whisper_karaoke), whisperWordKaraoke) { whisperWordKaraoke = it }

                    Button(
                        enabled = !whisperLoading && whisperAudioBytes != null && offsetValid,
                        onClick = {
                            val payload = whisperAudioBytes ?: return@Button
                            viewModel.aiService.sessionApiKey = apiKey.trim()
                            whisperLoading = true
                            errorText = null
                            whisperEvents = emptyList()
                            scope.launch {
                                val defaultStyle = activeEvent?.style ?: allEvents.firstOrNull()?.style ?: "Default"
                                val res = viewModel.aiService.transcribeAudioWhisper(
                                    audioBytes = payload,
                                    settings = buildEffectiveSettings(),
                                    options = AiAnalysisService.WhisperTranscribeOptions(
                                        model = whisperModel.ifBlank { "whisper-1" },
                                        fileName = whisperFileName.ifBlank { "audio.wav" },
                                        language = whisperLang,
                                        prompt = whisperPrompt,
                                        wordKaraoke = whisperWordKaraoke,
                                        timeOffsetMs = offsetMsVal ?: 0L,
                                        style = defaultStyle,
                                    ),
                                    overrideApiKey = apiKey,
                                )
                                whisperLoading = false
                                res.onSuccess { generated -> whisperEvents = generated }
                                    .onFailure { t -> errorText = formatAiError(t) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (whisperLoading) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(if (whisperLoading) stringResource(R.string.dlg_ai_loading) else stringResource(R.string.sgmy_p_ai_whisper_run))
                    }

                    if (whisperEvents.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    stringResource(R.string.sgmy_p_ai_whisper_done, whisperEvents.size),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                whisperEvents.take(5).forEach { ev ->
                                    Text(
                                        "[${ev.start.toAssString(false)}–${ev.end.toAssString(false)}] ${ev.text}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        maxLines = 2,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = {
                                            var nextId = (allEvents.maxOfOrNull { it.id } ?: 0L) + 1L
                                            val appended = whisperEvents.mapIndexed { idx, ev ->
                                                ev.copy(id = nextId++, row = allEvents.size + idx)
                                            }
                                            applyEventsToWorkspace(allEvents + appended, isAppendWhisper = true)
                                            whisperEvents = emptyList()
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(stringResource(R.string.sgmy_p_ai_whisper_append))
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val replaced = whisperEvents.mapIndexed { idx, ev ->
                                                ev.copy(id = (idx + 1).toLong(), row = idx)
                                            }
                                            applyEventsToWorkspace(replaced, isAppendWhisper = false)
                                            whisperEvents = emptyList()
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(stringResource(R.string.sgmy_p_ai_whisper_replace))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            errorText?.let { err ->
                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private enum class SgmyLyricsTab {
    TIMING_DIAGNOSTICS,
    TRANSLATION_MAPPER,
    SPLIT_BILINGUAL,
    LINEAR_DRIFT,
    KARAOKE_TO_LINE,
    CLEAN_LYRICS,
}

/**
 * SGMY LRC / TTML 歌词与双语工作台（完整覆盖 [LrcTtmlWorkbench] 全部 6 大工具）：
 * 1. 时间戳重复/倒退/零负时长诊断 & LRC 括号语法修复
 * 2. 无时间轴多行译文智能套轴（自动跳过制作人署名与 `[Verse]`/`[Chorus]`/`【副歌】` 段落头并实时预览配对行数）
 * 3. 单行双语拆分为同时间戳双行
 * 4. 线性时间轴漂移变换 `t' = a·t + b`
 * 5. 逐字卡拉OK（`{\k/\kf/\ko/\K/\kt}` & `<mm:ss.xx>`）降级为整句歌词轴
 * 6. 歌词制作人署名、段落标记与空白行清理
 */
@Composable
fun SgmyLyricsWorkbenchDialog(
    events: List<AssEvent>,
    selectedIds: Set<Long>,
    onApplyEvents: (List<AssEvent>) -> Unit,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var tab by remember { mutableStateOf(SgmyLyricsTab.TIMING_DIAGNOSTICS) }
    var selectedOnly by remember(selectedIds.isNotEmpty()) { mutableStateOf(selectedIds.isNotEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.sgmy_p_lrc_title))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = tab == SgmyLyricsTab.TIMING_DIAGNOSTICS,
                        onClick = { tab = SgmyLyricsTab.TIMING_DIAGNOSTICS },
                        label = { Text(stringResource(R.string.sgmy_p_lrc_tab_diag)) },
                    )
                    FilterChip(
                        selected = tab == SgmyLyricsTab.TRANSLATION_MAPPER,
                        onClick = { tab = SgmyLyricsTab.TRANSLATION_MAPPER },
                        label = { Text(stringResource(R.string.sgmy_p_lrc_tab_mapper)) },
                    )
                    FilterChip(
                        selected = tab == SgmyLyricsTab.SPLIT_BILINGUAL,
                        onClick = { tab = SgmyLyricsTab.SPLIT_BILINGUAL },
                        label = { Text(stringResource(R.string.sgmy_p_lrc_tab_split)) },
                    )
                    FilterChip(
                        selected = tab == SgmyLyricsTab.LINEAR_DRIFT,
                        onClick = { tab = SgmyLyricsTab.LINEAR_DRIFT },
                        label = { Text(stringResource(R.string.sgmy_p_lrc_tab_drift)) },
                    )
                    FilterChip(
                        selected = tab == SgmyLyricsTab.KARAOKE_TO_LINE,
                        onClick = { tab = SgmyLyricsTab.KARAOKE_TO_LINE },
                        label = { Text(stringResource(R.string.sgmy_p_lrc_tab_kara_strip)) },
                    )
                    FilterChip(
                        selected = tab == SgmyLyricsTab.CLEAN_LYRICS,
                        onClick = { tab = SgmyLyricsTab.CLEAN_LYRICS },
                        label = { Text(stringResource(R.string.sgmy_p_lrc_tab_clean)) },
                    )
                }
            }
        },
        text = {
            when (tab) {
                SgmyLyricsTab.TIMING_DIAGNOSTICS -> {
                    val scriptIssues = remember(events) { LrcTtmlWorkbench.scanTimingIssues(events) }
                    var lrcRepairText by remember { mutableStateOf("") }
                    var repairStats by remember { mutableStateOf<Pair<Int, Int>?>(null) }

                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (scriptIssues.isEmpty()) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    stringResource(R.string.sgmy_p_lrc_diag_ok, events.size),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        } else {
                            Text(
                                stringResource(R.string.sgmy_p_lrc_diag_issues, scriptIssues.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    scriptIssues.take(30).forEach { issue ->
                                        val kindLabel = when (issue.kind) {
                                            LrcTtmlWorkbench.TimingIssueKind.DUPLICATE_TIMESTAMP -> stringResource(R.string.sgmy_p_lrc_diag_kind_dup)
                                            LrcTtmlWorkbench.TimingIssueKind.TIMESTAMP_REGRESSION -> stringResource(R.string.sgmy_p_lrc_diag_kind_reg)
                                            LrcTtmlWorkbench.TimingIssueKind.NON_POSITIVE_DURATION -> stringResource(R.string.sgmy_p_lrc_diag_kind_dur)
                                            LrcTtmlWorkbench.TimingIssueKind.MALFORMED_SYNTAX -> stringResource(R.string.sgmy_p_lrc_diag_kind_syn)
                                        }
                                        Text(
                                            "• #${issue.lineNumber} [$kindLabel] ${issue.message}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider()

                        Text(
                            stringResource(R.string.sgmy_p_lrc_repair_section),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OutlinedTextField(
                            value = lrcRepairText,
                            onValueChange = { lrcRepairText = it },
                            label = { Text(stringResource(R.string.sgmy_p_lrc_repair_input)) },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = lrcRepairText.isNotBlank(),
                                onClick = {
                                    val report = LrcTtmlWorkbench.repairTimestampSyntaxWithStats(lrcRepairText)
                                    lrcRepairText = report.text
                                    val remaining = LrcTtmlWorkbench.scanTimingIssues(report.text).size
                                    repairStats = report.fixedCount to remaining
                                },
                            ) {
                                Text(stringResource(R.string.sgmy_p_lrc_repair_run))
                            }
                            OutlinedButton(
                                onClick = { lrcRepairText = clipboard.getText()?.text.orEmpty() },
                            ) {
                                Text(stringResource(R.string.sgmy_p_lrc_paste_clip))
                            }
                            if (lrcRepairText.isNotBlank()) {
                                TextButton(
                                    onClick = { clipboard.setText(AnnotatedString(lrcRepairText)) },
                                ) {
                                    Text(stringResource(R.string.sgmy_p_lrc_copy_text))
                                }
                            }
                        }
                        repairStats?.let { (fixed, rem) ->
                            Text(
                                stringResource(R.string.sgmy_p_lrc_repair_done, fixed, rem),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                SgmyLyricsTab.TRANSLATION_MAPPER -> {
                    var translationText by remember { mutableStateOf("") }
                    var mergeMode by remember { mutableStateOf(LrcTtmlWorkbench.TranslationMergeMode.BILINGUAL_BOTTOM) }
                    var secondaryStyle by remember { mutableStateOf("") }

                    val previewCounts = remember(events, translationText) {
                        var validTrans = 0
                        var seenTrans = false
                        for (rawLn in translationText.replace("\r\n", "\n").replace('\r', '\n').lines()) {
                            val trimmed = rawLn.trim()
                            if (trimmed.isEmpty() || LrcTtmlWorkbench.isMetadataTagLine(trimmed)) continue
                            val first = !seenTrans
                            seenTrans = true
                            if (LrcTtmlWorkbench.isSectionHeader(trimmed, first) || LrcTtmlWorkbench.isCreditLine(trimmed)) continue
                            validTrans++
                        }

                        var matchableEvents = 0
                        var seenSrc = false
                        for (ev in events) {
                            if (ev.comment) continue
                            val plain = ev.strippedText.trim()
                            if (plain.isEmpty()) continue
                            val first = !seenSrc
                            seenSrc = true
                            if (LrcTtmlWorkbench.isCreditLine(plain) || LrcTtmlWorkbench.isSectionHeader(plain, first)) continue
                            matchableEvents++
                        }
                        Triple(validTrans, matchableEvents, minOf(validTrans, matchableEvents))
                    }

                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.sgmy_p_lrc_mapper_desc), style = MaterialTheme.typography.bodySmall)

                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilterChip(
                                selected = mergeMode == LrcTtmlWorkbench.TranslationMergeMode.BILINGUAL_BOTTOM,
                                onClick = { mergeMode = LrcTtmlWorkbench.TranslationMergeMode.BILINGUAL_BOTTOM },
                                label = { Text(stringResource(R.string.sgmy_p_ai_merge_bi_bottom)) },
                            )
                            FilterChip(
                                selected = mergeMode == LrcTtmlWorkbench.TranslationMergeMode.BILINGUAL_TOP,
                                onClick = { mergeMode = LrcTtmlWorkbench.TranslationMergeMode.BILINGUAL_TOP },
                                label = { Text(stringResource(R.string.sgmy_p_ai_merge_bi_top)) },
                            )
                            FilterChip(
                                selected = mergeMode == LrcTtmlWorkbench.TranslationMergeMode.REPLACE,
                                onClick = { mergeMode = LrcTtmlWorkbench.TranslationMergeMode.REPLACE },
                                label = { Text(stringResource(R.string.sgmy_p_ai_merge_replace)) },
                            )
                            FilterChip(
                                selected = mergeMode == LrcTtmlWorkbench.TranslationMergeMode.SAME_TIMESTAMP_DUAL_ROW,
                                onClick = { mergeMode = LrcTtmlWorkbench.TranslationMergeMode.SAME_TIMESTAMP_DUAL_ROW },
                                label = { Text(stringResource(R.string.sgmy_p_lrc_mapper_dual_row)) },
                            )
                        }

                        if (mergeMode == LrcTtmlWorkbench.TranslationMergeMode.SAME_TIMESTAMP_DUAL_ROW) {
                            OutlinedTextField(
                                value = secondaryStyle,
                                onValueChange = { secondaryStyle = it },
                                label = { Text(stringResource(R.string.sgmy_p_lrc_secondary_style)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { translationText = clipboard.getText()?.text.orEmpty() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(stringResource(R.string.sgmy_p_lrc_paste_clip), style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        OutlinedTextField(
                            value = translationText,
                            onValueChange = { translationText = it },
                            label = { Text(stringResource(R.string.sgmy_p_lrc_mapper_input)) },
                            minLines = 5,
                            maxLines = 9,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Text(
                            stringResource(R.string.sgmy_p_lrc_mapper_preview, previewCounts.first, previewCounts.second, previewCounts.third),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        Button(
                            enabled = previewCounts.third > 0,
                            onClick = {
                                val mapped = LrcTtmlWorkbench.applyUntimedTranslation(
                                    events = events,
                                    translationLinesText = translationText,
                                    mode = mergeMode,
                                    translationStyle = secondaryStyle.trim().ifEmpty { null },
                                ).mapIndexed { idx, ev -> ev.copy(row = idx) }
                                onApplyEvents(mapped)
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.sgmy_p_lrc_mapper_apply))
                        }
                    }
                }

                SgmyLyricsTab.SPLIT_BILINGUAL -> {
                    var delimiter by remember { mutableStateOf("\\N") }
                    var secondaryStyle by remember { mutableStateOf("") }
                    val effDelim = delimiter.ifEmpty { "\\N" }
                    val useScope = selectedOnly && selectedIds.isNotEmpty()
                    val splittableCount = remember(events, selectedIds, useScope, effDelim) {
                        events.count { ev ->
                            !ev.comment && (!useScope || ev.id in selectedIds) && run {
                                val cut = ev.text.indexOf(effDelim)
                                cut > 0 && ev.text.substring(0, cut).isNotBlank() && ev.text.substring(cut + effDelim.length).isNotBlank()
                            }
                        }
                    }

                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.sgmy_p_lrc_split_desc), style = MaterialTheme.typography.bodySmall)

                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("\\N", "/", " / ", "｜").forEach { preset ->
                                FilterChip(
                                    selected = delimiter == preset,
                                    onClick = { delimiter = preset },
                                    label = { Text(preset, fontFamily = FontFamily.Monospace) },
                                )
                            }
                        }

                        OutlinedTextField(
                            value = delimiter,
                            onValueChange = { delimiter = it },
                            label = { Text(stringResource(R.string.sgmy_p_lrc_split_delim)) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        OutlinedTextField(
                            value = secondaryStyle,
                            onValueChange = { secondaryStyle = it },
                            label = { Text(stringResource(R.string.sgmy_p_lrc_secondary_style)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (selectedIds.isNotEmpty()) {
                            SgmyCheckRow(stringResource(R.string.sgmy_p_ai_scope_selected, selectedIds.size), selectedOnly) { selectedOnly = it }
                        }

                        Text(
                            stringResource(R.string.sgmy_p_lrc_split_preview, splittableCount, effDelim),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        Button(
                            enabled = splittableCount > 0,
                            onClick = {
                                val secStyle = secondaryStyle.trim().ifEmpty { null }
                                val result = if (!useScope) {
                                    LrcTtmlWorkbench.splitBilingualLines(events, effDelim, secStyle)
                                } else {
                                    var nextId = (events.maxOfOrNull { it.id } ?: 0L) + 1L
                                    buildList(events.size + splittableCount) {
                                        for (ev in events) {
                                            if (ev.id !in selectedIds) {
                                                add(ev)
                                            } else {
                                                val split = LrcTtmlWorkbench.splitBilingualLines(listOf(ev), effDelim, secStyle)
                                                if (split.size == 2) {
                                                    add(split[0])
                                                    add(split[1].copy(id = nextId++))
                                                } else {
                                                    addAll(split)
                                                }
                                            }
                                        }
                                    }
                                }.mapIndexed { idx, ev -> ev.copy(row = idx) }
                                onApplyEvents(result)
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.sgmy_p_lrc_split_apply))
                        }
                    }
                }

                SgmyLyricsTab.LINEAR_DRIFT -> {
                    var scaleText by remember { mutableStateOf("1.0000") }
                    var offsetText by remember { mutableStateOf("0") }
                    var fromMsText by remember { mutableStateOf("0") }

                    val scaleVal = InputParse.double(scaleText)
                    val offsetVal = InputParse.long(offsetText)
                    val fromVal = InputParse.long(fromMsText)
                    val scaleValid = scaleVal != null && scaleVal > 0.0
                    val offsetValid = offsetVal != null
                    val fromValid = fromVal != null && fromVal >= 0L
                    val invalidNumberText = stringResource(R.string.input_invalid_number)

                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.sgmy_p_lrc_drift_desc), style = MaterialTheme.typography.bodySmall)

                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("1.0000", "0.9990", "1.0010", "0.95904", "1.04271").forEach { ratio ->
                                FilterChip(
                                    selected = scaleText == ratio,
                                    onClick = { scaleText = ratio },
                                    label = { Text("${ratio}×", fontFamily = FontFamily.Monospace) },
                                )
                            }
                        }

                        OutlinedTextField(
                            value = scaleText,
                            onValueChange = { scaleText = it },
                            label = { Text(stringResource(R.string.sgmy_p_lrc_drift_scale)) },
                            singleLine = true,
                            isError = !scaleValid,
                            supportingText = if (!scaleValid) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = offsetText,
                                onValueChange = { offsetText = it },
                                label = { Text(stringResource(R.string.sgmy_p_lrc_drift_offset)) },
                                singleLine = true,
                                isError = !offsetValid,
                                supportingText = if (!offsetValid) ({ Text(invalidNumberText) }) else null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = fromMsText,
                                onValueChange = { fromMsText = it },
                                label = { Text(stringResource(R.string.sgmy_p_lrc_drift_from)) },
                                singleLine = true,
                                isError = !fromValid,
                                supportingText = if (!fromValid) ({ Text(invalidNumberText) }) else null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                modifier = Modifier.weight(1f),
                            )
                        }

                        if (selectedIds.isNotEmpty()) {
                            SgmyCheckRow(stringResource(R.string.sgmy_p_ai_scope_selected, selectedIds.size), selectedOnly) { selectedOnly = it }
                        }

                        Button(
                            enabled = scaleValid && offsetValid && fromValid && events.isNotEmpty(),
                            onClick = {
                                val a = scaleVal ?: 1.0
                                val b = offsetVal ?: 0L
                                val f = fromVal ?: 0L
                                val useScope = selectedOnly && selectedIds.isNotEmpty()
                                val updated = if (!useScope) {
                                    LrcTtmlWorkbench.linearTransformTimes(events, a, b, f)
                                } else {
                                    events.map { ev ->
                                        if (ev.id in selectedIds) {
                                            LrcTtmlWorkbench.linearTransformTimes(listOf(ev), a, b, f).first()
                                        } else {
                                            ev
                                        }
                                    }
                                }
                                onApplyEvents(updated)
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.sgmy_p_lrc_drift_apply))
                        }
                    }
                }

                SgmyLyricsTab.KARAOKE_TO_LINE -> {
                    val useScope = selectedOnly && selectedIds.isNotEmpty()
                    val previewConverted = remember(events, selectedIds, useScope) {
                        val allConverted = LrcTtmlWorkbench.wordLevelToLineLevel(events)
                        val merged = events.indices.map { i ->
                            if (!useScope || events[i].id in selectedIds) allConverted[i] else events[i]
                        }
                        val changedCount = events.indices.count { merged[it].text != events[it].text }
                        merged to changedCount
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.sgmy_p_lrc_kara_desc), style = MaterialTheme.typography.bodySmall)
                        if (selectedIds.isNotEmpty()) {
                            SgmyCheckRow(stringResource(R.string.sgmy_p_ai_scope_selected, selectedIds.size), selectedOnly) { selectedOnly = it }
                        }
                        Text(
                            stringResource(R.string.sgmy_p_lrc_kara_preview, previewConverted.second),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Button(
                            enabled = previewConverted.second > 0,
                            onClick = {
                                onApplyEvents(previewConverted.first)
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.sgmy_p_lrc_kara_apply))
                        }
                    }
                }

                SgmyLyricsTab.CLEAN_LYRICS -> {
                    var removeCredits by remember { mutableStateOf(true) }
                    var removeSections by remember { mutableStateOf(true) }
                    var removeBlanks by remember { mutableStateOf(true) }
                    var rawLyricsDraft by remember { mutableStateOf("") }

                    val scriptFiltered = remember(events, removeCredits, removeSections, removeBlanks) {
                        var seen = false
                        val kept = events.filter { ev ->
                            if (ev.comment) return@filter true
                            val plain = ev.strippedText.trim()
                            if (plain.isEmpty()) return@filter !removeBlanks
                            val isFirst = !seen
                            seen = true
                            if (removeCredits && LrcTtmlWorkbench.isCreditLine(plain)) return@filter false
                            if (removeSections && LrcTtmlWorkbench.isSectionHeader(plain, isFirst)) return@filter false
                            true
                        }.mapIndexed { idx, ev -> ev.copy(row = idx) }
                        kept to (events.size - kept.size)
                    }

                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SgmyCheckRow(stringResource(R.string.sgmy_p_lrc_clean_credits), removeCredits) { removeCredits = it }
                        SgmyCheckRow(stringResource(R.string.sgmy_p_lrc_clean_sections), removeSections) { removeSections = it }
                        SgmyCheckRow(stringResource(R.string.sgmy_p_lrc_clean_blanks), removeBlanks) { removeBlanks = it }

                        Text(
                            stringResource(R.string.sgmy_p_lrc_clean_script_preview, scriptFiltered.second),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        Button(
                            enabled = scriptFiltered.second > 0,
                            onClick = {
                                onApplyEvents(scriptFiltered.first)
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.sgmy_p_lrc_clean_apply_script))
                        }

                        HorizontalDivider()

                        OutlinedTextField(
                            value = rawLyricsDraft,
                            onValueChange = { rawLyricsDraft = it },
                            label = { Text(stringResource(R.string.sgmy_p_lrc_mapper_input)) },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                enabled = rawLyricsDraft.isNotBlank(),
                                onClick = {
                                    rawLyricsDraft = LrcTtmlWorkbench.cleanLyricsText(
                                        rawText = rawLyricsDraft,
                                        removeCredits = removeCredits,
                                        removeSections = removeSections,
                                        removeBlankLines = removeBlanks,
                                    )
                                },
                            ) {
                                Text(stringResource(R.string.sgmy_p_lrc_clean_text_btn))
                            }
                            OutlinedButton(
                                onClick = { rawLyricsDraft = clipboard.getText()?.text.orEmpty() },
                            ) {
                                Text(stringResource(R.string.sgmy_p_lrc_paste_clip))
                            }
                            if (rawLyricsDraft.isNotBlank()) {
                                TextButton(onClick = { clipboard.setText(AnnotatedString(rawLyricsDraft)) }) {
                                    Text(stringResource(R.string.sgmy_p_lrc_copy_text))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_close)) }
        },
    )
}

/**
 * SGMY 实时多人协同编辑对话框（完整复刻 `samgum/Aegisub` 协同房间管理、角色分工、行级防覆写锁、在线成员光标与房间实时聊天）。
 */
@Composable
fun SgmyCollabDialog(
    controller: CollabSessionController?,
    activeEventId: Long?,
    onCreateRoom: (url: String, roomId: String, nickname: String, role: CollabRole) -> Unit,
    onJoinRoom: (target: String, nickname: String, role: CollabRole) -> Unit,
    onLeaveRoom: () -> Unit,
    onToggleLockActiveLine: () -> Unit,
    onSendChat: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current

    val connectionState = if (controller != null) {
        controller.connectionState.collectAsStateWithLifecycle().value
    } else {
        CollabSessionController.ConnectionState.DISCONNECTED
    }
    val roomCode = if (controller != null) controller.roomCode.collectAsStateWithLifecycle().value else null
    val selfPeer = if (controller != null) controller.selfPeer.collectAsStateWithLifecycle().value else null
    val peers = if (controller != null) controller.peers.collectAsStateWithLifecycle().value else emptyList()
    val lineLocks = if (controller != null) controller.lineLocks.collectAsStateWithLifecycle().value else emptyMap()
    val chatMessages = if (controller != null) controller.chatMessages.collectAsStateWithLifecycle().value else emptyList()
    val revision = if (controller != null) controller.revision.collectAsStateWithLifecycle().value else 0L
    val lastError = if (controller != null) controller.lastError.collectAsStateWithLifecycle().value else null

    var isCreateMode by remember { mutableStateOf(false) }
    var nickname by remember { mutableStateOf(selfPeer?.nickname ?: "SGMY-Editor") }
    var createRole by remember { mutableStateOf(CollabRole.HOST) }
    var joinRole by remember { mutableStateOf(CollabRole.EDITOR) }
    var serverUrl by remember { mutableStateOf("ws://127.0.0.1:${CollabTarget.DEFAULT_COLLAB_PORT}/ws") }
    var createRoomId by remember { mutableStateOf("") }
    var joinTarget by remember { mutableStateOf("") }

    var showChatTab by remember { mutableStateOf(false) }
    var chatDraft by remember { mutableStateOf("") }

    val isSessionActive = connectionState == CollabSessionController.ConnectionState.CONNECTED ||
        connectionState == CollabSessionController.ConnectionState.CONNECTING

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.sgmy_p_collab_title))
                val (badgeText, badgeBg, badgeFg) = when (connectionState) {
                    CollabSessionController.ConnectionState.CONNECTED -> Triple(
                        stringResource(R.string.sgmy_p_collab_state_connected),
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    CollabSessionController.ConnectionState.CONNECTING -> Triple(
                        stringResource(R.string.sgmy_p_collab_state_connecting),
                        MaterialTheme.colorScheme.tertiaryContainer,
                        MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    CollabSessionController.ConnectionState.ERROR -> Triple(
                        stringResource(R.string.sgmy_p_collab_state_error),
                        MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer,
                    )
                    CollabSessionController.ConnectionState.DISCONNECTED -> Triple(
                        stringResource(R.string.sgmy_p_collab_state_disconnected),
                        MaterialTheme.colorScheme.surfaceContainerHighest,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(color = badgeBg, shape = MaterialTheme.shapes.extraSmall) {
                    Text(
                        badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!lastError.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                if (!isSessionActive) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !isCreateMode,
                            onClick = { isCreateMode = false },
                            label = { Text(stringResource(R.string.sgmy_p_collab_mode_join)) },
                        )
                        FilterChip(
                            selected = isCreateMode,
                            onClick = { isCreateMode = true },
                            label = { Text(stringResource(R.string.sgmy_p_collab_mode_create)) },
                        )
                    }

                    OutlinedTextField(
                        value = nickname,
                        onValueChange = { nickname = it },
                        label = { Text(stringResource(R.string.sgmy_p_collab_nickname)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text(
                        stringResource(R.string.sgmy_p_collab_role_label),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    val activeRole = if (isCreateMode) createRole else joinRole
                    val availableRoles = if (isCreateMode) {
                        CollabRole.entries
                    } else {
                        CollabRole.entries.filter { it != CollabRole.HOST }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        availableRoles.forEach { role ->
                            FilterChip(
                                selected = activeRole == role,
                                onClick = { if (isCreateMode) createRole = role else joinRole = role },
                                label = { Text(role.labelText(), style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }

                    if (isCreateMode) {
                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text(stringResource(R.string.sgmy_p_collab_ws_url)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = createRoomId,
                            onValueChange = { createRoomId = it },
                            label = { Text(stringResource(R.string.sgmy_p_collab_room_id)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            enabled = serverUrl.isNotBlank(),
                            onClick = {
                                onCreateRoom(
                                    serverUrl.trim(),
                                    normalizeRoomCode(createRoomId),
                                    nickname.trim().ifEmpty { "Host" },
                                    createRole,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.sgmy_p_collab_btn_create))
                        }
                    } else {
                        OutlinedTextField(
                            value = joinTarget,
                            onValueChange = { joinTarget = it },
                            label = { Text(stringResource(R.string.sgmy_p_collab_target)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { joinTarget = clipboard.getText()?.text.orEmpty().trim() },
                            ) {
                                Text(stringResource(R.string.sgmy_p_lrc_paste_clip))
                            }
                            Button(
                                enabled = joinTarget.isNotBlank(),
                                onClick = {
                                    onJoinRoom(
                                        joinTarget.trim(),
                                        nickname.trim().ifEmpty { "Collaborator" },
                                        joinRole,
                                    )
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.sgmy_p_collab_btn_join))
                            }
                        }
                    }
                } else {
                    // 已连接 / 连接中：协同房间工作区
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(R.string.sgmy_p_collab_room_rev, roomCode ?: "—", revision),
                                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    stringResource(R.string.sgmy_p_collab_locks_count, lineLocks.size),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!roomCode.isNullOrBlank()) {
                                    FilledTonalButton(
                                        onClick = { clipboard.setText(AnnotatedString(roomCode)) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Text(stringResource(R.string.sgmy_p_collab_copy_room), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                OutlinedButton(
                                    onClick = onLeaveRoom,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(stringResource(R.string.sgmy_p_collab_leave), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    // 当前活动行锁定控制
                    if (activeEventId != null) {
                        val activeLock = lineLocks[activeEventId]
                        val selfId = selfPeer?.peerId
                        val lockedBySelf = activeLock != null && activeLock.ownerPeerId == selfId
                        val lockedByOther = activeLock != null && activeLock.ownerPeerId != selfId
                        val canToggleLock = !lockedByOther || selfPeer?.role == CollabRole.HOST

                        val lockLabel = when {
                            lockedBySelf -> stringResource(R.string.sgmy_p_collab_lock_self)
                            lockedByOther -> stringResource(
                                R.string.sgmy_p_collab_lock_other,
                                activeLock?.ownerName?.ifBlank { activeLock.ownerPeerId }.orEmpty(),
                            )
                            else -> stringResource(R.string.sgmy_p_collab_lock_free)
                        }
                        FilledTonalButton(
                            onClick = onToggleLockActiveLine,
                            enabled = canToggleLock,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(lockLabel, style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !showChatTab,
                            onClick = { showChatTab = false },
                            label = { Text(stringResource(R.string.sgmy_p_collab_tab_peers, peers.size)) },
                        )
                        FilterChip(
                            selected = showChatTab,
                            onClick = { showChatTab = true },
                            label = { Text(stringResource(R.string.sgmy_p_collab_tab_chat, chatMessages.size)) },
                        )
                    }

                    if (!showChatTab) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            peers.forEach { peer ->
                                CollabPeerRowCard(peer = peer)
                            }
                        }
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (chatMessages.isEmpty()) {
                                    Text(
                                        stringResource(R.string.sgmy_p_collab_chat_empty),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    chatMessages.takeLast(40).forEach { msg ->
                                        CollabChatRow(msg = msg)
                                    }
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            OutlinedTextField(
                                value = chatDraft,
                                onValueChange = { chatDraft = it },
                                label = { Text(stringResource(R.string.sgmy_p_collab_chat_input)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                enabled = chatDraft.isNotBlank(),
                                onClick = {
                                    val trimmed = chatDraft.trim()
                                    if (trimmed.isNotEmpty()) {
                                        onSendChat(trimmed)
                                        chatDraft = ""
                                    }
                                },
                            ) {
                                Text(stringResource(R.string.sgmy_p_collab_chat_send))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_close)) }
        },
    )
}

@Composable
private fun CollabPeerRowCard(peer: CollabPeer) {
    val argb = peer.colorArgb.toInt()
    val dotColor = Color(
        red = ((argb ushr 16) and 0xFF) / 255f,
        green = ((argb ushr 8) and 0xFF) / 255f,
        blue = (argb and 0xFF) / 255f,
        alpha = 1f,
    )
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                )
                Column {
                    val displayName = if (peer.isSelf) {
                        stringResource(R.string.sgmy_p_collab_peer_self, peer.nickname)
                    } else {
                        peer.nickname
                    }
                    Text(displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    val cursorInfo = if (peer.activeRow >= 0) {
                        stringResource(R.string.sgmy_p_collab_peer_row, peer.activeRow + 1)
                    } else {
                        stringResource(R.string.sgmy_p_collab_peer_idle)
                    }
                    Text(cursorInfo, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.extraSmall,
            ) {
                Text(
                    peer.role.labelText(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun CollabChatRow(msg: CollabChatMessage) {
    val timeStr = remember(msg.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestampMs))
    }
    Column(Modifier.fillMaxWidth()) {
        if (msg.isSystem) {
            Text(
                "[$timeStr] ${msg.text}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        } else {
            Text(
                "${msg.senderName} · $timeStr",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(msg.text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ChineseConverter.Variant.labelText(): String = when (this) {
    ChineseConverter.Variant.S2T -> stringResource(R.string.sgmy_p_cc_s2t)
    ChineseConverter.Variant.T2S -> stringResource(R.string.sgmy_p_cc_t2s)
    ChineseConverter.Variant.S2TWP -> stringResource(R.string.sgmy_p_cc_s2twp)
    ChineseConverter.Variant.TW2SP -> stringResource(R.string.sgmy_p_cc_tw2sp)
    ChineseConverter.Variant.S2HK -> stringResource(R.string.sgmy_p_cc_s2hk)
    ChineseConverter.Variant.HK2S -> stringResource(R.string.sgmy_p_cc_hk2s)
}

@Composable
private fun CollabRole.labelText(): String = when (this) {
    CollabRole.HOST -> stringResource(R.string.sgmy_p_collab_role_host)
    CollabRole.EDITOR -> stringResource(R.string.sgmy_p_collab_role_editor)
    CollabRole.TIMER -> stringResource(R.string.sgmy_p_collab_role_timer)
    CollabRole.TRANSLATOR -> stringResource(R.string.sgmy_p_collab_role_translator)
    CollabRole.TYPESETTER -> stringResource(R.string.sgmy_p_collab_role_typesetter)
    CollabRole.VIEWER -> stringResource(R.string.sgmy_p_collab_role_viewer)
}

@Composable
internal fun SgmyCheckRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun StyleFilterDropdown(
    styles: List<String>,
    current: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onPick: (String) -> Unit,
) {
    Box {
        OutlinedButton(onClick = { onExpandedChange(true) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.dlg_style_filter, if (current.isEmpty()) stringResource(R.string.dlg_style_filter_all) else current))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { onExpandedChange(false) }) {
            styles.forEach { st ->
                DropdownMenuItem(
                    text = { Text(if (st.isEmpty()) stringResource(R.string.dlg_style_filter_all) else st) },
                    onClick = { onPick(st) },
                )
            }
        }
    }
}

/** AI 服务商预设的本地化显示名（替代 core/data 中 ProviderPreset.name 的中文硬编码）。 */
@StringRes
private fun aiProviderPresetLabelRes(index: Int): Int = when (index) {
    0 -> R.string.dlg_ai_provider_deepseek
    1 -> R.string.dlg_ai_provider_openrouter
    2 -> R.string.dlg_ai_provider_gemini
    3 -> R.string.dlg_ai_provider_bailian
    else -> R.string.dlg_ai_provider_custom
}

/** 分辨率预设的本地化显示名（替代 domain 枚举中的 labelZh）。 */
@Composable
private fun LyricScrollGenerator.ResolutionPreset.labelRes(): String = when (this) {
    LyricScrollGenerator.ResolutionPreset.SCRIPT_PLAYRES -> stringResource(R.string.dlg_lyric_scroll_preset_playres)
    LyricScrollGenerator.ResolutionPreset.UHD_2160P -> stringResource(R.string.dlg_lyric_scroll_preset_uhd)
    LyricScrollGenerator.ResolutionPreset.FHD_1080P -> stringResource(R.string.dlg_lyric_scroll_preset_fhd)
    LyricScrollGenerator.ResolutionPreset.HD_720P -> stringResource(R.string.dlg_lyric_scroll_preset_hd)
    LyricScrollGenerator.ResolutionPreset.VERTICAL_1080P -> stringResource(R.string.dlg_lyric_scroll_preset_vert1080)
    LyricScrollGenerator.ResolutionPreset.VERTICAL_720P -> stringResource(R.string.dlg_lyric_scroll_preset_vert720)
    LyricScrollGenerator.ResolutionPreset.CUSTOM -> stringResource(R.string.dlg_lyric_scroll_preset_custom)
}
