package io.github.samgum.aegisub.ui.workspace.dialogs

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.domain.automation.lua.LuaAutomation
import io.github.samgum.aegisub.domain.format.mkv.MatroskaDemuxer
import io.github.samgum.aegisub.ui.workspace.WorkspaceViewModel
import java.util.Locale

/**
 * "从 MKV 导入字幕轨与附件" 对话框。
 *
 * @author 伤感咩吖
 */
@Composable
internal fun MkvImportDialog(
    state: WorkspaceViewModel.MkvImportState,
    onLoadInfo: (String) -> Unit,
    onImportTrack: (Int) -> Unit,
    onImportAttachments: () -> Unit,
    onDismiss: () -> Unit,
    autoDetectedFromVideo: Boolean = false,
    onImportFontsOnly: (() -> Unit)? = null,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onLoadInfo(uri.toString())
    }
    val info = state.info
    val fontAttachmentCount = remember(info) {
        info?.attachments?.count { it.isFontAttachment() } ?: 0
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (autoDetectedFromVideo) R.string.dsk_ex_mkv_auto_title else R.string.auto_mkv_title,
                ),
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (autoDetectedFromVideo) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val bannerText = if (!state.fileName.isNullOrBlank()) {
                            stringResource(R.string.dsk_ex_mkv_auto_banner, state.fileName)
                        } else {
                            stringResource(R.string.dsk_ex_mkv_auto_banner_generic)
                        }
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                } else {
                    Text(stringResource(R.string.auto_mkv_intro), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { picker.launch(arrayOf("video/x-matroska", "video/webm", "video/*", "*/*")) }) {
                            Text(stringResource(R.string.auto_mkv_pick))
                        }
                        state.fileName?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.CenterVertically)) }
                    }
                }
                if (state.loading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.auto_mkv_loading), style = MaterialTheme.typography.bodySmall)
                    }
                }
                state.error?.let { Text(stringResource(R.string.auto_mkv_error, it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (info != null) {
                    HorizontalDivider()
                    Text(stringResource(R.string.auto_mkv_tracks, info.subtitleTracks.size), style = MaterialTheme.typography.titleSmall)
                    if (info.subtitleTracks.isEmpty()) Text(stringResource(R.string.auto_mkv_no_tracks), style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                        items(info.subtitleTracks, key = { it.trackNumber }) { track ->
                            val canImport = track.isText && !state.loading
                            ListItem(
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable(enabled = canImport) { onImportTrack(track.trackNumber) },
                                headlineContent = {
                                    Text(track.name.ifBlank { stringResource(R.string.auto_mkv_track_unnamed, track.trackNumber) })
                                },
                                supportingContent = {
                                    Text(
                                        "${track.language}${if (track.isDefault) " · " + stringResource(R.string.auto_mkv_default) else ""}${if (track.isForced) " · " + stringResource(R.string.auto_mkv_forced) else ""} · ${track.codecId}" +
                                            if (!track.isText) " · " + stringResource(R.string.auto_mkv_bitmap) else "",
                                    )
                                },
                                trailingContent = {
                                    Button(onClick = { onImportTrack(track.trackNumber) }, enabled = canImport) {
                                        Text(stringResource(R.string.auto_mkv_import))
                                    }
                                },
                            )
                        }
                    }
                    if (info.attachments.isNotEmpty()) {
                        HorizontalDivider()
                        Text(stringResource(R.string.auto_mkv_attachments, info.attachments.size), style = MaterialTheme.typography.titleSmall)
                        Text(info.attachments.joinToString(", ") { it.fileName }, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(4.dp))
                        if (autoDetectedFromVideo && fontAttachmentCount > 0) {
                            FilledTonalButton(
                                onClick = { (onImportFontsOnly ?: onImportAttachments)() },
                                enabled = !state.loading,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.dsk_ex_mkv_load_fonts_only, fontAttachmentCount))
                            }
                            if (info.attachments.size > fontAttachmentCount) {
                                OutlinedButton(
                                    onClick = onImportAttachments,
                                    enabled = !state.loading,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(stringResource(R.string.auto_mkv_embed))
                                }
                            }
                        } else {
                            OutlinedButton(onClick = onImportAttachments, enabled = !state.loading) {
                                Text(stringResource(R.string.auto_mkv_embed))
                            }
                        }
                    }
                    if (autoDetectedFromVideo) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                stringResource(R.string.dsk_ex_mkv_keep_current),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Text(stringResource(R.string.auto_mkv_replaces_events), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            if (autoDetectedFromVideo) {
                FilledTonalButton(onClick = onDismiss) {
                    Text(stringResource(R.string.dsk_ex_mkv_keep_current))
                }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.auto_close)) }
            }
        },
    )
}

private fun MatroskaDemuxer.Attachment.isFontAttachment(): Boolean {
    val lower = fileName.lowercase(Locale.ROOT)
    return mimeType.contains("font", ignoreCase = true) ||
        lower.endsWith(".ttf") ||
        lower.endsWith(".otf") ||
        lower.endsWith(".ttc") ||
        lower.endsWith(".woff") ||
        lower.endsWith(".woff2") ||
        lower.endsWith(".pfb") ||
        lower.endsWith(".fon")
}

/**
 * "运行 Lua 自动化脚本" 对话框：选择 .lua、列出注册的宏、运行并显示日志。
 *
 * @author 伤感咩吖
 */
@Composable
internal fun LuaAutomationDialog(
    state: WorkspaceViewModel.LuaState,
    onLoadScript: (String) -> Unit,
    onRun: (Int) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onLoadScript(uri.toString())
    }
    AlertDialog(
        // 运行中不允许关闭：脚本结束后会用运行前的快照整体写回，期间的手动编辑会被覆盖
        onDismissRequest = { if (!state.running) onDismiss() },
        title = { Text(stringResource(R.string.auto_lua_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.auto_lua_intro), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { picker.launch(arrayOf("text/plain", "text/x-lua", "application/x-httpd-lua", "*/*")) }, enabled = !state.running) {
                        Text(stringResource(R.string.auto_lua_pick))
                    }
                    state.scriptName?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                if (state.loading) CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                if (state.macros.isNotEmpty()) {
                    HorizontalDivider()
                    Text(stringResource(R.string.auto_lua_macros, state.macros.size), style = MaterialTheme.typography.titleSmall)
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                        items(state.macros, key = { it.index }) { macro ->
                            ListItem(
                                headlineContent = { Text(macro.name) },
                                supportingContent = { if (macro.description.isNotBlank()) Text(macro.description, style = MaterialTheme.typography.bodySmall) },
                                trailingContent = {
                                    Button(onClick = { onRun(macro.index) }, enabled = !state.running) { Text(stringResource(R.string.auto_lua_run)) }
                                },
                            )
                        }
                    }
                }
                if (state.running) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                        Text(state.progressTask ?: stringResource(R.string.auto_lua_running), style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.auto_lua_cancel)) }
                    }
                }
                if (state.log.isNotEmpty()) {
                    HorizontalDivider()
                    Text(stringResource(R.string.auto_lua_log), style = MaterialTheme.typography.titleSmall)
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 160.dp)) {
                        items(state.log) { line -> Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                    }
                }
                Text(stringResource(R.string.auto_lua_limits), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !state.running) { Text(stringResource(R.string.auto_close)) } },
    )
}

/**
 * `aegisub.dialog.display` 的通用表单对话框：label / int / float / text / textbox / dropdown / checkbox / color / coloralpha。
 *
 * @author 伤感咩吖
 */
@Composable
internal fun LuaScriptDialogHost(
    request: WorkspaceViewModel.LuaDialogRequest?,
    onRespond: (Int?) -> Unit,
) {
    if (request == null) return
    // 每个控件一份可编辑状态；确认时写回控件对象（宿主直接读取）
    val textStates = remember(request) { request.controls.map { c -> mutableStateOf(c.value?.toString() ?: "") } }
    val boolStates = remember(request) { request.controls.map { c -> mutableStateOf(c.value as? Boolean ?: false) } }
    val intStates = remember(request) { request.controls.map { c -> mutableStateOf(((c.value as? Double) ?: (c.value as? Int)?.toDouble() ?: 0.0)) } }
    // 任一 int/float 控件非法时禁用按钮：原先非法输入会悄悄沿用上一次合法值
    val numericInvalid = remember(request) {
        request.controls.map { c ->
            val initial = (c.value as? Double) ?: (c.value as? Int)?.toDouble()
            mutableStateOf(initial != null && luaNumericInvalid(c, initial))
        }
    }
    val invalidNumberText = stringResource(R.string.input_invalid_number)
    val anyNumericInvalid = numericInvalid.any { it.value }
    AlertDialog(
        onDismissRequest = { onRespond(null) },
        title = { Text(stringResource(R.string.auto_lua_dialog_title, request.controls.firstOrNull { it.kind == "label" }?.label ?: "")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                request.controls.forEachIndexed { i, c ->
                    when (c.kind) {
                        "label" -> Text(c.label)
                        "int", "float" -> {
                            var raw by remember(request, i) { mutableStateOf(formatNum(c.value)) }
                            OutlinedTextField(
                                value = raw,
                                onValueChange = {
                                    raw = it
                                    val v = it.trim().takeIf { s -> s.isNotEmpty() }?.toDoubleOrNull()
                                    numericInvalid[i].value = luaNumericInvalid(c, v)
                                    if (v != null) intStates[i].value = v
                                },
                                label = { Text(c.label) },
                                singleLine = true,
                                isError = numericInvalid[i].value,
                                supportingText = if (numericInvalid[i].value) ({ Text(invalidNumberText) }) else null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        "textbox" -> {
                            var raw by remember(request, i) { mutableStateOf(c.value?.toString() ?: "") }
                            OutlinedTextField(value = raw, onValueChange = { raw = it; textStates[i].value = it }, label = { Text(c.label) }, minLines = 3, modifier = Modifier.fillMaxWidth())
                        }
                        "dropdown" -> {
                            Column {
                                Text(c.label, style = MaterialTheme.typography.labelMedium)
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                    c.items.forEachIndexed { idx, item ->
                                        FilterChip(
                                            selected = textStates[i].value == item,
                                            onClick = { textStates[i].value = item },
                                            label = { Text(item) },
                                            modifier = Modifier.padding(end = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                        "checkbox" -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = boolStates[i].value, onCheckedChange = { boolStates[i].value = it })
                            Text(c.label)
                        }
                        // color / coloralpha：以 &HBBGGRR& 文本编辑
                        else -> {
                            var raw by remember(request, i) { mutableStateOf(c.value?.toString() ?: "") }
                            OutlinedTextField(value = raw, onValueChange = { raw = it; textStates[i].value = it }, label = { Text(c.label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                request.buttons.forEachIndexed { idx, label ->
                    TextButton(enabled = !anyNumericInvalid, onClick = {
                        request.controls.forEachIndexed { i, c ->
                            when (c.kind) {
                                "int" -> if (c.isInteger) Math.round(intStates[i].value).toDouble() else intStates[i].value
                                "float" -> intStates[i].value
                                "checkbox" -> boolStates[i].value
                                "dropdown", "text", "textbox", "color", "coloralpha" -> textStates[i].value
                                else -> null
                            }?.let { c.value = it }
                        }
                        onRespond(idx)
                    }) { Text(label) }
                }
            }
        },
        // 脚本自己给了多个按钮（如 OK / Cancel）时不再追加默认的"取消"，避免出现两个取消
        dismissButton = if (request.buttons.size <= 1) ({
            TextButton(onClick = { onRespond(null) }) { Text(stringResource(R.string.auto_cancel)) }
        }) else null,
    )
}

private fun formatNum(v: Any?): String = when (v) {
    is Double -> if (v == Math.floor(v) && !v.isInfinite()) v.toLong().toString() else v.toString()
    is Int -> v.toString()
    else -> v?.toString() ?: ""
}

/** Lua 对话框 int/float 控件合法性：必须是数字，整数控件不能带小数，且落在 [min, max] 内。 */
private fun luaNumericInvalid(c: LuaAutomation.LuaDialogControl, v: Double?): Boolean =
    v == null || !v.isFinite() || (c.isInteger && v != Math.floor(v)) ||
        (c.min != null && v < c.min!!) || (c.max != null && v > c.max!!)
