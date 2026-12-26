package io.github.samgum.aegisub.feature.editor.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.samgum.aegisub.feature.editor.R

/**
 * 顶栏撤销/重做操作按钮，依 canUndo/canRedo 启用态。
 *
 * @author 伤感咩吖
 */
@Composable
fun EditorActions(
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    IconButton(onClick = onUndo, enabled = canUndo) {
        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.editor_undo))
    }
    IconButton(onClick = onRedo, enabled = canRedo) {
        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(R.string.editor_redo))
    }
}
