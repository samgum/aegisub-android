package io.github.samgum.aegisub.feature.editor.styles

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.samgum.aegisub.domain.model.AssColor
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.feature.editor.components.EditorActions
import io.github.samgum.aegisub.feature.editor.R
import kotlinx.coroutines.launch

/**
 * 桌面级 Aegisub 样式管理器（支持手机单栏切换与平板/折叠屏双栏：全局样式库 Storage | 当前脚本样式 Current Script + 棋盘格实时预览）。
 *
 * @author 伤感咩吖
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StyleEditorScreen(
    onBack: () -> Unit,
    viewModel: StyleEditorViewModel = hiltViewModel(),
) {
    val styles by viewModel.styles.collectAsStateWithLifecycle()
    val embeddedFonts by viewModel.embeddedFontNames.collectAsStateWithLifecycle()
    val storageStyles by viewModel.storageStyles.collectAsStateWithLifecycle()
    val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
    val canRedo by viewModel.canRedo.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val isWide = LocalConfiguration.current.screenWidthDp >= 720
    var showStorageTabOnCompact by remember { mutableStateOf(false) }
    // Snackbar 文案在非组合 lambda 中使用，需预先解析
    val msgExtracted = stringResource(R.string.style_extract_snackbar_found)
    val msgAllDefined = stringResource(R.string.style_extract_snackbar_none)
    val msgImported = stringResource(R.string.style_snackbar_imported)
    val msgSavedToStorage = stringResource(R.string.style_snackbar_saved)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.style_manager_title, styles.size, storageStyles.size)) },
                navigationIcon = {
                    IconButton(onClick = { focusManager.clearFocus(); onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.editor_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            focusManager.clearFocus()
                            val count = viewModel.extractMissingStylesFromEvents()
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    if (count > 0) msgExtracted.format(count) else msgAllDefined,
                                )
                            }
                        },
                    ) {
                        Icon(Icons.Filled.AutoFixHigh, contentDescription = stringResource(R.string.style_cd_extract))
                    }
                    EditorActions(
                        canUndo = canUndo,
                        canRedo = canRedo,
                        onUndo = { focusManager.clearFocus(); viewModel.undo() },
                        onRedo = { focusManager.clearFocus(); viewModel.redo() },
                    )
                    IconButton(onClick = { focusManager.clearFocus(); viewModel.addStyle() }) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.style_cd_add))
                    }
                },
            )
        },
    ) { padding ->
        if (isWide) {
            Row(Modifier.fillMaxSize().padding(padding)) {
                StoragePane(
                    storageStyles = storageStyles,
                    onImportToScript = { s ->
                        focusManager.clearFocus()
                        viewModel.importFromStorage(s)
                        scope.launch { snackbarHostState.showSnackbar(msgImported.format(s.name)) }
                    },
                    onDeleteFromStorage = viewModel::deleteFromStorage,
                    modifier = Modifier.weight(0.36f).fillMaxHeight(),
                )
                VerticalDivider()
                ScriptStylesPane(
                    embeddedFonts = embeddedFonts,
                    styles = styles,
                    onUpdate = viewModel::updateStyle,
                    onDuplicate = { idx -> focusManager.clearFocus(); viewModel.duplicateStyle(idx) },
                    onSaveToStorage = { s ->
                        focusManager.clearFocus()
                        viewModel.saveToStorage(s)
                        scope.launch { snackbarHostState.showSnackbar(msgSavedToStorage.format(s.name)) }
                    },
                    onDelete = { idx -> focusManager.clearFocus(); viewModel.deleteStyle(idx) },
                    modifier = Modifier.weight(0.64f).fillMaxHeight(),
                )
            }
        } else {
            Column(Modifier.fillMaxSize().padding(padding)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = !showStorageTabOnCompact,
                        onClick = { focusManager.clearFocus(); showStorageTabOnCompact = false },
                        label = { Text(stringResource(R.string.style_tab_script, styles.size)) },
                    )
                    FilterChip(
                        selected = showStorageTabOnCompact,
                        onClick = { focusManager.clearFocus(); showStorageTabOnCompact = true },
                        label = { Text(stringResource(R.string.style_tab_storage, storageStyles.size)) },
                    )
                }
                if (showStorageTabOnCompact) {
                    StoragePane(
                        storageStyles = storageStyles,
                        onImportToScript = { s ->
                            focusManager.clearFocus()
                            viewModel.importFromStorage(s)
                            scope.launch { snackbarHostState.showSnackbar(msgImported.format(s.name)) }
                        },
                        onDeleteFromStorage = viewModel::deleteFromStorage,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    ScriptStylesPane(
                        embeddedFonts = embeddedFonts,
                        styles = styles,
                        onUpdate = viewModel::updateStyle,
                        onDuplicate = { idx -> focusManager.clearFocus(); viewModel.duplicateStyle(idx) },
                        onSaveToStorage = { s ->
                            focusManager.clearFocus()
                            viewModel.saveToStorage(s)
                            scope.launch { snackbarHostState.showSnackbar(msgSavedToStorage.format(s.name)) }
                        },
                        onDelete = { idx -> focusManager.clearFocus(); viewModel.deleteStyle(idx) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun StoragePane(
    storageStyles: List<AssStyle>,
    onImportToScript: (AssStyle) -> Unit,
    onDeleteFromStorage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(12.dp)) {
        Text(stringResource(R.string.style_storage_title), style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(R.string.style_storage_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        if (storageStyles.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.style_storage_empty), style = MaterialTheme.typography.bodySmall)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(storageStyles, key = { i, s -> s.name + "#" + i }) { _, st ->
                    Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.small) {
                        Row(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(18.dp).clip(CircleShape)
                                    .background(st.primary.toComposeColor())
                                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                            )
                            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                Text(st.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    stringResource(R.string.style_meta_line, st.font, st.fontSize.toInt(), st.alignment),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            IconButton(onClick = { onImportToScript(st) }) {
                                Icon(Icons.Filled.Download, contentDescription = stringResource(R.string.style_cd_import))
                            }
                            IconButton(onClick = { onDeleteFromStorage(st.name) }) {
                                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.style_cd_remove_from_storage))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScriptStylesPane(
    styles: List<AssStyle>,
    embeddedFonts: List<String>,
    onUpdate: (Int, (AssStyle) -> AssStyle) -> Unit,
    onDuplicate: (Int) -> Unit,
    onSaveToStorage: (AssStyle) -> Unit,
    onDelete: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (styles.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.style_list_empty), style = MaterialTheme.typography.bodyLarge)
        }
    } else {
        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(styles, key = { index, _ -> index }) { index, style ->
                StyleCard(
                    style = style,
                    embeddedFonts = embeddedFonts,
                    onUpdate = { transform -> onUpdate(index, transform) },
                    onDuplicate = { onDuplicate(index) },
                    onSaveToStorage = { onSaveToStorage(style) },
                    onDelete = { onDelete(index) },
                )
            }
        }
    }
}

@Composable
private fun StyleCard(
    style: AssStyle,
    embeddedFonts: List<String>,
    onUpdate: (transform: (AssStyle) -> AssStyle) -> Unit,
    onDuplicate: () -> Unit,
    onSaveToStorage: () -> Unit,
    onDelete: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var expanded by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(
                    Modifier.size(20.dp).clip(CircleShape).background(style.primary.toComposeColor())
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                )
                Column(Modifier.padding(start = 8.dp).weight(1f)) {
                    val unnamed = stringResource(R.string.style_unnamed)
                    Text(style.name.ifEmpty { unnamed }, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.style_meta_line, style.font, style.fontSize.toInt(), style.alignment),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                IconButton(onClick = onSaveToStorage) {
                    Icon(Icons.Filled.Upload, contentDescription = stringResource(R.string.style_cd_save_to_storage))
                }
                IconButton(onClick = onDuplicate) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.style_cd_duplicate))
                }
                IconButton(onClick = { focusManager.clearFocus(); expanded = !expanded }) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.style_cd_expand),
                    )
                }
                IconButton(onClick = { focusManager.clearFocus(); confirmDelete = true }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.style_cd_delete))
                }
            }
            // 仿桌面 Aegisub 棋盘格实时样式渲染预览框
            StyleLivePreviewBanner(style)
            AnimatedVisibility(visible = expanded) {
                StyleFields(style, embeddedFonts, onUpdate)
            }
        }
    }
    if (confirmDelete) {
        val unnamed = stringResource(R.string.style_unnamed)
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.style_delete_title)) },
            text = { Text(stringResource(R.string.style_delete_msg, style.name.ifEmpty { unnamed })) },
            confirmButton = { TextButton(onClick = { onDelete(); confirmDelete = false }) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun StyleLivePreviewBanner(style: AssStyle) {
    val measurer = rememberTextMeasurer()
    // Canvas 的 DrawScope 非组合作用域，需预先解析
    val sample = stringResource(R.string.style_preview_sample)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(MaterialTheme.shapes.small)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
    ) {
        val cell = 10.dp.toPx()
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
        val previewSp = (style.fontSize.coerceIn(14.0, 56.0) * 0.42).sp
        val baseTs = TextStyle(
            fontSize = previewSp,
            fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
        )
        val layoutFill = measurer.measure(sample, style = baseTs.copy(color = style.primary.toComposeColor()))
        val layoutOutline = measurer.measure(sample, style = baseTs.copy(color = style.outline.toComposeColor()))
        val layoutShadow = measurer.measure(sample, style = baseTs.copy(color = style.shadow.toComposeColor()))
        val tl = Offset(
            ((size.width - layoutFill.size.width) / 2f).coerceAtLeast(4f),
            ((size.height - layoutFill.size.height) / 2f).coerceAtLeast(2f),
        )
        val shad = style.shadowWidth.toFloat().coerceIn(0f, 6f)
        val bord = style.outlineWidth.toFloat().coerceIn(0f, 6f)
        if (shad > 0.2f) drawText(layoutShadow, topLeft = Offset(tl.x + shad, tl.y + shad))
        if (bord > 0.2f) drawText(layoutOutline, topLeft = tl, drawStyle = Stroke(width = bord * 1.6f))
        drawText(layoutFill, topLeft = tl)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyleFields(style: AssStyle, embeddedFonts: List<String>, onUpdate: (transform: (AssStyle) -> AssStyle) -> Unit) {
    val focusManager = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.style_section_name_font))
        var nameText by remember { mutableStateOf(style.name) }
        var lastStyleName by remember { mutableStateOf(style.name) }
        var nameDirty by remember { mutableStateOf(false) }
        var nameFocused by remember { mutableStateOf(false) }
        if (style.name != lastStyleName) {
            lastStyleName = style.name
            nameText = style.name
            nameDirty = false
        }
        fun commitName() {
            if (!nameDirty) return
            nameDirty = false
            val trimmed = nameText.trim()
            if (trimmed.isNotEmpty() && trimmed != style.name) {
                nameText = trimmed
                onUpdate { it.copy(name = trimmed) }
            } else {
                nameText = style.name
            }
        }
        OutlinedTextField(
            value = nameText,
            onValueChange = {
                nameText = it
                nameDirty = true
            },
            label = { Text(stringResource(R.string.style_field_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { commitName(); focusManager.clearFocus() }),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { st ->
                    val was = nameFocused
                    nameFocused = st.isFocused
                    if (was && !st.isFocused) commitName()
                },
        )
        var showFontPicker by remember { mutableStateOf(false) }
        if (showFontPicker) {
            FontPickerDialog(
                current = style.font,
                embeddedFonts = embeddedFonts.map { PickerFont(it, null, embedded = true) },
                onCancel = { showFontPicker = false },
                onPick = { name -> onUpdate { it.copy(font = name) }; showFontPicker = false },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(
                value = style.font,
                onValueChange = { v -> onUpdate { it.copy(font = v) } },
                label = { Text(stringResource(R.string.style_field_font)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                trailingIcon = {
                    IconButton(onClick = { showFontPicker = true }) { Icon(Icons.Default.FontDownload, contentDescription = stringResource(R.string.font_picker_title)) }
                },
            )
            NumberField(stringResource(R.string.style_field_font_size), style.fontSize) { v -> onUpdate { it.copy(fontSize = v) } }
        }

        SectionLabel(stringResource(R.string.style_section_colors))
        AssColorField(stringResource(R.string.style_color_primary), style.primary) { c -> onUpdate { it.copy(primary = c) } }
        AssColorField(stringResource(R.string.style_color_secondary), style.secondary) { c -> onUpdate { it.copy(secondary = c) } }
        AssColorField(stringResource(R.string.style_color_outline), style.outline) { c -> onUpdate { it.copy(outline = c) } }
        AssColorField(stringResource(R.string.style_color_shadow), style.shadow) { c -> onUpdate { it.copy(shadow = c) } }

        SectionLabel(stringResource(R.string.style_section_glyph))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToggleChip(stringResource(R.string.style_bold), style.bold) { v -> onUpdate { it.copy(bold = v) } }
            ToggleChip(stringResource(R.string.style_italic), style.italic) { v -> onUpdate { it.copy(italic = v) } }
            ToggleChip(stringResource(R.string.style_underline), style.underline) { v -> onUpdate { it.copy(underline = v) } }
            ToggleChip(stringResource(R.string.style_strikeout), style.strikeout) { v -> onUpdate { it.copy(strikeout = v) } }
        }

        SectionLabel(stringResource(R.string.style_section_align))
        AlignmentGrid(style.alignment) { a -> onUpdate { it.copy(alignment = a) } }

        SectionLabel(stringResource(R.string.style_section_margins))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(stringResource(R.string.style_margin_left), style.margins.left.toDouble(), Modifier.weight(1f)) { v -> onUpdate { it.copy(margins = it.margins.copy(left = v.toInt())) } }
            NumberField(stringResource(R.string.style_margin_right), style.margins.right.toDouble(), Modifier.weight(1f)) { v -> onUpdate { it.copy(margins = it.margins.copy(right = v.toInt())) } }
            NumberField(stringResource(R.string.style_margin_vertical), style.margins.vertical.toDouble(), Modifier.weight(1f)) { v -> onUpdate { it.copy(margins = it.margins.copy(vertical = v.toInt())) } }
        }

        SectionLabel(stringResource(R.string.style_section_outline_shadow))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(stringResource(R.string.style_field_outline_width), style.outlineWidth, Modifier.weight(1f)) { v -> onUpdate { it.copy(outlineWidth = v) } }
            NumberField(stringResource(R.string.style_field_shadow_width), style.shadowWidth, Modifier.weight(1f)) { v -> onUpdate { it.copy(shadowWidth = v) } }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = style.borderStyle == 1,
                onClick = { onUpdate { it.copy(borderStyle = 1) } },
                label = { Text(stringResource(R.string.style_border_outline_shadow)) },
            )
            FilterChip(
                selected = style.borderStyle == 3,
                onClick = { onUpdate { it.copy(borderStyle = 3) } },
                label = { Text(stringResource(R.string.style_border_opaque_box)) },
            )
        }

        SectionLabel(stringResource(R.string.style_section_transform))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(stringResource(R.string.style_field_scale_x), style.scaleX, Modifier.weight(1f)) { v -> onUpdate { it.copy(scaleX = v) } }
            NumberField(stringResource(R.string.style_field_scale_y), style.scaleY, Modifier.weight(1f)) { v -> onUpdate { it.copy(scaleY = v) } }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(stringResource(R.string.style_field_spacing), style.spacing, Modifier.weight(1f)) { v -> onUpdate { it.copy(spacing = v) } }
            NumberField(stringResource(R.string.style_field_rotation), style.angle, Modifier.weight(1f)) { v -> onUpdate { it.copy(angle = v) } }
        }

        SectionLabel(stringResource(R.string.style_section_encoding))
        NumberField(stringResource(R.string.style_section_encoding), style.encoding.toDouble()) { v -> onUpdate { it.copy(encoding = v.toInt()) } }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
}

private fun formatStyleNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

@Composable
private fun NumberField(
    label: String,
    value: Double,
    modifier: Modifier = Modifier.width(96.dp),
    onParsed: (Double) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(formatStyleNumber(value)) }
    var lastValue by remember { mutableStateOf(value) }
    var dirty by remember { mutableStateOf(false) }
    if (value != lastValue) {
        lastValue = value
        text = formatStyleNumber(value)
        dirty = false
    }
    fun commit() {
        if (!dirty) return
        dirty = false
        val parsed = text.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
        if (parsed != null) {
            if (parsed != value) onParsed(parsed)
            text = formatStyleNumber(parsed)
        } else {
            text = formatStyleNumber(value)
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            dirty = true
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { commit(); focusManager.clearFocus() }),
        modifier = modifier.onFocusChanged { st ->
            val was = focused
            focused = st.isFocused
            if (was && !st.isFocused) commit()
        },
    )
}

@Composable
private fun ToggleChip(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(selected = checked, onClick = { onChange(!checked) }, label = { Text(label) })
}

@Composable
private fun AssColorField(label: String, color: AssColor, onChange: (AssColor) -> Unit) {
    val focusManager = LocalFocusManager.current
    var expanded by remember { mutableStateOf(false) }
    var hexFocused by remember { mutableStateOf(false) }
    var hexInput by remember { mutableStateOf(color.toAssString()) }
    var lastColor by remember { mutableStateOf(color) }
    var dirty by remember { mutableStateOf(false) }
    if (color != lastColor) {
        lastColor = color
        hexInput = color.toAssString()
        dirty = false
    }
    fun applySliderColor(newColor: AssColor) {
        lastColor = newColor
        hexInput = newColor.toAssString()
        dirty = false
        onChange(newColor)
    }
    fun commitHex() {
        if (!dirty) return
        dirty = false
        val trimmed = hexInput.trim()
        val parsed = if (trimmed.startsWith("#") && trimmed.length == 7) {
            trimmed.substring(1).toIntOrNull(16)?.let { rgb ->
                AssColor((rgb ushr 16) and 0xFF, (rgb ushr 8) and 0xFF, rgb and 0xFF, color.a)
            }
        } else {
            AssColor.parseAssOrNull(trimmed)
        }
        if (parsed != null) {
            if (parsed != color) onChange(parsed)
            hexInput = parsed.toAssString()
        } else {
            hexInput = color.toAssString()
        }
    }
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { focusManager.clearFocus(); expanded = !expanded },
        ) {
            Box(
                Modifier.size(20.dp).clip(CircleShape).background(color.toComposeColor())
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
            )
            Text(label, modifier = Modifier.padding(start = 8.dp).weight(1f))
            Text(color.toAssString(), style = MaterialTheme.typography.bodySmall)
            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null)
        }
        AnimatedVisibility(visible = expanded) {
            Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = hexInput,
                    onValueChange = {
                        hexInput = it
                        dirty = true
                    },
                    label = { Text(stringResource(R.string.style_field_encoding_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { commitHex(); focusManager.clearFocus() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { st ->
                            val was = hexFocused
                            hexFocused = st.isFocused
                            if (was && !st.isFocused) commitHex()
                        },
                )
                ColorChannelSlider("R", color.r) { v -> applySliderColor(AssColor(v, color.g, color.b, color.a)) }
                ColorChannelSlider("G", color.g) { v -> applySliderColor(AssColor(color.r, v, color.b, color.a)) }
                ColorChannelSlider("B", color.b) { v -> applySliderColor(AssColor(color.r, color.g, v, color.a)) }
                ColorChannelSlider("A", color.a) { v -> applySliderColor(AssColor(color.r, color.g, color.b, v)) }
            }
        }
    }
}

@Composable
private fun ColorChannelSlider(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.width(20.dp))
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt().coerceIn(0, 255)) },
            valueRange = 0f..255f,
            modifier = Modifier.weight(1f),
        )
        Text(value.toString(), modifier = Modifier.width(32.dp))
    }
}

@Composable
private fun AlignmentGrid(selected: Int, onSelect: (Int) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        for (row in listOf(listOf(7, 8, 9), listOf(4, 5, 6), listOf(1, 2, 3))) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (a in row) {
                    AlignCell(a, selected == a) { onSelect(a) }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun AlignCell(value: Int, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(value.toString(), color = fg)
    }
}

private fun AssColor.toComposeColor(): Color = Color(red = r / 255f, green = g / 255f, blue = b / 255f, alpha = a / 255f)
