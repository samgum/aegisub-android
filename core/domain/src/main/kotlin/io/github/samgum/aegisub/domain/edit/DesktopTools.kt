package io.github.samgum.aegisub.domain.edit

import io.github.samgum.aegisub.domain.model.AssAttachment
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.AttachmentGroup
import io.github.samgum.aegisub.domain.model.DialogueBlock
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 桌面 Aegisub 进阶工程工具集：
 * 1. [SelectLines]：按条件批量选择行（`Subtitle -> Select Lines...`，含正则合法性校验与非法正则反选保护）
 * 2. [KanjiTimer]：卡拉OK汉字计时复制器（`Timing -> Kanji Timer...`，驱动 [KaraokeMatcher] 日语假名锚定前瞻匹配）
 * 3. [KeyframesIo] / [snapToScene] / [shiftToCurrentFrame]：Aegisub `# keyframe format v1` 关键帧读写、吸附、场景对齐与当前帧平移
 * 4. [FontsCollectorAnalyzer]：脚本引用字体清单分析（追踪 `\r<Style>`、`(fontName, bold, italic)`、已用码点、内嵌核验、`.zip` 打包与 `[Fonts]` 嵌入）
 *
 * @author 伤感咩吖
 */
object SelectLines {

    enum class Field { TEXT, STRIPPED_TEXT, STYLE, ACTOR, EFFECT }
    enum class MatchMode { CONTAINS, EXACT, REGEX }
    enum class CommentFilter { DIALOGUES_ONLY, COMMENTS_ONLY, BOTH }
    enum class Action { SET, ADD, SUBTRACT, INTERSECT }

    data class Criteria(
        val pattern: String = "",
        val field: Field = Field.TEXT,
        val matchMode: MatchMode = MatchMode.CONTAINS,
        val caseSensitive: Boolean = false,
        val invertMatch: Boolean = false,
        val commentFilter: CommentFilter = CommentFilter.DIALOGUES_ONLY,
        val action: Action = Action.SET,
    )

    @JvmOverloads
    fun isValidRegex(pattern: String, caseSensitive: Boolean = false): Boolean =
        runCatching {
            if (caseSensitive) Regex(pattern) else Regex(pattern, RegexOption.IGNORE_CASE)
        }.isSuccess

    fun evaluate(
        events: List<AssEvent>,
        currentSelectedIds: Set<Long>,
        criteria: Criteria,
    ): Set<Long> {
        val compiledRegex: Regex? = if (criteria.matchMode == MatchMode.REGEX) {
            runCatching {
                if (criteria.caseSensitive) Regex(criteria.pattern)
                else Regex(criteria.pattern, RegexOption.IGNORE_CASE)
            }.getOrNull() ?: return when (criteria.action) {
                // 非法正则表达式绝不能在 invertMatch = true 时误命中全部行！
                Action.SET, Action.INTERSECT -> emptySet()
                Action.ADD, Action.SUBTRACT -> currentSelectedIds
            }
        } else {
            null
        }

        val matched = events.asSequence().filter { e ->
            when (criteria.commentFilter) {
                CommentFilter.DIALOGUES_ONLY -> !e.comment
                CommentFilter.COMMENTS_ONLY -> e.comment
                CommentFilter.BOTH -> true
            }
        }.filter { e ->
            val hay = when (criteria.field) {
                Field.TEXT -> e.text
                Field.STRIPPED_TEXT -> e.strippedText
                Field.STYLE -> e.style
                Field.ACTOR -> e.actor
                Field.EFFECT -> e.effect
            }
            val rawHit = when (criteria.matchMode) {
                MatchMode.CONTAINS -> hay.contains(criteria.pattern, ignoreCase = !criteria.caseSensitive)
                MatchMode.EXACT -> hay.equals(criteria.pattern, ignoreCase = !criteria.caseSensitive)
                MatchMode.REGEX -> compiledRegex!!.containsMatchIn(hay)
            }
            if (criteria.invertMatch) !rawHit else rawHit
        }.map { it.id }.toSet()

        return when (criteria.action) {
            Action.SET -> matched
            Action.ADD -> currentSelectedIds + matched
            Action.SUBTRACT -> currentSelectedIds - matched
            Action.INTERSECT -> currentSelectedIds intersect matched
        }
    }
}

/**
 * 汉字计时器（复刻桌面 Aegisub `DialogKanjiTimer`）：
 * 基于 [KaraokeMatcher] 将源样式（如罗马音/原文）已打好 `{\k}`/`{\kf}`/`{\ko}` 的音节精确锚定并投射到目标汉字/译文行。
 */
object KanjiTimer {

    data class PairPreview(
        val sourceEventId: Long,
        val targetEventId: Long,
        val sourceText: String,
        val targetPlainText: String,
        val previewKaraokeText: String,
    )

    /** 使用 [KaraokeMatcher] 日语假名前瞻插值算法将源卡拉OK行投射到目标纯文本（无假名时自动均匀分组插值）。 */
    fun projectKaraokeToTarget(sourceKaraokeText: String, targetPlainText: String): String =
        KaraokeMatcher.matchKaraoke(sourceKaraokeText, targetPlainText)

    /** 启动单行交互式分组链接会话（供 `KanjiTimer` 界面微调配对分组）。 */
    fun startInteractiveSession(
        sourceKaraokeText: String,
        targetPlainText: String,
        autoMatch: Boolean = true,
    ): KaraokeMatcher.InteractiveState =
        KaraokeMatcher.startInteractive(sourceKaraokeText, targetPlainText, autoMatch = autoMatch)

    /** 按源样式与目标样式自动配对（相同起始时间或按行序一一对应）并批量应用汉字计时。 */
    fun applyByStyles(
        events: List<AssEvent>,
        sourceStyle: String,
        targetStyle: String,
    ): Pair<List<AssEvent>, Int> {
        val sources = events.filter { !it.comment && it.style == sourceStyle && KaraokeSyllables.parse(it.text).isNotEmpty() }
        val targetIndices = events.indices.filter { !events[it].comment && events[it].style == targetStyle }
        if (sources.isEmpty() || targetIndices.isEmpty()) return events to 0

        val mut = events.toMutableList()
        var applied = 0
        for ((ord, tIdx) in targetIndices.withIndex()) {
            val target = mut[tIdx]
            val matchedSource = sources.firstOrNull { abs(it.start.millis - target.start.millis) <= 150L }
                ?: sources.getOrNull(ord)
                ?: continue
            val projected = projectKaraokeToTarget(matchedSource.text, target.strippedText)
            if (projected != target.text) {
                mut[tIdx] = target.copy(text = projected)
                applied++
            }
        }
        return mut.toList() to applied
    }
}

/**
 * 仿桌面 Aegisub `Timing -> Snap Selection to Scene`（`time_snap_scene`）：
 * 将选中行的起止时间对齐到包围当前视频位置 [currentMs] 的前后两个关键帧镜头边界（支持 CFR `fps` 与 VFR `timecodesMs`）。
 */
@JvmOverloads
fun snapToScene(
    events: List<AssEvent>,
    selectedIds: Set<Long>,
    currentMs: Long,
    keyframesFrames: List<Int>,
    fps: Double = 23.976,
    timecodesMs: List<Long> = emptyList(),
): List<AssEvent> {
    if (selectedIds.isEmpty() || keyframesFrames.isEmpty() || events.isEmpty()) return events
    val safeFps = if (fps > 0.0) fps else 23.976
    val sortedKfs = keyframesFrames.filter { it >= 0 }.distinct().sorted()
    if (sortedKfs.isEmpty()) return events

    val curFrame = TimeShift.frameAtMs(currentMs, safeFps, timecodesMs)
    val startKf = sortedKfs.lastOrNull { it <= curFrame } ?: 0
    val endKf = sortedKfs.firstOrNull { it > curFrame }

    val sceneStartMs = TimeShift.msAtFrame(startKf, safeFps, timecodesMs)
    val sceneEndMs: Long? = when {
        endKf != null -> TimeShift.msAtFrame(endKf, safeFps, timecodesMs)
        timecodesMs.size >= 2 && timecodesMs.last() > sceneStartMs -> timecodesMs.last()
        else -> null
    }

    return events.map { ev ->
        if (ev.id !in selectedIds) return@map ev
        val newStart = SubTime.ofMillis(sceneStartMs)
        val newEnd = SubTime.ofMillis((sceneEndMs ?: ev.end.millis).coerceAtLeast(sceneStartMs))
        ev.copy(start = newStart, end = newEnd)
    }
}

/**
 * 仿桌面 Aegisub `Timing -> Shift Selection to Current Frame`（`time_shift_start_video` / `time_shift_end_video`）：
 * 计算首个选中行的起点（`alignStart = true`）或终点（`alignStart = false`）与当前视频帧边界的差值，并整体联动平移全部选中行。
 */
@JvmOverloads
fun shiftToCurrentFrame(
    events: List<AssEvent>,
    selectedIds: Set<Long>,
    currentMs: Long,
    alignStart: Boolean = true,
    fps: Double = 23.976,
    timecodesMs: List<Long> = emptyList(),
): List<AssEvent> {
    if (selectedIds.isEmpty() || events.isEmpty()) return events
    val anchorEvent = events.firstOrNull { it.id in selectedIds } ?: return events
    val safeFps = if (fps > 0.0) fps else 23.976
    val curFrame = TimeShift.frameAtMs(currentMs, safeFps, timecodesMs)
    val targetBoundaryMs = if (alignStart) {
        TimeShift.msAtFrame(curFrame, safeFps, timecodesMs)
    } else {
        // ASS 半开区间 [Start, End)：当前帧为最后可见帧时，End 对齐到下一帧的起始时间
        TimeShift.msAtFrame(curFrame + 1, safeFps, timecodesMs)
    }
    val deltaMs = if (alignStart) {
        targetBoundaryMs - anchorEvent.start.millis
    } else {
        targetBoundaryMs - anchorEvent.end.millis
    }
    if (deltaMs == 0L) return events
    return TimeShift.apply(
        events = events,
        deltaMs = deltaMs,
        target = ShiftTarget.BOTH,
        scope = TimeShift.Scope.SELECTED_ROWS,
        selectedIds = selectedIds,
    )
}

/**
 * 关键帧文件读写与吸附（复刻 Aegisub `# keyframe format v1` + XviD 关键帧格式）。
 */
object KeyframesIo {

    /** 解析关键帧文本为毫秒时间戳升序列表。若文本存的是帧号，按 [fps] 换算为毫秒。 */
    fun parseKeyframesMs(content: String, fps: Double = 23.976): List<Long> {
        val safeFps = if (fps > 0.0) fps else 23.976
        var fileFps = safeFps
        val frames = mutableListOf<Long>()
        val directMs = mutableListOf<Long>()

        for (raw in content.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("fps", ignoreCase = true)) {
                line.substring(3).trim().toDoubleOrNull()?.takeIf { it > 0.0 }?.let { fileFps = it }
                continue
            }
            if (line.endsWith("ms", ignoreCase = true)) {
                line.dropLast(2).trim().toLongOrNull()?.takeIf { it >= 0L }?.let { directMs += it }
                continue
            }
            val frameNum = line.toLongOrNull()
            if (frameNum != null && frameNum >= 0L) {
                frames += frameNum
            }
        }

        val converted = frames.map { ((it * 1_000.0) / fileFps).roundToLong() }
        return (directMs + converted).distinct().sorted()
    }

    /** 解析关键帧文本为原始帧号升序列表。 */
    fun parseKeyframesFrames(content: String, fps: Double = 23.976): List<Int> {
        val safeFps = if (fps > 0.0) fps else 23.976
        var fileFps = safeFps
        val frames = mutableListOf<Int>()
        for (raw in content.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("fps", ignoreCase = true)) {
                line.substring(3).trim().toDoubleOrNull()?.takeIf { it > 0.0 }?.let { fileFps = it }
                continue
            }
            if (line.endsWith("ms", ignoreCase = true)) {
                val ms = line.dropLast(2).trim().toLongOrNull()
                if (ms != null && ms >= 0L) {
                    frames += ((ms * fileFps) / 1_000.0).roundToLong().toInt()
                }
                continue
            }
            line.toIntOrNull()?.takeIf { it >= 0 }?.let { frames += it }
        }
        return frames.distinct().sorted()
    }

    /** 导出为标准 Aegisub `# keyframe format v1` 文本。 */
    fun writeKeyframesV1(keyframesMs: List<Long>, fps: Double = 23.976): String {
        val safeFps = if (fps > 0.0) fps else 23.976
        return buildString {
            appendLine("# keyframe format v1")
            appendLine("fps %.3f".format(Locale.US, safeFps))
            keyframesMs.sorted().map { ((it * safeFps) / 1_000.0).roundToLong() }.distinct().forEach { f ->
                appendLine(f)
            }
        }
    }

    /** 若 [timeMs] 距离最近关键帧不超过 [thresholdMs]，则吸附到该关键帧；否则原样返回。 */
    fun snapToNearest(timeMs: Long, keyframesMs: List<Long>, thresholdMs: Long = 180L): Long {
        if (keyframesMs.isEmpty() || thresholdMs <= 0L) return timeMs
        val idx = keyframesMs.binarySearch(timeMs)
        if (idx >= 0) return timeMs
        val ins = -idx - 1
        var best = timeMs
        var bestDist = thresholdMs + 1L
        if (ins < keyframesMs.size) {
            val d = abs(keyframesMs[ins] - timeMs)
            if (d <= thresholdMs && d < bestDist) { best = keyframesMs[ins]; bestDist = d }
        }
        if (ins > 0) {
            val d = abs(keyframesMs[ins - 1] - timeMs)
            if (d <= thresholdMs && d < bestDist) { best = keyframesMs[ins - 1] }
        }
        return best
    }

    @JvmOverloads
    fun snapToScene(
        events: List<AssEvent>,
        selectedIds: Set<Long>,
        currentMs: Long,
        keyframesFrames: List<Int>,
        fps: Double = 23.976,
        timecodesMs: List<Long> = emptyList(),
    ): List<AssEvent> = io.github.samgum.aegisub.domain.edit.snapToScene(
        events = events,
        selectedIds = selectedIds,
        currentMs = currentMs,
        keyframesFrames = keyframesFrames,
        fps = fps,
        timecodesMs = timecodesMs,
    )
}

/**
 * 字体检查与收集分析器（完整复刻桌面 Aegisub `Fonts Collector` / `font_file_lister.cpp`）：
 * - 仅收集实际被非注释字幕行引用的样式（含行内 `\r<StyleName>` 局部切换样式）与行内 `\fn` 字体
 * - 跟踪完整 `(fontName, bold, italic)` 变体状态及每个字体实际渲染的 Unicode 码点集合 [FontUsage.usedCodePoints]
 * - 自动检测脚本 `[Fonts]` 段中是否已内嵌对应字体（同时匹配文件名词干与 SFNT/TTF/OTF `name` 表家族名）
 * - 提供 [buildFontsZip] 打包字体压缩包与 [embedFonts] 批量嵌入 `[Fonts]` 附件。
 */
object FontsCollectorAnalyzer {

    data class FontVariant(
        val fontName: String,
        val bold: Boolean,
        val italic: Boolean,
    )

    data class FontUsage(
        val fontName: String,
        val usedInStyles: List<String>,
        val inlineOverrideCount: Int,
        val activeDialogueCount: Int,
        val sampleRows: List<Int>,
        val variants: Set<FontVariant> = emptySet(),
        val usedCodePoints: Set<Int> = emptySet(),
        val isEmbedded: Boolean = false,
    )

    private fun normalizeFontKey(name: String): String =
        name.trim().removePrefix("@").lowercase(Locale.ROOT)
            .replace(" ", "")
            .replace("_", "")
            .replace("-", "")

    /** 从 TTF / OTF / TTC SFNT 二进制头部提取 `name` 表中的字体家族名与全名（纯 JVM 无外部依赖）。 */
    internal fun extractSfntNames(bytes: ByteArray): Set<String> {
        if (bytes.size < 16) return emptySet()
        val names = LinkedHashSet<String>()
        val buf = ByteBuffer.wrap(bytes)

        fun parseSingleSfnt(baseOffset: Int) {
            if (baseOffset < 0 || baseOffset + 12 > bytes.size) return
            val sfntVer = buf.getInt(baseOffset)
            // 0x00010000 (TrueType), 'OTTO' (0x4F54544F), 'true' (0x74727565)
            if (sfntVer != 0x00010000 && sfntVer != 0x4F54544F && sfntVer != 0x74727565) return
            val numTables = buf.getShort(baseOffset + 4).toInt() and 0xFFFF
            if (numTables > 256 || baseOffset + 12 + numTables * 16 > bytes.size) return

            var nameTableOffset = -1
            var nameTableLen = 0
            for (t in 0 until numTables) {
                val entryOff = baseOffset + 12 + t * 16
                val tag = buf.getInt(entryOff)
                if (tag == 0x6E616D65) { // 'name'
                    nameTableOffset = buf.getInt(entryOff + 8)
                    nameTableLen = buf.getInt(entryOff + 12)
                    break
                }
            }
            if (nameTableOffset < 0 || nameTableLen < 6 || nameTableOffset + 6 > bytes.size) return
            val count = (buf.getShort(nameTableOffset + 2).toInt() and 0xFFFF).coerceAtMost(512)
            val stringStorageOffset = nameTableOffset + (buf.getShort(nameTableOffset + 4).toInt() and 0xFFFF)
            for (i in 0 until count) {
                val recOff = nameTableOffset + 6 + i * 12
                if (recOff + 12 > bytes.size) break
                val platformId = buf.getShort(recOff).toInt() and 0xFFFF
                val nameId = buf.getShort(recOff + 6).toInt() and 0xFFFF
                // nameId 1=Family, 4=Full Name, 6=PostScript, 16=Typographic Family
                if (nameId != 1 && nameId != 4 && nameId != 6 && nameId != 16) continue
                val len = buf.getShort(recOff + 8).toInt() and 0xFFFF
                val strOff = stringStorageOffset + (buf.getShort(recOff + 10).toInt() and 0xFFFF)
                if (len <= 0 || strOff < 0 || strOff + len > bytes.size) continue
                val decoded = when (platformId) {
                    0, 3 -> String(bytes, strOff, len, Charsets.UTF_16BE)
                    1 -> String(bytes, strOff, len, Charsets.ISO_8859_1)
                    else -> continue
                }.trim('\u0000', ' ')
                if (decoded.isNotEmpty()) names += decoded
            }
        }

        val magic = buf.getInt(0)
        if (magic == 0x74746366 && bytes.size >= 16) { // 'ttcf' TrueType Collection
            val numFonts = (buf.getInt(8)).coerceIn(0, 64)
            for (f in 0 until numFonts) {
                val offPos = 12 + f * 4
                if (offPos + 4 <= bytes.size) parseSingleSfnt(buf.getInt(offPos))
            }
        } else {
            parseSingleSfnt(0)
        }
        return names
    }

    private fun collectEmbeddedFontKeys(script: AssScript): Set<String> {
        val keys = HashSet<String>()
        for (att in script.attachments) {
            if (att.group != AttachmentGroup.FONT) continue
            val stem = att.displayFileName.substringBeforeLast('.')
            keys += normalizeFontKey(stem)
            keys += normalizeFontKey(att.fileName.substringBeforeLast('.'))
            val rawBytes = runCatching { att.decodeBytes() }.getOrNull()
            if (rawBytes != null && rawBytes.isNotEmpty()) {
                for (nm in extractSfntNames(rawBytes)) {
                    keys += normalizeFontKey(nm)
                }
            }
        }
        return keys
    }

    private fun stripAssEscapesForGlyphScan(plain: String): String = buildString(plain.length) {
        var i = 0
        while (i < plain.length) {
            val c = plain[i]
            if (c == '\\' && i + 1 < plain.length) {
                val nx = plain[i + 1]
                if (nx == 'N' || nx == 'n' || nx == 'h') {
                    i += 2
                    continue
                }
            }
            if (!c.isWhitespace() && c.code >= 0x20) append(c)
            i++
        }
    }

    @JvmOverloads
    fun analyze(script: AssScript, includeUnusedStyles: Boolean = false): List<FontUsage> {
        val styleMap = script.styles.associateBy { it.name }
        val stylesPerFont = LinkedHashMap<String, MutableSet<String>>()
        val inlineCount = LinkedHashMap<String, Int>()
        val dialogueCount = LinkedHashMap<String, Int>()
        val samples = LinkedHashMap<String, MutableList<Int>>()
        val variantsPerFont = LinkedHashMap<String, MutableSet<FontVariant>>()
        val codePointsPerFont = LinkedHashMap<String, MutableSet<Int>>()
        val embeddedKeys = collectEmbeddedFontKeys(script)

        if (includeUnusedStyles) {
            for (st in script.styles) {
                val fn = st.font.trim().removePrefix("@").ifEmpty { "Arial" }
                stylesPerFont.getOrPut(fn) { linkedSetOf() } += st.name
                variantsPerFont.getOrPut(fn) { linkedSetOf() } += FontVariant(fn, st.bold, st.italic)
            }
        }

        script.events.forEachIndexed { idx, ev ->
            if (ev.comment) return@forEachIndexed

            val baseStyle = styleMap[ev.style] ?: AssStyle(name = ev.style)
            var activeStyle = baseStyle
            var activeStyleName: String? = if (ev.style in styleMap) ev.style else null
            var curFont = baseStyle.font.trim().removePrefix("@").ifEmpty { "Arial" }
            var curBold = baseStyle.bold
            var curItalic = baseStyle.italic
            var hasCustomFnOverride = false

            val usedFontsOnLine = LinkedHashSet<String>()
            val blocks = DialogueBlock.parse(ev.text)

            // 即使空行文本也记录该行所引用样式的字体（对齐桌面 Fonts Collector 对活动行的样式引用判定）
            if (activeStyleName != null) {
                stylesPerFont.getOrPut(curFont) { linkedSetOf() } += activeStyleName
            }
            usedFontsOnLine += curFont
            variantsPerFont.getOrPut(curFont) { linkedSetOf() } += FontVariant(curFont, curBold, curItalic)

            for (block in blocks) {
                when (block) {
                    is DialogueBlock.Override -> {
                        for (tag in block.tags) {
                            val v = tag.rawValue.trim()
                            when (tag.name.lowercase(Locale.ROOT)) {
                                "r" -> {
                                    val targetStyleName = v.ifEmpty { ev.style }
                                    val targetStyle = styleMap[targetStyleName] ?: baseStyle
                                    activeStyle = targetStyle
                                    activeStyleName = if (targetStyleName in styleMap) targetStyleName else null
                                    curFont = targetStyle.font.trim().removePrefix("@").ifEmpty { "Arial" }
                                    curBold = targetStyle.bold
                                    curItalic = targetStyle.italic
                                    hasCustomFnOverride = false
                                    if (activeStyleName != null) {
                                        stylesPerFont.getOrPut(curFont) { linkedSetOf() } += activeStyleName!!
                                    }
                                    usedFontsOnLine += curFont
                                    variantsPerFont.getOrPut(curFont) { linkedSetOf() } += FontVariant(curFont, curBold, curItalic)
                                }
                                "fn" -> {
                                    val fn = v.removePrefix("@").trim()
                                    if (fn.isNotEmpty()) {
                                        curFont = fn
                                        hasCustomFnOverride = true
                                        inlineCount[fn] = (inlineCount[fn] ?: 0) + 1
                                        usedFontsOnLine += fn
                                    } else {
                                        curFont = activeStyle.font.trim().removePrefix("@").ifEmpty { "Arial" }
                                        hasCustomFnOverride = false
                                    }
                                    variantsPerFont.getOrPut(curFont) { linkedSetOf() } += FontVariant(curFont, curBold, curItalic)
                                }
                                "b" -> {
                                    curBold = when {
                                        v.isEmpty() -> activeStyle.bold
                                        v == "0" -> false
                                        v == "1" -> true
                                        else -> (v.toIntOrNull() ?: 0) >= 600
                                    }
                                    variantsPerFont.getOrPut(curFont) { linkedSetOf() } += FontVariant(curFont, curBold, curItalic)
                                }
                                "i" -> {
                                    curItalic = when {
                                        v.isEmpty() -> activeStyle.italic
                                        v == "0" -> false
                                        else -> v == "1" || (v.toIntOrNull() ?: 0) > 0
                                    }
                                    variantsPerFont.getOrPut(curFont) { linkedSetOf() } += FontVariant(curFont, curBold, curItalic)
                                }
                            }
                        }
                    }
                    is DialogueBlock.Plain -> {
                        val glyphChars = stripAssEscapesForGlyphScan(block.text)
                        if (glyphChars.isNotEmpty()) {
                            usedFontsOnLine += curFont
                            variantsPerFont.getOrPut(curFont) { linkedSetOf() } += FontVariant(curFont, curBold, curItalic)
                            if (!hasCustomFnOverride && activeStyleName != null) {
                                stylesPerFont.getOrPut(curFont) { linkedSetOf() } += activeStyleName!!
                            }
                            val cpSet = codePointsPerFont.getOrPut(curFont) { LinkedHashSet() }
                            var p = 0
                            while (p < glyphChars.length) {
                                val cp = glyphChars.codePointAt(p)
                                cpSet += cp
                                p += Character.charCount(cp)
                            }
                        }
                    }
                    else -> Unit // Comment 与 \p Drawing 矢量绘图不计入字体字形码点
                }
            }

            for (fn in usedFontsOnLine) {
                dialogueCount[fn] = (dialogueCount[fn] ?: 0) + 1
                val list = samples.getOrPut(fn) { mutableListOf() }
                if (list.size < 6) list += (idx + 1)
            }
        }

        val allFonts = (stylesPerFont.keys + inlineCount.keys + dialogueCount.keys).distinct().sorted()
        return allFonts.map { fn ->
            val normKey = normalizeFontKey(fn)
            FontUsage(
                fontName = fn,
                usedInStyles = stylesPerFont[fn]?.toList().orEmpty(),
                inlineOverrideCount = inlineCount[fn] ?: 0,
                activeDialogueCount = dialogueCount[fn] ?: 0,
                sampleRows = samples[fn].orEmpty(),
                variants = variantsPerFont[fn]?.toSet().orEmpty(),
                usedCodePoints = codePointsPerFont[fn]?.toSet().orEmpty(),
                isEmbedded = normKey in embeddedKeys,
            )
        }
    }

    /** 将收集到的字体文件打包为标准 `.zip` 字节流（复刻 `Fonts Collector -> Create a Zip Archive`）。 */
    fun buildFontsZip(files: List<Pair<String, ByteArray>>): ByteArray {
        val baos = ByteArrayOutputStream()
        val usedEntryNames = HashSet<String>()
        ZipOutputStream(baos).use { zos ->
            for ((rawName, data) in files) {
                val baseClean = AssAttachment.sanitizeFileName(rawName)
                var entryName = baseClean
                var suffix = 1
                while (!usedEntryNames.add(entryName.lowercase(Locale.ROOT))) {
                    val dot = baseClean.lastIndexOf('.')
                    entryName = if (dot > 0) {
                        "${baseClean.substring(0, dot)}_$suffix${baseClean.substring(dot)}"
                    } else {
                        "${baseClean}_$suffix"
                    }
                    suffix++
                }
                val entry = ZipEntry(entryName)
                zos.putNextEntry(entry)
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    /** 将给定字体文件批量嵌入脚本 `[Fonts]` 附件段（同名旧字体附件自动去重更新）。 */
    fun embedFonts(script: AssScript, files: List<Pair<String, ByteArray>>): AssScript {
        if (files.isEmpty()) return script
        val newFontAttachments = files.map { (name, bytes) ->
            AssAttachment.fromBytes(name, AttachmentGroup.FONT, bytes)
        }
        val incomingNames = newFontAttachments.map { it.displayFileName.lowercase(Locale.ROOT) }.toSet()
        val retained = script.attachments.filterNot { att ->
            att.group == AttachmentGroup.FONT && att.displayFileName.lowercase(Locale.ROOT) in incomingNames
        }
        return script.withAttachments((retained + newFontAttachments).toPersistentList())
    }
}
