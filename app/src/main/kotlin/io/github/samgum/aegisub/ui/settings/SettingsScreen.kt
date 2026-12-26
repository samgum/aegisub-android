package io.github.samgum.aegisub.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import io.github.samgum.aegisub.ui.input.CommitTextField
import io.github.samgum.aegisub.ui.input.InputParse
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.data.hotkeys.KeyCombo
import io.github.samgum.aegisub.data.hotkeys.rememberHotkeyEditor
import io.github.samgum.aegisub.data.settings.LayoutMode
import io.github.samgum.aegisub.data.settings.TagDisplayMode
import io.github.samgum.aegisub.data.settings.ThemeMode
import io.github.samgum.aegisub.domain.edit.HotkeyAction
import io.github.samgum.aegisub.domain.format.TimePrecision

/**
 * 全局偏好与热键中心（覆盖自适应折叠屏布局、SGMY 溢出检测、HDR 预览、打轴前后导与全部 34 项热键重绑定）。
 *
 * @author 伤感咩吖
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenAbout: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val s by viewModel.userSettings.collectAsStateWithLifecycle()
    val hotkeyVM = rememberHotkeyEditor()
    val hotkeys by hotkeyVM.hotkeys.collectAsStateWithLifecycle()
    var capturingAction by remember { mutableStateOf<HotkeyAction?>(null) }
    /** 刚刚因冲突被解除绑定的动作列表（空表示无冲突）。 */
    var conflictActions by remember { mutableStateOf<List<HotkeyAction>>(emptyList()) }

    // 数值字段改为“提交式”：键入过程不再因外部值变化被重置/钳制（例如输入 5000 会被立刻改写成 2000），
    // 只在 IME Done / 失焦时解析，超出范围则标红提示
    val cpsRangeErr = stringResource(R.string.settings_cps_range_error)
    val leadRangeErr = stringResource(R.string.settings_lead_range_error)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            SectionTitle(stringResource(R.string.settings_section_layout_posture))
            OptionRow(stringResource(R.string.settings_layout_mode_auto), s.layoutMode == LayoutMode.AUTO) {
                viewModel.setLayoutMode(LayoutMode.AUTO)
            }
            OptionRow(stringResource(R.string.settings_layout_mode_compact), s.layoutMode == LayoutMode.COMPACT) {
                viewModel.setLayoutMode(LayoutMode.COMPACT)
            }
            OptionRow(stringResource(R.string.settings_layout_mode_expanded), s.layoutMode == LayoutMode.EXPANDED) {
                viewModel.setLayoutMode(LayoutMode.EXPANDED)
            }
            OptionRow(stringResource(R.string.settings_layout_mode_desktop_pro), s.layoutMode == LayoutMode.DESKTOP_PRO) {
                viewModel.setLayoutMode(LayoutMode.DESKTOP_PRO)
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle(stringResource(R.string.settings_section_preview))
            SwitchRow(stringResource(R.string.settings_highlight_overflow), s.highlightOverflow) {
                viewModel.setHighlightOverflow(it)
            }
            SwitchRow(stringResource(R.string.settings_hdr_preview), s.hdrPreviewOptimize) {
                viewModel.setHdrPreviewOptimize(it)
            }
            SwitchRow(stringResource(R.string.settings_ai_button), s.aiEnabled) {
                viewModel.setAiEnabled(it)
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CommitTextField(
                    value = s.cpsWarningThreshold.toString(),
                    onCommit = { raw ->
                        val v = InputParse.int(raw)?.takeIf { it in 10..60 } ?: return@CommitTextField false
                        viewModel.setCpsWarningThreshold(v)
                        true
                    },
                    label = { Text(stringResource(R.string.settings_cps_threshold)) },
                    invalidText = cpsRangeErr,
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(1f),
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle(stringResource(R.string.settings_section_tag_mode))
            OptionRow(stringResource(R.string.settings_tag_simplify), s.tagDisplayMode == TagDisplayMode.SIMPLIFY_TAGS) {
                viewModel.setTagDisplayMode(TagDisplayMode.SIMPLIFY_TAGS)
            }
            OptionRow(stringResource(R.string.settings_tag_show), s.tagDisplayMode == TagDisplayMode.SHOW_TAGS) {
                viewModel.setTagDisplayMode(TagDisplayMode.SHOW_TAGS)
            }
            OptionRow(stringResource(R.string.settings_tag_hide), s.tagDisplayMode == TagDisplayMode.HIDE_TAGS) {
                viewModel.setTagDisplayMode(TagDisplayMode.HIDE_TAGS)
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle(stringResource(R.string.settings_section_timing))
            SwitchRow(stringResource(R.string.settings_snap_keyframes), s.snapToKeyframes) {
                viewModel.updateTimingPrefs(snapKeyframes = it)
            }
            SwitchRow(stringResource(R.string.settings_auto_next), s.autoNextOnCommit) {
                viewModel.updateTimingPrefs(autoNext = it)
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CommitTextField(
                    value = s.defaultLeadInMs.toString(),
                    onCommit = { raw ->
                        val v = InputParse.int(raw)?.takeIf { it in 0..2000 } ?: return@CommitTextField false
                        viewModel.updateTimingPrefs(leadInMs = v)
                        true
                    },
                    label = { Text(stringResource(R.string.settings_lead_in)) },
                    invalidText = leadRangeErr,
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                    modifier = Modifier.weight(1f),
                )
                CommitTextField(
                    value = s.defaultLeadOutMs.toString(),
                    onCommit = { raw ->
                        val v = InputParse.int(raw)?.takeIf { it in 0..2000 } ?: return@CommitTextField false
                        viewModel.updateTimingPrefs(leadOutMs = v)
                        true
                    },
                    label = { Text(stringResource(R.string.settings_lead_out)) },
                    invalidText = leadRangeErr,
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                    modifier = Modifier.weight(1f),
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle(stringResource(R.string.settings_section_theme))
            OptionRow(stringResource(R.string.settings_theme_system), s.themeMode == ThemeMode.SYSTEM) { viewModel.setThemeMode(ThemeMode.SYSTEM) }
            OptionRow(stringResource(R.string.settings_theme_dark), s.themeMode == ThemeMode.DARK) { viewModel.setThemeMode(ThemeMode.DARK) }
            OptionRow(stringResource(R.string.settings_theme_light), s.themeMode == ThemeMode.LIGHT) { viewModel.setThemeMode(ThemeMode.LIGHT) }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle(stringResource(R.string.settings_section_precision))
            OptionRow(stringResource(R.string.settings_precision_auto), s.exportPrecision == TimePrecision.AUTO) { viewModel.setExportPrecision(TimePrecision.AUTO) }
            OptionRow(stringResource(R.string.settings_precision_two), s.exportPrecision == TimePrecision.TWO_MS) { viewModel.setExportPrecision(TimePrecision.TWO_MS) }
            OptionRow(stringResource(R.string.settings_precision_three), s.exportPrecision == TimePrecision.THREE_MS) { viewModel.setExportPrecision(TimePrecision.THREE_MS) }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle(stringResource(R.string.settings_section_language))
            OptionRow(stringResource(R.string.settings_lang_system), s.langCode == "system") { viewModel.setLangCode("system") }
            OptionRow(stringResource(R.string.settings_lang_zh), s.langCode == "zh") { viewModel.setLangCode("zh") }
            OptionRow(stringResource(R.string.settings_lang_en), s.langCode == "en") { viewModel.setLangCode("en") }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle(stringResource(R.string.settings_section_hotkeys))
            if (conflictActions.isNotEmpty()) {
                val names = conflictActions.map { it.label() }.joinToString(", ")
                Text(
                    stringResource(R.string.settings_hotkey_conflict, names),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                HorizontalDivider()
            }
            HotkeyAction.entries.forEach { action ->
                val combo = hotkeys[action]
                ListItem(
                    headlineContent = { Text(action.label()) },
                    supportingContent = { Text(combo?.display() ?: "—") },
                    modifier = Modifier.clickable { capturingAction = action },
                )
            }
            TextButton(
                onClick = {
                    hotkeyVM.resetAll()
                    conflictActions = emptyList()
                },
                modifier = Modifier.padding(start = 12.dp),
            ) {
                Text(stringResource(R.string.settings_hotkey_reset_all))
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle(stringResource(R.string.settings_section_about))
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_about)) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onOpenAbout),
            )
        }
    }

    capturingAction?.let { action ->
        AlertDialog(
            onDismissRequest = { capturingAction = null },
            title = { Text(stringResource(R.string.settings_hotkey_rebind_title)) },
            text = {
                // 对话框内容本身必须拥有焦点，按键事件才会到达这里的 onPreviewKeyEvent
                val captureFocus = remember { FocusRequester() }
                LaunchedEffect(action) { runCatching { captureFocus.requestFocus() } }
                Box(
                    Modifier
                    .fillMaxWidth()
                    .focusRequester(captureFocus)
                    .focusable()
                    .onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown) {
                            val code = e.nativeKeyEvent.keyCode
                            // 返回键关闭对话框，音量键放行给系统调节音量
                            if (code == android.view.KeyEvent.KEYCODE_BACK) {
                                capturingAction = null
                                return@onPreviewKeyEvent false
                            }
                            if (code == android.view.KeyEvent.KEYCODE_VOLUME_UP ||
                                code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN ||
                                code == android.view.KeyEvent.KEYCODE_VOLUME_MUTE
                            ) {
                                return@onPreviewKeyEvent false
                            }
                            // 单独按修饰键或菜单键不作为快捷键；等真正的主键按下再记录
                            val junk = android.view.KeyEvent.isModifierKey(code) || code == android.view.KeyEvent.KEYCODE_MENU
                            if (junk) return@onPreviewKeyEvent true
                            val conflicts = hotkeyVM.setBinding(
                                action,
                                KeyCombo(e.isCtrlPressed || e.nativeKeyEvent.metaState.and(android.view.KeyEvent.META_META_ON) != 0, e.isShiftPressed, e.isAltPressed, code.toLong()),
                            )
                            conflictActions = conflicts
                            capturingAction = null
                            true
                        } else false
                    }.padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(R.string.settings_hotkey_rebind_prompt, action.label())) }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { capturingAction = null }) { Text(stringResource(R.string.settings_hotkey_cancel)) } },
        )
    }
}

@Composable
private fun HotkeyAction.label(): String = when (this) {
    HotkeyAction.UNDO -> stringResource(R.string.settings_hotkey_undo)
    HotkeyAction.REDO -> stringResource(R.string.settings_hotkey_redo)
    HotkeyAction.SAVE -> stringResource(R.string.settings_hotkey_save)
    HotkeyAction.EXPORT -> stringResource(R.string.settings_hotkey_export)
    HotkeyAction.FIND_REPLACE -> stringResource(R.string.settings_hotkey_find_replace)
    HotkeyAction.DUPLICATE_LINE -> stringResource(R.string.settings_hotkey_duplicate_line)
    HotkeyAction.DELETE_LINE -> stringResource(R.string.settings_hotkey_delete_line)
    HotkeyAction.SPLIT_LINE -> stringResource(R.string.settings_hotkey_split_line)
    HotkeyAction.JOIN_KEEP_FIRST -> stringResource(R.string.settings_hotkey_join_keep_first)
    HotkeyAction.JOIN_CONCAT -> stringResource(R.string.settings_hotkey_join_concat)
    HotkeyAction.JOIN_KARAOKE -> stringResource(R.string.settings_hotkey_join_karaoke)
    HotkeyAction.MOVE_LINE_UP -> stringResource(R.string.settings_hotkey_move_line_up)
    HotkeyAction.MOVE_LINE_DOWN -> stringResource(R.string.settings_hotkey_move_line_down)
    HotkeyAction.INSERT_BEFORE -> stringResource(R.string.settings_hotkey_insert_before)
    HotkeyAction.INSERT_AFTER -> stringResource(R.string.settings_hotkey_insert_after)
    HotkeyAction.COPY_LINES -> stringResource(R.string.settings_hotkey_copy_lines)
    HotkeyAction.PASTE_LINES -> stringResource(R.string.settings_hotkey_paste_lines)
    HotkeyAction.SELECT_ALL -> stringResource(R.string.settings_hotkey_select_all)
    HotkeyAction.SELECT_PREV -> stringResource(R.string.settings_hotkey_select_prev)
    HotkeyAction.SELECT_NEXT -> stringResource(R.string.settings_hotkey_select_next)
    HotkeyAction.COMMIT_AND_NEXT -> stringResource(R.string.settings_hotkey_commit_and_next)
    HotkeyAction.PLAY_PAUSE -> stringResource(R.string.settings_hotkey_play_pause)
    HotkeyAction.PLAY_LINE -> stringResource(R.string.settings_hotkey_play_line)
    HotkeyAction.SEEK_BACK -> stringResource(R.string.settings_hotkey_seek_back)
    HotkeyAction.SEEK_FORWARD -> stringResource(R.string.settings_hotkey_seek_forward)
    HotkeyAction.FRAME_BACK -> stringResource(R.string.settings_hotkey_frame_back)
    HotkeyAction.FRAME_FORWARD -> stringResource(R.string.settings_hotkey_frame_forward)
    HotkeyAction.SPEED_DOWN -> stringResource(R.string.settings_hotkey_speed_down)
    HotkeyAction.SPEED_UP -> stringResource(R.string.settings_hotkey_speed_up)
    HotkeyAction.SPEED_RESET -> stringResource(R.string.settings_hotkey_speed_reset)
    HotkeyAction.SET_START_TO_POS -> stringResource(R.string.settings_hotkey_set_start_to_pos)
    HotkeyAction.SET_END_TO_POS -> stringResource(R.string.settings_hotkey_set_end_to_pos)
    HotkeyAction.ADD_LEAD_IN -> stringResource(R.string.settings_hotkey_add_lead_in)
    HotkeyAction.ADD_LEAD_OUT -> stringResource(R.string.settings_hotkey_add_lead_out)
    HotkeyAction.FIX_COMMON_ERRORS -> stringResource(R.string.settings_hotkey_fix_common_errors)
    HotkeyAction.LYRIC_SCROLL -> stringResource(R.string.settings_hotkey_lyric_scroll)
    HotkeyAction.CYCLE_TAG_HIDING -> stringResource(R.string.settings_hotkey_cycle_tag_hiding)
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        trailingContent = if (selected) {
            { Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
        } else null,
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onCheckedChange) },
        modifier = Modifier.clickable { onCheckedChange(!checked) },
    )
}
