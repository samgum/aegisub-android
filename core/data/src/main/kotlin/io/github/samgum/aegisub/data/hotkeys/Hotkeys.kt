package io.github.samgum.aegisub.data.hotkeys

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.samgum.aegisub.data.settings.HotkeyConfigRepository
import io.github.samgum.aegisub.domain.edit.HotkeyAction
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 键位组合（修饰键 + 键码）。键码统一使用 Android `KeyEvent.KEYCODE_*`：Compose 1.7 的 `Key.X.keyCode` 常量与真实按键事件的编码并不相同，
 * 用它做默认值会导致硬件键盘热键永远匹配不上。
 *
 * @author 伤感咩吖
 */
data class KeyCombo(val ctrl: Boolean, val shift: Boolean, val alt: Boolean, val keyCode: Long) {
    fun encode(): String = "${if (ctrl) 1 else 0}|${if (shift) 1 else 0}|${if (alt) 1 else 0}|$keyCode"

    /** 用户明确解除绑定时持久化的值：不会匹配任何按键。 */
    val isUnbound: Boolean get() = keyCode == 0L

    fun display(): String {
        if (isUnbound) return "—"
        val parts = mutableListOf<String>()
        if (ctrl) parts += "Ctrl"
        if (shift) parts += "Shift"
        if (alt) parts += "Alt"
        parts += keyName(keyCode)
        return parts.joinToString("+")
    }

    companion object {
        const val UNBOUND = "none"
        val UNBOUND_COMBO = KeyCombo(false, false, false, 0L)

        fun decode(s: String): KeyCombo? {
            val p = s.split("|")
            if (p.size != 4) return null
            if (p.size == 1 && p[0] == UNBOUND) return UNBOUND_COMBO
            return KeyCombo(p[0] == "1", p[1] == "1", p[2] == "1", p[3].toLongOrNull() ?: return null)
        }
    }
}

/** 键码 → 可读名。 */
fun keyName(keyCode: Long): String {
    val code = keyCode.toInt()
    return when (code) {
    in 29..54 -> ('A' + (code - 29)).toString()
    in 7..16 -> ('0' + ((code - 7) % 10)).toString()
    android.view.KeyEvent.KEYCODE_SPACE -> "Space"
    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> "←"
    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> "→"
    android.view.KeyEvent.KEYCODE_DPAD_UP -> "↑"
    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> "↓"
    android.view.KeyEvent.KEYCODE_DEL -> "Del"
    android.view.KeyEvent.KEYCODE_BACK -> "⌫"
    android.view.KeyEvent.KEYCODE_ENTER -> "↵"
    android.view.KeyEvent.KEYCODE_TAB -> "Tab"
    android.view.KeyEvent.KEYCODE_EQUALS -> "="
    android.view.KeyEvent.KEYCODE_MINUS -> "-"
    android.view.KeyEvent.KEYCODE_LEFT_BRACKET -> "["
    android.view.KeyEvent.KEYCODE_RIGHT_BRACKET -> "]"
    else -> "#$keyCode"
    }
}

/**
 * 默认热键表（对齐桌面 samgum/Aegisub SGMY 默认热键约定，含外接键盘 / 平板键盘套 / DeX 支持）。
 */
val DEFAULT_HOTKEYS: Map<HotkeyAction, KeyCombo> = mapOf(
    HotkeyAction.UNDO to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_Z.toLong()),
    HotkeyAction.REDO to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_Y.toLong()),
    HotkeyAction.SAVE to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_S.toLong()),
    HotkeyAction.EXPORT to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_E.toLong()),
    HotkeyAction.FIND_REPLACE to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_F.toLong()),
    HotkeyAction.DUPLICATE_LINE to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_D.toLong()),
    HotkeyAction.DELETE_LINE to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_DEL.toLong()),
    HotkeyAction.SPLIT_LINE to KeyCombo(true, true, false, android.view.KeyEvent.KEYCODE_K.toLong()),
    HotkeyAction.JOIN_KEEP_FIRST to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_J.toLong()),
    HotkeyAction.JOIN_CONCAT to KeyCombo(true, true, false, android.view.KeyEvent.KEYCODE_J.toLong()),
    HotkeyAction.JOIN_KARAOKE to KeyCombo(false, true, true, android.view.KeyEvent.KEYCODE_J.toLong()),
    HotkeyAction.MOVE_LINE_UP to KeyCombo(false, false, true, android.view.KeyEvent.KEYCODE_DPAD_UP.toLong()),
    HotkeyAction.MOVE_LINE_DOWN to KeyCombo(false, false, true, android.view.KeyEvent.KEYCODE_DPAD_DOWN.toLong()),
    // Ctrl+I 留给正文编辑框的斜体快捷键（与桌面 Aegisub 一致），"在之前插入行" 改用 Ctrl+Alt+I
    HotkeyAction.INSERT_BEFORE to KeyCombo(true, false, true, android.view.KeyEvent.KEYCODE_I.toLong()),
    HotkeyAction.INSERT_AFTER to KeyCombo(true, true, false, android.view.KeyEvent.KEYCODE_I.toLong()),
    HotkeyAction.COPY_LINES to KeyCombo(true, true, false, android.view.KeyEvent.KEYCODE_C.toLong()),
    HotkeyAction.PASTE_LINES to KeyCombo(true, true, false, android.view.KeyEvent.KEYCODE_V.toLong()),
    HotkeyAction.SELECT_ALL to KeyCombo(true, true, false, android.view.KeyEvent.KEYCODE_A.toLong()),
    HotkeyAction.SELECT_PREV to KeyCombo(false, false, false, android.view.KeyEvent.KEYCODE_W.toLong()),
    HotkeyAction.SELECT_NEXT to KeyCombo(false, false, false, android.view.KeyEvent.KEYCODE_D.toLong()),
    HotkeyAction.COMMIT_AND_NEXT to KeyCombo(false, false, false, android.view.KeyEvent.KEYCODE_G.toLong()),
    HotkeyAction.PLAY_PAUSE to KeyCombo(false, false, false, android.view.KeyEvent.KEYCODE_SPACE.toLong()),
    HotkeyAction.PLAY_LINE to KeyCombo(false, false, false, android.view.KeyEvent.KEYCODE_R.toLong()),
    HotkeyAction.SEEK_BACK to KeyCombo(false, false, false, android.view.KeyEvent.KEYCODE_DPAD_LEFT.toLong()),
    HotkeyAction.SEEK_FORWARD to KeyCombo(false, false, false, android.view.KeyEvent.KEYCODE_DPAD_RIGHT.toLong()),
    HotkeyAction.FRAME_BACK to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_DPAD_LEFT.toLong()),
    HotkeyAction.FRAME_FORWARD to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_DPAD_RIGHT.toLong()),
    HotkeyAction.SPEED_DOWN to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_LEFT_BRACKET.toLong()),
    HotkeyAction.SPEED_UP to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_RIGHT_BRACKET.toLong()),
    HotkeyAction.SPEED_RESET to KeyCombo(true, false, false, android.view.KeyEvent.KEYCODE_0.toLong()),
    HotkeyAction.SET_START_TO_POS to KeyCombo(false, false, false, android.view.KeyEvent.KEYCODE_A.toLong()),
    HotkeyAction.SET_END_TO_POS to KeyCombo(false, false, false, android.view.KeyEvent.KEYCODE_S.toLong()),
    HotkeyAction.ADD_LEAD_IN to KeyCombo(false, false, false, android.view.KeyEvent.KEYCODE_C.toLong()),
    HotkeyAction.ADD_LEAD_OUT to KeyCombo(false, false, false, android.view.KeyEvent.KEYCODE_V.toLong()),
    HotkeyAction.FIX_COMMON_ERRORS to KeyCombo(true, true, false, android.view.KeyEvent.KEYCODE_F.toLong()),
    HotkeyAction.LYRIC_SCROLL to KeyCombo(true, true, false, android.view.KeyEvent.KEYCODE_L.toLong()),
    HotkeyAction.CYCLE_TAG_HIDING to KeyCombo(true, true, false, android.view.KeyEvent.KEYCODE_T.toLong()),
)

/** 热键控制器：持有当前绑定表，匹配按键事件 → 动作。 */
class HotkeyController(val map: Map<HotkeyAction, KeyCombo>) {
    fun match(event: KeyEvent): HotkeyAction? {
        if (event.type != KeyEventType.KeyDown) return null
        // Meta/Command 修饰键（DeX / Chromebook 键盘）按 Ctrl 处理
        val meta = event.isCtrlPressed || (event.nativeKeyEvent.metaState and android.view.KeyEvent.META_META_ON) != 0
        val combo = KeyCombo(meta, event.isShiftPressed, event.isAltPressed, event.nativeKeyEvent.keyCode.toLong())
        // 常见的重做别名：Ctrl+Shift+Z（桌面 Aegisub 默认用 Ctrl+Y，这里两者都接受）
        if (combo == KeyCombo(true, true, false, android.view.KeyEvent.KEYCODE_Z.toLong())) return HotkeyAction.REDO
        return map.entries.firstOrNull { !it.value.isUnbound && it.value == combo }?.key
    }
}

@HiltViewModel
class HotkeyViewModel @Inject constructor(
    private val repo: HotkeyConfigRepository,
) : ViewModel() {
    val hotkeys: StateFlow<Map<HotkeyAction, KeyCombo>> = repo.bindings
        .map { custom ->
            val merged = DEFAULT_HOTKEYS.toMutableMap()
            custom.forEach { (name, comboStr) ->
                runCatching { HotkeyAction.valueOf(name) }.getOrNull()?.let { action ->
                    KeyCombo.decode(comboStr)?.let { merged[action] = it }
                }
            }
            merged.toMap()
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_HOTKEYS)

    /**
     * 绑定一个组合；其他动作若已占用同一组合则被解除（显示为 "—"），避免"先声明者静默获胜"。
     * 返回被解除的动作名，便于界面提示。
     */
    fun setBinding(action: HotkeyAction, combo: KeyCombo): List<HotkeyAction> {
        val conflicts = hotkeys.value.filter { (other, c) -> other != action && !c.isUnbound && c == combo }.keys.toList()
        viewModelScope.launch {
            conflicts.forEach { repo.setBinding(it.name, KeyCombo.UNBOUND) }
            repo.setBinding(action.name, combo.encode())
        }
        return conflicts
    }

    fun resetAll() {
        viewModelScope.launch { repo.resetAll() }
    }
}

@Composable
fun rememberHotkeyController(): HotkeyController {
    val vm: HotkeyViewModel = hiltViewModel()
    val map by vm.hotkeys.collectAsStateWithLifecycle()
    return remember(map) { HotkeyController(map) }
}

@Composable
fun rememberHotkeyEditor(): HotkeyViewModel = hiltViewModel()
