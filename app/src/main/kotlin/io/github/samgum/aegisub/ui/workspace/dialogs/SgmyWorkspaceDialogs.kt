package io.github.samgum.aegisub.ui.workspace.dialogs

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.data.ai.AiAnalysisService
import io.github.samgum.aegisub.data.settings.UserSettings
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.sgmy.ChineseConverter
import io.github.samgum.aegisub.domain.sgmy.FixCommonErrors
import io.github.samgum.aegisub.domain.sgmy.FuriganaAnnotator
import io.github.samgum.aegisub.domain.sgmy.LyricScrollGenerator
import io.github.samgum.aegisub.domain.sgmy.PairedPunctuationChecker
import io.github.samgum.aegisub.domain.sgmy.StitchTimings
import io.github.samgum.aegisub.domain.sgmy.StyleOverlapChecker
import io.github.samgum.aegisub.domain.sgmy.SubtitleTextCleaner
import io.github.samgum.aegisub.ui.workspace.WorkspaceViewModel
import io.github.samgum.aegisub.ui.workspace.components.WorkspaceDialogType
import io.github.samgum.aegisub.ui.input.InputParse
import kotlinx.coroutines.launch

/**
 * `samgum/Aegisub` (SGMY) 全部独家专业工具对话框集合：
 * 1. 修复常见错误 (`DialogFixCommonErrors`)
 * 2. 音乐滚动歌词生成器 (`DialogLyricScroll`)
 * 3. 简繁中文互转 (`ICU Chinese Conversion`)
 * 4. 字幕文本清理 (`Subtitle Text Cleanup`)
 * 5. 配对标点检查 (`Paired Punctuation Checker`)
 * 6. 日语汉字假名注音 (`Furigana Annotator`)
 * 7. 时间缝合器 (`Stitch Timings`)
 * 8. 同样式时间重叠检查 (`Style Overlap Checker`)
 * 9. AI 字幕语法分析 / 翻译 / 润色 (`DialogAiAnalysis`)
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
                    var toTrad by remember { mutableStateOf(true) }
                    var convRes by remember { mutableStateOf<ChineseConverter.Result?>(null) }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.dlg_cjk_convert_desc), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = toTrad, onClick = { toTrad = true }, label = { Text(stringResource(R.string.dlg_cjk_convert_to_trad)) })
                            FilterChip(selected = !toTrad, onClick = { toTrad = false }, label = { Text(stringResource(R.string.dlg_cjk_convert_to_simp)) })
                        }
                        StyleFilterDropdown(styleNames, styleFilter, styleMenu, { styleMenu = it }) { styleFilter = it; styleMenu = false }
                        if (selectedIds.isNotEmpty()) {
                            SgmyCheckRow(stringResource(R.string.dlg_cjk_convert_selected_only, selectedIds.size), selectedOnly) { selectedOnly = it }
                        }
                        Button(
                            onClick = {
                                convRes = onChineseConvert(
                                    ChineseConverter.Config(
                                        direction = if (toTrad) ChineseConverter.Direction.TO_TRADITIONAL else ChineseConverter.Direction.TO_SIMPLIFIED,
                                        selectedIds = if (selectedOnly) selectedIds else emptySet(),
                                        styleFilter = styleFilter.ifBlank { null },
                                    ),
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.dlg_cjk_convert_run)) }
                        convRes?.let { r ->
                            Text(stringResource(R.string.dlg_cjk_convert_done, r.checkedLines, r.changedLines, r.changedPlainSegments), style = MaterialTheme.typography.labelMedium)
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
                                                    io.github.samgum.aegisub.domain.sgmy.PairedPunctuationChecker.IssueKind.STRAY_CLOSE -> stringResource(R.string.dlg_cjk_pairs_stray_close, d.position + 1, d.symbol)
                                                    io.github.samgum.aegisub.domain.sgmy.PairedPunctuationChecker.IssueKind.UNCLOSED -> stringResource(R.string.dlg_cjk_pairs_unclosed, d.position + 1, d.symbol)
                                                    io.github.samgum.aegisub.domain.sgmy.PairedPunctuationChecker.IssueKind.ASCII_DOUBLE_QUOTE -> stringResource(R.string.dlg_cjk_pairs_ascii_double)
                                                    io.github.samgum.aegisub.domain.sgmy.PairedPunctuationChecker.IssueKind.ASCII_SINGLE_QUOTE -> stringResource(R.string.dlg_cjk_pairs_ascii_single)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SgmyAiAnalysisSheet(
    activeEvent: AssEvent?,
    allEvents: List<AssEvent>,
    settings: UserSettings,
    viewModel: WorkspaceViewModel,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val requestFailedText = stringResource(R.string.dlg_ai_request_failed)
    // AiTaskException.kind → 本地化文案（onFailure 在非组合 lambda 中，需预先解析）
    val noApiKeyText = stringResource(R.string.dlg_ai_err_no_api_key)
    val emptyLineText = stringResource(R.string.dlg_ai_err_empty_line)
    val emptyResponseText = stringResource(R.string.dlg_ai_err_empty_response)
    val writtenBackText = stringResource(R.string.dlg_ai_written_back)

    var taskMode by remember { mutableStateOf(AiAnalysisService.TaskMode.GRAMMAR_ANALYSIS) }
    var showConfig by remember { mutableStateOf(viewModel.aiService.sessionApiKey.isBlank()) }
    var providerIdx by remember { mutableIntStateOf(settings.aiProviderIndex) }
    var providerMenu by remember { mutableStateOf(false) }
    var baseUrl by remember { mutableStateOf(settings.aiBaseUrl) }
    var model by remember { mutableStateOf(settings.aiModel) }
    var apiKey by remember { mutableStateOf(viewModel.aiService.sessionApiKey) }
    var targetLang by remember { mutableStateOf(settings.aiTargetLang) }
    var temperature by remember { mutableFloatStateOf(settings.aiTemperature) }

    var loading by remember { mutableStateOf(false) }
    var outputText by remember(activeEvent?.id) { mutableStateOf("") }
    var errorText by remember(activeEvent?.id) { mutableStateOf<String?>(null) }
    val currentActiveEventId by rememberUpdatedState(activeEvent?.id)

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
                Text(stringResource(R.string.dlg_ai_title), style = MaterialTheme.typography.titleLarge)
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
                        OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text(stringResource(R.string.dlg_ai_base_url)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text(stringResource(R.string.dlg_ai_model)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next), modifier = Modifier.weight(1f))
                            OutlinedTextField(value = targetLang, onValueChange = { targetLang = it }, label = { Text(stringResource(R.string.dlg_ai_target_lang)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next), modifier = Modifier.width(120.dp))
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

            Text(
                stringResource(R.string.dlg_ai_current_line, activeEvent?.text ?: stringResource(R.string.dlg_ai_no_line_selected)),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = taskMode == AiAnalysisService.TaskMode.GRAMMAR_ANALYSIS,
                    onClick = { taskMode = AiAnalysisService.TaskMode.GRAMMAR_ANALYSIS },
                    label = { Text(stringResource(R.string.dlg_ai_mode_grammar)) },
                )
                FilterChip(
                    selected = taskMode == AiAnalysisService.TaskMode.TRANSLATE_LINE,
                    onClick = { taskMode = AiAnalysisService.TaskMode.TRANSLATE_LINE },
                    label = { Text(stringResource(R.string.dlg_ai_mode_translate)) },
                )
                FilterChip(
                    selected = taskMode == AiAnalysisService.TaskMode.POLISH_SUBTITLE,
                    onClick = { taskMode = AiAnalysisService.TaskMode.POLISH_SUBTITLE },
                    label = { Text(stringResource(R.string.dlg_ai_mode_polish)) },
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !loading && activeEvent != null,
                    onClick = {
                        val ev = activeEvent ?: return@Button
                        viewModel.aiService.sessionApiKey = apiKey.trim()
                        loading = true
                        errorText = null
                        scope.launch {
                            val effectiveSettings = settings.copy(
                                aiProviderIndex = providerIdx,
                                aiBaseUrl = baseUrl,
                                aiModel = model,
                                aiTargetLang = targetLang,
                                aiTemperature = temperature,
                            )
                            val res = viewModel.aiService.runTask(
                                subtitleText = ev.text,
                                contextLines = contextNeighbors,
                                mode = taskMode,
                                settings = effectiveSettings,
                                overrideApiKey = apiKey,
                            )
                            loading = false
                            if (currentActiveEventId == ev.id) {
                                res.onSuccess { outputText = it }
                                    .onFailure { t ->
                                        errorText = when ((t as? AiAnalysisService.AiTaskException)?.kind) {
                                            AiAnalysisService.ErrorKind.NO_API_KEY -> noApiKeyText
                                            AiAnalysisService.ErrorKind.EMPTY_INPUT -> emptyLineText
                                            AiAnalysisService.ErrorKind.EMPTY_RESPONSE -> emptyResponseText
                                            null -> t.message ?: requestFailedText
                                        }
                                    }
                            }
                        }
                    },
                ) {
                    if (loading) {
                        CircularProgressIndicator(Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(if (loading) stringResource(R.string.dlg_ai_loading) else stringResource(R.string.dlg_ai_start))
                }

                // 只有"翻译 / 润色"的结果才是可直接替换正文的文本；语法分析的输出是说明，不能写回字幕
                val canWriteBack = taskMode != AiAnalysisService.TaskMode.GRAMMAR_ANALYSIS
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

            errorText?.let { err ->
                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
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
    }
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
