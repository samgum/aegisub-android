package io.github.samgum.aegisub.ui.workspace.dialogs

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.data.repository.Bookmark
import io.github.samgum.aegisub.data.repository.Snapshot
import io.github.samgum.aegisub.data.settings.UserSettings
import io.github.samgum.aegisub.domain.edit.FontsCollectorAnalyzer
import io.github.samgum.aegisub.domain.edit.FramerateConverter
import io.github.samgum.aegisub.domain.edit.KanjiTimer
import io.github.samgum.aegisub.domain.edit.KaraokeMatcher
import io.github.samgum.aegisub.domain.edit.KaraokeMode
import io.github.samgum.aegisub.domain.edit.KaraokeSyllables
import io.github.samgum.aegisub.domain.edit.ResolutionResampler
import io.github.samgum.aegisub.domain.edit.SelectLines
import io.github.samgum.aegisub.domain.edit.ShiftTarget
import io.github.samgum.aegisub.domain.edit.TimeShift
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AttachmentGroup
import io.github.samgum.aegisub.domain.time.SubTime
import io.github.samgum.aegisub.feature.editor.components.StylingAssistantSheet
import io.github.samgum.aegisub.feature.editor.components.TranslationAssistantSheet
import io.github.samgum.aegisub.feature.editor.styles.listSystemFonts
import io.github.samgum.aegisub.feature.preview.PlaybackState
import io.github.samgum.aegisub.ui.input.InputParse
import io.github.samgum.aegisub.ui.workspace.WorkspaceUiState
import io.github.samgum.aegisub.ui.workspace.WorkspaceViewModel
import io.github.samgum.aegisub.ui.workspace.components.WorkspaceDialogType
import io.github.samgum.aegisub.ui.workspace.safeFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * 统一工作台全量对话框调度中心（桌面 Aegisub 全标准功能 + SGMY 扩展工作站一键路由）。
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
        // -------- SGMY 独家扩展工具集 --------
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
            onApplyVariant = viewModel::applyChineseVariant,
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
            selectedIds = selectedIds,
            onApplyEvents = { updated -> viewModel.applyEventsReplaced(updated, "ai-workstation") },
        )

        WorkspaceDialogType.SGMY_LYRICS_WORKBENCH -> SgmyLyricsWorkbenchDialog(
            events = script.events,
            selectedIds = selectedIds,
            onApplyEvents = { updated -> viewModel.applyEventsReplaced(updated, "lyrics-workbench") },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.SGMY_COLLAB -> SgmyCollabDialog(
            controller = viewModel.collabController,
            activeEventId = activeEvent?.id,
            onCreateRoom = viewModel::createCollabRoom,
            onJoinRoom = viewModel::joinCollabRoom,
            onLeaveRoom = viewModel::leaveCollabRoom,
            onToggleLockActiveLine = viewModel::toggleLockActiveLine,
            onSendChat = viewModel::sendCollabChat,
            onDismiss = dismiss,
        )

        // -------- 桌面 Aegisub 全量专业对话框 --------
        WorkspaceDialogType.EXPORT -> ExportPipelineDialog(
            onConfirm = { cfg ->
                dismiss()
                onExportConfigured(cfg)
            },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.PROPERTIES -> ScriptPropertiesDialog(
            script = script,
            playback = playback,
            onApply = { changes ->
                viewModel.applyScriptInfo(changes)
                dismiss()
            },
            onOpenResample = { onSwitchDialog(WorkspaceDialogType.RESAMPLE_RESOLUTION) },
            onDismiss = dismiss,
        )

        WorkspaceDialogType.FONTS_COLLECTOR -> {
            val vmState by viewModel.uiState.collectAsStateWithLifecycle()
            val projName = (vmState as? WorkspaceUiState.Ready)?.projectName ?: "subtitles"
            FontsCollectorDialog(
                script = script,
                projectName = projName,
                usages = remember(script) { viewModel.analyzeFonts() },
                onEmbedSystemFonts = viewModel::embedCollectedFonts,
                onPostBanner = { msg -> viewModel.postBanner(msg) },
                onDismiss = dismiss,
            )
        }

        WorkspaceDialogType.ATTACHMENTS -> AttachmentsDialog(
            attachments = script.attachments,
            onAddAttachment = viewModel::addAttachment,
            onRemoveAttachment = viewModel::removeAttachment,
            onDismiss = dismiss,
            onEmbedMultiple = viewModel::embedAttachmentsBatch,
            onDeleteBatch = viewModel::deleteAttachmentsBatch,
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

        WorkspaceDialogType.MKV_IMPORT,
        WorkspaceDialogType.MKV_AUTO_PROMPT,
        -> {
            val isAutoPrompt = dialogType == WorkspaceDialogType.MKV_AUTO_PROMPT
            MkvImportDialog(
                state = viewModel.mkvImport.collectAsStateWithLifecycle().value,
                onLoadInfo = viewModel::loadMkvInfo,
                onImportTrack = { trackNumber ->
                    viewModel.importMkvTrack(trackNumber)
                    if (isAutoPrompt) dismiss()
                },
                onImportAttachments = {
                    viewModel.importMkvAttachments()
                    if (isAutoPrompt) dismiss()
                },
                onDismiss = dismiss,
                autoDetectedFromVideo = isAutoPrompt,
                onImportFontsOnly = {
                    viewModel.importMkvFontsOnly()
                    if (isAutoPrompt) dismiss()
                },
            )
        }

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
            fps = playback.fps,
            shiftHistoryJson = settings.shiftHistoryJson,
            onApplyAdvanced = { amount, byFrames, target, scope, shiftInlineTags ->
                viewModel.shiftTimesAdvanced(amount, byFrames, target, scope, shiftInlineTags)
                dismiss()
            },
            onClearHistory = viewModel::clearShiftHistory,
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
            events = script.events,
            styleNames = script.styles.map { it.name },
            onBatchApply = { src, dst ->
                viewModel.applyKanjiTimer(src, dst)
                dismiss()
            },
            onInteractiveApply = { updatedEvents, acceptedCount ->
                viewModel.applyEventsReplaced(updatedEvents, "kanji-timer")
                viewModel.postBanner(R.string.wsp_p_vm_kanji_interactive_applied, acceptedCount)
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
            script = script,
            playback = playback,
            onApplyAdvanced = { fromW, fromH, toW, toH, scalePos, scaleBord, aspectMode, margins, srcMatrix, dstMatrix ->
                viewModel.resampleResolutionAdvanced(
                    fromW = fromW,
                    fromH = fromH,
                    toW = toW,
                    toH = toH,
                    scalePositions = scalePos,
                    scaleBorders = scaleBord,
                    aspectMode = aspectMode,
                    margins = margins,
                    sourceMatrix = srcMatrix,
                    destMatrix = dstMatrix,
                )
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
                var autoSeek by remember { mutableStateOf(true) }
                val pos = script.events.indexOfFirst { it.id == ev.id }.coerceAtLeast(0)
                StylingAssistantSheet(
                    event = ev,
                    position = pos,
                    total = script.events.size,
                    styles = script.styles,
                    onAssign = { styleName ->
                        viewModel.updateEventStyle(ev.id, styleName)
                        viewModel.stepNextEvent(seekMedia = autoSeek)
                    },
                    onPrev = { viewModel.stepPrevEvent(seekMedia = autoSeek) },
                    onNext = { viewModel.stepNextEvent(seekMedia = autoSeek) },
                    onDismiss = dismiss,
                    onPreviewStyle = { styleName -> viewModel.updateEventStyle(ev.id, styleName) },
                    onPlayAudio = viewModel::playActiveLine,
                    onPlayVideo = viewModel::playActiveLine,
                    autoSeek = autoSeek,
                    onAutoSeekChange = { autoSeek = it },
                )
            }
        }

        WorkspaceDialogType.TRANSLATION_ASSISTANT -> {
            val ev = activeEvent ?: script.events.firstOrNull()
            if (ev == null) {
                LaunchedEffect(Unit) { dismiss() }
            } else {
                var autoSeek by remember { mutableStateOf(true) }
                val pos = script.events.indexOfFirst { it.id == ev.id }.coerceAtLeast(0)
                TranslationAssistantSheet(
                    event = ev,
                    position = pos,
                    total = script.events.size,
                    onSave = { orig, trans ->
                        viewModel.setTranslation(ev.id, orig, trans)
                        viewModel.stepNextEvent(seekMedia = autoSeek)
                    },
                    onPrev = { viewModel.stepPrevEvent(seekMedia = autoSeek) },
                    onNext = { viewModel.stepNextEvent(seekMedia = autoSeek) },
                    onDismiss = dismiss,
                    onCommitEventText = { id, newText ->
                        viewModel.setEventTextDirect(id, newText)
                        viewModel.stepNextEvent(seekMedia = autoSeek)
                    },
                    onCommitTranslation = { id, actor, newText ->
                        viewModel.setTranslation(id, actor, newText)
                        viewModel.stepNextEvent(seekMedia = autoSeek)
                    },
                    onPlayAudio = viewModel::playActiveLine,
                    onPlayVideo = viewModel::playActiveLine,
                    autoSeek = autoSeek,
                    onAutoSeekChange = { autoSeek = it },
                )
            }
        }
    }
}

private val YCBCR_MATRIX_CHOICES = listOf(
    "None",
    "TV.601",
    "PC.601",
    "TV.709",
    "PC.709",
    "TV.2020",
    "PC.2020",
)

@Composable
private fun ScriptPropertiesDialog(
    script: AssScript,
    playback: PlaybackState,
    onApply: (Map<String, String>) -> Unit,
    onOpenResample: () -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf(script.getScriptInfo("Title") ?: "") }
    var resX by remember { mutableStateOf(script.getScriptInfo("PlayResX") ?: "1920") }
    var resY by remember { mutableStateOf(script.getScriptInfo("PlayResY") ?: "1080") }
    var layoutResX by remember { mutableStateOf(script.getScriptInfo("LayoutResX") ?: "") }
    var layoutResY by remember { mutableStateOf(script.getScriptInfo("LayoutResY") ?: "") }
    var wrapStyle by remember {
        mutableStateOf(
            script.getScriptInfo("WrapStyle")?.trim()?.takeIf { it in listOf("0", "1", "2", "3") } ?: "0",
        )
    }
    var wrapMenuOpen by remember { mutableStateOf(false) }
    var scaledBorder by remember {
        mutableStateOf((script.getScriptInfo("ScaledBorderAndShadow") ?: "yes").equals("yes", true))
    }
    var ycbcr by remember { mutableStateOf(script.getScriptInfo("YCbCr Matrix")?.ifBlank { "TV.709" } ?: "TV.709") }

    // 7 大标准 ASS 署名与制作信息字段
    var author by remember { mutableStateOf(script.getScriptInfo("Original Script") ?: "") }
    var translator by remember { mutableStateOf(script.getScriptInfo("Original Translation") ?: "") }
    var origEditing by remember { mutableStateOf(script.getScriptInfo("Original Editing") ?: "") }
    var origTiming by remember { mutableStateOf(script.getScriptInfo("Original Timing") ?: "") }
    var synchPoint by remember { mutableStateOf(script.getScriptInfo("Synch Point") ?: "") }
    var updatedBy by remember { mutableStateOf(script.getScriptInfo("Script Updated By") ?: "") }
    var updateDetails by remember { mutableStateOf(script.getScriptInfo("Update Details") ?: "") }

    val hasVideoSize = playback.videoWidth > 0 && playback.videoHeight > 0
    val resXValid = (InputParse.int(resX) ?: 0) >= 1
    val resYValid = (InputParse.int(resY) ?: 0) >= 1
    val layoutResXValid = layoutResX.isBlank() || (InputParse.int(layoutResX) ?: 0) >= 1
    val layoutResYValid = layoutResY.isBlank() || (InputParse.int(layoutResY) ?: 0) >= 1
    val wrapValid = (InputParse.int(wrapStyle) ?: -1) in 0..3
    val invalidNumberText = stringResource(R.string.input_invalid_number)

    val wrapOptions = listOf(
        "0" to stringResource(R.string.wsp_p_prop_wrap_0),
        "1" to stringResource(R.string.wsp_p_prop_wrap_1),
        "2" to stringResource(R.string.wsp_p_prop_wrap_2),
        "3" to stringResource(R.string.wsp_p_prop_wrap_3),
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_properties_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.dlg_properties_title_field)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                // PlayResX × PlayResY + From video + 预设芯片
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = resX,
                        onValueChange = { resX = it },
                        label = { Text(stringResource(R.string.dlg_properties_play_res_x)) },
                        singleLine = true,
                        isError = !resXValid,
                        supportingText = if (!resXValid) ({ Text(invalidNumberText) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = resY,
                        onValueChange = { resY = it },
                        label = { Text(stringResource(R.string.dlg_properties_play_res_y)) },
                        singleLine = true,
                        isError = !resYValid,
                        supportingText = if (!resYValid) ({ Text(invalidNumberText) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    if (hasVideoSize) {
                        FilledTonalButton(
                            onClick = {
                                resX = playback.videoWidth.toString()
                                resY = playback.videoHeight.toString()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text(
                                stringResource(R.string.wsp_p_prop_from_video, playback.videoWidth, playback.videoHeight),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    listOf("1920" to "1080", "3840" to "2160", "1280" to "720", "1080" to "1920").forEach { (w, h) ->
                        FilterChip(selected = resX == w && resY == h, onClick = { resX = w; resY = h }, label = { Text("${w}×$h") })
                    }
                }

                // LayoutResX × LayoutResY + From video
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = layoutResX,
                        onValueChange = { layoutResX = it },
                        label = { Text(stringResource(R.string.wsp_p_prop_layout_res_x)) },
                        singleLine = true,
                        isError = !layoutResXValid,
                        supportingText = if (!layoutResXValid) ({ Text(invalidNumberText) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = layoutResY,
                        onValueChange = { layoutResY = it },
                        label = { Text(stringResource(R.string.wsp_p_prop_layout_res_y)) },
                        singleLine = true,
                        isError = !layoutResYValid,
                        supportingText = if (!layoutResYValid) ({ Text(invalidNumberText) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (hasVideoSize) {
                    FilledTonalButton(
                        onClick = {
                            layoutResX = playback.videoWidth.toString()
                            layoutResY = playback.videoHeight.toString()
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Text(
                            stringResource(R.string.wsp_p_prop_from_video, playback.videoWidth, playback.videoHeight),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }

                // 描述式 WrapStyle (0..3) 下拉选择器
                Text(stringResource(R.string.dlg_properties_wrap_style), style = MaterialTheme.typography.labelMedium)
                Box(Modifier.fillMaxWidth()) {
                    val activeWrapDesc = wrapOptions.firstOrNull { it.first == wrapStyle }?.second ?: wrapStyle
                    OutlinedButton(onClick = { wrapMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(activeWrapDesc, maxLines = 1)
                    }
                    DropdownMenu(expanded = wrapMenuOpen, onDismissRequest = { wrapMenuOpen = false }) {
                        wrapOptions.forEach { (code, desc) ->
                            DropdownMenuItem(
                                text = { Text(desc) },
                                onClick = {
                                    wrapStyle = code
                                    wrapMenuOpen = false
                                },
                            )
                        }
                    }
                }

                // YCbCr Matrix 7 档标准色彩空间芯片
                Text(stringResource(R.string.dlg_properties_ycbcr), style = MaterialTheme.typography.labelMedium)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    YCBCR_MATRIX_CHOICES.forEach { mat ->
                        FilterChip(
                            selected = ycbcr.equals(mat, ignoreCase = true),
                            onClick = { ycbcr = mat },
                            label = { Text(mat, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                SgmyCheckRow(stringResource(R.string.dlg_properties_scaled_border), scaledBorder) { scaledBorder = it }
                TextButton(onClick = onOpenResample) { Text(stringResource(R.string.dlg_properties_open_resample)) }

                HorizontalDivider()

                // 标准 ASS 署名字段（Original Script / Translation + 5 项标准协作历史字段）
                OutlinedTextField(value = author, onValueChange = { author = it }, label = { Text(stringResource(R.string.dlg_properties_author)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = translator, onValueChange = { translator = it }, label = { Text(stringResource(R.string.dlg_properties_translator)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = origEditing, onValueChange = { origEditing = it }, label = { Text(stringResource(R.string.wsp_p_prop_orig_editing)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = origTiming, onValueChange = { origTiming = it }, label = { Text(stringResource(R.string.wsp_p_prop_orig_timing)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = synchPoint, onValueChange = { synchPoint = it }, label = { Text(stringResource(R.string.wsp_p_prop_synch_point)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = updatedBy, onValueChange = { updatedBy = it }, label = { Text(stringResource(R.string.wsp_p_prop_updated_by)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = updateDetails, onValueChange = { updateDetails = it }, label = { Text(stringResource(R.string.wsp_p_prop_update_details)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onApply(
                        linkedMapOf(
                            "Title" to title,
                            "PlayResX" to (InputParse.int(resX) ?: 1920).toString(),
                            "PlayResY" to (InputParse.int(resY) ?: 1080).toString(),
                            "LayoutResX" to (InputParse.int(layoutResX)?.toString() ?: ""),
                            "LayoutResY" to (InputParse.int(layoutResY)?.toString() ?: ""),
                            "WrapStyle" to wrapStyle.trim().ifEmpty { "0" },
                            "ScaledBorderAndShadow" to if (scaledBorder) "yes" else "no",
                            "YCbCr Matrix" to ycbcr.trim().ifEmpty { "TV.709" },
                            "Original Script" to author,
                            "Original Translation" to translator,
                            "Original Editing" to origEditing,
                            "Original Timing" to origTiming,
                            "Synch Point" to synchPoint,
                            "Script Updated By" to updatedBy,
                            "Update Details" to updateDetails,
                        ),
                    )
                },
                enabled = resXValid && resYValid && layoutResXValid && layoutResYValid && wrapValid,
            ) { Text(stringResource(R.string.dlg_properties_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

private const val MAX_FONT_EMBED_FILE_BYTES = 32L * 1024L * 1024L

private fun normalizeCollectorFontKey(name: String): String =
    name.trim().removePrefix("@").lowercase(Locale.ROOT)
        .replace(" ", "")
        .replace("_", "")
        .replace("-", "")

/** 只按偏移量读取 TTF/OTF/TTC 头部 `name` 表（单文件只读数 KB，绝不将数十 MB 的 CJK TTC 整块载入堆内存）。 */
private fun readSfntFamilyNamesLightweight(file: File): Set<String> {
    if (!file.isFile || file.length() < 16L) return emptySet()
    val out = LinkedHashSet<String>()
    runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val fileLen = raf.length()
            fun parseAt(baseOff: Long) {
                if (baseOff < 0L || baseOff + 12L > fileLen) return
                raf.seek(baseOff)
                val hdr = ByteArray(12)
                raf.readFully(hdr)
                val hdrBuf = ByteBuffer.wrap(hdr)
                val ver = hdrBuf.getInt(0)
                if (ver != 0x00010000 && ver != 0x4F54544F && ver != 0x74727565) return
                val numTables = (hdrBuf.getShort(4).toInt() and 0xFFFF).coerceAtMost(256)
                if (numTables <= 0 || baseOff + 12L + numTables * 16L > fileLen) return
                val dirBytes = ByteArray(numTables * 16)
                raf.readFully(dirBytes)
                val dirBuf = ByteBuffer.wrap(dirBytes)
                var nameOff = -1L
                var nameLen = 0
                for (t in 0 until numTables) {
                    val p = t * 16
                    if (dirBuf.getInt(p) == 0x6E616D65) { // 'name'
                        nameOff = dirBuf.getInt(p + 8).toLong() and 0xFFFFFFFFL
                        nameLen = dirBuf.getInt(p + 12)
                        break
                    }
                }
                if (nameOff < 0L || nameLen !in 6..262_144 || nameOff + nameLen > fileLen) return
                raf.seek(nameOff)
                val tbl = ByteArray(nameLen)
                raf.readFully(tbl)
                val tBuf = ByteBuffer.wrap(tbl)
                val count = (tBuf.getShort(2).toInt() and 0xFFFF).coerceAtMost(512)
                val strBase = tBuf.getShort(4).toInt() and 0xFFFF
                for (i in 0 until count) {
                    val rec = 6 + i * 12
                    if (rec + 12 > nameLen) break
                    val platformId = tBuf.getShort(rec).toInt() and 0xFFFF
                    val nameId = tBuf.getShort(rec + 6).toInt() and 0xFFFF
                    if (nameId != 1 && nameId != 4 && nameId != 6 && nameId != 16) continue
                    val sLen = tBuf.getShort(rec + 8).toInt() and 0xFFFF
                    val sOff = strBase + (tBuf.getShort(rec + 10).toInt() and 0xFFFF)
                    if (sLen <= 0 || sOff < 0 || sOff + sLen > nameLen) continue
                    val decoded = when (platformId) {
                        0, 3 -> String(tbl, sOff, sLen, Charsets.UTF_16BE)
                        1 -> String(tbl, sOff, sLen, Charsets.ISO_8859_1)
                        else -> continue
                    }.trim('\u0000', ' ')
                    if (decoded.isNotEmpty()) out += decoded
                }
            }

            val magicBuf = ByteArray(12)
            raf.readFully(magicBuf)
            val mWrap = ByteBuffer.wrap(magicBuf)
            if (mWrap.getInt(0) == 0x74746366) { // 'ttcf'
                val numFonts = mWrap.getInt(8).coerceIn(0, 64)
                if (numFonts > 0 && 12L + numFonts * 4L <= fileLen) {
                    val offs = ByteArray(numFonts * 4)
                    raf.readFully(offs)
                    val oWrap = ByteBuffer.wrap(offs)
                    for (f in 0 until numFonts) {
                        parseAt(oWrap.getInt(f * 4).toLong() and 0xFFFFFFFFL)
                    }
                }
            } else {
                parseAt(0L)
            }
        }
    }
    return out
}

private fun scanDeviceSystemFontIndex(): Map<String, File> {
    val index = HashMap<String, File>()
    // 1. 先合并 listSystemFonts()（包含 /system/etc/fonts.xml 家族名与 SystemFonts API）
    runCatching { listSystemFonts() }.getOrDefault(emptyList()).forEach { pf ->
        val f = pf.file ?: return@forEach
        if (f.isFile && f.canRead()) {
            index.putIfAbsent(normalizeCollectorFontKey(pf.family), f)
            index.putIfAbsent(normalizeCollectorFontKey(f.name.substringBeforeLast('.')), f)
        }
    }
    // 2. 扫描 /system/fonts 全部字库文件的 SFNT name 表（覆盖中英日多语言家族名与 PostScript 名）
    val sysDir = File("/system/fonts")
    val sysFiles = runCatching { sysDir.listFiles()?.toList().orEmpty() }.getOrDefault(emptyList())
    for (f in sysFiles.sortedBy { it.name }) {
        if (!f.isFile || !f.canRead()) continue
        index.putIfAbsent(normalizeCollectorFontKey(f.name.substringBeforeLast('.')), f)
        for (sfntName in readSfntFamilyNamesLightweight(f)) {
            val k = normalizeCollectorFontKey(sfntName)
            if (k.isNotEmpty()) index.putIfAbsent(k, f)
        }
    }
    return index
}

@Composable
private fun FontsCollectorDialog(
    script: AssScript,
    projectName: String,
    usages: List<FontsCollectorAnalyzer.FontUsage>,
    onEmbedSystemFonts: (List<Pair<String, ByteArray>>) -> Unit,
    onPostBanner: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(true) }
    var systemFontIndex by remember { mutableStateOf<Map<String, File>>(emptyMap()) }
    var busyAction by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        systemFontIndex = withContext(Dispatchers.IO) { scanDeviceSystemFontIndex() }
        scanning = false
    }

    val matchedSystemByUsage = remember(usages, systemFontIndex) {
        buildMap<String, File> {
            for (u in usages) {
                val sysFile = systemFontIndex[normalizeCollectorFontKey(u.fontName)]
                if (sysFile != null) put(u.fontName, sysFile)
            }
        }
    }

    val embeddedCount = remember(usages) { usages.count { it.isEmbedded } }
    val readyCount = remember(usages, matchedSystemByUsage) {
        usages.count { it.isEmbedded || it.fontName in matchedSystemByUsage }
    }
    val missingCount = (usages.size - readyCount).coerceAtLeast(0)

    // 尚未内嵌到 [Fonts] 但已在系统字库匹配到的字体文件（按物理路径去重）
    val embeddableSystemFiles = remember(usages, matchedSystemByUsage) {
        val seenPaths = HashSet<String>()
        buildList<File> {
            for (u in usages) {
                if (!u.isEmbedded) {
                    val f = matchedSystemByUsage[u.fontName]
                    if (f != null && f.length() in 1L..MAX_FONT_EMBED_FILE_BYTES && seenPaths.add(f.absolutePath)) {
                        add(f)
                    }
                }
            }
        }
    }

    // 可打包导出为 .zip 的全部已就绪字体数量（内嵌 [Fonts] 附件 + 系统匹配字库）
    val exportableFontCount = remember(script.attachments, matchedSystemByUsage) {
        val embeddedFonts = script.attachments.count { it.group == AttachmentGroup.FONT }
        val distinctSys = matchedSystemByUsage.values.map { it.absolutePath }.distinct().size
        embeddedFonts + distinctSys
    }

    val zipExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri: Uri? ->
        if (uri != null) {
            busyAction = true
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val collected = ArrayList<Pair<String, ByteArray>>()
                        val usedNames = HashSet<String>()
                        for (att in script.attachments) {
                            if (att.group != AttachmentGroup.FONT) continue
                            val bytes = runCatching { att.decodeBytes() }.getOrNull() ?: continue
                            if (bytes.isNotEmpty() && usedNames.add(att.displayFileName.lowercase(Locale.ROOT))) {
                                collected += (att.displayFileName to bytes)
                            }
                        }
                        val seenSysPaths = HashSet<String>()
                        for (f in matchedSystemByUsage.values) {
                            if (!seenSysPaths.add(f.absolutePath)) continue
                            if (f.length() !in 1L..(64L * 1024L * 1024L)) continue
                            val bytes = runCatching { f.readBytes() }.getOrNull() ?: continue
                            if (bytes.isNotEmpty()) {
                                collected += (f.name to bytes)
                            }
                        }
                        val zipBytes = FontsCollectorAnalyzer.buildFontsZip(collected)
                        val stream = context.contentResolver.openOutputStream(uri)
                            ?: error("Cannot open zip output stream")
                        stream.use { it.write(zipBytes) }
                        collected.size
                    }
                }
                busyAction = false
                result.onSuccess { count ->
                    onPostBanner(context.getString(R.string.wsp_p_fonts_zip_done, count))
                }.onFailure { err ->
                    onPostBanner(err.message ?: err.javaClass.simpleName)
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_fonts_title, usages.size)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (scanning) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.wsp_p_fonts_scanning), style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Surface(
                        color = if (missingCount == 0) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.wsp_p_fonts_summary, readyCount, usages.size, embeddedCount, missingCount),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }

                if (!scanning && usages.isNotEmpty()) {
                    Button(
                        enabled = exportableFontCount > 0 && !busyAction,
                        onClick = { zipExportLauncher.launch("${safeFileName(projectName)}_fonts.zip") },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.wsp_p_fonts_export_zip, exportableFontCount))
                    }
                    FilledTonalButton(
                        enabled = embeddableSystemFiles.isNotEmpty() && !busyAction,
                        onClick = {
                            busyAction = true
                            scope.launch {
                                val files = withContext(Dispatchers.IO) {
                                    embeddableSystemFiles.mapNotNull { f ->
                                        runCatching { f.name to f.readBytes() }.getOrNull()
                                    }
                                }
                                busyAction = false
                                if (files.isNotEmpty()) {
                                    onEmbedSystemFonts(files)
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.wsp_p_fonts_embed_system, embeddableSystemFiles.size))
                    }
                }

                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(usages, key = { it.fontName }) { u ->
                        val matchedSys = matchedSystemByUsage[u.fontName]
                        val isOk = u.isEmbedded || matchedSys != null
                        val badgeLabel = when {
                            u.isEmbedded -> stringResource(R.string.wsp_p_fonts_badge_embedded)
                            matchedSys != null -> stringResource(R.string.wsp_p_fonts_badge_system)
                            else -> stringResource(R.string.wsp_p_fonts_badge_missing)
                        }
                        val badgeBg = if (isOk) Color(0xFF166534) else MaterialTheme.colorScheme.error
                        val badgeFg = if (isOk) Color.White else MaterialTheme.colorScheme.onError

                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    u.fontName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                )
                                if (!scanning) {
                                    Surface(color = badgeBg, shape = MaterialTheme.shapes.extraSmall) {
                                        Text(
                                            text = badgeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = badgeFg,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                stringResource(R.string.wsp_p_fonts_glyphs, u.usedCodePoints.size) +
                                    " · " + stringResource(R.string.dlg_fonts_usage, u.activeDialogueCount, u.inlineOverrideCount),
                                style = MaterialTheme.typography.labelSmall,
                            )
                            if (u.usedInStyles.isNotEmpty()) {
                                Text(
                                    stringResource(R.string.dlg_fonts_styles, u.usedInStyles.joinToString(", ")),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (u.sampleRows.isNotEmpty()) {
                                Text(
                                    stringResource(R.string.dlg_fonts_sample_rows, u.sampleRows.joinToString(", #")),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                            HorizontalDivider(Modifier.padding(top = 4.dp))
                        }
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
private fun SelectLines.Field.localizedLabel(): String = when (this) {
    SelectLines.Field.TEXT -> stringResource(R.string.wsp_p_sel_field_text)
    SelectLines.Field.STRIPPED_TEXT -> stringResource(R.string.wsp_p_sel_field_stripped)
    SelectLines.Field.STYLE -> stringResource(R.string.wsp_p_sel_field_style)
    SelectLines.Field.ACTOR -> stringResource(R.string.wsp_p_sel_field_actor)
    SelectLines.Field.EFFECT -> stringResource(R.string.wsp_p_sel_field_effect)
}

@Composable
private fun SelectLines.MatchMode.localizedLabel(): String = when (this) {
    SelectLines.MatchMode.CONTAINS -> stringResource(R.string.wsp_p_sel_mode_contains)
    SelectLines.MatchMode.EXACT -> stringResource(R.string.wsp_p_sel_mode_exact)
    SelectLines.MatchMode.REGEX -> stringResource(R.string.wsp_p_sel_mode_regex)
}

@Composable
private fun SelectLines.CommentFilter.localizedLabel(): String = when (this) {
    SelectLines.CommentFilter.DIALOGUES_ONLY -> stringResource(R.string.wsp_p_sel_filter_dialogues)
    SelectLines.CommentFilter.COMMENTS_ONLY -> stringResource(R.string.wsp_p_sel_filter_comments)
    SelectLines.CommentFilter.BOTH -> stringResource(R.string.wsp_p_sel_filter_both)
}

@Composable
private fun SelectLines.Action.localizedLabel(): String = when (this) {
    SelectLines.Action.SET -> stringResource(R.string.wsp_p_sel_action_set)
    SelectLines.Action.ADD -> stringResource(R.string.wsp_p_sel_action_add)
    SelectLines.Action.SUBTRACT -> stringResource(R.string.wsp_p_sel_action_sub)
    SelectLines.Action.INTERSECT -> stringResource(R.string.wsp_p_sel_action_intersect)
}

@Composable
private fun SelectLinesDialog(
    onApply: (SelectLines.Criteria) -> Unit,
    onDismiss: () -> Unit,
) {
    var pattern by remember { mutableStateOf("") }
    var field by remember { mutableStateOf(SelectLines.Field.TEXT) }
    var mode by remember { mutableStateOf(SelectLines.MatchMode.CONTAINS) }
    var commentFilter by remember { mutableStateOf(SelectLines.CommentFilter.DIALOGUES_ONLY) }
    var action by remember { mutableStateOf(SelectLines.Action.SET) }
    var caseSensitive by remember { mutableStateOf(false) }
    var invert by remember { mutableStateOf(false) }

    val regexValid = mode != SelectLines.MatchMode.REGEX ||
        pattern.isEmpty() ||
        SelectLines.isValidRegex(pattern, caseSensitive)
    val invalidRegexText = stringResource(R.string.input_invalid_regex)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_select_lines_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pattern,
                    onValueChange = { pattern = it },
                    label = { Text(stringResource(R.string.dlg_select_lines_pattern)) },
                    singleLine = true,
                    isError = !regexValid,
                    supportingText = if (!regexValid) ({ Text(invalidRegexText) }) else null,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(stringResource(R.string.wsp_p_sel_section_field), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    SelectLines.Field.entries.forEach { f ->
                        FilterChip(selected = field == f, onClick = { field = f }, label = { Text(f.localizedLabel()) })
                    }
                }

                Text(stringResource(R.string.wsp_p_sel_section_mode), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    SelectLines.MatchMode.entries.forEach { m ->
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.localizedLabel()) })
                    }
                }

                Text(stringResource(R.string.wsp_p_sel_section_filter), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    SelectLines.CommentFilter.entries.forEach { cf ->
                        FilterChip(selected = commentFilter == cf, onClick = { commentFilter = cf }, label = { Text(cf.localizedLabel()) })
                    }
                }

                Text(stringResource(R.string.wsp_p_sel_section_action), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    SelectLines.Action.entries.forEach { a ->
                        FilterChip(selected = action == a, onClick = { action = a }, label = { Text(a.localizedLabel()) })
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { caseSensitive = !caseSensitive }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.wsp_p_sel_case_sensitive), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = caseSensitive, onCheckedChange = { caseSensitive = it })
                }
                SgmyCheckRow(stringResource(R.string.dlg_select_lines_invert), invert) { invert = it }
            }
        },
        confirmButton = {
            Button(
                enabled = regexValid,
                onClick = {
                    onApply(
                        SelectLines.Criteria(
                            pattern = pattern,
                            field = field,
                            matchMode = mode,
                            caseSensitive = caseSensitive,
                            invertMatch = invert,
                            commentFilter = commentFilter,
                            action = action,
                        ),
                    )
                },
            ) { Text(stringResource(R.string.dlg_select_lines_run)) }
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

/** 支持纯毫秒整数（如 `"500"` → 500ms）与 ASS 时间戳（如 `"0:00:01.50"` / `"1.50"` → 1500ms）。 */
private fun parseShiftTimeOrMs(raw: String): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    return if (':' in trimmed || '.' in trimmed || ',' in trimmed) {
        InputParse.timeMs(trimmed)
    } else {
        trimmed.toLongOrNull()?.takeIf { it >= 0L }
    }
}

@Composable
private fun TimeShift.Scope.localizedLabel(): String = when (this) {
    TimeShift.Scope.ALL_ROWS -> stringResource(R.string.wsp_p_shift_scope_all)
    TimeShift.Scope.SELECTED_ROWS -> stringResource(R.string.wsp_p_shift_scope_sel)
    TimeShift.Scope.SELECTION_ONWARD -> stringResource(R.string.wsp_p_shift_scope_onward)
}

@Composable
private fun ShiftTarget.localizedLabel(): String = when (this) {
    ShiftTarget.BOTH -> stringResource(R.string.dlg_shift_times_both)
    ShiftTarget.START -> stringResource(R.string.dlg_shift_times_start)
    ShiftTarget.END -> stringResource(R.string.dlg_shift_times_end)
}

@Composable
private fun ShiftTimesDialog(
    hasSelection: Boolean,
    fps: Float,
    shiftHistoryJson: String,
    onApplyAdvanced: (Long, Boolean, ShiftTarget, TimeShift.Scope, Boolean) -> Unit,
    onClearHistory: () -> Unit,
    onOpenPostProcess: () -> Unit,
    onDismiss: () -> Unit,
) {
    var byFrames by remember { mutableStateOf(false) }
    var inputText by remember { mutableStateOf("500") }
    var backward by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf(ShiftTarget.BOTH) }
    var scope by remember {
        mutableStateOf(if (hasSelection) TimeShift.Scope.SELECTED_ROWS else TimeShift.Scope.ALL_ROWS)
    }
    var shiftInlineTags by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }

    val historyEntries = remember(shiftHistoryJson) { TimeShift.deserializeHistory(shiftHistoryJson) }
    val effectiveFps = if (fps > 0f) "%.3f".format(Locale.US, fps).trimEnd('0').trimEnd('.') else "23.976"

    val parsedAmount: Long? = if (byFrames) {
        inputText.trim().toLongOrNull()?.takeIf { it >= 0L }
    } else {
        parseShiftTimeOrMs(inputText)
    }
    val inputValid = parsedAmount != null
    val invalidText = stringResource(if (byFrames) R.string.input_invalid_number else R.string.edit_invalid_time)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_shift_times_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Time vs Frames 切换
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(
                        selected = !byFrames,
                        onClick = {
                            if (byFrames) {
                                byFrames = false
                                inputText = "500"
                            }
                        },
                        label = { Text(stringResource(R.string.wsp_p_shift_mode_time)) },
                    )
                    FilterChip(
                        selected = byFrames,
                        onClick = {
                            if (!byFrames) {
                                byFrames = true
                                inputText = "1"
                            }
                        },
                        label = { Text(stringResource(R.string.wsp_p_shift_mode_frames)) },
                    )
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    label = {
                        Text(
                            if (byFrames) stringResource(R.string.wsp_p_shift_input_frames, effectiveFps)
                            else stringResource(R.string.wsp_p_shift_input_time),
                        )
                    },
                    singleLine = true,
                    isError = !inputValid,
                    supportingText = if (!inputValid) ({ Text(invalidText) }) else null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (byFrames) KeyboardType.Number else KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                // 方向：向后延迟 / 向前提前
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !backward, onClick = { backward = false }, label = { Text(stringResource(R.string.dlg_shift_times_later)) })
                    FilterChip(selected = backward, onClick = { backward = true }, label = { Text(stringResource(R.string.dlg_shift_times_earlier)) })
                }

                // 作用时间点：起止都移 / 仅起始 / 仅结束
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    ShiftTarget.entries.forEach { t ->
                        FilterChip(selected = target == t, onClick = { target = t }, label = { Text(t.localizedLabel()) })
                    }
                }

                // 3 档作用行范围：全部行 / 仅选中行 / 选中行及后续
                Text(stringResource(R.string.wsp_p_shift_scope_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    TimeShift.Scope.entries.forEach { sc ->
                        FilterChip(selected = scope == sc, onClick = { scope = sc }, label = { Text(sc.localizedLabel()) })
                    }
                }

                SgmyCheckRow(stringResource(R.string.wsp_p_shift_inline_tags), shiftInlineTags) { shiftInlineTags = it }

                // 可折叠平移历史记录 + 清空按钮
                if (historyEntries.isNotEmpty()) {
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { showHistory = !showHistory },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) {
                            Text(
                                (if (showHistory) "▾ " else "▸ ") +
                                    stringResource(R.string.wsp_p_shift_history_toggle, historyEntries.size),
                            )
                        }
                        TextButton(
                            onClick = onClearHistory,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(stringResource(R.string.wsp_p_shift_history_clear), color = MaterialTheme.colorScheme.error)
                        }
                    }

                    if (showHistory) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 160.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                historyEntries.forEach { entry ->
                                    val signedStr = (if (entry.amount >= 0) "+" else "") + entry.amount.toString()
                                    val itemLabel = if (entry.byFrames) {
                                        stringResource(
                                            R.string.wsp_p_shift_history_item_frames,
                                            signedStr,
                                            entry.target.localizedLabel(),
                                            entry.scope.localizedLabel(),
                                        )
                                    } else {
                                        stringResource(
                                            R.string.wsp_p_shift_history_item_ms,
                                            signedStr,
                                            entry.target.localizedLabel(),
                                            entry.scope.localizedLabel(),
                                        )
                                    }
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        shape = MaterialTheme.shapes.extraSmall,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(MaterialTheme.shapes.extraSmall)
                                            .clickable {
                                                byFrames = entry.byFrames
                                                backward = entry.amount < 0L
                                                inputText = abs(entry.amount).toString()
                                                target = entry.target
                                                scope = entry.scope
                                                shiftInlineTags = entry.shiftInlineTags
                                            },
                                    ) {
                                        Text(
                                            text = itemLabel,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                TextButton(onClick = onOpenPostProcess) { Text(stringResource(R.string.dlg_shift_times_open_post_process)) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val absVal = parsedAmount ?: 0L
                    val signed = if (backward) -absVal else absVal
                    onApplyAdvanced(signed, byFrames, target, scope, shiftInlineTags)
                },
                enabled = inputValid && (parsedAmount ?: 0L) > 0L,
            ) { Text(stringResource(R.string.dlg_shift_times_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

private data class TargetCodePointSlice(
    val text: String,
    val startIdx: Int,
    val endIdx: Int,
)

private fun splitDestinationCodePoints(text: String): List<TargetCodePointSlice> {
    if (text.isEmpty()) return emptyList()
    val out = ArrayList<TargetCodePointSlice>(text.length)
    var i = 0
    while (i < text.length) {
        val step = if (
            Character.isHighSurrogate(text[i]) &&
            i + 1 < text.length &&
            Character.isLowSurrogate(text[i + 1])
        ) 2 else 1
        out += TargetCodePointSlice(text.substring(i, i + step), i, i + step)
        i += step
    }
    return out
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KanjiTimerDialog(
    events: List<AssEvent>,
    styleNames: List<String>,
    onBatchApply: (String, String) -> Unit,
    onInteractiveApply: (List<AssEvent>, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val distinctStyles = remember(styleNames, events) {
        (styleNames + events.map { it.style }).filter { it.isNotBlank() }.distinct()
            .ifEmpty { listOf("Default") }
    }
    var src by remember { mutableStateOf(distinctStyles.first()) }
    var dst by remember { mutableStateOf(distinctStyles.last()) }
    var srcMenu by remember { mutableStateOf(false) }
    var dstMenu by remember { mutableStateOf(false) }

    val matchedPairs = remember(events, src, dst) {
        val sources = events.filter { !it.comment && it.style == src && KaraokeSyllables.parse(it.text).isNotEmpty() }
        val targets = events.filter { !it.comment && it.style == dst }
        if (sources.isEmpty() || targets.isEmpty()) {
            emptyList()
        } else {
            targets.mapIndexedNotNull { ord, target ->
                val matchedSource = sources.firstOrNull { abs(it.start.millis - target.start.millis) <= 150L }
                    ?: sources.getOrNull(ord)
                matchedSource?.let { it to target }
            }
        }
    }

    var pairIndex by remember(src, dst, matchedPairs.size) { mutableIntStateOf(0) }
    var acceptedMap by remember(src, dst) { mutableStateOf<Map<Long, String>>(emptyMap()) }
    val activePair = matchedPairs.getOrNull(pairIndex)

    var linkerState by remember(activePair?.first?.id, activePair?.second?.id, src, dst) {
        mutableStateOf(
            if (activePair != null) {
                KanjiTimer.startInteractiveSession(
                    sourceKaraokeText = activePair.first.text,
                    targetPlainText = activePair.second.strippedText,
                    autoMatch = false,
                )
            } else {
                null
            },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_kanji_timer_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.dlg_kanji_timer_desc), style = MaterialTheme.typography.bodySmall)

                // Source Style & Target Style 下拉选择器
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { srcMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("${stringResource(R.string.dlg_kanji_timer_source)}: $src", maxLines = 1)
                        }
                        DropdownMenu(expanded = srcMenu, onDismissRequest = { srcMenu = false }) {
                            distinctStyles.forEach { st ->
                                DropdownMenuItem(text = { Text(st) }, onClick = { src = st; srcMenu = false })
                            }
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { dstMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("${stringResource(R.string.dlg_kanji_timer_target)}: $dst", maxLines = 1)
                        }
                        DropdownMenu(expanded = dstMenu, onDismissRequest = { dstMenu = false }) {
                            distinctStyles.forEach { st ->
                                DropdownMenuItem(text = { Text(st) }, onClick = { dst = st; dstMenu = false })
                            }
                        }
                    }
                }

                // 一键批量自动匹配全部行
                Button(
                    enabled = matchedPairs.isNotEmpty(),
                    onClick = { onBatchApply(src, dst) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.wsp_p_kanji_batch_all, matchedPairs.size))
                }

                HorizontalDivider()

                val curState = linkerState
                if (matchedPairs.isEmpty() || curState == null || activePair == null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.wsp_p_kanji_no_pairs),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.wsp_p_kanji_interactive_header,
                                pairIndex + 1,
                                matchedPairs.size,
                                acceptedMap.size,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        Row {
                            IconButton(
                                onClick = { if (pairIndex > 0) pairIndex-- },
                                enabled = pairIndex > 0,
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { if (pairIndex < matchedPairs.lastIndex) pairIndex++ },
                                enabled = pairIndex < matchedPairs.lastIndex,
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    // Row 1：源卡拉OK音节盒（绿色=已配对，高亮主色=当前选区，可点击扩展选区）
                    Text(stringResource(R.string.wsp_p_kanji_row_source), style = MaterialTheme.typography.labelSmall)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val selStart = curState.sourceIndex
                        val selEnd = curState.sourceIndex + curState.sourceSelectionLength
                        curState.sourceSyllables.forEachIndexed { idx, syl ->
                            val isLinked = idx < selStart
                            val isSelected = idx in selStart until selEnd
                            val bgColor = when {
                                isSelected -> MaterialTheme.colorScheme.primaryContainer
                                isLinked -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f)
                                else -> MaterialTheme.colorScheme.surfaceContainerLow
                            }
                            val borderColor = when {
                                isSelected -> MaterialTheme.colorScheme.primary
                                isLinked -> MaterialTheme.colorScheme.outlineVariant
                                else -> MaterialTheme.colorScheme.outline
                            }
                            Surface(
                                color = bgColor,
                                shape = MaterialTheme.shapes.extraSmall,
                                modifier = Modifier
                                    .border(if (isSelected) 2.dp else 1.dp, borderColor, MaterialTheme.shapes.extraSmall)
                                    .clickable(enabled = !isLinked) {
                                        linkerState = curState.setSourceSelection(idx - selStart + 1)
                                    },
                            ) {
                                Column(
                                    Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = syl.strippedText.ifEmpty { "␣" },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    )
                                    Text(
                                        text = "${syl.centiseconds}cs",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    // Row 2：目标汉字字符盒
                    Text(stringResource(R.string.wsp_p_kanji_row_target), style = MaterialTheme.typography.labelSmall)
                    val dstSlices = remember(curState.destinationText) {
                        splitDestinationCodePoints(curState.destinationText)
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val dstStart = curState.destinationIndex
                        val dstEnd = curState.destinationIndex + curState.destinationSelectionLength
                        dstSlices.forEach { slice ->
                            val isLinked = slice.endIdx <= dstStart
                            val isSelected = slice.startIdx >= dstStart && slice.endIdx <= dstEnd
                            val bgColor = when {
                                isSelected -> MaterialTheme.colorScheme.tertiaryContainer
                                isLinked -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f)
                                else -> MaterialTheme.colorScheme.surfaceContainerLow
                            }
                            val borderColor = when {
                                isSelected -> MaterialTheme.colorScheme.tertiary
                                isLinked -> MaterialTheme.colorScheme.outlineVariant
                                else -> MaterialTheme.colorScheme.outline
                            }
                            Surface(
                                color = bgColor,
                                shape = MaterialTheme.shapes.extraSmall,
                                modifier = Modifier
                                    .border(if (isSelected) 2.dp else 1.dp, borderColor, MaterialTheme.shapes.extraSmall)
                                    .clickable(enabled = !isLinked) {
                                        linkerState = curState.setDestinationSelection(slice.endIdx - dstStart)
                                    },
                            ) {
                                Text(
                                    text = slice.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }

                    // -Src / +Src, -Dst / +Dst, Link, Unlink, Auto-Match Rest 按钮条
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            onClick = { linkerState = curState.decreaseSourceSelection() },
                            enabled = curState.sourceSelectionLength > 1,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text(stringResource(R.string.wsp_p_kanji_btn_src_dec), style = MaterialTheme.typography.labelSmall) }

                        OutlinedButton(
                            onClick = { linkerState = curState.increaseSourceSelection() },
                            enabled = curState.sourceIndex + curState.sourceSelectionLength < curState.sourceSyllables.size,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text(stringResource(R.string.wsp_p_kanji_btn_src_inc), style = MaterialTheme.typography.labelSmall) }

                        OutlinedButton(
                            onClick = { linkerState = curState.decreaseDestinationSelection() },
                            enabled = curState.destinationSelectionLength > 0,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text(stringResource(R.string.wsp_p_kanji_btn_dst_dec), style = MaterialTheme.typography.labelSmall) }

                        OutlinedButton(
                            onClick = { linkerState = curState.increaseDestinationSelection() },
                            enabled = curState.destinationIndex + curState.destinationSelectionLength < curState.destinationText.length,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text(stringResource(R.string.wsp_p_kanji_btn_dst_inc), style = MaterialTheme.typography.labelSmall) }

                        FilledTonalButton(
                            onClick = { linkerState = curState.acceptGroup() },
                            enabled = !curState.isComplete,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text(stringResource(R.string.wsp_p_kanji_btn_link), style = MaterialTheme.typography.labelSmall) }

                        OutlinedButton(
                            onClick = { linkerState = curState.undoGroup() },
                            enabled = curState.matchedGroups.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text(stringResource(R.string.wsp_p_kanji_btn_unlink), style = MaterialTheme.typography.labelSmall) }

                        FilledTonalButton(
                            onClick = { linkerState = curState.autoMatchRemaining() },
                            enabled = !curState.isComplete,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text(stringResource(R.string.wsp_p_kanji_btn_auto_rest), style = MaterialTheme.typography.labelSmall) }
                    }

                    val liveOutput = remember(curState) {
                        if (curState.matchedGroups.isEmpty() && !curState.isComplete) {
                            curState.buildOutputText()
                        } else {
                            KaraokeMatcher.groupsToAssText(curState.matchedGroups)
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.wsp_p_kanji_preview_label, liveOutput),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(8.dp),
                        )
                    }

                    FilledTonalButton(
                        onClick = {
                            val built = curState.buildOutputText()
                            acceptedMap = acceptedMap + (activePair.second.id to built)
                            if (pairIndex < matchedPairs.lastIndex) {
                                pairIndex++
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.wsp_p_kanji_btn_accept_next))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = acceptedMap.isNotEmpty(),
                onClick = {
                    val replaced = events.map { ev ->
                        val acceptedText = acceptedMap[ev.id]
                        if (acceptedText != null) ev.copy(text = acceptedText) else ev
                    }
                    onInteractiveApply(replaced, acceptedMap.size)
                },
            ) {
                Text(stringResource(R.string.wsp_p_kanji_btn_apply_accepted, acceptedMap.size))
            }
        },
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
private fun ResolutionResampler.AspectMode.localizedLabel(): String = when (this) {
    ResolutionResampler.AspectMode.STRETCH -> stringResource(R.string.wsp_p_res_aspect_stretch)
    ResolutionResampler.AspectMode.ADD_BORDER -> stringResource(R.string.wsp_p_res_aspect_add_border)
    ResolutionResampler.AspectMode.REMOVE_BORDER -> stringResource(R.string.wsp_p_res_aspect_rem_border)
    ResolutionResampler.AspectMode.MANUAL -> stringResource(R.string.wsp_p_res_aspect_manual)
}

@Composable
private fun ResampleResolutionDialog(
    script: AssScript,
    playback: PlaybackState,
    onApplyAdvanced: (
        fromW: Int,
        fromH: Int,
        toW: Int,
        toH: Int,
        scalePos: Boolean,
        scaleBorders: Boolean,
        aspectMode: ResolutionResampler.AspectMode,
        margins: ResolutionResampler.MarginOffsets,
        sourceMatrix: ResolutionResampler.YCbCrMatrix,
        destMatrix: ResolutionResampler.YCbCrMatrix,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val scriptW = script.getScriptInfo("PlayResX")?.takeIf { (it.toIntOrNull() ?: 0) > 0 } ?: "1920"
    val scriptH = script.getScriptInfo("PlayResY")?.takeIf { (it.toIntOrNull() ?: 0) > 0 } ?: "1080"
    val hasVideoSize = playback.videoWidth > 0 && playback.videoHeight > 0

    var fromW by remember { mutableStateOf(scriptW) }
    var fromH by remember { mutableStateOf(scriptH) }
    var toW by remember { mutableStateOf(if (hasVideoSize) playback.videoWidth.toString() else "1920") }
    var toH by remember { mutableStateOf(if (hasVideoSize) playback.videoHeight.toString() else "1080") }

    var aspectMode by remember { mutableStateOf(ResolutionResampler.AspectMode.STRETCH) }
    var marginTop by remember { mutableStateOf("0") }
    var marginBottom by remember { mutableStateOf("0") }
    var marginLeft by remember { mutableStateOf("0") }
    var marginRight by remember { mutableStateOf("0") }

    val initialMatrix = remember(script) {
        ResolutionResampler.YCbCrMatrix.fromScriptInfo(script.getScriptInfo("YCbCr Matrix"))
    }
    var srcMatrix by remember { mutableStateOf(initialMatrix) }
    var dstMatrix by remember { mutableStateOf(initialMatrix) }

    var scalePos by remember { mutableStateOf(true) }
    var scaleBord by remember { mutableStateOf(true) }

    val fromWValid = (InputParse.int(fromW) ?: 0) in 16..7680
    val fromHValid = (InputParse.int(fromH) ?: 0) in 16..7680
    val toWValid = (InputParse.int(toW) ?: 0) in 16..7680
    val toHValid = (InputParse.int(toH) ?: 0) in 16..7680
    val marginsValid = aspectMode != ResolutionResampler.AspectMode.MANUAL || (
        InputParse.int(marginTop) != null &&
            InputParse.int(marginBottom) != null &&
            InputParse.int(marginLeft) != null &&
            InputParse.int(marginRight) != null &&
            ((InputParse.int(fromW) ?: 0) + (InputParse.int(marginLeft) ?: 0) + (InputParse.int(marginRight) ?: 0)) >= 16 &&
            ((InputParse.int(fromH) ?: 0) + (InputParse.int(marginTop) ?: 0) + (InputParse.int(marginBottom) ?: 0)) >= 16
        )

    val sizeErr = stringResource(R.string.input_invalid_int_range, 16, 7680)
    val invalidNumberText = stringResource(R.string.input_invalid_number)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_resample_title, scriptW, scriptH)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 源分辨率 + From script
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.wsp_p_res_src_section), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    TextButton(
                        onClick = { fromW = scriptW; fromH = scriptH },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text(stringResource(R.string.wsp_p_res_from_script, scriptW, scriptH), style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = fromW,
                        onValueChange = { fromW = it },
                        label = { Text(stringResource(R.string.dlg_resample_width)) },
                        singleLine = true,
                        isError = !fromWValid,
                        supportingText = if (!fromWValid) ({ Text(sizeErr) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = fromH,
                        onValueChange = { fromH = it },
                        label = { Text(stringResource(R.string.dlg_resample_height)) },
                        singleLine = true,
                        isError = !fromHValid,
                        supportingText = if (!fromHValid) ({ Text(sizeErr) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                }

                // 目标分辨率 + From video + 预设芯片
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.wsp_p_res_dst_section), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    if (hasVideoSize) {
                        TextButton(
                            onClick = {
                                toW = playback.videoWidth.toString()
                                toH = playback.videoHeight.toString()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text(
                                stringResource(R.string.wsp_p_prop_from_video, playback.videoWidth, playback.videoHeight),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = toW,
                        onValueChange = { toW = it },
                        label = { Text(stringResource(R.string.dlg_resample_width)) },
                        singleLine = true,
                        isError = !toWValid,
                        supportingText = if (!toWValid) ({ Text(sizeErr) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = toH,
                        onValueChange = { toH = it },
                        label = { Text(stringResource(R.string.dlg_resample_height)) },
                        singleLine = true,
                        isError = !toHValid,
                        supportingText = if (!toHValid) ({ Text(sizeErr) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    listOf("1920" to "1080", "3840" to "2160", "1280" to "720", "1080" to "1920").forEach { (w, h) ->
                        FilterChip(selected = toW == w && toH == h, onClick = { toW = w; toH = h }, label = { Text("${w}×$h") })
                    }
                }

                // AspectMode 4 模式切换 + Manual 四周边距
                Text(stringResource(R.string.wsp_p_res_aspect_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    ResolutionResampler.AspectMode.entries.forEach { m ->
                        FilterChip(selected = aspectMode == m, onClick = { aspectMode = m }, label = { Text(m.localizedLabel()) })
                    }
                }
                if (aspectMode == ResolutionResampler.AspectMode.MANUAL) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = marginTop,
                            onValueChange = { marginTop = it },
                            label = { Text(stringResource(R.string.wsp_p_res_margin_top)) },
                            singleLine = true,
                            isError = InputParse.int(marginTop) == null,
                            supportingText = if (InputParse.int(marginTop) == null) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = marginBottom,
                            onValueChange = { marginBottom = it },
                            label = { Text(stringResource(R.string.wsp_p_res_margin_bottom)) },
                            singleLine = true,
                            isError = InputParse.int(marginBottom) == null,
                            supportingText = if (InputParse.int(marginBottom) == null) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = marginLeft,
                            onValueChange = { marginLeft = it },
                            label = { Text(stringResource(R.string.wsp_p_res_margin_left)) },
                            singleLine = true,
                            isError = InputParse.int(marginLeft) == null,
                            supportingText = if (InputParse.int(marginLeft) == null) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = marginRight,
                            onValueChange = { marginRight = it },
                            label = { Text(stringResource(R.string.wsp_p_res_margin_right)) },
                            singleLine = true,
                            isError = InputParse.int(marginRight) == null,
                            supportingText = if (InputParse.int(marginRight) == null) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // Source → Dest YCbCrMatrix 色彩空间转换
                Text(stringResource(R.string.wsp_p_res_color_matrix), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.wsp_p_res_matrix_src, srcMatrix.infoValue), style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    ResolutionResampler.YCbCrMatrix.entries.forEach { mat ->
                        FilterChip(
                            selected = srcMatrix == mat,
                            onClick = { srcMatrix = mat },
                            label = { Text(mat.infoValue, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
                Text(stringResource(R.string.wsp_p_res_matrix_dst, dstMatrix.infoValue), style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    ResolutionResampler.YCbCrMatrix.entries.forEach { mat ->
                        FilterChip(
                            selected = dstMatrix == mat,
                            onClick = { dstMatrix = mat },
                            label = { Text(mat.infoValue, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                SgmyCheckRow(stringResource(R.string.dlg_resample_scale_pos), scalePos) { scalePos = it }
                SgmyCheckRow(stringResource(R.string.dlg_resample_scale_border), scaleBord) { scaleBord = it }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onApplyAdvanced(
                        InputParse.int(fromW) ?: 1920,
                        InputParse.int(fromH) ?: 1080,
                        InputParse.int(toW) ?: 1920,
                        InputParse.int(toH) ?: 1080,
                        scalePos,
                        scaleBord,
                        aspectMode,
                        ResolutionResampler.MarginOffsets(
                            top = InputParse.int(marginTop) ?: 0,
                            bottom = InputParse.int(marginBottom) ?: 0,
                            left = InputParse.int(marginLeft) ?: 0,
                            right = InputParse.int(marginRight) ?: 0,
                        ),
                        srcMatrix,
                        dstMatrix,
                    )
                },
                enabled = fromWValid && fromHValid && toWValid && toHValid && marginsValid,
            ) { Text(stringResource(R.string.dlg_resample_apply)) }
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
