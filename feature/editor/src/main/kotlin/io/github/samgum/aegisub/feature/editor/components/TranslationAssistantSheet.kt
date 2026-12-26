package io.github.samgum.aegisub.feature.editor.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.DialogueBlock
import io.github.samgum.aegisub.feature.editor.R

private val NoOpOnSave: (String, String) -> Unit = { _, _ -> }

/**
 * 判断单个 [DialogueBlock] 是否为可翻译的纯文本块（1:1 复刻桌面 Aegisub `dialog_translation.cpp` 的 `bad_block`）：
 * 排除 `Override`、`Comment`、`Drawing`，并忽略仅含空白或 `\N` / `\n` / `\h` 的分隔块。
 */
internal fun isTranslatablePlainBlock(block: DialogueBlock): Boolean {
    if (block !is DialogueBlock.Plain) return false
    val stripped = block.text
        .replace("\\N", "")
        .replace("\\n", "")
        .replace("\\h", "")
    return stripped.isNotBlank()
}

/**
 * 翻译助手（1:1 复刻桌面 Aegisub `dialog_translation.cpp`）：
 * - 使用 [DialogueBlock.parse] 切分当前行，识别全部非空白 [DialogueBlock.Plain] 块，排除 `Override`、`Comment`、`Drawing`。
 * - 完整展示带标签原文行并用 [AnnotatedString] 高亮当前激活的 [DialogueBlock.Plain] 块；多块行显示 `Block X / N`。
 * - 提交时仅替换当前激活的 [DialogueBlock.Plain] 块（[DialogueBlock.toText]），100% 保留 `{...}` 覆盖标签、注释与 `\p` 绘图！
 * - 默认保留 `event.actor`（说话人/角色名）不被原文覆盖；可选勾选「将原文存入 Actor」（默认关闭）。
 * - 支持填入原文（Insert Original）、插入 `\N`、播放音频/视频、自动跳转视频开关、块/行前进后退与快捷键（`Enter` 提交、`Shift+Enter` 插入 `\N`）。
 *
 * @author 伤感咩吖
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TranslationAssistantSheet(
    event: AssEvent,
    position: Int,
    total: Int,
    onSave: (original: String, translation: String) -> Unit = NoOpOnSave,
    onPrev: () -> Unit = {},
    onNext: () -> Unit = {},
    onDismiss: () -> Unit = {},
    onCommitEventText: ((eventId: Long, newText: String) -> Unit)? = null,
    onCommitTranslation: ((eventId: Long, actor: String, newText: String) -> Unit)? = null,
    onPlayAudio: () -> Unit = {},
    onPlayVideo: () -> Unit = {},
    autoSeek: Boolean = true,
    onAutoSeekChange: (Boolean) -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val inputFocusRequester = remember { FocusRequester() }

    val originalBlocks = remember(event.id, event.text) {
        DialogueBlock.parse(event.text)
    }
    val translatableIndices = remember(originalBlocks) {
        originalBlocks.indices.filter { isTranslatablePlainBlock(originalBlocks[it]) }
    }

    // 键控 event.id + event.text：切行或外部撤销/改写该行时重置块级工作态
    var workingBlocks by remember(event.id, event.text) {
        mutableStateOf(originalBlocks)
    }
    var activePlainPos by remember(event.id, event.text) {
        mutableIntStateOf(0)
    }
    var draftsByPlainPos by remember(event.id, event.text) {
        mutableStateOf<Map<Int, String>>(emptyMap())
    }
    var editedBlockIndices by remember(event.id, event.text) {
        mutableStateOf<Set<Int>>(emptySet())
    }
    var translationField by remember(event.id, event.text) {
        mutableStateOf(TextFieldValue(""))
    }

    // 会话级开关：默认 false（保护 event.actor 角色名不被覆盖）
    var saveOriginalInActor by rememberSaveable { mutableStateOf(false) }
    var localAutoSeek by remember(autoSeek) { mutableStateOf(autoSeek) }

    val activeBlockIndex: Int? = translatableIndices.getOrNull(activePlainPos)
    val hasMultiplePlainBlocks = translatableIndices.size > 1
    val isOnLastPlainBlock = translatableIndices.isEmpty() || activePlainPos >= translatableIndices.lastIndex

    val activeOriginalPlainText: String = remember(originalBlocks, activeBlockIndex, event.text) {
        if (activeBlockIndex != null) {
            (originalBlocks[activeBlockIndex] as? DialogueBlock.Plain)?.text.orEmpty()
        } else {
            event.strippedText
        }
    }

    fun switchToPlainPos(targetPos: Int, updatedDrafts: Map<Int, String>) {
        val clamped = targetPos.coerceIn(0, (translatableIndices.size - 1).coerceAtLeast(0))
        activePlainPos = clamped
        val draft = updatedDrafts[clamped].orEmpty()
        translationField = TextFieldValue(
            text = draft,
            selection = TextRange(draft.length),
        )
    }

    fun stepPrev() {
        if (activePlainPos > 0) {
            val savedDrafts = draftsByPlainPos + (activePlainPos to translationField.text)
            draftsByPlainPos = savedDrafts
            switchToPlainPos(activePlainPos - 1, savedDrafts)
        } else if (position > 0) {
            onPrev()
        }
    }

    fun stepNext() {
        if (activePlainPos < translatableIndices.lastIndex) {
            val savedDrafts = draftsByPlainPos + (activePlainPos to translationField.text)
            draftsByPlainPos = savedDrafts
            switchToPlainPos(activePlainPos + 1, savedDrafts)
        } else if (position < total - 1) {
            onNext()
        }
    }

    fun insertAtSelection(snippet: String) {
        val current = translationField.text
        val start = translationField.selection.min.coerceIn(0, current.length)
        val end = translationField.selection.max.coerceIn(0, current.length)
        val merged = AssEvent.serializeText(
            current.substring(0, start) + snippet + current.substring(end),
        )
        val cursorOffset = AssEvent.serializeText(current.substring(0, start) + snippet).length
            .coerceIn(0, merged.length)
        translationField = TextFieldValue(
            text = merged,
            selection = TextRange(cursorOffset),
        )
        runCatching { inputFocusRequester.requestFocus() }
    }

    fun insertOriginal() {
        val orig = AssEvent.serializeText(activeOriginalPlainText)
        translationField = TextFieldValue(
            text = orig,
            selection = TextRange(orig.length),
        )
        runCatching { inputFocusRequester.requestFocus() }
    }

    fun dispatchLineCommit(newFullAssText: String) {
        val actorToSave = if (saveOriginalInActor) {
            event.strippedText.ifBlank { event.text }
        } else {
            event.actor
        }
        when {
            !saveOriginalInActor && onCommitEventText != null -> {
                onCommitEventText(event.id, newFullAssText)
            }
            onCommitTranslation != null -> {
                onCommitTranslation(event.id, actorToSave, newFullAssText)
            }
            onSave !== NoOpOnSave -> {
                onSave(actorToSave, newFullAssText)
            }
            onCommitEventText != null -> {
                onCommitEventText(event.id, newFullAssText)
            }
        }
    }

    fun commitCurrentBlock() {
        val serialized = AssEvent.serializeText(translationField.text)
        if (activeBlockIndex == null) {
            val newFullAssText = when {
                originalBlocks.isEmpty() || originalBlocks.all { it is DialogueBlock.Plain } -> serialized
                serialized.isEmpty() -> DialogueBlock.toText(originalBlocks)
                else -> DialogueBlock.toText(originalBlocks + DialogueBlock.Plain(serialized))
            }
            dispatchLineCommit(newFullAssText)
            return
        }

        val updatedBlocks = workingBlocks.toMutableList().apply {
            this[activeBlockIndex] = DialogueBlock.Plain(serialized)
        }
        val updatedDrafts = draftsByPlainPos + (activePlainPos to serialized)
        workingBlocks = updatedBlocks
        draftsByPlainPos = updatedDrafts
        editedBlockIndices = editedBlockIndices + activeBlockIndex

        if (activePlainPos < translatableIndices.lastIndex) {
            switchToPlainPos(activePlainPos + 1, updatedDrafts)
            runCatching { inputFocusRequester.requestFocus() }
        } else {
            val newFullAssText = DialogueBlock.toText(updatedBlocks)
            dispatchLineCommit(newFullAssText)
        }
    }

    val canGoPrev = activePlainPos > 0 || position > 0
    val canGoNext = activePlainPos < translatableIndices.lastIndex || position < total - 1

    val highlightedOriginal: AnnotatedString = buildHighlightedOriginalText(
        blocks = originalBlocks,
        activeBlockIndex = activeBlockIndex,
    )

    val liveAssembledPreview: String? = remember(
        hasMultiplePlainBlocks,
        workingBlocks,
        activeBlockIndex,
        translationField.text,
        editedBlockIndices,
    ) {
        if (!hasMultiplePlainBlocks || (editedBlockIndices.isEmpty() && translationField.text.isEmpty())) {
            null
        } else {
            val previewList = workingBlocks.toMutableList()
            if (activeBlockIndex != null && (translationField.text.isNotEmpty() || activeBlockIndex in editedBlockIndices)) {
                previewList[activeBlockIndex] = DialogueBlock.Plain(AssEvent.serializeText(translationField.text))
            }
            DialogueBlock.toText(previewList)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 顶栏：标题 + 行号 / 块号 + 前进/后退
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.tool_translation), style = MaterialTheme.typography.titleLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.assistant_line_position, position + 1, total),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(end = 4.dp),
                    )
                    IconButton(onClick = ::stepPrev, enabled = canGoPrev) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.translation_prev_block),
                        )
                    }
                    IconButton(onClick = ::stepNext, enabled = canGoNext) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = stringResource(R.string.translation_next_block),
                        )
                    }
                }
            }

            // 样式 / 角色 / 时间摘要 + 媒体与自动跳转控件（对齐桌面 dialog_translation.cpp）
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
            }

            // 原文区标题 + 角色名徽章 + 多块进度徽章（Block X / N）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.translation_original), style = MaterialTheme.typography.labelLarge)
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
                if (hasMultiplePlainBlocks) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.extraSmall,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.translation_block_position,
                                activePlainPos + 1,
                                translatableIndices.size,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            // 完整带标签原文展示框（高亮当前激活的 Plain 块）
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = MaterialTheme.shapes.small,
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (event.text.isBlank()) {
                        Text(
                            text = stringResource(R.string.translation_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = highlightedOriginal,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        if (translatableIndices.isEmpty()) {
                            Text(
                                text = stringResource(R.string.translation_no_plain_blocks),
                                style = MaterialTheme.typography.bodySmall,
                                fontStyle = FontStyle.Italic,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 多块行合成预览：实时确认标签与已译块拼接无误
            if (liveAssembledPreview != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f),
                    shape = MaterialTheme.shapes.extraSmall,
                ) {
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(
                            text = stringResource(R.string.translation_assembled_preview),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            text = liveAssembledPreview,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            HorizontalDivider()

            // 快捷编辑栏：填入原文（Insert Original） + 插入 \N
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = ::insertOriginal,
                    enabled = activeOriginalPlainText.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.translation_insert_original), style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = { insertAtSelection("\\N") },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardReturn, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.translation_insert_newline), style = MaterialTheme.typography.labelMedium)
                }
            }

            // 译文输入框：Enter 提交当前块并前进，Shift+Enter 插入 \N
            OutlinedTextField(
                value = translationField,
                onValueChange = { incoming ->
                    if (incoming.text.contains('\n') || incoming.text.contains('\r')) {
                        val safeCursor = incoming.selection.start.coerceIn(0, incoming.text.length)
                        val serializedText = AssEvent.serializeText(incoming.text)
                        val newCursor = AssEvent.serializeText(incoming.text.substring(0, safeCursor)).length
                            .coerceIn(0, serializedText.length)
                        translationField = TextFieldValue(
                            text = serializedText,
                            selection = TextRange(newCursor),
                        )
                    } else {
                        translationField = incoming
                    }
                },
                label = {
                    val fieldLabel = if (hasMultiplePlainBlocks) {
                        "${stringResource(R.string.translation_field)} (${
                            stringResource(
                                R.string.translation_block_position,
                                activePlainPos + 1,
                                translatableIndices.size,
                            )
                        })"
                    } else {
                        stringResource(R.string.translation_field)
                    }
                    Text(fieldLabel)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(inputFocusRequester)
                    .onPreviewKeyEvent { ke ->
                        if (ke.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when {
                            (ke.key == Key.Enter || ke.key == Key.NumPadEnter) &&
                                !ke.isShiftPressed && !ke.isCtrlPressed && !ke.isAltPressed -> {
                                commitCurrentBlock()
                                true
                            }
                            (ke.key == Key.Enter || ke.key == Key.NumPadEnter) && ke.isShiftPressed -> {
                                insertAtSelection("\\N")
                                true
                            }
                            ke.key == Key.PageUp -> {
                                stepPrev()
                                true
                            }
                            ke.key == Key.PageDown -> {
                                stepNext()
                                true
                            }
                            ke.key == Key.Insert -> {
                                insertOriginal()
                                true
                            }
                            else -> false
                        }
                    },
                minLines = 2,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { commitCurrentBlock() },
                ),
            )

            // 可选复选框：将原文存入 Actor（默认 false，不覆盖角色名）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { saveOriginalInActor = !saveOriginalInActor },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = saveOriginalInActor,
                    onCheckedChange = { saveOriginalInActor = it },
                )
                Text(
                    text = stringResource(R.string.translation_save_original_in_actor),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            // 底栏操作按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.translation_close))
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = ::commitCurrentBlock) {
                    Text(
                        stringResource(
                            if (isOnLastPlainBlock) R.string.translation_save_next
                            else R.string.translation_commit_next_block,
                        ),
                    )
                }
            }

            Text(
                stringResource(R.string.translation_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun buildHighlightedOriginalText(
    blocks: List<DialogueBlock>,
    activeBlockIndex: Int?,
): AnnotatedString {
    val activeBg = MaterialTheme.colorScheme.primaryContainer
    val activeFg = MaterialTheme.colorScheme.onPrimaryContainer
    val plainFg = MaterialTheme.colorScheme.onSurface
    val tagFg = MaterialTheme.colorScheme.onSurfaceVariant
    val commentFg = MaterialTheme.colorScheme.outline

    return buildAnnotatedString {
        blocks.forEachIndexed { idx, block ->
            when (block) {
                is DialogueBlock.Plain -> {
                    if (idx == activeBlockIndex) {
                        pushStyle(
                            SpanStyle(
                                background = activeBg,
                                color = activeFg,
                                fontWeight = FontWeight.SemiBold,
                                textDecoration = TextDecoration.Underline,
                            ),
                        )
                        append(block.text)
                        pop()
                    } else {
                        pushStyle(SpanStyle(color = plainFg))
                        append(block.text)
                        pop()
                    }
                }
                is DialogueBlock.Override -> {
                    pushStyle(
                        SpanStyle(
                            color = tagFg,
                            fontFamily = FontFamily.Monospace,
                        ),
                    )
                    append(block.text)
                    pop()
                }
                is DialogueBlock.Comment -> {
                    pushStyle(
                        SpanStyle(
                            color = commentFg,
                            fontFamily = FontFamily.Monospace,
                            fontStyle = FontStyle.Italic,
                        ),
                    )
                    append("{")
                    append(block.text)
                    append("}")
                    pop()
                }
                is DialogueBlock.Drawing -> {
                    pushStyle(
                        SpanStyle(
                            color = commentFg,
                            fontFamily = FontFamily.Monospace,
                        ),
                    )
                    append(block.text)
                    pop()
                }
            }
        }
    }
}
