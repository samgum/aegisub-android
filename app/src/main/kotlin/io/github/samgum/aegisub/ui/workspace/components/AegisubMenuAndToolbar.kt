package io.github.samgum.aegisub.ui.workspace.components

import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PrecisionManufacturing
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Spellcheck
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.data.settings.TagDisplayMode
import io.github.samgum.aegisub.domain.automation.AutomationEngine
import io.github.samgum.aegisub.feature.preview.components.LibassAvailability
import io.github.samgum.aegisub.feature.preview.components.LibassPrefs
import io.github.samgum.aegisub.ui.adaptive.AdaptiveWindowState
import io.github.samgum.aegisub.ui.workspace.WorkspaceDisplayPreset

/**
 * 统一工作台动作路由枚举（覆盖完整桌面 Aegisub 标准功能 + SGMY 扩展工具）。
 *
 * @author 伤感咩吖
 */
enum class WorkspaceDialogType {
    EXPORT,
    PROPERTIES,
    FONTS_COLLECTOR,
    ATTACHMENTS,
    TEXT_IMPORT_OPTIONS,
    HISTORY_SNAPSHOTS,
    BOOKMARKS,
    FIND_REPLACE,
    PASTE_OVER,
    SELECT_LINES,
    STYLE_REPLACE,
    SORT_LINES,
    SPELL_CHECKER,
    SHIFT_TIMES,
    TIMING_POST_PROCESS,
    KANJI_TIMER,
    FRAMERATE_CONVERT,
    RESAMPLE_RESOLUTION,
    DUMMY_VIDEO,
    JUMP_TO,
    VIDEO_DETAILS,
    AUTOMATION_MANAGER,
    STYLING_ASSISTANT,
    TRANSLATION_ASSISTANT,
    KARAOKE_GENERATOR,
    SGMY_FIX_COMMON_ERRORS,
    SGMY_LYRIC_SCROLL,
    MKV_IMPORT,
    MKV_AUTO_PROMPT,
    /** 为选中的字幕行设置 `{\fn}` 字体（列出系统字体与脚本内嵌字体）。 */
    FONT_PICKER,
    LUA_AUTOMATION,
    SGMY_CHINESE_CONVERT,
    SGMY_TEXT_CLEANUP,
    SGMY_PAIR_CHECK,
    SGMY_FURIGANA,
    SGMY_STITCH_TIMINGS,
    SGMY_STYLE_OVERLAP,
    SGMY_AI_ANALYSIS,
    SGMY_LYRICS_WORKBENCH,
    SGMY_COLLAB,
}

/**
 * 平板 / 折叠全展 / DeX 桌面级菜单栏与快捷图标栏（自然中文命名 + 右对齐快捷键提示 + 鼠标手型光标）。
 */
@Composable
fun DesktopMenuAndToolbar(
    projectName: String,
    adaptiveState: AdaptiveWindowState,
    canUndo: Boolean,
    canRedo: Boolean,
    tagDisplayMode: TagDisplayMode,
    displayPreset: WorkspaceDisplayPreset,
    hasMedia: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onPickVideo: () -> Unit,
    onCloseVideo: () -> Unit,
    onImportKeyframes: () -> Unit,
    onExportKeyframes: () -> Unit,
    onImportTimecodes: () -> Unit,
    onExportTimecodes: () -> Unit,
    onOpenStyleManager: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAbout: () -> Unit,
    onCycleTagMode: () -> Unit,
    onSetDisplayPreset: (WorkspaceDisplayPreset) -> Unit,
    onOpenDialog: (WorkspaceDialogType) -> Unit,
    onRunAutomation: (AutomationEngine.BuiltinMacro) -> Unit,
    onQuickSnapshot: () -> Unit,
    onInsertBefore: () -> Unit,
    onInsertAfter: () -> Unit,
    onDuplicateLines: () -> Unit,
    onSplitLine: () -> Unit,
    onSplitByKaraoke: () -> Unit,
    onJoinConcat: () -> Unit,
    onJoinKeepFirst: () -> Unit,
    onJoinKaraoke: () -> Unit,
    onRecombine: () -> Unit,
    onMakeContinuousEnd: () -> Unit = {},
    onMakeContinuousStart: () -> Unit = {},
    onShiftSelectionToVideo: () -> Unit = {},
    onSnapToScene: () -> Unit = {},
    onCutLines: () -> Unit = {},
    onCopyLines: () -> Unit = {},
    onPasteLines: () -> Unit = {},
    onSelectAll: () -> Unit = {},
    onDeleteEmpty: () -> Unit = {},
) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        LibassPrefs.load(ctx.applicationContext)
        LibassAvailability.warmUp()
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp,
    ) {
        Column(Modifier.fillMaxWidth()) {
            // 第一行：桌面菜单栏（简洁无冗余字母括号，快捷键右对齐显示）
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(34.dp).pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.menu_back), modifier = Modifier.size(18.dp))
                }
                Text(
                    text = projectName,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                VerticalDivider(Modifier.height(16.dp).padding(horizontal = 4.dp))

                MenuDropdownButton(stringResource(R.string.menu_file)) { dismiss ->
                    ShortcutMenuItem(stringResource(R.string.menu_save_snapshot), "Ctrl+S") { dismiss(); onQuickSnapshot() }
                    ShortcutMenuItem(stringResource(R.string.menu_history_manager)) { dismiss(); onOpenDialog(WorkspaceDialogType.HISTORY_SNAPSHOTS) }
                    ShortcutMenuItem(stringResource(R.string.menu_export_subs_lyrics), "Ctrl+E") { dismiss(); onOpenDialog(WorkspaceDialogType.EXPORT) }
                    ShortcutMenuItem(stringResource(R.string.menu_text_import_options)) { dismiss(); onOpenDialog(WorkspaceDialogType.TEXT_IMPORT_OPTIONS) }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_script_properties)) { dismiss(); onOpenDialog(WorkspaceDialogType.PROPERTIES) }
                    ShortcutMenuItem(stringResource(R.string.menu_attachments)) { dismiss(); onOpenDialog(WorkspaceDialogType.ATTACHMENTS) }
        ShortcutMenuItem(stringResource(R.string.menu_mkv_import)) { dismiss(); onOpenDialog(WorkspaceDialogType.MKV_IMPORT) }
                    ShortcutMenuItem(stringResource(R.string.menu_fonts_check)) { dismiss(); onOpenDialog(WorkspaceDialogType.FONTS_COLLECTOR) }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_back_to_projects)) { dismiss(); onBack() }
                }

                MenuDropdownButton(stringResource(R.string.menu_edit)) { dismiss ->
                    ShortcutMenuItem(stringResource(R.string.menu_undo), "Ctrl+Z", enabled = canUndo) { dismiss(); onUndo() }
                    ShortcutMenuItem(stringResource(R.string.menu_redo), "Ctrl+Y", enabled = canRedo) { dismiss(); onRedo() }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_cut_lines), "Ctrl+X") { dismiss(); onCutLines() }
                    ShortcutMenuItem(stringResource(R.string.menu_copy_lines), "Ctrl+Shift+C") { dismiss(); onCopyLines() }
                    ShortcutMenuItem(stringResource(R.string.menu_paste_lines), "Ctrl+Shift+V") { dismiss(); onPasteLines() }
                    ShortcutMenuItem(stringResource(R.string.menu_paste_over)) { dismiss(); onOpenDialog(WorkspaceDialogType.PASTE_OVER) }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_find_replace), "Ctrl+F") { dismiss(); onOpenDialog(WorkspaceDialogType.FIND_REPLACE) }
                }

                MenuDropdownButton(stringResource(R.string.menu_subtitles)) { dismiss ->
                    ShortcutMenuItem(stringResource(R.string.menu_style_manager)) { dismiss(); onOpenStyleManager() }
                    ShortcutMenuItem(stringResource(R.string.menu_styling_assistant)) { dismiss(); onOpenDialog(WorkspaceDialogType.STYLING_ASSISTANT) }
                    ShortcutMenuItem(stringResource(R.string.menu_translation_assistant)) { dismiss(); onOpenDialog(WorkspaceDialogType.TRANSLATION_ASSISTANT) }
                    ShortcutMenuItem(stringResource(R.string.menu_style_replace)) { dismiss(); onOpenDialog(WorkspaceDialogType.STYLE_REPLACE) }
                    ShortcutMenuItem(stringResource(R.string.menu_resample_resolution)) { dismiss(); onOpenDialog(WorkspaceDialogType.RESAMPLE_RESOLUTION) }
                    HorizontalDivider()
        ShortcutMenuItem(stringResource(R.string.menu_insert_before), "Ctrl+Alt+I") { dismiss(); onInsertBefore() }
                    ShortcutMenuItem(stringResource(R.string.menu_insert_after), "Ctrl+Shift+I") { dismiss(); onInsertAfter() }
                    ShortcutMenuItem(stringResource(R.string.menu_duplicate_line), "Ctrl+D") { dismiss(); onDuplicateLines() }
                    ShortcutMenuItem(stringResource(R.string.menu_split_line), "Ctrl+Shift+K") { dismiss(); onSplitLine() }
                    ShortcutMenuItem(stringResource(R.string.menu_split_karaoke)) { dismiss(); onSplitByKaraoke() }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_join_concat), "Ctrl+Shift+J") { dismiss(); onJoinConcat() }
                    ShortcutMenuItem(stringResource(R.string.menu_join_keep_first), "Ctrl+J") { dismiss(); onJoinKeepFirst() }
                    ShortcutMenuItem(stringResource(R.string.menu_join_karaoke)) { dismiss(); onJoinKaraoke() }
                    ShortcutMenuItem(stringResource(R.string.menu_recombine)) { dismiss(); onRecombine() }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_sort_lines)) { dismiss(); onOpenDialog(WorkspaceDialogType.SORT_LINES) }
                    ShortcutMenuItem(stringResource(R.string.menu_select_lines)) { dismiss(); onOpenDialog(WorkspaceDialogType.SELECT_LINES) }
                    ShortcutMenuItem(stringResource(R.string.menu_spell_check)) { dismiss(); onOpenDialog(WorkspaceDialogType.SPELL_CHECKER) }
                    ShortcutMenuItem(stringResource(R.string.menu_select_all), "Ctrl+Shift+A") { dismiss(); onSelectAll() }
                    ShortcutMenuItem(stringResource(R.string.menu_delete_empty)) { dismiss(); onDeleteEmpty() }
                }

                MenuDropdownButton(stringResource(R.string.menu_timeline)) { dismiss ->
                    ShortcutMenuItem(stringResource(R.string.menu_shift_times)) { dismiss(); onOpenDialog(WorkspaceDialogType.SHIFT_TIMES) }
                    ShortcutMenuItem(stringResource(R.string.menu_shift_selection_to_video)) { dismiss(); onShiftSelectionToVideo() }
                    ShortcutMenuItem(stringResource(R.string.menu_snap_to_scene)) { dismiss(); onSnapToScene() }
                    ShortcutMenuItem(stringResource(R.string.menu_timing_post_process)) { dismiss(); onOpenDialog(WorkspaceDialogType.TIMING_POST_PROCESS) }
                    ShortcutMenuItem(stringResource(R.string.menu_stitch_timings)) { dismiss(); onOpenDialog(WorkspaceDialogType.SGMY_STITCH_TIMINGS) }
                    ShortcutMenuItem(stringResource(R.string.menu_style_overlap_check)) { dismiss(); onOpenDialog(WorkspaceDialogType.SGMY_STYLE_OVERLAP) }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_make_continuous_end)) { dismiss(); onMakeContinuousEnd() }
                    ShortcutMenuItem(stringResource(R.string.menu_make_continuous_start)) { dismiss(); onMakeContinuousStart() }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_framerate_convert)) { dismiss(); onOpenDialog(WorkspaceDialogType.FRAMERATE_CONVERT) }
                    ShortcutMenuItem(stringResource(R.string.menu_karaoke_generator)) { dismiss(); onOpenDialog(WorkspaceDialogType.KARAOKE_GENERATOR) }
                    ShortcutMenuItem(stringResource(R.string.menu_kanji_timer)) { dismiss(); onOpenDialog(WorkspaceDialogType.KANJI_TIMER) }
                    ShortcutMenuItem(stringResource(R.string.menu_bookmarks)) { dismiss(); onOpenDialog(WorkspaceDialogType.BOOKMARKS) }
                }

                MenuDropdownButton(stringResource(R.string.menu_media)) { dismiss ->
                    ShortcutMenuItem(stringResource(R.string.menu_open_media)) { dismiss(); onPickVideo() }
                    ShortcutMenuItem(stringResource(R.string.menu_dummy_video)) { dismiss(); onOpenDialog(WorkspaceDialogType.DUMMY_VIDEO) }
                    if (hasMedia) {
                        ShortcutMenuItem(stringResource(R.string.menu_close_media)) { dismiss(); onCloseVideo() }
                    }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_jump_to), "Ctrl+G") { dismiss(); onOpenDialog(WorkspaceDialogType.JUMP_TO) }
                    ShortcutMenuItem(stringResource(R.string.menu_video_details)) { dismiss(); onOpenDialog(WorkspaceDialogType.VIDEO_DETAILS) }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_import_keyframes)) { dismiss(); onImportKeyframes() }
                    ShortcutMenuItem(stringResource(R.string.menu_export_keyframes)) { dismiss(); onExportKeyframes() }
                    ShortcutMenuItem(stringResource(R.string.menu_import_timecodes)) { dismiss(); onImportTimecodes() }
                    ShortcutMenuItem(stringResource(R.string.menu_export_timecodes)) { dismiss(); onExportTimecodes() }
                }

                MenuDropdownButton(stringResource(R.string.menu_automation)) { dismiss ->
                    ShortcutMenuItem(stringResource(R.string.menu_apply_karaoke_template)) { dismiss(); onRunAutomation(AutomationEngine.BuiltinMacro.KARAOKE_TEMPLATER) }
        ShortcutMenuItem(stringResource(R.string.menu_run_lua)) { dismiss(); onOpenDialog(WorkspaceDialogType.LUA_AUTOMATION) }
                    ShortcutMenuItem(stringResource(R.string.menu_clean_tags)) { dismiss(); onRunAutomation(AutomationEngine.BuiltinMacro.CLEAN_TAGS) }
            ShortcutMenuItem(stringResource(R.string.menu_add_edge_blur)) { dismiss(); onRunAutomation(AutomationEngine.BuiltinMacro.ADD_EDGE_BLUR) }
            ShortcutMenuItem(stringResource(R.string.menu_set_line_font)) { dismiss(); onOpenDialog(WorkspaceDialogType.FONT_PICKER) }
                    ShortcutMenuItem(stringResource(R.string.menu_make_fullwidth)) { dismiss(); onRunAutomation(AutomationEngine.BuiltinMacro.MAKE_FULLWIDTH) }
                    ShortcutMenuItem(stringResource(R.string.menu_strip_tags)) { dismiss(); onRunAutomation(AutomationEngine.BuiltinMacro.STRIP_TAGS) }
                    ShortcutMenuItem(stringResource(R.string.menu_karaoke_auto_leadin)) { dismiss(); onRunAutomation(AutomationEngine.BuiltinMacro.KARAOKE_AUTO_LEADIN) }
                    ShortcutMenuItem(stringResource(R.string.menu_select_overlaps)) { dismiss(); onRunAutomation(AutomationEngine.BuiltinMacro.SELECT_OVERLAPS) }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_automation_manager)) { dismiss(); onOpenDialog(WorkspaceDialogType.AUTOMATION_MANAGER) }
                }

                MenuDropdownButton(stringResource(R.string.menu_tools)) { dismiss ->
                    ShortcutMenuItem(stringResource(R.string.menu_fix_common_errors), "Ctrl+Shift+F") { dismiss(); onOpenDialog(WorkspaceDialogType.SGMY_FIX_COMMON_ERRORS) }
                    ShortcutMenuItem(stringResource(R.string.menu_lyric_scroll), "Ctrl+Shift+L") { dismiss(); onOpenDialog(WorkspaceDialogType.SGMY_LYRIC_SCROLL) }
                    ShortcutMenuItem(stringResource(R.string.wsp_p_menu_lyrics_workbench)) { dismiss(); onOpenDialog(WorkspaceDialogType.SGMY_LYRICS_WORKBENCH) }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_chinese_convert)) { dismiss(); onOpenDialog(WorkspaceDialogType.SGMY_CHINESE_CONVERT) }
                    ShortcutMenuItem(stringResource(R.string.menu_text_cleanup)) { dismiss(); onOpenDialog(WorkspaceDialogType.SGMY_TEXT_CLEANUP) }
                    ShortcutMenuItem(stringResource(R.string.menu_pair_check)) { dismiss(); onOpenDialog(WorkspaceDialogType.SGMY_PAIR_CHECK) }
                    ShortcutMenuItem(stringResource(R.string.menu_furigana)) { dismiss(); onOpenDialog(WorkspaceDialogType.SGMY_FURIGANA) }
                    HorizontalDivider()
                    ShortcutMenuItem(stringResource(R.string.menu_ai_analysis)) { dismiss(); onOpenDialog(WorkspaceDialogType.SGMY_AI_ANALYSIS) }
                    ShortcutMenuItem(stringResource(R.string.wsp_p_menu_collab)) { dismiss(); onOpenDialog(WorkspaceDialogType.SGMY_COLLAB) }
                }

                MenuDropdownButton(stringResource(R.string.menu_view)) { dismiss ->
                    val viewFull = stringResource(R.string.menu_view_full)
                    val viewVideoSubs = stringResource(R.string.menu_view_video_subs)
                    val viewAudioSubs = stringResource(R.string.menu_view_audio_subs)
                    val viewSubsOnly = stringResource(R.string.menu_view_subs_only)
                    ShortcutMenuItem(if (displayPreset == WorkspaceDisplayPreset.FULL) "✓ $viewFull" else viewFull) {
                        dismiss(); onSetDisplayPreset(WorkspaceDisplayPreset.FULL)
                    }
                    ShortcutMenuItem(if (displayPreset == WorkspaceDisplayPreset.VIDEO_SUBS) "✓ $viewVideoSubs" else viewVideoSubs) {
                        dismiss(); onSetDisplayPreset(WorkspaceDisplayPreset.VIDEO_SUBS)
                    }
                    ShortcutMenuItem(if (displayPreset == WorkspaceDisplayPreset.AUDIO_SUBS) "✓ $viewAudioSubs" else viewAudioSubs) {
                        dismiss(); onSetDisplayPreset(WorkspaceDisplayPreset.AUDIO_SUBS)
                    }
                    ShortcutMenuItem(if (displayPreset == WorkspaceDisplayPreset.SUBS_ONLY) "✓ $viewSubsOnly" else viewSubsOnly) {
                        dismiss(); onSetDisplayPreset(WorkspaceDisplayPreset.SUBS_ONLY)
                    }
                    HorizontalDivider()
                    if (LibassAvailability.ready) {
                        val exactOn = LibassPrefs.enabled
                        val exactLabel = stringResource(R.string.menu_exact_preview)
                        ShortcutMenuItem(if (exactOn) "✓ $exactLabel" else exactLabel) {
                            dismiss()
                            LibassPrefs.setEnabled(ctx.applicationContext, !exactOn)
                        }
                    }
                    ShortcutMenuItem(stringResource(R.string.menu_cycle_tag_mode), "Ctrl+Shift+T") { dismiss(); onCycleTagMode() }
                    ShortcutMenuItem(stringResource(R.string.menu_settings)) { dismiss(); onOpenSettings() }
                    ShortcutMenuItem(stringResource(R.string.menu_about)) { dismiss(); onOpenAbout() }
                }
            }

            HorizontalDivider()

            // 第二行：清爽的快捷图标工具条（右侧标签切换与设置固定，左侧快捷图标可横向滚动）
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    ToolbarIconBtn(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.menu_undo), enabled = canUndo, onClick = onUndo)
                    ToolbarIconBtn(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.menu_redo), enabled = canRedo, onClick = onRedo)
                    ToolbarDivider()
                    ToolbarIconBtn(Icons.Filled.Movie, stringResource(R.string.menu_tb_open_media), onClick = onPickVideo)
                    ToolbarIconBtn(Icons.Filled.FileDownload, stringResource(R.string.menu_tb_export_file)) { onOpenDialog(WorkspaceDialogType.EXPORT) }
                    ToolbarIconBtn(Icons.Filled.History, stringResource(R.string.menu_tb_history_snapshots)) { onOpenDialog(WorkspaceDialogType.HISTORY_SNAPSHOTS) }
                    ToolbarDivider()
                    ToolbarIconBtn(Icons.Filled.Palette, stringResource(R.string.menu_tb_style_manager), onClick = onOpenStyleManager)
                    ToolbarIconBtn(Icons.Filled.Tune, stringResource(R.string.menu_tb_script_properties)) { onOpenDialog(WorkspaceDialogType.PROPERTIES) }
                    ToolbarIconBtn(Icons.Filled.AttachFile, stringResource(R.string.menu_tb_attachments)) { onOpenDialog(WorkspaceDialogType.ATTACHMENTS) }
                    ToolbarIconBtn(Icons.Filled.FontDownload, stringResource(R.string.menu_tb_fonts_check)) { onOpenDialog(WorkspaceDialogType.FONTS_COLLECTOR) }
                    ToolbarIconBtn(Icons.Filled.AspectRatio, stringResource(R.string.menu_tb_resample)) { onOpenDialog(WorkspaceDialogType.RESAMPLE_RESOLUTION) }
                    ToolbarDivider()
                    ToolbarIconBtn(Icons.Filled.FindReplace, stringResource(R.string.menu_tb_find_replace)) { onOpenDialog(WorkspaceDialogType.FIND_REPLACE) }
                    ToolbarIconBtn(Icons.Filled.Schedule, stringResource(R.string.menu_tb_shift_times)) { onOpenDialog(WorkspaceDialogType.SHIFT_TIMES) }
                    ToolbarIconBtn(Icons.Filled.SelectAll, stringResource(R.string.menu_tb_select_lines)) { onOpenDialog(WorkspaceDialogType.SELECT_LINES) }
                    ToolbarIconBtn(Icons.Filled.ContentPaste, stringResource(R.string.menu_tb_paste_over)) { onOpenDialog(WorkspaceDialogType.PASTE_OVER) }
                    ToolbarIconBtn(Icons.Filled.Translate, stringResource(R.string.menu_tb_translation_assistant)) { onOpenDialog(WorkspaceDialogType.TRANSLATION_ASSISTANT) }
                    ToolbarIconBtn(Icons.Filled.BookmarkBorder, stringResource(R.string.menu_tb_bookmarks)) { onOpenDialog(WorkspaceDialogType.BOOKMARKS) }
                    ToolbarIconBtn(Icons.Filled.PrecisionManufacturing, stringResource(R.string.menu_tb_automation)) {
                        onOpenDialog(WorkspaceDialogType.AUTOMATION_MANAGER)
                    }
                    ToolbarDivider()
                    ToolbarIconBtn(Icons.Filled.AutoFixHigh, stringResource(R.string.menu_tb_fix_common_errors), tintPrimary = true) {
                        onOpenDialog(WorkspaceDialogType.SGMY_FIX_COMMON_ERRORS)
                    }
                    ToolbarIconBtn(Icons.Filled.MusicNote, stringResource(R.string.menu_tb_lyric_scroll), tintPrimary = true) {
                        onOpenDialog(WorkspaceDialogType.SGMY_LYRIC_SCROLL)
                    }
                    ToolbarIconBtn(Icons.Filled.LibraryMusic, stringResource(R.string.wsp_p_menu_lyrics_workbench), tintPrimary = true) {
                        onOpenDialog(WorkspaceDialogType.SGMY_LYRICS_WORKBENCH)
                    }
                    ToolbarIconBtn(Icons.Filled.Spellcheck, stringResource(R.string.menu_tb_cjk_tools)) {
                        onOpenDialog(WorkspaceDialogType.SGMY_CHINESE_CONVERT)
                    }
                    ToolbarIconBtn(Icons.Filled.AutoAwesome, stringResource(R.string.menu_tb_ai_assistant), tintPrimary = true) {
                        onOpenDialog(WorkspaceDialogType.SGMY_AI_ANALYSIS)
                    }
                    ToolbarIconBtn(Icons.Filled.Groups, stringResource(R.string.wsp_p_menu_collab), tintPrimary = true) {
                        onOpenDialog(WorkspaceDialogType.SGMY_COLLAB)
                    }
                }

                TextButton(
                    onClick = onCycleTagMode,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(30.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    val badge = when (tagDisplayMode) {
                        TagDisplayMode.SHOW_TAGS -> stringResource(R.string.menu_tag_show)
                        TagDisplayMode.SIMPLIFY_TAGS -> stringResource(R.string.menu_tag_simplify)
                        TagDisplayMode.HIDE_TAGS -> stringResource(R.string.menu_tag_hide)
                    }
                    Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(badge, style = MaterialTheme.typography.labelSmall)
                }
                ToolbarIconBtn(Icons.Filled.Settings, stringResource(R.string.menu_tb_settings), onClick = onOpenSettings)
            }
            HorizontalDivider()
        }
    }
}

/**
 * 手机 / 紧凑分屏简洁顶栏：仅保留最核心的返回、撤销/重做、加载媒体与「工具箱」面板入口。
 */
@Composable
fun CompactStudioTopBar(
    projectName: String,
    canUndo: Boolean,
    canRedo: Boolean,
    tagDisplayMode: TagDisplayMode,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onPickVideo: () -> Unit,
    onOpenStyleManager: () -> Unit,
    onOpenSettings: () -> Unit,
    onCycleTagMode: () -> Unit,
    onOpenDialog: (WorkspaceDialogType) -> Unit,
    onSnapToScene: () -> Unit = {},
    onShiftToCurrentFrame: () -> Unit = {},
) {
    var toolboxOpen by remember { mutableStateOf(false) }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 1.dp) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.menu_back))
                }
                Text(
                    text = projectName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                )
                IconButton(onClick = onUndo, enabled = canUndo) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.menu_undo))
                }
                IconButton(onClick = onRedo, enabled = canRedo) {
                    Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(R.string.menu_redo))
                }
                IconButton(onClick = onPickVideo) {
                    Icon(Icons.Filled.Movie, contentDescription = stringResource(R.string.menu_tb_open_media))
                }
                IconButton(onClick = { toolboxOpen = true }) {
                    Icon(Icons.Filled.Apps, contentDescription = stringResource(R.string.menu_toolbox))
                }
            }
            HorizontalDivider()
        }
    }

    if (toolboxOpen) {
        StudioToolboxSheet(
            tagDisplayMode = tagDisplayMode,
            onDismiss = { toolboxOpen = false },
            onOpenStyleManager = { toolboxOpen = false; onOpenStyleManager() },
            onOpenSettings = { toolboxOpen = false; onOpenSettings() },
            onCycleTagMode = { onCycleTagMode() },
            onOpenDialog = { type -> toolboxOpen = false; onOpenDialog(type) },
            onSnapToScene = { toolboxOpen = false; onSnapToScene() },
            onShiftToCurrentFrame = { toolboxOpen = false; onShiftToCurrentFrame() },
        )
    }
}

/**
 * 触控友好的分类网格工具抽屉（取代冗长拥挤的下拉菜单）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioToolboxSheet(
    tagDisplayMode: TagDisplayMode,
    onDismiss: () -> Unit,
    onOpenStyleManager: () -> Unit,
    onOpenSettings: () -> Unit,
    onCycleTagMode: () -> Unit,
    onOpenDialog: (WorkspaceDialogType) -> Unit,
    onSnapToScene: () -> Unit = {},
    onShiftToCurrentFrame: () -> Unit = {},
) {
    val libassCtx = LocalContext.current
    LaunchedEffect(Unit) {
        LibassPrefs.load(libassCtx.applicationContext)
        LibassAvailability.warmUp()
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.menu_toolbox_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.menu_toolbox_settings))
                }
            }

            ToolboxGroupTitle(stringResource(R.string.menu_grp_automation))
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_tb_automation) to { onOpenDialog(WorkspaceDialogType.AUTOMATION_MANAGER) },
                stringResource(R.string.menu_toolbox_lua_automation) to { onOpenDialog(WorkspaceDialogType.LUA_AUTOMATION) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_tb_lyric_scroll) to { onOpenDialog(WorkspaceDialogType.SGMY_LYRIC_SCROLL) },
                stringResource(R.string.menu_tb_fix_common_errors) to { onOpenDialog(WorkspaceDialogType.SGMY_FIX_COMMON_ERRORS) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_ai_polish) to { onOpenDialog(WorkspaceDialogType.SGMY_AI_ANALYSIS) },
                stringResource(R.string.menu_toolbox_font_picker) to { onOpenDialog(WorkspaceDialogType.FONT_PICKER) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_karaoke_gen) to { onOpenDialog(WorkspaceDialogType.KARAOKE_GENERATOR) },
                stringResource(R.string.menu_toolbox_kanji_timer) to { onOpenDialog(WorkspaceDialogType.KANJI_TIMER) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.wsp_p_menu_lyrics_workbench) to { onOpenDialog(WorkspaceDialogType.SGMY_LYRICS_WORKBENCH) },
                stringResource(R.string.wsp_p_menu_collab) to { onOpenDialog(WorkspaceDialogType.SGMY_COLLAB) },
            )

            ToolboxGroupTitle(stringResource(R.string.menu_grp_proofreading))
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_chinese_convert) to { onOpenDialog(WorkspaceDialogType.SGMY_CHINESE_CONVERT) },
                stringResource(R.string.menu_toolbox_text_cleanup) to { onOpenDialog(WorkspaceDialogType.SGMY_TEXT_CLEANUP) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_pair_check) to { onOpenDialog(WorkspaceDialogType.SGMY_PAIR_CHECK) },
                stringResource(R.string.menu_toolbox_furigana) to { onOpenDialog(WorkspaceDialogType.SGMY_FURIGANA) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_spell_check) to { onOpenDialog(WorkspaceDialogType.SPELL_CHECKER) },
                stringResource(R.string.menu_toolbox_text_import) to { onOpenDialog(WorkspaceDialogType.TEXT_IMPORT_OPTIONS) },
            )

            ToolboxGroupTitle(stringResource(R.string.menu_grp_timeline))
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_find_replace) to { onOpenDialog(WorkspaceDialogType.FIND_REPLACE) },
                stringResource(R.string.menu_toolbox_shift_times) to { onOpenDialog(WorkspaceDialogType.SHIFT_TIMES) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.wsp_p_toolbox_snap_scene) to onSnapToScene,
                stringResource(R.string.wsp_p_toolbox_shift_frame) to onShiftToCurrentFrame,
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_timing_post) to { onOpenDialog(WorkspaceDialogType.TIMING_POST_PROCESS) },
                stringResource(R.string.menu_toolbox_stitch_timings) to { onOpenDialog(WorkspaceDialogType.SGMY_STITCH_TIMINGS) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_style_overlap) to { onOpenDialog(WorkspaceDialogType.SGMY_STYLE_OVERLAP) },
                stringResource(R.string.menu_toolbox_select_lines) to { onOpenDialog(WorkspaceDialogType.SELECT_LINES) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_tb_paste_over) to { onOpenDialog(WorkspaceDialogType.PASTE_OVER) },
                stringResource(R.string.menu_toolbox_sort_lines) to { onOpenDialog(WorkspaceDialogType.SORT_LINES) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_framerate) to { onOpenDialog(WorkspaceDialogType.FRAMERATE_CONVERT) },
                stringResource(R.string.menu_toolbox_bookmarks) to { onOpenDialog(WorkspaceDialogType.BOOKMARKS) },
            )

            ToolboxGroupTitle(stringResource(R.string.menu_grp_export))
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_tb_style_manager) to onOpenStyleManager,
                stringResource(R.string.menu_toolbox_styling_assistant) to { onOpenDialog(WorkspaceDialogType.STYLING_ASSISTANT) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_translation_assistant) to { onOpenDialog(WorkspaceDialogType.TRANSLATION_ASSISTANT) },
                stringResource(R.string.menu_toolbox_style_replace) to { onOpenDialog(WorkspaceDialogType.STYLE_REPLACE) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_dummy_video) to { onOpenDialog(WorkspaceDialogType.DUMMY_VIDEO) },
                stringResource(R.string.menu_toolbox_jump_to) to { onOpenDialog(WorkspaceDialogType.JUMP_TO) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_video_details) to { onOpenDialog(WorkspaceDialogType.VIDEO_DETAILS) },
                stringResource(R.string.menu_toolbox_mkv_import) to { onOpenDialog(WorkspaceDialogType.MKV_IMPORT) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_attachments) to { onOpenDialog(WorkspaceDialogType.ATTACHMENTS) },
                stringResource(R.string.menu_toolbox_properties) to { onOpenDialog(WorkspaceDialogType.PROPERTIES) },
            )
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_fonts_collector) to { onOpenDialog(WorkspaceDialogType.FONTS_COLLECTOR) },
                stringResource(R.string.menu_tb_resample) to { onOpenDialog(WorkspaceDialogType.RESAMPLE_RESOLUTION) },
            )
            val tagLabel = when (tagDisplayMode) {
                TagDisplayMode.SHOW_TAGS -> stringResource(R.string.menu_toolbox_tag_show)
                TagDisplayMode.SIMPLIFY_TAGS -> stringResource(R.string.menu_toolbox_tag_simplify)
                TagDisplayMode.HIDE_TAGS -> stringResource(R.string.menu_toolbox_tag_hide)
            }
            if (LibassAvailability.ready) {
                val exactOn = LibassPrefs.enabled
                val exactLabel = stringResource(
                    if (exactOn) R.string.menu_toolbox_exact_preview_on else R.string.menu_toolbox_exact_preview_off,
                )
                ToolboxTwoColumnRow(
                    tagLabel to onCycleTagMode,
                    exactLabel to {
                        LibassPrefs.setEnabled(
                            libassCtx.applicationContext,
                            !exactOn,
                        )
                    },
                )
            } else {
                ToolboxTwoColumnRow(
                    tagLabel to onCycleTagMode,
                    right = null,
                )
            }
            ToolboxTwoColumnRow(
                stringResource(R.string.menu_toolbox_export) to { onOpenDialog(WorkspaceDialogType.EXPORT) },
                stringResource(R.string.menu_toolbox_history) to { onOpenDialog(WorkspaceDialogType.HISTORY_SNAPSHOTS) },
            )
        }
    }
}

@Composable
private fun ToolboxGroupTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun ToolboxTwoColumnRow(
    left: Pair<String, () -> Unit>,
    right: Pair<String, () -> Unit>?,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(1f).height(44.dp).clickable(onClick = left.second),
        ) {
            Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                Text(left.first, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (right != null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).height(44.dp).clickable(onClick = right.second),
            ) {
                Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                    Text(right.first, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun ShortcutMenuItem(
    title: String,
    shortcut: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                if (shortcut != null) {
                    Spacer(Modifier.width(20.dp))
                    Text(
                        shortcut,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
        },
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun MenuDropdownButton(
    title: String,
    content: @Composable (dismiss: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { expanded = true },
            modifier = Modifier.height(30.dp).pointerHoverIcon(PointerIcon.Hand),
            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            content { expanded = false }
        }
    }
}

@Composable
private fun ToolbarIconBtn(
    icon: ImageVector,
    tooltip: String,
    enabled: Boolean = true,
    tintPrimary: Boolean = false,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = tooltip,
            tint = when {
                !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.32f)
                tintPrimary -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
private fun ToolbarDivider() {
    Box(
        Modifier
            .padding(horizontal = 4.dp)
            .width(1.dp)
            .height(18.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

