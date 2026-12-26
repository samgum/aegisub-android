package io.github.samgum.aegisub.feature.editor.styles

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.samgum.aegisub.feature.editor.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File

/** 一个可选字体：`family` 是写进 ASS 的名字，`file` 是用于预览的字库文件。 */
data class PickerFont(val family: String, val file: File?, val embedded: Boolean = false)

private const val FONT_DIR = "/system/fonts"

/**
 * 从 `/system/etc/fonts.xml` 读取"字库文件 → 字体族名"映射。兼容两种写法：
 * `<font filename="X.ttf"/>` 与旧式 `<font>X.ttf</font>`；没有 name 的 family 不参与。
 * 官方声明不保证该文件可解析，任何失败都返回空表并退回按文件名列出。
 */
private fun familyNameByFile(): Map<String, String> {
    val map = HashMap<String, String>()
    runCatching {
        val parser = android.util.Xml.newPullParser()
        File("/system/etc/fonts.xml").inputStream().use { parser.setInput(it, "UTF-8") }
        var familyName: String? = null
        var inFont = false
        var event = parser.eventType
        try {
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "family" -> familyName = parser.getAttributeValue(null, "name")?.takeIf { it.isNotBlank() }
                        "font" -> {
                            inFont = true
                            parser.getAttributeValue(null, "filename")?.let { fn ->
                                familyName?.let { n -> map[fn.substringAfterLast('/')] = n }
                            }
                        }
                    }
                    XmlPullParser.TEXT -> if (inFont) {
                        val fn = parser.text.trim()
                        if (fn.isNotEmpty() && familyName != null) map[fn.substringAfterLast('/')] = familyName!!
                        inFont = false
                    }
                    XmlPullParser.END_TAG -> when (parser.name) {
                        "font" -> inFont = false
                        "family" -> familyName = null
                    }
                }
                event = parser.next()
            }
        } catch (_: Exception) {
            // 文件格式不保证：保留已读到的部分
        }
    }
    return map
}

/** 枚举系统字体族（按字体族名去重），每个族取一个字库文件用于预览。 */
fun listSystemFonts(): List<PickerFont> {
    val names = familyNameByFile()
    val files: List<File> = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.graphics.fonts.SystemFonts.getAvailableFonts().mapNotNull { runCatching { it.getFile() }.getOrNull() }
        } else {
            File(FONT_DIR).listFiles()?.toList().orEmpty()
        }
    }.getOrDefault(emptyList())
    val result = ArrayList<PickerFont>()
    val seen = HashSet<String>()
    // 有正式字体族名的排前面
    for (f in files.sortedBy { it.name }) {
        val family = names[f.name] ?: continue
        if (seen.add(family)) result += PickerFont(family, f)
    }
    for (f in files.sortedBy { it.name }) {
        if (!f.isFile || f.length() == 0L) continue
        if (names.containsKey(f.name)) continue
        val base = f.name.substringBeforeLast('.')
        if (seen.add(base)) result += PickerFont(base, f)
    }
    return result
}

/**
 * 字体选择对话框：系统字体 + 当前脚本内嵌字体，带搜索与按字体渲染的预览，并允许直接输入字体名。
 */
@Composable
fun FontPickerDialog(
    current: String,
    embeddedFonts: List<PickerFont>,
    onCancel: () -> Unit,
    onPick: (String) -> Unit,
) {
    var system by remember { mutableStateOf<List<PickerFont>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        system = withContext(Dispatchers.IO) { listSystemFonts() }
        loading = false
    }
    var query by remember { mutableStateOf("") }
    val fonts = remember(system, embeddedFonts, query) {
        val all = embeddedFonts + system.filter { s -> embeddedFonts.none { it.family.equals(s.family, true) } }
        if (query.isBlank()) all else all.filter { it.family.contains(query, true) }
    }
    var custom by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.font_picker_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.font_picker_search)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = custom,
                    onValueChange = { custom = it },
                    label = { Text(stringResource(R.string.font_picker_custom)) },
                    supportingText = { Text(stringResource(R.string.font_picker_custom_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.font_picker_count, fonts.size), style = MaterialTheme.typography.labelSmall)
                if (fonts.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(if (loading) R.string.font_picker_loading else R.string.font_picker_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    // 预览字体只按可见项加载：File 字体对象由 Compose 按文件缓存
                    LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 320.dp)) {
                        items(fonts, key = { (if (it.embedded) "e:" else "s:") + it.family }) { f ->
                            val selected = f.family.equals(current, true)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { custom = f.family; onPick(f.family) }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(f.family, style = MaterialTheme.typography.bodyMedium)
                                    val family = remember(f.file) {
                                        f.file?.let { file ->
                                            runCatching { FontFamily(Font(file, FontWeight.Normal, FontStyle.Normal)) }.getOrNull()
                                        } ?: FontFamily.Default
                                    }
                                    Text(
                                        stringResource(R.string.font_picker_sample),
                                        fontFamily = family,
                                        fontSize = 16.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (f.embedded) Text(stringResource(R.string.font_picker_embedded), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        },
        // 直接按 OK：只有确实改了字体名才应用（打开对话框后随手点 OK 不应清空行内字体）
        confirmButton = { TextButton(onClick = { onPick(custom.trim()) }, enabled = custom.trim() != current.trim()) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(android.R.string.cancel)) } },
    )
}

