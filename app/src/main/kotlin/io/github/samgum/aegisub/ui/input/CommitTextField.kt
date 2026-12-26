package io.github.samgum.aegisub.ui.input

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import io.github.samgum.aegisub.domain.time.SubTime

/**
 * 输入框解析工具：只在提交时解析，不在输入过程中改写用户文本。
 */
object InputParse {
    // h:mm:ss.cc / mm:ss.cc / ss.cc / 纯秒数；`.` 与 `,` 皆可
    private val TIME_RE = Regex("""\d{1,3}(?::\d{1,2}){0,2}(?:[.,]\d{1,3})?""")

    /** 解析时间文本为毫秒；非法返回 null（不会悄悄吞掉垃圾字符）。 */
    fun timeMs(raw: String): Long? {
        val t = raw.trim()
        if (!TIME_RE.matches(t)) return null
        return runCatching { SubTime.parseAss(t).millis }.getOrNull()
    }

    fun int(raw: String): Int? = raw.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()

    fun long(raw: String): Long? = raw.trim().takeIf { it.isNotEmpty() }?.toLongOrNull()

    fun double(raw: String): Double? = raw.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.takeIf { it.isFinite() }
}

/**
 * “提交式”文本/数字输入框：
 * - 用户键入的原始字符串原样保留（不重排、不补零、不去掉前导 `-`/`.`）；
 * - 仅在 IME Done / 失去焦点时调用 [onCommit]，由其解析并返回是否接受；
 * - 被拒绝（返回 false）时显示 [invalidText] 错误提示；
 * - [errorText] 非空时强制显示错误（用于跨字段校验，如“结束早于开始”）；
 * - 外部值 [value] 变化时重新初始化文本（字段此时不应处于焦点中，否则会打断输入）。
 */
@Composable
fun CommitTextField(
    value: String,
    onCommit: (String) -> Boolean,
    modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null,
    invalidText: String? = null,
    errorText: String? = null,
    keyboardType: KeyboardType = KeyboardType.Number,
    imeAction: ImeAction = ImeAction.Done,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    textStyle: TextStyle? = null,
    isError: Boolean = false,
    supportingText: (@Composable () -> Unit)? = null,
) {
    val focusManager = LocalFocusManager.current
    var text by remember(value) { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    var rejected by remember(value) { mutableStateOf(false) }

    fun commit() {
        rejected = !onCommit(text)
    }

    val mergedSupporting: (@Composable () -> Unit)? = when {
        errorText != null -> ({ Text(errorText) })
        rejected && invalidText != null -> ({ Text(invalidText) })
        else -> supportingText
    }

    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            rejected = false
        },
        modifier = modifier.onFocusChanged { st ->
            val was = focused
            focused = st.isFocused
            if (was && !st.isFocused) commit()
        },
        enabled = enabled,
        label = label,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        textStyle = textStyle ?: LocalTextStyle.current,
        isError = isError || rejected || errorText != null,
        supportingText = mergedSupporting,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        keyboardActions = KeyboardActions(
            onDone = { commit() },
            onNext = {
                commit()
                focusManager.moveFocus(FocusDirection.Next)
            },
        ),
    )
}

