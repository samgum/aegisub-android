package io.github.samgum.aegisub.ui.workspace.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.data.repository.Bookmark
import io.github.samgum.aegisub.data.repository.Snapshot
import io.github.samgum.aegisub.data.settings.UserSettings
import io.github.samgum.aegisub.domain.edit.FramerateConverter
import io.github.samgum.aegisub.domain.edit.KaraokeMode
import io.github.samgum.aegisub.domain.edit.SelectLines
import io.github.samgum.aegisub.domain.edit.ShiftTarget
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.time.SubTime
import io.github.samgum.aegisub.ui.input.InputParse
import io.github.samgum.aegisub.feature.editor.components.StylingAssistantSheet
import io.github.samgum.aegisub.feature.editor.components.TranslationAssistantSheet
import io.github.samgum.aegisub.feature.preview.PlaybackState
import io.github.samgum.aegisub.ui.workspace.WorkspaceViewModel
import io.github.samgum.aegisub.ui.workspace.components.WorkspaceDialogType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 统一工作台全量对话框调度中心（34 类桌面 Aegisub 标准功能 + SGMY 扩展弹窗一键路由）。
 *
 * @author 伤感咩吖
 */
@Composable
fun WorkspaceDialogHost(
    dialogType: WorkspaceDialogType?,
    script: AssScript,
    activeEvent: AssEvent?,
    selectedIds: Set<Long>,
    hasMedia: Boolean,
    playback: PlaybackState,
    keyframesMs: List<Long>,
    timecodesMs: List<Long>,
    settings: UserSettings,
    snapshots: List<Snapshot>,
    bookmarks: List<Bookmark>,
    viewModel: WorkspaceViewModel,
    onSwitchDialog: (WorkspaceDialogType?) -> Unit,
    onImportKeyframes: () -> Unit,
    onExportKeyframes: () -> Unit,
    onImportTimecodes: () -> Unit,
    onExportTimecodes: () -> Unit,
    onExportConfigured: (ExportDialogSelection) -> Unit,
) {
    if (dialogType == null) return
    val dismiss = { onSwitchDialog(null) }

    when (dialogType) {
        // -------- SGMY 9 大扩展工具 --------
        WorkspaceDialogType.SGMY_FIX_COMMON_ERRORS -> SgmyFixCommonErrorsDialog(
            selectedIds = selectedIds,
            onApply = viewModel::applyFixCommonErrors,
            onDismiss = dismiss,
        )

        WorkspaceDialogType.SGMY_LYRIC_SCROLL -> SgmyLyricScrollDialog(
            selectedIds = selectedIds,
            onGenerate = viewModel::generateLyricScroll,
            onDismiss = dismiss,
        )

        WorkspaceDialogType.SGMY_CHINESE_CONVERT,
        WorkspaceDialogType.SGMY_TEXT_CLEANUP,
        WorkspaceDialogType.SGMY_PAIR_CHECK,
        WorkspaceDialogType.SGMY_FURIGANA,
        -> SgmyCjkToolsDialog(
            initialTab = dialogType,
            script = script,
            selectedIds = selectedIds,
            onSwitchDialog = { onSwitchDialog(it) },
            onChineseConvert = viewModel::applyChineseConversion,
            onTextCleanup = viewModel::applyTextCleanup,
            onCheckPairs = viewModel::checkPairedPunctuation,
            onApplyFurigana = viewModel::applyFurigana,
            onJumpToEvent = { id -> viewModel.selectEvent(id) },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.SGMY_STITCH_TIMINGS,
        WorkspaceDialogType.SGMY_STYLE_OVERLAP,
        -> SgmyTimingToolsDialog(
            initialTab = dialogType,
            selectedIds = selectedIds,
            onSwitchDialog = { onSwitchDialog(it) },
            onApplyStitch = viewModel::applyStitchTimings,
            onAnalyzeOverlaps = viewModel::analyzeStyleOverlaps,
            onJumpToEvent = { id -> viewModel.selectEvent(id) },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.SGMY_AI_ANALYSIS -> SgmyAiAnalysisSheet(
            activeEvent = activeEvent,
            allEvents = script.events,
            settings = settings,
            viewModel = viewModel,
            onDismiss = dismiss,
        )

        // -------- 桌面 Aegisub 25 类完整专业对话框 --------
        WorkspaceDialogType.EXPORT -> ExportPipelineDialog(
            onConfirm = { cfg ->
                dismiss()
                onExportConfigured(cfg)
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.PROPERTIES -> ScriptPropertiesDialog(
            script = script,
            onApply = { changes ->
                viewModel.applyScriptInfo(changes)
                dismiss()
            },
            onOpenResample = { onSwitchDialog(WorkspaceDialogType.RESAMPLE_RESOLUTION) },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.FONTS_COLLECTOR -> FontsCollectorDialog(
            usages = remember(script) { viewModel.analyzeFonts() },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.ATTACHMENTS -> AttachmentsDialog(
            attachments = script.attachments,
            onAddAttachment = viewModel::addAttachment,
            onRemoveAttachment = viewModel::removeAttachment,
            onDismiss = dismiss,
        )

        WorkspaceDialogType.TEXT_IMPORT_OPTIONS -> TextImportOptionsDialog(
            onApply = { opts ->
                viewModel.applyTextImportActorParse(opts)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.HISTORY_SNAPSHOTS -> HistorySnapshotsDialog(
            snapshots = snapshots,
            onSaveNew = { label -> viewModel.takeSnapshot(label) },
            onRestore = { id -> viewModel.restoreSnapshot(id); dismiss() },
            onDelete = { id -> viewModel.deleteSnapshot(id) },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.BOOKMARKS -> BookmarksDialog(
            bookmarks = bookmarks,
            onAddAtCurrentPos = { label -> viewModel.addBookmark(label) },
            onJump = { ms -> viewModel.seekTo(ms); dismiss() },
            onDelete = { id -> viewModel.deleteBookmark(id) },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.MKV_IMPORT -> MkvImportDialog(
            state = viewModel.mkvImport.collectAsStateWithLifecycle().value,
            onLoadInfo = viewModel::loadMkvInfo,
            onImportTrack = viewModel::importMkvTrack,
            onImportAttachments = viewModel::importMkvAttachments,
            onDismiss = dismiss,
        )

        WorkspaceDialogType.FONT_PICKER -> io.github.samgum.aegisub.feature.editor.styles.FontPickerDialog(
            current = viewModel.activeEventFont(),
            embeddedFonts = viewModel.embeddedFontsForPicker,
            onCancel = dismiss,
            onPick = { viewModel.setLineFont(it); dismiss() },
        )

        WorkspaceDialogType.LUA_AUTOMATION -> LuaAutomationDialog(
            state = viewModel.lua.collectAsStateWithLifecycle().value,
            onLoadScript = viewModel::loadLuaScript,
            onRun = viewModel::runLuaMacro,
            onCancel = viewModel::cancelLuaMacro,
            onDismiss = dismiss,
        )

        WorkspaceDialogType.FIND_REPLACE -> FullFindReplaceDialog(
            events = script.events,
            selectedIds = selectedIds,
            onFindNext = { q, fld, reg, ic -> viewModel.findNextMatch(q, fld, reg, ic) },
            onReplaceNext = { q, r, fld, reg, ic -> viewModel.replaceCurrentAndFindNext(q, r, fld, reg, ic) },
            onReplaceAll = { q, r, fld, reg, ic, selOnly ->
                viewModel.replaceAll(q, r, reg, ic, selOnly, fld)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.PASTE_OVER -> FullPasteOverDialog(
            targetCount = if (selectedIds.isNotEmpty()) selectedIds.size else script.events.size,
            onApply = { raw, fields ->
                viewModel.pasteOver(raw, fields)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.SELECT_LINES -> SelectLinesDialog(
            onApply = { criteria ->
                viewModel.applySelectLinesCriteria(criteria)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.STYLE_REPLACE -> StyleReplaceDialog(
            styleNames = script.styles.map { it.name },
            hasSelection = selectedIds.isNotEmpty(),
            onApply = { from, to, selOnly ->
                viewModel.replaceStyles(from, to, selOnly)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.SORT_LINES -> FullSortLinesDialog(
            selectedCount = selectedIds.size,
            onSort = { key, order, selOnly ->
                viewModel.sortLines(key, order, selOnly)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.SPELL_CHECKER -> SpellCheckerDialog(
            events = script.events,
            onJumpToEvent = { id -> viewModel.selectEvent(id) },
            onFixEventText = { id, newText -> viewModel.updateEventText(id, newText) },
            onFixAllEventTexts = viewModel::updateEventsTextBatch,
            onDismiss = dismiss,
        )

        WorkspaceDialogType.SHIFT_TIMES -> ShiftTimesDialog(
            hasSelection = selectedIds.isNotEmpty(),
            onApply = { delta, target, afterActive, selOnly ->
                viewModel.shiftTimes(delta, target, afterActive, selOnly)
                dismiss()
            },
            onOpenPostProcess = { onSwitchDialog(WorkspaceDialogType.TIMING_POST_PROCESS) },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.TIMING_POST_PROCESS -> FullTimingProcessorDialog(
            styleNames = script.styles.map { it.name },
            selectedIds = selectedIds,
            keyframeCount = keyframesMs.size,
            defaultLeadIn = settings.defaultLeadInMs,
            defaultLeadOut = settings.defaultLeadOutMs,
            onApply = { cfg ->
                viewModel.applyFullTimingProcessor(cfg)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.KANJI_TIMER -> KanjiTimerDialog(
            styleNames = script.styles.map { it.name },
            onApply = { src, dst ->
                viewModel.applyKanjiTimer(src, dst)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.FRAMERATE_CONVERT -> FramerateConvertDialog(
            onApply = { fromFps, toFps ->
                viewModel.convertFramerate(fromFps, toFps)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.RESAMPLE_RESOLUTION -> ResampleResolutionDialog(
            currentW = script.getScriptInfo("PlayResX") ?: "1920",
            currentH = script.getScriptInfo("PlayResY") ?: "1080",
            onApply = { w, h, pos, bord ->
                viewModel.resampleResolution(w, h, pos, bord)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.DUMMY_VIDEO -> DummyVideoDialog(
            playback = playback,
            onApply = { w, h, fps, durMs, colorArgb, checker ->
                viewModel.openDummyVideo(w, h, fps, durMs, colorArgb, checker)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.JUMP_TO -> JumpToDialog(
            playback = playback,
            timecodesMs = timecodesMs,
            onSeek = viewModel::seekTo,
            onDismiss = dismiss,
        )

        WorkspaceDialogType.VIDEO_DETAILS -> VideoDetailsDialog(
            script = script,
            hasMedia = hasMedia,
            playback = playback,
            keyframeCount = keyframesMs.size,
            timecodeCount = timecodesMs.size,
            onImportKeyframes = onImportKeyframes,
            onExportKeyframes = onExportKeyframes,
            onImportTimecodes = onImportTimecodes,
            onExportTimecodes = onExportTimecodes,
            onOpenDummyVideo = { onSwitchDialog(WorkspaceDialogType.DUMMY_VIDEO) },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.AUTOMATION_MANAGER -> AutomationManagerDialog(
            onRunMacro = viewModel::runAutomationMacro,
            onInsertTemplateStarter = viewModel::insertKaraokeTemplateStarter,
            onDismiss = dismiss,
        )

        WorkspaceDialogType.KARAOKE_GENERATOR -> KaraokeGeneratorDialog(
            onApply = { mode, useKf ->
                viewModel.makeKaraokeOnActive(mode, useKf)
                dismiss()
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.STYLING_ASSISTANT -> {
            val ev = activeEvent ?: script.events.firstOrNull()
            if (ev == null) {
                LaunchedEffect(Unit) { dismiss() }
            } else {
                val pos = script.events.indexOfFirst { it.id == ev.id }.coerceAtLeast(0)
                StylingAssistantSheet(
                    event = ev,
                    position = pos,
                    total = script.events.size,
                    styles = script.styles,
                    onAssign = { styleName ->
                        viewModel.updateEventStyle(ev.id, styleName)
                        viewModel.selectNextEvent()
                    },
                    onPrev = viewModel::selectPrevEvent,
                    onNext = viewModel::selectNextEvent,
                    onDismiss = dismiss,
                )
            }
        }

        WorkspaceDialogType.TRANSLATION_ASSISTANT -> {
            val ev = activeEvent ?: script.events.firstOrNull()
            if (ev == null) {
                LaunchedEffect(Unit) { dismiss() }
            } else {
                val pos = script.events.indexOfFirst { it.id == ev.id }.coerceAtLeast(0)
                TranslationAssistantSheet(
                    event = ev,
                    position = pos,
                    total = script.events.size,
                    onSave = { orig, trans ->
                        viewModel.setTranslation(ev.id, orig, trans)
                        viewModel.selectNextEvent()
                    },
                    onPrev = viewModel::selectPrevEvent,
                    onNext = viewModel::selectNextEvent,
                    onDismiss = dismiss,
                )
            }
        }
    }
}

@Composable
private fun ScriptPropertiesDialog(
    script: AssScript,
    onApply: (Map<String, String>) -> Unit,
    onOpenResample: () -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf(script.getScriptInfo("Title") ?: "") }
    var resX by remember { mutableStateOf(script.getScriptInfo("PlayResX") ?: "1920") }
    var resY by remember { mutableStateOf(script.getScriptInfo("PlayResY") ?: "1080") }
    var wrapStyle by remember { mutableStateOf(script.getScriptInfo("WrapStyle") ?: "0") }
    var scaledBorder by remember { mutableStateOf((script.getScriptInfo("ScaledBorderAndShadow") ?: "yes").equals("yes", true)) }
    var ycbcr by remember { mutableStateOf(script.getScriptInfo("YCbCr Matrix") ?: "TV.709") }
    var author by remember { mutableStateOf(script.getScriptInfo("Original Script") ?: "") }
    var translator by remember { mutableStateOf(script.getScriptInfo("Original Translation") ?: "") }
    // 非法的分辨率/换行样式不再悄悄回退到 1920×1080 / 0：标红并禁用保存
    val resXValid = (InputParse.int(resX) ?: 0) >= 1
    val resYValid = (InputParse.int(resY) ?: 0) >= 1
    val wrapValid = (InputParse.int(wrapStyle) ?: -1) in 0..3
    val invalidNumberText = stringResource(R.string.input_invalid_number)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_properties_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(stringResource(R.string.dlg_properties_title_field)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = resX, onValueChange = { resX = it }, label = { Text(stringResource(R.string.dlg_properties_play_res_x)) }, singleLine = true, isError = !resXValid, supportingText = if (!resXValid) ({ Text(invalidNumberText) }) else null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next), modifier = Modifier.weight(1f))
                    OutlinedTextField(value = resY, onValueChange = { resY = it }, label = { Text(stringResource(R.string.dlg_properties_play_res_y)) }, singleLine = true, isError = !resYValid, supportingText = if (!resYValid) ({ Text(invalidNumberText) }) else null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    listOf("1920" to "1080", "3840" to "2160", "1280" to "720", "1080" to "1920").forEach { (w, h) ->
                        FilterChip(selected = resX == w && resY == h, onClick = { resX = w; resY = h }, label = { Text("${w}×$h") })
                    }
                }
                OutlinedTextField(value = wrapStyle, onValueChange = { wrapStyle = it }, label = { Text(stringResource(R.string.dlg_properties_wrap_style)) }, singleLine = true, isError = !wrapValid, supportingText = if (!wrapValid) ({ Text(stringResource(R.string.input_invalid_int_range, 0, 3)) }) else null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = ycbcr, onValueChange = { ycbcr = it }, label = { Text(stringResource(R.string.dlg_properties_ycbcr)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = author, onValueChange = { author = it }, label = { Text(stringResource(R.string.dlg_properties_author)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = translator, onValueChange = { translator = it }, label = { Text(stringResource(R.string.dlg_properties_translator)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                SgmyCheckRow(stringResource(R.string.dlg_properties_scaled_border), scaledBorder) { scaledBorder = it }
                TextButton(onClick = onOpenResample) { Text(stringResource(R.string.dlg_properties_open_resample)) }
            }
        },
        confirmButton = {
            Button(onClick = {
                onApply(
                    mapOf(
                        "Title" to title,
                        "PlayResX" to (InputParse.int(resX) ?: 1920).toString(),
                        "PlayResY" to (InputParse.int(resY) ?: 1080).toString(),
                        "WrapStyle" to wrapStyle.trim().ifEmpty { "0" },
                        "ScaledBorderAndShadow" to if (scaledBorder) "yes" else "no",
                        "YCbCr Matrix" to ycbcr.trim().ifEmpty { "TV.709" },
                        "Original Script" to author,
                        "Original Translation" to translator,
                    ),
                )
            }, enabled = resXValid && resYValid && wrapValid) { Text(stringResource(R.string.dlg_properties_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
private fun FontsCollectorDialog(
    usages: List<io.github.samgum.aegisub.domain.edit.FontsCollectorAnalyzer.FontUsage>,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_fonts_title, usages.size)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                items(usages, key = { it.fontName }) { u ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(u.fontName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            stringResource(R.string.dlg_fonts_usage, u.activeDialogueCount, u.inlineOverrideCount),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        if (u.usedInStyles.isNotEmpty()) {
                            Text(stringResource(R.string.dlg_fonts_styles, u.usedInStyles.joinToString(", ")), style = MaterialTheme.typography.bodySmall)
                        }
                        if (u.sampleRows.isNotEmpty()) {
                            Text(stringResource(R.string.dlg_fonts_sample_rows, u.sampleRows.joinToString(", #")), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }
                        HorizontalDivider(Modifier.padding(top = 4.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_done)) } },
    )
}

@Composable
private fun HistorySnapshotsDialog(
    snapshots: List<Snapshot>,
    onSaveNew: (String) -> Unit,
    onRestore: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val defaultSnapshotLabel = stringResource(R.string.dlg_history_default_label, SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date()))
    var label by remember { mutableStateOf(defaultSnapshotLabel) }
    var pendingDelete by remember { mutableStateOf<Snapshot?>(null) }
    val snapshotFallbackLabel = stringResource(R.string.dlg_history_fallback_label)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_history_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text(stringResource(R.string.dlg_history_note)) }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = { onSaveNew(label.ifBlank { snapshotFallbackLabel }) }) { Text(stringResource(R.string.dlg_history_create)) }
                }
                if (snapshots.isEmpty()) {
                    Text(stringResource(R.string.dlg_history_empty), style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                        items(snapshots, key = { it.id }) { snap ->
                            val ts = remember(snap.createdAt) { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(snap.createdAt)) }
                            ListItem(
                                headlineContent = { Text(snap.label) },
                                supportingContent = { Text(ts) },
                                trailingContent = {
                                    Row {
                                        TextButton(onClick = { onRestore(snap.id) }) { Text(stringResource(R.string.dlg_history_restore)) }
                                        IconButton(onClick = { pendingDelete = snap }) { Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.dlg_common_delete)) }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_close)) } },
    )
    pendingDelete?.let { snap ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.dlg_history_delete_title)) },
            text = { Text(stringResource(R.string.dlg_history_delete_text, snap.label)) },
            confirmButton = {
                TextButton(onClick = { onDelete(snap.id); pendingDelete = null }) {
                    Text(stringResource(R.string.dlg_common_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.dlg_common_cancel)) } },
        )
    }
}

@Composable
private fun BookmarksDialog(
    bookmarks: List<Bookmark>,
    onAddAtCurrentPos: (String) -> Unit,
    onJump: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val defaultBookmarkLabel = stringResource(R.string.dlg_bookmarks_default_label)
    var label by remember { mutableStateOf(defaultBookmarkLabel) }
    val bookmarkFallbackLabel = stringResource(R.string.dlg_bookmarks_fallback_label)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_bookmarks_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text(stringResource(R.string.dlg_bookmarks_note)) }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = { onAddAtCurrentPos(label.ifBlank { bookmarkFallbackLabel }) }) { Text(stringResource(R.string.dlg_bookmarks_add)) }
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                    items(bookmarks, key = { it.id }) { bm ->
                        ListItem(
                            headlineContent = { Text(bm.label) },
                            supportingContent = { Text(SubTime.ofMillis(bm.timeMs).toAssString(false), fontFamily = FontFamily.Monospace) },
                            modifier = Modifier.clickable { onJump(bm.timeMs) },
                            trailingContent = {
                                IconButton(onClick = { onDelete(bm.id) }) { Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.dlg_common_delete)) }
                            },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_close)) } },
    )
}

@Composable
private fun SelectLinesDialog(
    onApply: (SelectLines.Criteria) -> Unit,
    onDismiss: () -> Unit,
) {
    var pattern by remember { mutableStateOf("") }
    var field by remember { mutableStateOf(SelectLines.Field.TEXT) }
    var mode by remember { mutableStateOf(SelectLines.MatchMode.CONTAINS) }
    var action by remember { mutableStateOf(SelectLines.Action.SET) }
    var invert by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_select_lines_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = pattern, onValueChange = { pattern = it }, label = { Text(stringResource(R.string.dlg_select_lines_pattern)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    SelectLines.Field.entries.forEach { f ->
                        FilterChip(selected = field == f, onClick = { field = f }, label = { Text(f.name) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SelectLines.MatchMode.entries.forEach { m ->
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.name) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    SelectLines.Action.entries.forEach { a ->
                        FilterChip(selected = action == a, onClick = { action = a }, label = { Text(a.name) })
                    }
                }
                SgmyCheckRow(stringResource(R.string.dlg_select_lines_invert), invert) { invert = it }
            }
        },
        confirmButton = {
            Button(onClick = {
                onApply(SelectLines.Criteria(pattern = pattern, field = field, matchMode = mode, invertMatch = invert, action = action))
            }) { Text(stringResource(R.string.dlg_select_lines_run)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
private fun StyleReplaceDialog(
    styleNames: List<String>,
    hasSelection: Boolean,
    onApply: (String, String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var from by remember { mutableStateOf(styleNames.firstOrNull() ?: "Default") }
    var to by remember { mutableStateOf(styleNames.lastOrNull() ?: "Default") }
    var selOnly by remember { mutableStateOf(hasSelection) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_style_replace_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = from, onValueChange = { from = it }, label = { Text(stringResource(R.string.dlg_style_replace_from)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = to, onValueChange = { to = it }, label = { Text(stringResource(R.string.dlg_style_replace_to)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (hasSelection) SgmyCheckRow(stringResource(R.string.dlg_style_replace_selected_only), selOnly) { selOnly = it }
            }
        },
        confirmButton = { Button(onClick = { onApply(from, to, selOnly) }) { Text(stringResource(R.string.dlg_style_replace_apply)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
private fun ShiftTimesDialog(
    hasSelection: Boolean,
    onApply: (Long, ShiftTarget, Boolean, Boolean) -> Unit,
    onOpenPostProcess: () -> Unit,
    onDismiss: () -> Unit,
) {
    var msText by remember { mutableStateOf("500") }
    var backward by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf(ShiftTarget.BOTH) }
    var afterActive by remember { mutableStateOf(false) }
    var selOnly by remember { mutableStateOf(hasSelection) }
    // 非法偏移不再悄悄当作 0ms 应用
    val msValid = (InputParse.long(msText) ?: -1L) >= 0L
    val invalidNumberText = stringResource(R.string.input_invalid_number)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_shift_times_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = msText,
                    onValueChange = { msText = it },
                    label = { Text(stringResource(R.string.dlg_shift_times_offset)) },
                    singleLine = true,
                    isError = !msValid,
                    supportingText = if (!msValid) ({ Text(invalidNumberText) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !backward, onClick = { backward = false }, label = { Text(stringResource(R.string.dlg_shift_times_later)) })
                    FilterChip(selected = backward, onClick = { backward = true }, label = { Text(stringResource(R.string.dlg_shift_times_earlier)) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = target == ShiftTarget.BOTH, onClick = { target = ShiftTarget.BOTH }, label = { Text(stringResource(R.string.dlg_shift_times_both)) })
                    FilterChip(selected = target == ShiftTarget.START, onClick = { target = ShiftTarget.START }, label = { Text(stringResource(R.string.dlg_shift_times_start)) })
                    FilterChip(selected = target == ShiftTarget.END, onClick = { target = ShiftTarget.END }, label = { Text(stringResource(R.string.dlg_shift_times_end)) })
                }
                SgmyCheckRow(stringResource(R.string.dlg_shift_times_after_active), afterActive) { afterActive = it }
                if (hasSelection) SgmyCheckRow(stringResource(R.string.dlg_shift_times_selected_only), selOnly) { selOnly = it }
                TextButton(onClick = onOpenPostProcess) { Text(stringResource(R.string.dlg_shift_times_open_post_process)) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val absMs = InputParse.long(msText) ?: 0L
                onApply(if (backward) -absMs else absMs, target, afterActive, selOnly)
            }, enabled = msValid) { Text(stringResource(R.string.dlg_shift_times_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
private fun KanjiTimerDialog(
    styleNames: List<String>,
    onApply: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var src by remember { mutableStateOf(styleNames.firstOrNull() ?: "Default") }
    var dst by remember { mutableStateOf(styleNames.lastOrNull() ?: "Default") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_kanji_timer_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.dlg_kanji_timer_desc), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = src, onValueChange = { src = it }, label = { Text(stringResource(R.string.dlg_kanji_timer_source)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = dst, onValueChange = { dst = it }, label = { Text(stringResource(R.string.dlg_kanji_timer_target)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { Button(onClick = { onApply(src, dst) }) { Text(stringResource(R.string.dlg_kanji_timer_apply)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
private fun FramerateConvertDialog(
    onApply: (Double, Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var fromText by remember { mutableStateOf("23.976") }
    var toText by remember { mutableStateOf("25.0") }
    // 原先非法输入时按钮可用但点击无任何反应；现在标红并禁用
    val fromValid = InputParse.double(fromText)?.let { it > 0 } == true
    val toValid = InputParse.double(toText)?.let { it > 0 } == true
    val invalidNumberText = stringResource(R.string.input_invalid_number)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_framerate_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.dlg_framerate_desc),
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(value = fromText, onValueChange = { fromText = it }, label = { Text(stringResource(R.string.dlg_framerate_from)) }, singleLine = true, isError = !fromValid, supportingText = if (!fromValid) ({ Text(invalidNumberText) }) else null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = toText, onValueChange = { toText = it }, label = { Text(stringResource(R.string.dlg_framerate_to)) }, singleLine = true, isError = !toValid, supportingText = if (!toValid) ({ Text(invalidNumberText) }) else null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FramerateConverter.PRESETS.forEach { (lbl, v) ->
                        FilterChip(selected = toText == lbl, onClick = { toText = v.toString() }, label = { Text(lbl) })
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val f = InputParse.double(fromText)?.takeIf { it > 0 }
                val t = InputParse.double(toText)?.takeIf { it > 0 }
                if (f != null && t != null) onApply(f, t)
            }, enabled = fromValid && toValid) { Text(stringResource(R.string.dlg_framerate_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
private fun ResampleResolutionDialog(
    currentW: String,
    currentH: String,
    onApply: (Int, Int, Boolean, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var toW by remember { mutableStateOf("1920") }
    var toH by remember { mutableStateOf("1080") }
    var scalePos by remember { mutableStateOf(true) }
    var scaleBord by remember { mutableStateOf(true) }
    // 非法尺寸不再悄悄回退到 1920×1080：标红并禁用应用
    val wValid = (InputParse.int(toW) ?: 0) >= 16
    val hValid = (InputParse.int(toH) ?: 0) >= 16
    val sizeErr = stringResource(R.string.input_invalid_int_range, 16, 7680)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_resample_title, currentW, currentH)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = toW, onValueChange = { toW = it }, label = { Text(stringResource(R.string.dlg_resample_width)) }, singleLine = true, isError = !wValid, supportingText = if (!wValid) ({ Text(sizeErr) }) else null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next), modifier = Modifier.weight(1f))
                    OutlinedTextField(value = toH, onValueChange = { toH = it }, label = { Text(stringResource(R.string.dlg_resample_height)) }, singleLine = true, isError = !hValid, supportingText = if (!hValid) ({ Text(sizeErr) }) else null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    listOf("1920" to "1080", "3840" to "2160", "1280" to "720", "1080" to "1920").forEach { (w, h) ->
                        FilterChip(selected = toW == w && toH == h, onClick = { toW = w; toH = h }, label = { Text("${w}×$h") })
                    }
                }
                SgmyCheckRow(stringResource(R.string.dlg_resample_scale_pos), scalePos) { scalePos = it }
                SgmyCheckRow(stringResource(R.string.dlg_resample_scale_border), scaleBord) { scaleBord = it }
            }
        },
        confirmButton = {
            Button(onClick = {
                onApply(InputParse.int(toW) ?: 1920, InputParse.int(toH) ?: 1080, scalePos, scaleBord)
            }, enabled = wValid && hValid) { Text(stringResource(R.string.dlg_resample_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
private fun KaraokeGeneratorDialog(
    onApply: (KaraokeMode, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember { mutableStateOf(KaraokeMode.BY_CHAR) }
    var useKf by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_karaoke_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mode == KaraokeMode.BY_CHAR, onClick = { mode = KaraokeMode.BY_CHAR }, label = { Text(stringResource(R.string.dlg_karaoke_by_char)) })
                    FilterChip(selected = mode == KaraokeMode.BY_WORD, onClick = { mode = KaraokeMode.BY_WORD }, label = { Text(stringResource(R.string.dlg_karaoke_by_word)) })
                }
                SgmyCheckRow(stringResource(R.string.dlg_karaoke_use_kf), useKf) { useKf = it }
            }
        },
        confirmButton = { Button(onClick = { onApply(mode, useKf) }) { Text(stringResource(R.string.dlg_karaoke_apply)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

