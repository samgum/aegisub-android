package io.github.samgum.aegisub.ui.workspace.dialogs

import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.domain.automation.AutomationEngine
import io.github.samgum.aegisub.domain.edit.ExportPipeline
import io.github.samgum.aegisub.domain.edit.FindReplaceStepper
import io.github.samgum.aegisub.domain.edit.FullTimingProcessor
import io.github.samgum.aegisub.domain.edit.PasteOverFields
import io.github.samgum.aegisub.domain.edit.SortKey
import io.github.samgum.aegisub.domain.edit.SortOrder
import io.github.samgum.aegisub.domain.edit.TextImportProcessor
import io.github.samgum.aegisub.domain.format.FormatRegistry
import io.github.samgum.aegisub.domain.format.SubtitleFormat
import io.github.samgum.aegisub.domain.model.AssAttachment
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AttachmentGroup
import io.github.samgum.aegisub.domain.text.FindReplace
import io.github.samgum.aegisub.domain.time.SubTime
import io.github.samgum.aegisub.feature.preview.PlaybackState
import io.github.samgum.aegisub.ui.input.InputParse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 桌面 Aegisub 全功能对话框集合：
 * 导出滤镜与编码、11 字段粘贴覆盖、步进查找替换、原位排序、四合一时间后处理器、
 * Automation 4 管理器、ASS 内嵌附件管理、虚拟视频画布、帧/时间跳转、视频详情、纯文本分角解析与错字检查。
 *
 * @author 伤感咩吖
 */

data class ExportDialogSelection(
    val format: SubtitleFormat,
    val filters: ExportPipeline.FilterOptions,
    val charset: ExportPipeline.ExportCharset,
)

@Composable
internal fun ExportPipelineDialog(
    onConfirm: (ExportDialogSelection) -> Unit,
    onDismiss: () -> Unit,
) {
    val formats = FormatRegistry.formats
    var selectedFormat by remember { mutableStateOf(formats.first()) }
    var charset by remember { mutableStateOf(ExportPipeline.ExportCharset.UTF8) }
    var applyKaraoke by remember { mutableStateOf(false) }
    var cleanTags by remember { mutableStateOf(false) }
    var stripTags by remember { mutableStateOf(false) }
    var transformFps by remember { mutableStateOf(false) }
    var fromFps by remember { mutableStateOf("23.976") }
    var toFps by remember { mutableStateOf("25.0") }
    // 帧率仅在开启转换时校验；非法输入标红并禁用确认，而不是悄悄回退到默认值
    val fromFpsValid = InputParse.double(fromFps)?.let { it > 0 } == true
    val toFpsValid = InputParse.double(toFps)?.let { it > 0 } == true
    val invalidNumberText = stringResource(R.string.input_invalid_number)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_export_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.dlg_export_target_format), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    formats.forEach { fmt ->
                        val ext = fmt.extensions.firstOrNull() ?: ".ass"
                        val desc = when (fmt.name.lowercase()) {
                            "ass" -> stringResource(R.string.dlg_export_fmt_ass)
                            "ssa" -> stringResource(R.string.dlg_export_fmt_ssa)
                            "srt" -> stringResource(R.string.dlg_export_fmt_srt)
                            "vtt" -> stringResource(R.string.dlg_export_fmt_vtt)
                            "ttml" -> stringResource(R.string.dlg_export_fmt_ttml)
                            "lrc" -> stringResource(R.string.dlg_export_fmt_lrc)
                            "sub" -> stringResource(R.string.dlg_export_fmt_sub)
                            "ttxt" -> stringResource(R.string.dlg_export_fmt_ttxt)
                            "transtation" -> stringResource(R.string.dlg_export_fmt_transtation)
                            "encore" -> stringResource(R.string.dlg_export_fmt_encore)
                            else -> stringResource(R.string.dlg_export_fmt_plain)
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable { selectedFormat = fmt }
                                .padding(vertical = 3.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selectedFormat.name == fmt.name, onClick = { selectedFormat = fmt })
                            Column(Modifier.padding(start = 4.dp)) {
                                Text("${fmt.name.uppercase()} ($ext)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }

                HorizontalDivider()
                Text(stringResource(R.string.dlg_export_filters), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                SgmyCheckRow(stringResource(R.string.dlg_export_filter_karaoke), applyKaraoke) { applyKaraoke = it }
                SgmyCheckRow(stringResource(R.string.dlg_export_filter_clean_tags), cleanTags) { cleanTags = it }
                SgmyCheckRow(stringResource(R.string.dlg_export_filter_strip_tags), stripTags) { stripTags = it }
                SgmyCheckRow(stringResource(R.string.dlg_export_filter_transform_fps), transformFps) { transformFps = it }
                if (transformFps) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = fromFps,
                            onValueChange = { fromFps = it },
                            label = { Text(stringResource(R.string.dlg_export_from_fps)) },
                            singleLine = true,
                            isError = !fromFpsValid,
                            supportingText = if (!fromFpsValid) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = toFps,
                            onValueChange = { toFps = it },
                            label = { Text(stringResource(R.string.dlg_export_to_fps)) },
                            singleLine = true,
                            isError = !toFpsValid,
                            supportingText = if (!toFpsValid) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                HorizontalDivider()
                Text(stringResource(R.string.dlg_export_charset), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ExportPipeline.ExportCharset.entries.forEach { cs ->
                        FilterChip(
                            selected = charset == cs,
                            onClick = { charset = cs },
                            label = { Text(cs.labelRes(), style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onConfirm(
                    ExportDialogSelection(
                        format = selectedFormat,
                        filters = ExportPipeline.FilterOptions(
                            applyKaraokeTemplates = applyKaraoke,
                            cleanTags = cleanTags,
                            stripAllTags = stripTags,
                            transformFramerate = transformFps,
                            fromFps = InputParse.double(fromFps) ?: 23.976,
                            toFps = InputParse.double(toFps) ?: 25.0,
                        ),
                        charset = charset,
                    ),
                )
            }, enabled = !transformFps || (fromFpsValid && toFpsValid)) {
                Text(stringResource(R.string.dlg_export_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
internal fun FullPasteOverDialog(
    targetCount: Int,
    onApply: (String, Set<PasteOverFields.Field>) -> Unit,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var raw by remember { mutableStateOf("") }
    var selectedFields by remember { mutableStateOf(PasteOverFields.PRESET_TEXT_ONLY) }

    LaunchedEffect(Unit) {
        if (raw.isBlank()) {
            val clipText = clipboard.getText()?.text.orEmpty()
            if (clipText.isNotBlank()) {
                raw = clipText
            }
        }
    }

    val assLineCount = remember(raw) { countAssDialogueOrCommentLines(raw) }
    val presetTextAndTimes = remember { PasteOverFields.PRESET_TEXT_ONLY + PasteOverFields.PRESET_TIMES_ONLY }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_paste_over_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.dlg_paste_over_target_count, targetCount), style = MaterialTheme.typography.labelMedium)
                    FilledTonalButton(
                        onClick = { raw = clipboard.getText()?.text.orEmpty() },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.dlg_paste_over_read_clipboard), style = MaterialTheme.typography.labelSmall)
                    }
                }

                OutlinedTextField(
                    value = raw,
                    onValueChange = { text -> raw = text },
                    placeholder = { Text(stringResource(R.string.dlg_paste_over_placeholder)) },
                    minLines = 4,
                    maxLines = 7,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (assLineCount > 0 && selectedFields == PasteOverFields.PRESET_TEXT_ONLY) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.dsk_ex_paste_ass_detected, assLineCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = selectedFields == PasteOverFields.PRESET_TEXT_ONLY,
                        onClick = { selectedFields = PasteOverFields.PRESET_TEXT_ONLY },
                        label = { Text(stringResource(R.string.dlg_paste_over_preset_text)) },
                    )
                    FilterChip(
                        selected = selectedFields == PasteOverFields.PRESET_TIMES_ONLY,
                        onClick = { selectedFields = PasteOverFields.PRESET_TIMES_ONLY },
                        label = { Text(stringResource(R.string.dlg_paste_over_preset_times)) },
                    )
                    FilterChip(
                        selected = selectedFields == presetTextAndTimes,
                        onClick = { selectedFields = presetTextAndTimes },
                        label = { Text(stringResource(R.string.dsk_ex_paste_preset_text_times)) },
                    )
                    FilterChip(
                        selected = selectedFields == PasteOverFields.PRESET_STYLE_MARGINS,
                        onClick = { selectedFields = PasteOverFields.PRESET_STYLE_MARGINS },
                        label = { Text(stringResource(R.string.dlg_paste_over_preset_style)) },
                    )
                    FilterChip(
                        selected = selectedFields == PasteOverFields.PRESET_ALL,
                        onClick = { selectedFields = PasteOverFields.PRESET_ALL },
                        label = { Text(stringResource(R.string.dlg_paste_over_preset_all)) },
                    )
                    FilterChip(
                        selected = selectedFields.isEmpty(),
                        onClick = { selectedFields = emptySet() },
                        label = { Text(stringResource(R.string.dlg_paste_over_preset_none)) },
                    )
                }

                val allFields = PasteOverFields.Field.entries
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (i in allFields.indices step 2) {
                        Row(Modifier.fillMaxWidth()) {
                            val left = allFields[i]
                            Row(
                                Modifier
                                    .weight(1f)
                                    .clickable {
                                        selectedFields = if (left in selectedFields) selectedFields - left else selectedFields + left
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = left in selectedFields,
                                    onCheckedChange = { c ->
                                        selectedFields = if (c) selectedFields + left else selectedFields - left
                                    },
                                )
                                Text(left.labelRes(), style = MaterialTheme.typography.labelSmall)
                            }
                            val right = allFields.getOrNull(i + 1)
                            if (right != null) {
                                Row(
                                    Modifier
                                        .weight(1f)
                                        .clickable {
                                            selectedFields = if (right in selectedFields) selectedFields - right else selectedFields + right
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = right in selectedFields,
                                        onCheckedChange = { c ->
                                            selectedFields = if (c) selectedFields + right else selectedFields - right
                                        },
                                    )
                                    Text(right.labelRes(), style = MaterialTheme.typography.labelSmall)
                                }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = raw.isNotBlank() && selectedFields.isNotEmpty(),
                onClick = { onApply(raw, selectedFields) },
            ) {
                Text(stringResource(R.string.dlg_paste_over_apply))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
internal fun FullFindReplaceDialog(
    events: List<AssEvent>,
    selectedIds: Set<Long>,
    onFindNext: (String, FindReplaceStepper.TargetField, Boolean, Boolean) -> Unit,
    onReplaceNext: (String, String, FindReplaceStepper.TargetField, Boolean, Boolean) -> Unit,
    onReplaceAll: (String, String, FindReplaceStepper.TargetField, Boolean, Boolean, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var field by remember { mutableStateOf(FindReplaceStepper.TargetField.TEXT) }
    var useRegex by remember { mutableStateOf(false) }
    var ignoreCase by remember { mutableStateOf(true) }
    var selectedOnly by remember { mutableStateOf(selectedIds.isNotEmpty()) }

    val matchCount = remember(events, query, field, useRegex, ignoreCase, selectedOnly) {
        if (query.isEmpty()) 0
        else events.sumOf { e ->
            if (selectedOnly && selectedIds.isNotEmpty() && e.id !in selectedIds) 0
            else {
                val hay = when (field) {
                    FindReplaceStepper.TargetField.TEXT -> e.text
                    FindReplaceStepper.TargetField.STRIPPED_TEXT -> e.strippedText
                    FindReplaceStepper.TargetField.STYLE -> e.style
                    FindReplaceStepper.TargetField.ACTOR -> e.actor
                    FindReplaceStepper.TargetField.EFFECT -> e.effect
                }
                FindReplace.count(hay, query, useRegex, ignoreCase)
            }
        }
    }
    // 正则模式下半输入态（如 "("）会被底层吞掉并静默计为 0，这里明确标红并禁用操作按钮
    val regexInvalid = useRegex && query.isNotEmpty() &&
        runCatching { Regex(query, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()) }.isFailure
    val invalidRegexText = stringResource(R.string.input_invalid_regex)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_find_replace_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.dlg_find_replace_query)) },
                    singleLine = true,
                    isError = regexInvalid,
                    supportingText = if (regexInvalid) ({ Text(invalidRegexText) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = replacement,
                    onValueChange = { replacement = it },
                    label = { Text(stringResource(R.string.dlg_find_replace_replacement)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FindReplaceStepper.TargetField.entries.forEach { tf ->
                        FilterChip(
                            selected = field == tf,
                            onClick = { field = tf },
                            label = { Text(tf.labelRes(), style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                SgmyCheckRow(stringResource(R.string.dlg_find_replace_ignore_case), ignoreCase) { ignoreCase = it }
                SgmyCheckRow(stringResource(R.string.dlg_find_replace_use_regex), useRegex) { useRegex = it }
                if (selectedIds.isNotEmpty()) {
                    SgmyCheckRow(stringResource(R.string.dlg_find_replace_selected_only, selectedIds.size), selectedOnly) { selectedOnly = it }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.dlg_find_replace_match_count, matchCount), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            enabled = query.isNotEmpty() && !regexInvalid,
                            onClick = { onFindNext(query, field, useRegex, ignoreCase) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        ) { Text(stringResource(R.string.dlg_find_replace_find_next), style = MaterialTheme.typography.labelSmall) }
                        OutlinedButton(
                            enabled = query.isNotEmpty() && !regexInvalid,
                            onClick = { onReplaceNext(query, replacement, field, useRegex, ignoreCase) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        ) { Text(stringResource(R.string.dlg_find_replace_replace_next), style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = query.isNotEmpty() && !regexInvalid,
                onClick = { onReplaceAll(query, replacement, field, useRegex, ignoreCase, selectedOnly) },
            ) {
                Text(stringResource(R.string.dlg_find_replace_replace_all))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_close)) } },
    )
}

@Composable
internal fun FullSortLinesDialog(
    selectedCount: Int,
    onSort: (SortKey, SortOrder, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var key by remember { mutableStateOf(SortKey.START) }
    var order by remember { mutableStateOf(SortOrder.ASCENDING) }
    var selectedOnly by remember { mutableStateOf(selectedCount >= 2) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_sort_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    SortKey.entries.forEach { k ->
                        val label = when (k) {
                            SortKey.START -> stringResource(R.string.dlg_sort_key_start)
                            SortKey.END -> stringResource(R.string.dlg_sort_key_end)
                            SortKey.STYLE -> stringResource(R.string.dlg_sort_key_style)
                            SortKey.ACTOR -> stringResource(R.string.dlg_sort_key_actor)
                            SortKey.EFFECT -> stringResource(R.string.dlg_sort_key_effect)
                            SortKey.LAYER -> stringResource(R.string.dlg_sort_key_layer)
                            SortKey.TEXT -> stringResource(R.string.dlg_sort_key_text)
                        }
                        FilterChip(selected = key == k, onClick = { key = k }, label = { Text(label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = order == SortOrder.ASCENDING, onClick = { order = SortOrder.ASCENDING }, label = { Text(stringResource(R.string.dlg_sort_asc)) })
                    FilterChip(selected = order == SortOrder.DESCENDING, onClick = { order = SortOrder.DESCENDING }, label = { Text(stringResource(R.string.dlg_sort_desc)) })
                }
                if (selectedCount >= 2) {
                    SgmyCheckRow(stringResource(R.string.dlg_sort_selected_only, selectedCount), selectedOnly) { selectedOnly = it }
                }
            }
        },
        confirmButton = { Button(onClick = { onSort(key, order, selectedOnly) }) { Text(stringResource(R.string.dlg_sort_apply)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
internal fun FullTimingProcessorDialog(
    styleNames: List<String>,
    selectedIds: Set<Long>,
    keyframeCount: Int,
    defaultLeadIn: Int,
    defaultLeadOut: Int,
    onApply: (FullTimingProcessor.Config) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedOnly by remember { mutableStateOf(selectedIds.isNotEmpty()) }
    var allowedStyles by remember { mutableStateOf<Set<String>>(emptySet()) } // empty = 全部样式
    var enableLeadIn by remember { mutableStateOf(true) }
    var leadIn by remember { mutableStateOf(defaultLeadIn.toString()) }
    var enableLeadOut by remember { mutableStateOf(true) }
    var leadOut by remember { mutableStateOf(defaultLeadOut.toString()) }

    var enableAdjacent by remember { mutableStateOf(true) }
    var maxGap by remember { mutableStateOf("300") }
    var maxOverlap by remember { mutableStateOf("150") }
    var adjacentBias by remember { mutableFloatStateOf(0.8f) }

    var enableKfSnap by remember { mutableStateOf(keyframeCount > 0) }
    var startsBeforeKf by remember { mutableStateOf("200") }
    var startsAfterKf by remember { mutableStateOf("200") }
    var endsBeforeKf by remember { mutableStateOf("200") }
    var endsAfterKf by remember { mutableStateOf("250") }

    // 非法/负数输入不再悄悄当作 0：标红并禁用“应用”，只有启用中的字段才参与校验
    fun nonNeg(s: String): Boolean = (InputParse.long(s) ?: -1L) >= 0L
    val invalidNumberText = stringResource(R.string.input_invalid_number)
    val allValid = (!enableLeadIn || nonNeg(leadIn)) && (!enableLeadOut || nonNeg(leadOut)) &&
        (!enableAdjacent || (nonNeg(maxGap) && nonNeg(maxOverlap))) &&
        (!enableKfSnap || (nonNeg(startsBeforeKf) && nonNeg(startsAfterKf) && nonNeg(endsBeforeKf) && nonNeg(endsAfterKf)))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_timing_proc_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selectedIds.isNotEmpty()) {
                    SgmyCheckRow(stringResource(R.string.dlg_timing_proc_selected_only, selectedIds.size), selectedOnly) { selectedOnly = it }
                }
                if (styleNames.size > 1) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = allowedStyles.isEmpty(),
                            onClick = { allowedStyles = emptySet() },
                            label = { Text(stringResource(R.string.dlg_timing_proc_all_styles)) },
                        )
                        styleNames.forEach { st ->
                            FilterChip(
                                selected = st in allowedStyles,
                                onClick = {
                                    allowedStyles = if (st in allowedStyles) allowedStyles - st else allowedStyles + st
                                },
                                label = { Text(st) },
                            )
                        }
                    }
                }

                HorizontalDivider()
                Text(stringResource(R.string.dlg_timing_proc_section_lead), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = enableLeadIn, onCheckedChange = { enableLeadIn = it })
                        OutlinedTextField(
                            value = leadIn,
                            onValueChange = { leadIn = it },
                            enabled = enableLeadIn,
                            label = { Text(stringResource(R.string.dlg_timing_proc_lead_in)) },
                            singleLine = true,
                            isError = enableLeadIn && !nonNeg(leadIn),
                            supportingText = if (enableLeadIn && !nonNeg(leadIn)) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = enableLeadOut, onCheckedChange = { enableLeadOut = it })
                        OutlinedTextField(
                            value = leadOut,
                            onValueChange = { leadOut = it },
                            enabled = enableLeadOut,
                            label = { Text(stringResource(R.string.dlg_timing_proc_lead_out)) },
                            singleLine = true,
                            isError = enableLeadOut && !nonNeg(leadOut),
                            supportingText = if (enableLeadOut && !nonNeg(leadOut)) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            modifier = Modifier.weight(1f),
                        )
                }

                HorizontalDivider()
                SgmyCheckRow(stringResource(R.string.dlg_timing_proc_section_adjacent), enableAdjacent) { enableAdjacent = it }
                if (enableAdjacent) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = maxGap,
                            onValueChange = { maxGap = it },
                            label = { Text(stringResource(R.string.dlg_timing_proc_max_gap)) },
                            singleLine = true,
                            isError = !nonNeg(maxGap),
                            supportingText = if (!nonNeg(maxGap)) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = maxOverlap,
                            onValueChange = { maxOverlap = it },
                            label = { Text(stringResource(R.string.dlg_timing_proc_max_overlap)) },
                            singleLine = true,
                            isError = !nonNeg(maxOverlap),
                            supportingText = if (!nonNeg(maxOverlap)) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.dlg_timing_proc_bias, (adjacentBias * 100).roundToInt()), style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.width(8.dp))
                        Slider(value = adjacentBias, onValueChange = { adjacentBias = it }, valueRange = 0f..1f, modifier = Modifier.weight(1f))
                    }
                }

                HorizontalDivider()
                SgmyCheckRow(stringResource(R.string.dlg_timing_proc_section_keyframe, keyframeCount), enableKfSnap) { enableKfSnap = it }
                if (enableKfSnap) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = startsBeforeKf,
                            onValueChange = { startsBeforeKf = it },
                            label = { Text(stringResource(R.string.dlg_timing_proc_starts_before)) },
                            singleLine = true,
                            isError = !nonNeg(startsBeforeKf),
                            supportingText = if (!nonNeg(startsBeforeKf)) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = startsAfterKf,
                            onValueChange = { startsAfterKf = it },
                            label = { Text(stringResource(R.string.dlg_timing_proc_starts_after)) },
                            singleLine = true,
                            isError = !nonNeg(startsAfterKf),
                            supportingText = if (!nonNeg(startsAfterKf)) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = endsBeforeKf,
                            onValueChange = { endsBeforeKf = it },
                            label = { Text(stringResource(R.string.dlg_timing_proc_ends_before)) },
                            singleLine = true,
                            isError = !nonNeg(endsBeforeKf),
                            supportingText = if (!nonNeg(endsBeforeKf)) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = endsAfterKf,
                            onValueChange = { endsAfterKf = it },
                            label = { Text(stringResource(R.string.dlg_timing_proc_ends_after)) },
                            singleLine = true,
                            isError = !nonNeg(endsAfterKf),
                            supportingText = if (!nonNeg(endsAfterKf)) ({ Text(invalidNumberText) }) else null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onApply(
                    FullTimingProcessor.Config(
                        allowedStyles = allowedStyles,
                        selectedIds = if (selectedOnly) selectedIds else emptySet(),
                        enableLeadIn = enableLeadIn,
                        leadInMs = InputParse.long(leadIn) ?: 0L,
                        enableLeadOut = enableLeadOut,
                        leadOutMs = InputParse.long(leadOut) ?: 0L,
                        enableMakeAdjacent = enableAdjacent,
                        maxGapMs = InputParse.long(maxGap) ?: 0L,
                        maxOverlapMs = InputParse.long(maxOverlap) ?: 0L,
                        adjacentBias = adjacentBias.toDouble(),
                        enableKeyframeSnap = enableKfSnap,
                        startsBeforeKfMs = InputParse.long(startsBeforeKf) ?: 0L,
                        startsAfterKfMs = InputParse.long(startsAfterKf) ?: 0L,
                        endsBeforeKfMs = InputParse.long(endsBeforeKf) ?: 0L,
                        endsAfterKfMs = InputParse.long(endsAfterKf) ?: 0L,
                    ),
                )
            }, enabled = allValid) { Text(stringResource(R.string.dlg_timing_proc_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
internal fun AutomationManagerDialog(
    onRunMacro: (AutomationEngine.BuiltinMacro) -> Unit,
    onInsertTemplateStarter: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_automation_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onInsertTemplateStarter,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.dlg_automation_insert_template))
                }
                HorizontalDivider()
                AutomationEngine.BuiltinMacro.entries.forEach { macro ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(macro.titleRes(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(macro.subtitleRes(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            FilledTonalButton(
                                onClick = { onRunMacro(macro); onDismiss() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(2.dp))
                                Text(stringResource(R.string.dlg_automation_run), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_close)) } },
    )
}

private fun countAssDialogueOrCommentLines(text: String): Int =
    text.lineSequence().count { line ->
        val probe = line.trimStart()
        probe.startsWith("Dialogue:", ignoreCase = true) ||
            probe.startsWith("Comment:", ignoreCase = true)
    }

@Composable
internal fun AttachmentsDialog(
    attachments: List<AssAttachment>,
    onAddAttachment: (String, AttachmentGroup, ByteArray) -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onDismiss: () -> Unit,
    onEmbedMultiple: ((AttachmentGroup, List<Pair<String, ByteArray>>) -> Unit)? = null,
    onDeleteBatch: ((Set<Int>) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingGroup by remember { mutableStateOf(AttachmentGroup.FONT) }
    var pendingExtract by remember { mutableStateOf<AssAttachment?>(null) }
    var pendingBatchExtract by remember { mutableStateOf<List<AssAttachment>>(emptyList()) }
    var selectedIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var ioError by remember { mutableStateOf<String?>(null) }
    var ioStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(attachments.size) {
        if (selectedIndices.any { it !in attachments.indices }) {
            selectedIndices = selectedIndices.filterTo(linkedSetOf()) { it in attachments.indices }
        }
    }

    val validSelected = remember(selectedIndices, attachments.size) {
        selectedIndices.filterTo(linkedSetOf()) { it in attachments.indices }
    }
    val totalSizeLabel = remember(attachments) {
        AssAttachment.prettySize(attachments.sumOf { it.approximateByteSize.toLong() })
    }

    val openAttachmentsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            val group = pendingGroup
            ioError = null
            ioStatus = null
            scope.launch {
                val (loaded, errors) = withContext(Dispatchers.IO) {
                    val items = mutableListOf<Pair<String, ByteArray>>()
                    val errs = mutableListOf<String>()
                    uris.forEachIndexed { idx, uri ->
                        runCatching {
                            var resolvedName = if (group == AttachmentGroup.FONT) {
                                "embedded_font_${idx + 1}.ttf"
                            } else {
                                "graphic_${idx + 1}.png"
                            }
                            context.contentResolver.query(
                                uri,
                                arrayOf(OpenableColumns.DISPLAY_NAME),
                                null,
                                null,
                                null,
                            )?.use { cursor ->
                                if (cursor.moveToFirst()) {
                                    val colIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                    if (colIdx >= 0) {
                                        resolvedName = cursor.getString(colIdx)?.takeIf { it.isNotBlank() } ?: resolvedName
                                    }
                                }
                            }
                            val safeName = AssAttachment.sanitizeFileName(resolvedName)
                            val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                                ?: error("Cannot open input stream: $safeName")
                            safeName to raw
                        }.onSuccess { (name, bytes) ->
                            if (bytes.isNotEmpty()) items += (name to bytes)
                        }.onFailure { err ->
                            errs += (err.message ?: err.javaClass.simpleName)
                        }
                    }
                    items to errs
                }
                if (loaded.isNotEmpty()) {
                    if (onEmbedMultiple != null) {
                        onEmbedMultiple(group, loaded)
                    } else {
                        loaded.forEach { (name, bytes) -> onAddAttachment(name, group, bytes) }
                    }
                    ioStatus = context.getString(R.string.dsk_ex_att_status_embedded, loaded.size)
                }
                if (errors.isNotEmpty()) {
                    ioError = errors.joinToString("; ")
                }
            }
        }
    }

    val extractLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val att = pendingExtract
        pendingExtract = null
        if (uri != null && att != null) {
            ioError = null
            ioStatus = null
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val bytes = att.decodeBytes()
                        val stream = context.contentResolver.openOutputStream(uri)
                            ?: error("Cannot open output stream")
                        stream.use { it.write(bytes) }
                    }
                }.onFailure { err ->
                    ioError = err.message ?: err.javaClass.simpleName
                }
            }
        }
    }

    val extractFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri: Uri? ->
        val batch = pendingBatchExtract
        pendingBatchExtract = emptyList()
        if (treeUri != null && batch.isNotEmpty()) {
            ioError = null
            ioStatus = null
            scope.launch {
                val (extractedCount, errors) = withContext(Dispatchers.IO) {
                    val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                    if (treeDocId == null) {
                        0 to listOf("Invalid folder URI")
                    } else {
                        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
                        var ok = 0
                        val errs = mutableListOf<String>()
                        val usedNames = HashSet<String>()
                        for (att in batch) {
                            runCatching {
                                val baseSafe = AssAttachment.sanitizeFileName(att.displayFileName)
                                val uniqueName = deduplicateExtractFileName(baseSafe, usedNames)
                                val mime = guessAttachmentMimeType(uniqueName, att.group)
                                val docUri = DocumentsContract.createDocument(
                                    context.contentResolver,
                                    parentDocUri,
                                    mime,
                                    uniqueName,
                                ) ?: DocumentsContract.createDocument(
                                    context.contentResolver,
                                    parentDocUri,
                                    "application/octet-stream",
                                    uniqueName,
                                ) ?: error("Cannot create document: $uniqueName")
                                val bytes = att.decodeBytes()
                                val stream = context.contentResolver.openOutputStream(docUri)
                                    ?: error("Cannot open output stream: $uniqueName")
                                stream.use { it.write(bytes) }
                            }.onSuccess {
                                ok++
                            }.onFailure { err ->
                                errs += (err.message ?: err.javaClass.simpleName)
                            }
                        }
                        ok to errs
                    }
                }
                if (extractedCount > 0) {
                    ioStatus = context.getString(R.string.dsk_ex_att_status_extracted_dir, extractedCount)
                }
                if (errors.isNotEmpty()) {
                    ioError = errors.joinToString("; ")
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_attachments_title, attachments.size)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ioError?.let { err ->
                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                ioStatus?.let { msg ->
                    Text(msg, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            pendingGroup = AttachmentGroup.FONT
                            openAttachmentsLauncher.launch(arrayOf("font/*", "*/*"))
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.dsk_ex_att_embed_fonts)) }
                    FilledTonalButton(
                        onClick = {
                            pendingGroup = AttachmentGroup.GRAPHIC
                            openAttachmentsLauncher.launch(arrayOf("image/*"))
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.dsk_ex_att_embed_graphics)) }
                }

                if (attachments.isEmpty()) {
                    Text(
                        stringResource(R.string.dlg_attachments_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(
                                R.string.dsk_ex_att_selection_summary,
                                validSelected.size,
                                attachments.size,
                                totalSizeLabel,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                enabled = validSelected.size < attachments.size,
                                onClick = { selectedIndices = attachments.indices.toSet() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text(stringResource(R.string.dsk_ex_att_select_all), style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(
                                enabled = validSelected.isNotEmpty(),
                                onClick = { selectedIndices = emptySet() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text(stringResource(R.string.dsk_ex_att_clear_selection), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    if (validSelected.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = {
                                    pendingBatchExtract = validSelected.sorted().map { attachments[it] }
                                    extractFolderLauncher.launch(null)
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    stringResource(R.string.dsk_ex_att_extract_selected, validSelected.size),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    val targetSet = validSelected.toSet()
                                    val namesDescending = targetSet.sortedDescending().map { attachments[it].fileName }
                                    selectedIndices = emptySet()
                                    if (onDeleteBatch != null) {
                                        onDeleteBatch(targetSet)
                                    } else {
                                        namesDescending.forEach { name -> onRemoveAttachment(name) }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    stringResource(R.string.dsk_ex_att_delete_selected, validSelected.size),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    HorizontalDivider()
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                        itemsIndexed(attachments, key = { idx, att -> "${att.group}_${idx}_${att.fileName}" }) { idx, att ->
                            val isChecked = idx in validSelected
                            val typeTag = if (att.group == AttachmentGroup.FONT) {
                                stringResource(R.string.dlg_attachments_tag_font)
                            } else {
                                stringResource(R.string.dlg_attachments_tag_graphic)
                            }
                            val toggleRow = {
                                selectedIndices = if (isChecked) validSelected - idx else validSelected + idx
                            }
                            ListItem(
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable(onClick = toggleRow),
                                leadingContent = {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            selectedIndices = if (checked) validSelected + idx else validSelected - idx
                                        },
                                    )
                                },
                                headlineContent = { Text(att.displayFileName, maxLines = 1) },
                                supportingContent = {
                                    Text(stringResource(R.string.dsk_ex_att_item_meta, typeTag, att.prettySize))
                                },
                                trailingContent = {
                                    Row {
                                        IconButton(onClick = {
                                            pendingExtract = att
                                            extractLauncher.launch(AssAttachment.sanitizeFileName(att.displayFileName))
                                        }) {
                                            Icon(Icons.Filled.FileDownload, contentDescription = stringResource(R.string.dlg_attachments_extract))
                                        }
                                        IconButton(onClick = {
                                            selectedIndices = validSelected.mapNotNullTo(linkedSetOf()) { sel ->
                                                when {
                                                    sel < idx -> sel
                                                    sel == idx -> null
                                                    else -> sel - 1
                                                }
                                            }
                                            if (onDeleteBatch != null) {
                                                onDeleteBatch(setOf(idx))
                                            } else {
                                                onRemoveAttachment(att.fileName)
                                            }
                                        }) {
                                            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.dlg_attachments_remove))
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_done)) } },
    )
}

private fun deduplicateExtractFileName(safeName: String, usedLowerNames: MutableSet<String>): String {
    if (usedLowerNames.add(safeName.lowercase(Locale.ROOT))) return safeName
    val dot = safeName.lastIndexOf('.')
    val stem = if (dot > 0) safeName.substring(0, dot) else safeName
    val ext = if (dot > 0) safeName.substring(dot) else ""
    var counter = 1
    while (true) {
        val candidate = "${stem}_$counter$ext"
        if (usedLowerNames.add(candidate.lowercase(Locale.ROOT))) return candidate
        counter++
    }
}

private fun guessAttachmentMimeType(fileName: String, group: AttachmentGroup): String {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (ext.isNotEmpty()) {
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
    }
    return when (ext) {
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "ttc" -> "font/collection"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "webp" -> "image/webp"
        else -> if (group == AttachmentGroup.FONT) "font/ttf" else "application/octet-stream"
    }
}

private enum class DummyDurationUnit {
    MINUTES,
    SECONDS,
    FRAMES,
}

private const val MAX_DUMMY_DURATION_MS = 10L * 60L * 60L * 1_000L

private fun parseDummyFps(raw: String): Double? {
    val cleaned = raw.trim().removeSuffix("fps").removeSuffix("FPS").trim()
    if (cleaned.isEmpty()) return null
    val value = if ('/' in cleaned) {
        val parts = cleaned.split('/', limit = 2)
        val num = parts[0].trim().replace(',', '.').toDoubleOrNull()
        val den = parts[1].trim().replace(',', '.').toDoubleOrNull()
        if (num == null || den == null || !num.isFinite() || !den.isFinite() || den <= 0.0) null
        else num / den
    } else {
        cleaned.replace(',', '.').toDoubleOrNull()
    }
    return value?.takeIf { it.isFinite() && it in 1.0..240.0 }
}

private fun argbToHexRgb(argb: Int): String =
    String.format(Locale.US, "#%06X", argb and 0xFFFFFF)

private fun parseHexRgbToArgb(raw: String): Int? {
    val hex = raw.trim().removePrefix("#")
    if (hex.length != 6) return null
    if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    return (0xFF000000.toInt() or hex.toInt(16))
}

private fun formatCompactDecimal(value: Double): String {
    val formatted = String.format(Locale.US, "%.2f", value)
    return if ('.' in formatted) formatted.trimEnd('0').trimEnd('.').ifEmpty { "0" } else formatted
}

@Composable
internal fun DummyVideoDialog(
    playback: PlaybackState,
    onApply: (Int, Int, Float, Long, Int, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var widthText by remember { mutableStateOf((playback.videoWidth.takeIf { it > 0 } ?: 1920).toString()) }
    var heightText by remember { mutableStateOf((playback.videoHeight.takeIf { it > 0 } ?: 1080).toString()) }
    var fpsText by remember { mutableStateOf((playback.fps.takeIf { it > 0f } ?: 23.976f).toString()) }

    val initialDurationMs = playback.durationMs.takeIf { it > 0L } ?: 600_000L
    var durationUnit by remember {
        mutableStateOf(
            if (initialDurationMs % 60_000L == 0L) DummyDurationUnit.MINUTES else DummyDurationUnit.SECONDS,
        )
    }
    var durationInput by remember {
        mutableStateOf(
            if (initialDurationMs % 60_000L == 0L) {
                (initialDurationMs / 60_000L).toString()
            } else if (initialDurationMs % 1_000L == 0L) {
                (initialDurationMs / 1_000L).toString()
            } else {
                formatCompactDecimal(initialDurationMs / 1_000.0)
            },
        )
    }

    var checkerboard by remember { mutableStateOf(playback.dummyCheckerboard) }
    var colorArgb by remember { mutableIntStateOf(playback.dummyColorArgb) }
    var hexColorInput by remember { mutableStateOf(argbToHexRgb(playback.dummyColorArgb)) }

    // 字段全部合法才允许启用画布；非法输入直接提示，而不是悄悄回退到默认值
    val widthValid = widthText.trim().toIntOrNull() in 64..7680
    val heightValid = heightText.trim().toIntOrNull() in 64..4320
    val parsedFps = parseDummyFps(fpsText)
    val fpsValid = parsedFps != null

    val computedDurationMs: Long? = when (durationUnit) {
        DummyDurationUnit.MINUTES -> {
            durationInput.trim().replace(',', '.').toDoubleOrNull()
                ?.takeIf { it.isFinite() && it > 0.0 }
                ?.let { (it * 60_000.0).roundToLong() }
                ?.takeIf { it in 1L..MAX_DUMMY_DURATION_MS }
        }
        DummyDurationUnit.SECONDS -> {
            durationInput.trim().replace(',', '.').toDoubleOrNull()
                ?.takeIf { it.isFinite() && it > 0.0 }
                ?.let { (it * 1_000.0).roundToLong() }
                ?.takeIf { it in 1L..MAX_DUMMY_DURATION_MS }
        }
        DummyDurationUnit.FRAMES -> {
            val frames = durationInput.trim().toLongOrNull()
            if (frames != null && frames >= 1L && parsedFps != null) {
                ((frames * 1_000.0) / parsedFps).roundToLong().coerceAtLeast(1L)
                    .takeIf { it <= MAX_DUMMY_DURATION_MS }
            } else {
                null
            }
        }
    }
    val durationValid = computedDurationMs != null
    val resultingFrames: Long? = when {
        parsedFps == null || computedDurationMs == null -> null
        durationUnit == DummyDurationUnit.FRAMES -> durationInput.trim().toLongOrNull()
        else -> ((computedDurationMs / 1_000.0) * parsedFps).roundToLong().coerceAtLeast(1L)
    }
    val colorValid = parseHexRgbToArgb(hexColorInput) != null

    val widthErr = stringResource(R.string.input_invalid_int_range, 64, 7680)
    val heightErr = stringResource(R.string.input_invalid_int_range, 64, 4320)
    val durationErr = if (durationUnit == DummyDurationUnit.FRAMES) {
        stringResource(R.string.dsk_ex_dummy_duration_error_frames)
    } else {
        stringResource(R.string.dsk_ex_dummy_duration_error_time)
    }

    fun switchDurationUnit(newUnit: DummyDurationUnit) {
        if (newUnit == durationUnit) return
        val currentMs = computedDurationMs
        val fpsForConv = parsedFps ?: 23.976
        if (currentMs != null) {
            durationInput = when (newUnit) {
                DummyDurationUnit.MINUTES -> {
                    if (currentMs % 60_000L == 0L) (currentMs / 60_000L).toString()
                    else formatCompactDecimal(currentMs / 60_000.0)
                }
                DummyDurationUnit.SECONDS -> {
                    if (currentMs % 1_000L == 0L) (currentMs / 1_000L).toString()
                    else formatCompactDecimal(currentMs / 1_000.0)
                }
                DummyDurationUnit.FRAMES -> {
                    ((currentMs / 1_000.0) * fpsForConv).roundToLong().coerceAtLeast(1L).toString()
                }
            }
        }
        durationUnit = newUnit
    }

    val colorChoices = remember {
        listOf(
            0xFF181E29.toInt() to R.string.dlg_dummy_color_dark_blue,
            0xFF000000.toInt() to R.string.dlg_dummy_color_black,
            0xFF2F3640.toInt() to R.string.dlg_dummy_color_gray,
            0xFF00B140.toInt() to R.string.dlg_dummy_color_green,
            0xFFFFFFFF.toInt() to R.string.dlg_dummy_color_white,
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_dummy_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    listOf(
                        Triple("1080p", "1920", "1080"),
                        Triple(stringResource(R.string.dsk_ex_dummy_preset_qhd), "2560", "1440"),
                        Triple("720p", "1280", "720"),
                        Triple("4K", "3840", "2160"),
                        Triple(stringResource(R.string.dsk_ex_dummy_preset_pal_wide), "1024", "576"),
                        Triple(stringResource(R.string.dlg_dummy_preset_vertical), "1080", "1920"),
                        Triple("SD 640×480", "640", "480"),
                    ).forEach { (lbl, w, h) ->
                        FilterChip(
                            selected = widthText == w && heightText == h,
                            onClick = { widthText = w; heightText = h },
                            label = { Text(lbl) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = widthText,
                        onValueChange = { widthText = it },
                        label = { Text(stringResource(R.string.dlg_dummy_width)) },
                        singleLine = true,
                        isError = !widthValid,
                        supportingText = if (!widthValid) ({ Text(widthErr) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = heightText,
                        onValueChange = { heightText = it },
                        label = { Text(stringResource(R.string.dlg_dummy_height)) },
                        singleLine = true,
                        isError = !heightValid,
                        supportingText = if (!heightValid) ({ Text(heightErr) }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                }

                OutlinedTextField(
                    value = fpsText,
                    onValueChange = { fpsText = it },
                    label = { Text(stringResource(R.string.dsk_ex_dummy_fps_label)) },
                    singleLine = true,
                    isError = !fpsValid,
                    supportingText = if (!fpsValid) ({ Text(stringResource(R.string.dsk_ex_dummy_fps_error)) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    listOf("24000/1001", "23.976", "24", "25", "30000/1001", "29.97", "50", "60000/1001", "60").forEach { f ->
                        FilterChip(
                            selected = fpsText.trim() == f,
                            onClick = { fpsText = f },
                            label = { Text(if ('/' in f) f else "${f}fps") },
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(
                        selected = durationUnit == DummyDurationUnit.MINUTES,
                        onClick = { switchDurationUnit(DummyDurationUnit.MINUTES) },
                        label = { Text(stringResource(R.string.dsk_ex_dummy_unit_minutes)) },
                    )
                    FilterChip(
                        selected = durationUnit == DummyDurationUnit.SECONDS,
                        onClick = { switchDurationUnit(DummyDurationUnit.SECONDS) },
                        label = { Text(stringResource(R.string.dsk_ex_dummy_unit_seconds)) },
                    )
                    FilterChip(
                        selected = durationUnit == DummyDurationUnit.FRAMES,
                        onClick = { switchDurationUnit(DummyDurationUnit.FRAMES) },
                        label = { Text(stringResource(R.string.dsk_ex_dummy_unit_frames)) },
                    )
                }

                OutlinedTextField(
                    value = durationInput,
                    onValueChange = { durationInput = it },
                    label = {
                        Text(
                            stringResource(
                                when (durationUnit) {
                                    DummyDurationUnit.MINUTES -> R.string.dsk_ex_dummy_duration_minutes
                                    DummyDurationUnit.SECONDS -> R.string.dsk_ex_dummy_duration_seconds
                                    DummyDurationUnit.FRAMES -> R.string.dsk_ex_dummy_duration_frames
                                },
                            ),
                        )
                    },
                    singleLine = true,
                    isError = !durationValid,
                    supportingText = if (!durationValid) ({ Text(durationErr) }) else null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (durationUnit == DummyDurationUnit.FRAMES) KeyboardType.Number else KeyboardType.Decimal,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (computedDurationMs != null && resultingFrames != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.dsk_ex_dummy_resulting_duration,
                                SubTime.ofMillis(computedDurationMs).toAssString(false),
                                resultingFrames,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    colorChoices.forEach { (argb, name) ->
                        Row(
                            Modifier
                                .clip(MaterialTheme.shapes.small)
                                .clickable {
                                    colorArgb = argb
                                    hexColorInput = argbToHexRgb(argb)
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb))
                                    .border(
                                        width = if (colorArgb == argb) 2.dp else 1.dp,
                                        color = if (colorArgb == argb) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        shape = CircleShape,
                                    ),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(name), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                OutlinedTextField(
                    value = hexColorInput,
                    onValueChange = { raw ->
                        hexColorInput = raw
                        parseHexRgbToArgb(raw)?.let { colorArgb = it }
                    },
                    label = { Text(stringResource(R.string.dsk_ex_dummy_hex_color)) },
                    singleLine = true,
                    isError = !colorValid,
                    supportingText = if (!colorValid) ({ Text(stringResource(R.string.dsk_ex_dummy_hex_error)) }) else null,
                    leadingIcon = {
                        Box(
                            Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color(colorArgb))
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )

                SgmyCheckRow(stringResource(R.string.dlg_dummy_checkerboard), checkerboard) { checkerboard = it }
            }
        },
        confirmButton = {
            Button(
                enabled = widthValid && heightValid && fpsValid && durationValid && colorValid,
                onClick = {
                    val w = widthText.trim().toIntOrNull() ?: 1920
                    val h = heightText.trim().toIntOrNull() ?: 1080
                    val fps = (parsedFps ?: 23.976).toFloat()
                    val durMs = computedDurationMs ?: 600_000L
                    val finalArgb = parseHexRgbToArgb(hexColorInput) ?: colorArgb
                    onApply(w, h, fps, durMs, finalArgb, checkerboard)
                },
            ) { Text(stringResource(R.string.dlg_dummy_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
internal fun JumpToDialog(
    playback: PlaybackState,
    timecodesMs: List<Long>,
    onSeek: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val fps = if (playback.fps > 0f) playback.fps.toDouble() else 23.976
    fun msToFrame(ms: Long): Int {
        if (timecodesMs.isNotEmpty()) {
            val idx = timecodesMs.binarySearch(ms)
            return if (idx >= 0) idx else (-idx - 1).coerceIn(0, timecodesMs.lastIndex)
        }
        return ((ms / 1000.0) * fps).roundToInt().coerceAtLeast(0)
    }
    fun frameToMs(frame: Int): Long {
        if (timecodesMs.isNotEmpty()) {
            return timecodesMs[frame.coerceIn(0, timecodesMs.lastIndex)]
        }
        return ((frame.coerceAtLeast(0) * 1000.0) / fps).toLong()
    }

    var targetMs by remember { mutableStateOf(playback.positionMs) }
    var frameInput by remember { mutableStateOf(msToFrame(playback.positionMs).toString()) }
    var timeInput by remember { mutableStateOf(SubTime.ofMillis(playback.positionMs).toAssString(false)) }
    // SubTime.parseAss 会吞掉非数字字符（"abc" → 0:00:00.00），因此单独用严格解析判断合法性
    val frameValid = (InputParse.int(frameInput) ?: -1) >= 0
    val timeValid = InputParse.timeMs(timeInput) != null
    val invalidNumberText = stringResource(R.string.input_invalid_number)
    val invalidTimeText = stringResource(R.string.input_invalid_time)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_jump_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = frameInput,
                    onValueChange = { raw ->
                        frameInput = raw
                        (InputParse.int(raw)?.takeIf { it >= 0 })?.let { f ->
                            val ms = frameToMs(f)
                            targetMs = ms
                            timeInput = SubTime.ofMillis(ms).toAssString(false)
                        }
                    },
                    label = { Text(stringResource(R.string.dlg_jump_frame)) },
                    singleLine = true,
                    isError = !frameValid,
                    supportingText = if (!frameValid) ({ Text(invalidNumberText) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = timeInput,
                    onValueChange = { raw ->
                        timeInput = raw
                        InputParse.timeMs(raw)?.let { ms ->
                            val st = SubTime.ofMillis(ms)
                            targetMs = st.millis
                            frameInput = msToFrame(st.millis).toString()
                        }
                    },
                    label = { Text(stringResource(R.string.dlg_jump_timecode)) },
                    singleLine = true,
                    isError = !timeValid,
                    supportingText = if (!timeValid) ({ Text(invalidTimeText) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSeek(targetMs.coerceAtLeast(0L)); onDismiss() }, enabled = frameValid && timeValid) {
                Text(stringResource(R.string.dlg_jump_apply))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

@Composable
internal fun VideoDetailsDialog(
    script: AssScript,
    hasMedia: Boolean,
    playback: PlaybackState,
    keyframeCount: Int,
    timecodeCount: Int,
    onImportKeyframes: () -> Unit,
    onExportKeyframes: () -> Unit,
    onImportTimecodes: () -> Unit,
    onExportTimecodes: () -> Unit,
    onOpenDummyVideo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val fps = if (playback.fps > 0f) playback.fps else 23.976f
    val totalFrames = ((playback.durationMs / 1000.0) * fps).roundToInt()
    val resLabel = if (playback.videoWidth > 0 && playback.videoHeight > 0) {
        "${playback.videoWidth} × ${playback.videoHeight}"
    } else stringResource(R.string.dlg_video_not_loaded)
    val playRes = "${script.getScriptInfo("PlayResX") ?: "1920"} × ${script.getScriptInfo("PlayResY") ?: "1080"}"
    val sourceType = when {
        hasMedia -> stringResource(R.string.dlg_video_source_local)
        playback.isDummyVideo -> stringResource(R.string.dlg_video_source_dummy)
        else -> stringResource(R.string.dlg_video_source_none)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_video_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DetailKvRow(stringResource(R.string.dlg_video_source_type), sourceType)
                DetailKvRow(stringResource(R.string.dlg_video_resolution), resLabel)
                DetailKvRow(stringResource(R.string.dlg_video_script_playres), playRes)
                DetailKvRow(stringResource(R.string.dlg_video_fps_frames, String.format(java.util.Locale.US, "%.3f", fps), totalFrames), "")
                DetailKvRow(stringResource(R.string.dlg_video_duration), SubTime.ofMillis(playback.durationMs).toAssString(false))
                DetailKvRow(stringResource(R.string.dlg_video_color_info), playback.colorInfoLabel.ifEmpty { script.getScriptInfo("YCbCr Matrix") ?: "TV.709 (SDR)" })
                DetailKvRow(stringResource(R.string.dlg_video_keyframes), stringResource(R.string.dlg_video_keyframes_value, keyframeCount))
                DetailKvRow(stringResource(R.string.dlg_video_timecodes), if (timecodeCount > 0) stringResource(R.string.dlg_video_timecodes_loaded, timecodeCount) else stringResource(R.string.dlg_video_timecodes_cfr))

                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onDismiss(); onImportKeyframes() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.dlg_video_import_keyframes)) }
                    OutlinedButton(onClick = { onDismiss(); onExportKeyframes() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.dlg_video_export_keyframes)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onDismiss(); onImportTimecodes() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.dlg_video_import_timecodes)) }
                    OutlinedButton(onClick = { onDismiss(); onExportTimecodes() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.dlg_video_export_timecodes)) }
                }
                TextButton(onClick = onOpenDummyVideo) { Text(stringResource(R.string.dlg_video_configure_dummy)) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_close)) } },
    )
}

@Composable
private fun DetailKvRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun TextImportOptionsDialog(
    onApply: (TextImportProcessor.Options) -> Unit,
    onDismiss: () -> Unit,
) {
    var actorSep by remember { mutableStateOf(":") }
    var commentStarter by remember { mutableStateOf("#") }
    var includeBlanks by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_text_import_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(":" to stringResource(R.string.dlg_text_import_sep_ascii_colon), "：" to stringResource(R.string.dlg_text_import_sep_cjk_colon), " - " to stringResource(R.string.dlg_text_import_sep_dash)).forEach { (sep, lbl) ->
                        FilterChip(selected = actorSep == sep, onClick = { actorSep = sep }, label = { Text(lbl) })
                    }
                }
                OutlinedTextField(
                    value = actorSep,
                    onValueChange = { actorSep = it },
                    label = { Text(stringResource(R.string.dlg_text_import_actor_sep)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = commentStarter,
                    onValueChange = { commentStarter = it },
                    label = { Text(stringResource(R.string.dlg_text_import_comment_prefix)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                SgmyCheckRow(stringResource(R.string.dlg_text_import_keep_blanks), includeBlanks) { includeBlanks = it }
            }
        },
        confirmButton = {
            Button(onClick = {
                onApply(TextImportProcessor.Options(actorSep, commentStarter, includeBlanks))
            }) { Text(stringResource(R.string.dlg_text_import_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_cancel)) } },
    )
}

private data class SpellIssue(
    val eventId: Long,
    val rowNumber: Int,
    val descriptionRes: Int,
    val descriptionArg: String? = null,
    val originalText: String,
    val suggestedText: String,
)

@Composable
internal fun SpellCheckerDialog(
    events: List<AssEvent>,
    onJumpToEvent: (Long) -> Unit,
    onFixEventText: (Long, String) -> Unit,
    onFixAllEventTexts: (Map<Long, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val issues = remember(events) { scanSpellAndTypoIssues(events) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dlg_spell_title, issues.size)) },
        text = {
            if (issues.isEmpty()) {
                Text(stringResource(R.string.dlg_spell_no_issues), style = MaterialTheme.typography.bodyMedium)
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(issues, key = { "${it.eventId}_${it.descriptionRes}" }) { item ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth().clickable { onJumpToEvent(item.eventId) },
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("#${item.rowNumber} · ${item.descriptionArg?.let { stringResource(item.descriptionRes, it) } ?: stringResource(item.descriptionRes)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                    if (item.suggestedText != item.originalText) {
                                        TextButton(
                                            onClick = { onFixEventText(item.eventId, item.suggestedText) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                            modifier = Modifier.height(26.dp),
                                        ) { Text(stringResource(R.string.dlg_spell_fix), style = MaterialTheme.typography.labelSmall) }
                                    }
                                }
                                Text(item.originalText, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (issues.any { it.suggestedText != it.originalText }) {
                Button(onClick = {
                    val updates = applyAllSpellFixes(events)
                    if (updates.isNotEmpty()) onFixAllEventTexts(updates)
                    onDismiss()
                }) { Text(stringResource(R.string.dlg_spell_fix_all)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dlg_common_close)) } },
    )
}

private fun applyAllSpellFixes(events: List<AssEvent>): Map<Long, String> {
    val updates = LinkedHashMap<Long, String>()
    for (ev in events) {
        if (ev.comment || ev.text.isBlank()) continue
        var text = ev.text
        val openBraces = text.count { it == '{' }
        val closeBraces = text.count { it == '}' }
        if (openBraces > closeBraces) {
            text += "}".repeat(openBraces - closeBraces)
        }
        val stripped = ev.strippedText
        if (repeatedWordRe.containsMatchIn(stripped)) {
            text = repeatedWordRe.replace(text) { it.groupValues[1] }
        }
        if (doubleSpaceRe.containsMatchIn(stripped)) {
            text = doubleSpaceRe.replace(text, " ")
        }
        for ((re, replacement) in contractionTypos) {
            if (re.containsMatchIn(stripped)) {
                text = re.replace(text) { m ->
                    val hit = m.value
                    if (hit.first().isUpperCase()) replacement.replaceFirstChar { it.uppercase() } else replacement
                }
            }
        }
        if (text != ev.text) {
            updates[ev.id] = text
        }
    }
    return updates
}

private val repeatedWordRe = Regex("""\b([A-Za-z]{2,})\s+\1\b""", RegexOption.IGNORE_CASE)
private val doubleSpaceRe = Regex("""(?<!\\N) {2,}""")
private val contractionTypos = mapOf(
    Regex("""\bdont\b""", RegexOption.IGNORE_CASE) to "don't",
    Regex("""\bcant\b""", RegexOption.IGNORE_CASE) to "can't",
    Regex("""\bwont\b""", RegexOption.IGNORE_CASE) to "won't",
    Regex("""\bdidnt\b""", RegexOption.IGNORE_CASE) to "didn't",
    Regex("""\bdoesnt\b""", RegexOption.IGNORE_CASE) to "doesn't",
    Regex("""\bisnt\b""", RegexOption.IGNORE_CASE) to "isn't",
    Regex("""\barent\b""", RegexOption.IGNORE_CASE) to "aren't",
    Regex("""\bteh\b""", RegexOption.IGNORE_CASE) to "the",
    Regex("""\brecieve\b""", RegexOption.IGNORE_CASE) to "receive",
)

private fun scanSpellAndTypoIssues(events: List<AssEvent>): List<SpellIssue> {
    val result = mutableListOf<SpellIssue>()
    events.forEachIndexed { idx, ev ->
        if (ev.comment || ev.text.isBlank()) return@forEachIndexed
        val rowNum = idx + 1
        val openBraces = ev.text.count { it == '{' }
        val closeBraces = ev.text.count { it == '}' }
        if (openBraces != closeBraces) {
            val fixed = if (openBraces > closeBraces) ev.text + "}".repeat(openBraces - closeBraces) else ev.text
            result += SpellIssue(ev.id, rowNum, R.string.dlg_spell_issue_braces, null, ev.text, fixed)
        }
        val stripped = ev.strippedText
        if (repeatedWordRe.containsMatchIn(stripped)) {
            val fixed = repeatedWordRe.replace(ev.text) { it.groupValues[1] }
            result += SpellIssue(ev.id, rowNum, R.string.dlg_spell_issue_repeated, null, ev.text, fixed)
        }
        if (doubleSpaceRe.containsMatchIn(stripped)) {
            val fixed = doubleSpaceRe.replace(ev.text, " ")
            result += SpellIssue(ev.id, rowNum, R.string.dlg_spell_issue_spaces, null, ev.text, fixed)
        }
        for ((re, replacement) in contractionTypos) {
            if (re.containsMatchIn(stripped)) {
                val fixed = re.replace(ev.text) { m ->
                    val hit = m.value
                    if (hit.first().isUpperCase()) replacement.replaceFirstChar { it.uppercase() } else replacement
                }
                result += SpellIssue(ev.id, rowNum, R.string.dlg_spell_issue_typo, replacement, ev.text, fixed)
                break
            }
        }
    }
    return result
}

/** 以下为 domain 枚举中文标签的本地化映射（domain 层无法访问资源，故在 UI 层解析）。 */
@Composable
private fun ExportPipeline.ExportCharset.labelRes(): String = when (this) {
    ExportPipeline.ExportCharset.UTF8 -> stringResource(R.string.dlg_export_charset_utf8)
    ExportPipeline.ExportCharset.UTF8_BOM -> stringResource(R.string.dlg_export_charset_utf8_bom)
    ExportPipeline.ExportCharset.UTF16LE -> stringResource(R.string.dlg_export_charset_utf16le)
    ExportPipeline.ExportCharset.GB18030 -> stringResource(R.string.dlg_export_charset_gb18030)
    ExportPipeline.ExportCharset.BIG5 -> stringResource(R.string.dlg_export_charset_big5)
    ExportPipeline.ExportCharset.SHIFT_JIS -> stringResource(R.string.dlg_export_charset_shift_jis)
}

@Composable
private fun PasteOverFields.Field.labelRes(): String = when (this) {
    PasteOverFields.Field.COMMENT -> stringResource(R.string.dlg_paste_field_comment)
    PasteOverFields.Field.LAYER -> stringResource(R.string.dlg_paste_field_layer)
    PasteOverFields.Field.START_TIME -> stringResource(R.string.dlg_paste_field_start)
    PasteOverFields.Field.END_TIME -> stringResource(R.string.dlg_paste_field_end)
    PasteOverFields.Field.STYLE -> stringResource(R.string.dlg_paste_field_style)
    PasteOverFields.Field.ACTOR -> stringResource(R.string.dlg_paste_field_actor)
    PasteOverFields.Field.MARGIN_L -> stringResource(R.string.dlg_paste_field_margin_l)
    PasteOverFields.Field.MARGIN_R -> stringResource(R.string.dlg_paste_field_margin_r)
    PasteOverFields.Field.MARGIN_V -> stringResource(R.string.dlg_paste_field_margin_v)
    PasteOverFields.Field.EFFECT -> stringResource(R.string.dlg_paste_field_effect)
    PasteOverFields.Field.TEXT -> stringResource(R.string.dlg_paste_field_text)
}

@Composable
private fun FindReplaceStepper.TargetField.labelRes(): String = when (this) {
    FindReplaceStepper.TargetField.TEXT -> stringResource(R.string.dlg_find_field_text)
    FindReplaceStepper.TargetField.STRIPPED_TEXT -> stringResource(R.string.dlg_find_field_stripped)
    FindReplaceStepper.TargetField.STYLE -> stringResource(R.string.dlg_find_field_style)
    FindReplaceStepper.TargetField.ACTOR -> stringResource(R.string.dlg_find_field_actor)
    FindReplaceStepper.TargetField.EFFECT -> stringResource(R.string.dlg_find_field_effect)
}

@Composable
private fun AutomationEngine.BuiltinMacro.titleRes(): String = when (this) {
    AutomationEngine.BuiltinMacro.KARAOKE_TEMPLATER -> stringResource(R.string.dlg_macro_karaoke_templater_title)
    AutomationEngine.BuiltinMacro.CLEAN_TAGS -> stringResource(R.string.dlg_macro_clean_tags_title)
    AutomationEngine.BuiltinMacro.ADD_EDGE_BLUR -> stringResource(R.string.dlg_macro_edge_blur_title)
    AutomationEngine.BuiltinMacro.MAKE_FULLWIDTH -> stringResource(R.string.dlg_macro_fullwidth_title)
    AutomationEngine.BuiltinMacro.STRIP_TAGS -> stringResource(R.string.dlg_macro_strip_tags_title)
    AutomationEngine.BuiltinMacro.KARAOKE_AUTO_LEADIN -> stringResource(R.string.dlg_macro_auto_leadin_title)
    AutomationEngine.BuiltinMacro.SELECT_OVERLAPS -> stringResource(R.string.dlg_macro_select_overlaps_title)
}

@Composable
private fun AutomationEngine.BuiltinMacro.subtitleRes(): String = when (this) {
    AutomationEngine.BuiltinMacro.KARAOKE_TEMPLATER -> stringResource(R.string.dlg_macro_karaoke_templater_desc)
    AutomationEngine.BuiltinMacro.CLEAN_TAGS -> stringResource(R.string.dlg_macro_clean_tags_desc)
    AutomationEngine.BuiltinMacro.ADD_EDGE_BLUR -> stringResource(R.string.dlg_macro_edge_blur_desc)
    AutomationEngine.BuiltinMacro.MAKE_FULLWIDTH -> stringResource(R.string.dlg_macro_fullwidth_desc)
    AutomationEngine.BuiltinMacro.STRIP_TAGS -> stringResource(R.string.dlg_macro_strip_tags_desc)
    AutomationEngine.BuiltinMacro.KARAOKE_AUTO_LEADIN -> stringResource(R.string.dlg_macro_auto_leadin_desc)
    AutomationEngine.BuiltinMacro.SELECT_OVERLAPS -> stringResource(R.string.dlg_macro_select_overlaps_desc)
}
