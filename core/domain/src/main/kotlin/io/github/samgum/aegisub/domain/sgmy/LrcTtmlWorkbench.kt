package io.github.samgum.aegisub.domain.sgmy

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.DialogueBlock
import io.github.samgum.aegisub.domain.time.SubTime
import java.util.Locale
import kotlin.math.roundToLong

/**
 * SGMY LRC / TTML 歌词工作台（完整复刻 samgum/Aegisub `dialog_lrc_ttml_editor.cpp` 六大核心能力）：
 * 1. [scanTimingIssues] / [repairTimestampSyntax]：时间戳重复、倒退、零/负时长及语法异常诊断与自动修复
 * 2. [applyUntimedTranslation]：无轴译文智能对齐套轴（自动跳过作词/作曲署名与 `[Verse]`/`[Chorus]`/`【副歌】` 段落头）
 * 3. [splitBilingualLines]：单行双语字幕拆分为同时间戳原文+译文双行
 * 4. [linearTransformTimes]：线性时间轴漂移校正 `t' = a * t + b`（支持 `fromMs` 起始阈值）
 * 5. [wordLevelToLineLevel]：逐字卡拉OK（`{\k/\kf/\ko/\K}` 及 `<mm:ss.xx>`）降级为整句歌词轴
 * 6. [cleanLyricsText]：清理 Genius 段落标记、制作人署名行与空白行
 *
 * @author 伤感咩吖
 */
object LrcTtmlWorkbench {

    enum class TimingIssueKind {
        DUPLICATE_TIMESTAMP,
        TIMESTAMP_REGRESSION,
        NON_POSITIVE_DURATION,
        MALFORMED_SYNTAX,
    }

    data class TimingIssue(
        val lineNumber: Int,
        val kind: TimingIssueKind,
        val message: String,
        val eventId: Long = -1L,
        val timestampMs: Long = -1L,
    )

    enum class TranslationMergeMode {
        REPLACE,
        BILINGUAL_BOTTOM,
        BILINGUAL_TOP,
        SAME_TIMESTAMP_DUAL_ROW,
    }

    data class SyntaxRepairReport(
        val text: String,
        val fixedCount: Int,
    )

    private val METADATA_KEYS = setOf(
        "ti", "title", "ar", "artist", "al", "album", "au", "author",
        "by", "offset", "length", "re", "ve", "tool", "encoding",
        "language", "la", "tr", "translation", "translator", "romanization", "romaji",
    )

    private val CREDIT_ROLES = setOf(
        "作词", "作詞", "填词", "填詞", "词", "詞", "作曲", "谱曲", "曲",
        "编曲", "編曲", "制作人", "製作人", "制作", "监制", "監製", "出品",
        "演唱", "歌手", "原唱", "翻唱", "和声", "和聲", "和音", "混音", "缩混",
        "母带", "母帶", "录音", "錄音", "吉他", "贝斯", "鼓", "钢琴", "弦乐",
        "统筹", "企划", "发行", "op", "sp", "词/曲", "作词/作曲", "作詞/作曲",
        "lyric", "lyrics", "lyrics by", "lyricist", "composed", "composed by",
        "composer", "arranged", "arranged by", "arranger", "produced", "produced by",
        "producer", "written", "written by", "vocal", "vocals", "vocals by",
        "mixed", "mixed by", "mastered", "mastered by",
    )

    private val SECTION_ALIASES = listOf(
        "instrumental introduction", "instrumental interlude", "instrumental outro",
        "instrumental intro", "instrumental break", "background vocals",
        "non-lyrical vocals", "spoken word", "post-chorus", "post chorus",
        "pre-chorus", "pre chorus", "post-hook", "pre-hook", "dance break",
        "guitar solo", "piano solo", "drum solo", "vocal break",
        "introduction", "instrumental", "interlude", "breakdown", "transition",
        "refrain", "chorus", "bridge", "verse", "intro", "outro", "hook",
        "break", "drop", "solo", "spoken", "skit", "part", "sample", "vocals",
        "vocal", "choir", "orchestra", "reprise", "buildup", "build-up",
        "opening", "ending", "rap",
        "前副歌", "预副歌", "預副歌", "后副歌", "後副歌", "器乐间奏", "器乐前奏", "器乐尾奏",
        "前奏", "主歌", "副歌", "桥段", "橋段", "间奏", "間奏", "尾奏", "收尾",
        "独奏", "獨奏", "说唱", "說唱", "合唱", "器乐", "器樂", "念白", "过渡", "過渡",
    )

    private val STRICT_LRC_TS_REGEX = Regex("""^(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?$""")
    private val LOOSE_TS_BODY_REGEX = Regex("""^\s*(\d{1,3})\s*[:：.．,，。]\s*(\d{1,2})(?:\s*[:：.．,，。]\s*(\d{1,3}))?\s*$""")
    private val LOOSE_HMS_BODY_REGEX = Regex("""^\s*(\d{1,2})\s*[:：]\s*([0-5]?\d)\s*[:：]\s*([0-5]?\d)(?:\s*[.．,，。:]\s*(\d{1,3}))?\s*$""")
    private val INLINE_WORD_TAG_REGEX = Regex("""<(\d{1,3}:[0-5]\d(?:[.:]\d{1,3})?)>""")
    private val LOOSE_LEADING_BRACKET_REGEX = Regex("""^[(\[【](\s*\d[^\]】)]*)[)\]】]""")
    private val LOOSE_INLINE_ANGLE_REGEX = Regex("""[<＜](\s*\d[^>＞]*)[>＞]""")
    private val KARAOKE_TAG_NAMES = setOf("k", "kf", "ko", "kt")

    private fun parseStrictLrcTimestampMs(body: String): Long? {
        val m = STRICT_LRC_TS_REGEX.matchEntire(body.trim()) ?: return null
        val mins = m.groupValues[1].toLongOrNull() ?: return null
        val secs = m.groupValues[2].toLongOrNull() ?: return null
        val fracStr = m.groupValues[3]
        val fracMs = when (fracStr.length) {
            0 -> 0L
            1 -> fracStr.toLong() * 100L
            2 -> fracStr.toLong() * 10L
            3 -> fracStr.toLong()
            else -> return null
        }
        return (mins * 60L + secs) * 1_000L + fracMs
    }

    /** 尝试把残损时间戳主体（如 `01.23.45`、`01：23,45`、`00:01:23.45`）解析为 `(ms, useThreeDigits)`。 */
    private fun parseLooseTimestampMs(body: String): Pair<Long, Boolean>? {
        val hms = LOOSE_HMS_BODY_REGEX.matchEntire(body)
        if (hms != null) {
            val h = hms.groupValues[1].toLongOrNull() ?: return null
            val m = hms.groupValues[2].toLongOrNull() ?: return null
            val s = hms.groupValues[3].toLongOrNull() ?: return null
            if (m >= 60 || s >= 60) return null
            val frac = hms.groupValues[4]
            val fracMs = when (frac.length) {
                0 -> 0L
                1 -> frac.toLong() * 100L
                2 -> frac.toLong() * 10L
                3 -> frac.toLong()
                else -> return null
            }
            return ((h * 3600L + m * 60L + s) * 1_000L + fracMs) to (frac.length == 3)
        }
        val m = LOOSE_TS_BODY_REGEX.matchEntire(body) ?: return null
        val mins = m.groupValues[1].toLongOrNull() ?: return null
        val secs = m.groupValues[2].toLongOrNull() ?: return null
        if (secs >= 60) return null
        val frac = m.groupValues[3]
        val fracMs = when (frac.length) {
            0 -> 0L
            1 -> frac.toLong() * 100L
            2 -> frac.toLong() * 10L
            3 -> frac.toLong()
            else -> return null
        }
        return ((mins * 60L + secs) * 1_000L + fracMs) to (frac.length == 3)
    }

    private fun formatLrcMs(ms: Long, threeDigits: Boolean = false): String {
        val clamped = ms.coerceAtLeast(0L)
        return if (threeDigits) {
            val secTot = clamped / 1_000L
            val frac = clamped % 1_000L
            "%02d:%02d.%03d".format(Locale.US, secTot / 60L, secTot % 60L, frac)
        } else {
            val csTot = (clamped + 5L) / 10L
            val secTot = csTot / 100L
            "%02d:%02d.%02d".format(Locale.US, secTot / 60L, secTot % 60L, csTot % 100L)
        }
    }

    fun isMetadataTagLine(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.length < 4 || !trimmed.startsWith("[") || !trimmed.endsWith("]")) return false
        val inner = trimmed.substring(1, trimmed.length - 1).trim()
        val colon = inner.indexOf(':')
        if (colon <= 0) return false
        val key = inner.substring(0, colon).trim().lowercase(Locale.ROOT)
        return key in METADATA_KEYS
    }

    fun isCreditLine(raw: String): Boolean {
        val trimmed = stripLrcAndWordTags(raw).trim()
        if (trimmed.isEmpty() || trimmed.length > 96) return false
        val colon = trimmed.indexOf(':').takeIf { it >= 0 } ?: trimmed.indexOf('：')
        if (colon <= 0) return false
        val role = trimmed.substring(0, colon).trim().lowercase(Locale.ROOT)
        return role in CREDIT_ROLES
    }

    fun isSectionHeader(raw: String, isFirstContentLine: Boolean = false): Boolean {
        val trimmed = stripLrcAndWordTags(raw).trim()
        if (trimmed.length < 3) return false
        val inner = when {
            trimmed.startsWith("[") && trimmed.endsWith("]") -> trimmed.substring(1, trimmed.length - 1).trim()
            trimmed.startsWith("【") && trimmed.endsWith("】") -> trimmed.substring(1, trimmed.length - 1).trim()
            else -> return false
        }
        if (inner.isEmpty() || parseStrictLrcTimestampMs(inner) != null || parseLooseTimestampMs(inner) != null) {
            return false
        }
        if (isMetadataTagLine("[$inner]")) return false

        val lower = inner.lowercase(Locale.ROOT)
        if (isFirstContentLine && (lower.contains("lyrics") || inner.contains("歌词") || inner.contains("歌詞"))) {
            return true
        }
        for (alias in SECTION_ALIASES) {
            if (lower == alias) return true
            if (lower.startsWith(alias) && lower.length > alias.length) {
                val next = lower[alias.length]
                if (next == ' ' || next == ':' || next == '-' || next == '(' || ('0' <= next && next <= '9')) {
                    return true
                }
            }
        }
        return false
    }

    private fun stripLrcAndWordTags(line: String): String {
        var pos = 0
        val s = line.trimStart()
        while (pos < s.length && (s[pos] == '[' || s[pos] == '【')) {
            val closeCh = if (s[pos] == '[') ']' else '】'
            val cl = s.indexOf(closeCh, pos + 1)
            if (cl < 0) break
            val body = s.substring(pos + 1, cl).trim()
            if (parseStrictLrcTimestampMs(body) == null && parseLooseTimestampMs(body) == null) break
            pos = cl + 1
        }
        val rest = s.substring(pos)
        return INLINE_WORD_TAG_REGEX.replace(rest, "")
    }

    /** 1a. 扫描 ASS 事件列表的时间戳重复、乱序倒退与零/负持续时长异常。 */
    fun scanTimingIssues(events: List<AssEvent>): List<TimingIssue> {
        val issues = mutableListOf<TimingIssue>()
        var prevMs = -1L
        var prevRow = 0
        events.forEachIndexed { index, event ->
            if (event.comment) return@forEachIndexed
            val rowNo = index + 1
            val startMs = event.start.millis
            val endMs = event.end.millis
            if (endMs <= startMs) {
                issues += TimingIssue(
                    lineNumber = rowNo,
                    kind = TimingIssueKind.NON_POSITIVE_DURATION,
                    message = "Row $rowNo: non-positive duration (${endMs - startMs} ms)",
                    eventId = event.id,
                    timestampMs = startMs,
                )
            }
            if (prevMs >= 0L) {
                if (startMs == prevMs) {
                    issues += TimingIssue(
                        lineNumber = rowNo,
                        kind = TimingIssueKind.DUPLICATE_TIMESTAMP,
                        message = "Row $rowNo: duplicate start timestamp ($startMs ms, same as row $prevRow)",
                        eventId = event.id,
                        timestampMs = startMs,
                    )
                } else if (startMs < prevMs) {
                    issues += TimingIssue(
                        lineNumber = rowNo,
                        kind = TimingIssueKind.TIMESTAMP_REGRESSION,
                        message = "Row $rowNo: timestamp regression ($startMs ms < row $prevRow at $prevMs ms)",
                        eventId = event.id,
                        timestampMs = startMs,
                    )
                }
            }
            prevMs = startMs
            prevRow = rowNo
        }
        return issues
    }

    /** 1b. 扫描 LRC 源文本的时间戳语法错误、重复时间戳、倒退与逐字标签倒退/零时长。 */
    fun scanTimingIssues(lrcText: String): List<TimingIssue> {
        val issues = mutableListOf<TimingIssue>()
        var prevMs = -1L
        var prevLine = 0

        lrcText.removePrefix("\uFEFF").lines().forEachIndexed { idx, rawLine ->
            val lineNo = idx + 1
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || isMetadataTagLine(trimmed)) return@forEachIndexed

            if (trimmed.startsWith("【")) {
                val cl = trimmed.indexOf('】')
                val inner = if (cl > 1) trimmed.substring(1, cl) else ""
                if (cl < 0 || parseLooseTimestampMs(inner) != null) {
                    issues += TimingIssue(
                        lineNumber = lineNo,
                        kind = TimingIssueKind.MALFORMED_SYNTAX,
                        message = "Line $lineNo: fullwidth timestamp bracket '$trimmed'",
                    )
                    return@forEachIndexed
                }
            }

            if (!trimmed.startsWith("[")) return@forEachIndexed
            val cl = trimmed.indexOf(']')
            if (cl < 0) {
                issues += TimingIssue(
                    lineNumber = lineNo,
                    kind = TimingIssueKind.MALFORMED_SYNTAX,
                    message = "Line $lineNo: unclosed '[' bracket",
                )
                return@forEachIndexed
            }

            val body = trimmed.substring(1, cl).trim()
            val strictMs = parseStrictLrcTimestampMs(body)
            if (strictMs == null) {
                if (body.firstOrNull()?.isDigit() == true) {
                    issues += TimingIssue(
                        lineNumber = lineNo,
                        kind = TimingIssueKind.MALFORMED_SYNTAX,
                        message = "Line $lineNo: malformed timestamp [$body]",
                    )
                }
                return@forEachIndexed
            }

            if (prevMs >= 0L) {
                if (strictMs == prevMs) {
                    issues += TimingIssue(
                        lineNumber = lineNo,
                        kind = TimingIssueKind.DUPLICATE_TIMESTAMP,
                        message = "Line $lineNo: duplicate timestamp [$body] (same as line $prevLine)",
                        timestampMs = strictMs,
                    )
                } else if (strictMs < prevMs) {
                    issues += TimingIssue(
                        lineNumber = lineNo,
                        kind = TimingIssueKind.TIMESTAMP_REGRESSION,
                        message = "Line $lineNo: timestamp regression [$body] < line $prevLine",
                        timestampMs = strictMs,
                    )
                }
            }
            prevMs = strictMs
            prevLine = lineNo

            // 检查行内 <mm:ss.xx> 逐字时间戳单调性与尾标时长
            var wordPrev: Long = strictMs
            var scan = cl + 1
            while (scan < trimmed.length) {
                val lt = trimmed.indexOf('<', scan)
                if (lt < 0) break
                val gt = trimmed.indexOf('>', lt + 1)
                if (gt < 0) break
                val wb = trimmed.substring(lt + 1, gt).trim()
                val wms = parseStrictLrcTimestampMs(wb)
                if (wms != null) {
                    if (wms < wordPrev) {
                        issues += TimingIssue(
                            lineNumber = lineNo,
                            kind = TimingIssueKind.TIMESTAMP_REGRESSION,
                            message = "Line $lineNo: inline word timestamp <$wb> regresses",
                            timestampMs = wms,
                        )
                    } else if (gt == trimmed.lastIndex && wms <= strictMs) {
                        issues += TimingIssue(
                            lineNumber = lineNo,
                            kind = TimingIssueKind.NON_POSITIVE_DURATION,
                            message = "Line $lineNo: non-positive line duration at <$wb>",
                            timestampMs = wms,
                        )
                    }
                    wordPrev = wms
                }
                scan = gt + 1
            }
        }
        return issues
    }

    /** 1c. 修复残损 LRC 时间戳语法（如 `[01.23.45]` / `【01:23.45】` / `[01:23,45]` → `[01:23.45]`）。 */
    fun repairTimestampSyntax(lrcText: String): String =
        repairTimestampSyntaxWithStats(lrcText).text

    fun repairTimestampSyntaxWithStats(lrcText: String): SyntaxRepairReport {
        var fixedCount = 0
        val normalizedInput = lrcText.replace("\r\n", "\n").replace('\r', '\n')
        val repairedLines = normalizedInput.split('\n').map { rawLine ->
            var rest = rawLine
            val prefix = StringBuilder()
            val leadingWsLen = rest.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) rest.length else it }
            if (leadingWsLen > 0) {
                prefix.append(rest, 0, leadingWsLen)
                rest = rest.substring(leadingWsLen)
            }

            while (rest.isNotEmpty()) {
                val m = LOOSE_LEADING_BRACKET_REGEX.find(rest) ?: break
                val rawTag = m.value
                val body = m.groupValues[1]
                val parsed = parseLooseTimestampMs(body) ?: break
                val canon = "[${formatLrcMs(parsed.first, parsed.second)}]"
                if (canon != rawTag) fixedCount++
                prefix.append(canon)
                rest = rest.substring(rawTag.length)
            }

            val repairedBody = LOOSE_INLINE_ANGLE_REGEX.replace(rest) { m ->
                val parsed = parseLooseTimestampMs(m.groupValues[1]) ?: return@replace m.value
                val canon = "<${formatLrcMs(parsed.first, parsed.second)}>"
                if (canon != m.value) fixedCount++
                canon
            }

            prefix.append(repairedBody).toString()
        }
        return SyntaxRepairReport(repairedLines.joinToString("\n"), fixedCount)
    }

    /**
     * 2. 将无时间轴译文智能对齐合并到现有字幕行：
     * 自动跳过原文与译文中的制作人署名行（`作词:`、`作曲:`、`Lyrics by:` 等）及段落头（`[Verse]`、`[Chorus]`、`【副歌】` 等）。
     */
    fun applyUntimedTranslation(
        events: List<AssEvent>,
        translationLinesText: String,
        mode: TranslationMergeMode = TranslationMergeMode.BILINGUAL_BOTTOM,
        delimiter: String = "\\N",
        translationStyle: String? = null,
    ): List<AssEvent> {
        val cleanTranslations = mutableListOf<String>()
        var seenTransContent = false
        for (rawLn in translationLinesText.replace("\r\n", "\n").replace('\r', '\n').lines()) {
            val trimmed = rawLn.trim()
            if (trimmed.isEmpty() || isMetadataTagLine(trimmed)) continue
            val stripped = stripLrcAndWordTags(trimmed).trim()
            if (stripped.isEmpty()) continue
            val isFirst = !seenTransContent
            seenTransContent = true
            if (isSectionHeader(stripped, isFirst) || isCreditLine(stripped)) continue
            cleanTranslations += stripped
        }

        if (cleanTranslations.isEmpty() || events.isEmpty()) return events

        var transIdx = 0
        var seenSourceContent = false
        var nextId = (events.maxOfOrNull { it.id } ?: 0L) + 1L
        val out = ArrayList<AssEvent>(events.size + cleanTranslations.size)

        for (event in events) {
            if (event.comment) {
                out += event
                continue
            }
            val plain = stripLrcAndWordTags(event.strippedText).trim()
            if (plain.isEmpty()) {
                out += event
                continue
            }
            val isFirst = !seenSourceContent
            seenSourceContent = true
            if (isCreditLine(plain) || isSectionHeader(plain, isFirst)) {
                out += event
                continue
            }
            if (transIdx >= cleanTranslations.size) {
                out += event
                continue
            }
            val trans = cleanTranslations[transIdx++]
            when (mode) {
                TranslationMergeMode.REPLACE -> out += event.copy(text = trans)
                TranslationMergeMode.BILINGUAL_BOTTOM -> out += event.copy(text = "${event.text}$delimiter$trans")
                TranslationMergeMode.BILINGUAL_TOP -> out += event.copy(text = "$trans$delimiter${event.text}")
                TranslationMergeMode.SAME_TIMESTAMP_DUAL_ROW -> {
                    out += event
                    out += event.copy(
                        id = nextId++,
                        style = translationStyle ?: event.style,
                        text = trans,
                    )
                }
            }
        }
        return out
    }

    /** 3. 将单条双语字幕行按 [delimiter]（默认 `\N`）拆分为同起止时间的原文行 + 译文行。 */
    fun splitBilingualLines(
        events: List<AssEvent>,
        delimiter: String = "\\N",
        secondaryStyle: String? = null,
    ): List<AssEvent> {
        val sep = delimiter.ifEmpty { "\\N" }
        var nextId = (events.maxOfOrNull { it.id } ?: 0L) + 1L
        val out = ArrayList<AssEvent>(events.size * 2)
        for (event in events) {
            if (event.comment) {
                out += event
                continue
            }
            val cut = event.text.indexOf(sep)
            if (cut < 0) {
                out += event
                continue
            }
            val left = event.text.substring(0, cut).trim()
            val right = event.text.substring(cut + sep.length).trim()
            if (left.isEmpty() || right.isEmpty()) {
                out += event
                continue
            }
            out += event.copy(text = left)
            out += event.copy(
                id = nextId++,
                style = secondaryStyle ?: event.style,
                text = right,
            )
        }
        return out
    }

    /** 4. 线性时间轴漂移变换 `t' = round(a * t) + b`（仅对 `start >= fromMs` 的非注释事件生效）。 */
    fun linearTransformTimes(
        events: List<AssEvent>,
        scaleFactor: Double,
        offsetMs: Long,
        fromMs: Long = 0L,
    ): List<AssEvent> {
        if (events.isEmpty()) return events
        return events.map { event ->
            if (event.comment || (fromMs > 0L && event.start.millis < fromMs)) {
                event
            } else {
                val newStart = ((event.start.millis * scaleFactor).roundToLong() + offsetMs).coerceAtLeast(0L)
                val newEnd = ((event.end.millis * scaleFactor).roundToLong() + offsetMs).coerceAtLeast(newStart)
                event.copy(
                    start = SubTime.ofMillis(newStart),
                    end = SubTime.ofMillis(newEnd),
                )
            }
        }
    }

    /** 5. 将逐字卡拉OK字幕（`{\k}` / `{\kf}` / `{\ko}` / `{\K}` / `{\kt}` 及 `<mm:ss.xx>`）剥离为整行字幕。 */
    fun wordLevelToLineLevel(events: List<AssEvent>): List<AssEvent> =
        events.map { event ->
            if (event.comment || (!event.text.contains('{') && !event.text.contains('<'))) {
                return@map event
            }
            val cleanedBlocks = DialogueBlock.parse(event.text).mapNotNull { block ->
                when (block) {
                    is DialogueBlock.Override -> {
                        val remaining = block.tags.filterNot { it.name.lowercase(Locale.ROOT) in KARAOKE_TAG_NAMES }
                        if (remaining.isEmpty() && block.prefix.isEmpty()) null else DialogueBlock.Override(remaining, block.prefix)
                    }
                    is DialogueBlock.Plain -> {
                        val strippedWordTs = INLINE_WORD_TAG_REGEX.replace(block.text, "")
                        if (strippedWordTs.isEmpty()) null else DialogueBlock.Plain(strippedWordTs)
                    }
                    else -> block
                }
            }
            val rebuilt = DialogueBlock.toText(cleanedBlocks)
            if (rebuilt == event.text) event else event.copy(text = rebuilt)
        }

    /** 6. 清理歌词纯文本/LRC 中的制作人署名行、Genius 段落头与空行。 */
    fun cleanLyricsText(
        rawText: String,
        removeCredits: Boolean = true,
        removeSections: Boolean = true,
        removeBlankLines: Boolean = true,
    ): String {
        val normalized = rawText.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val out = mutableListOf<String>()
        var seenContent = false
        for (line in normalized.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                if (!removeBlankLines) out += ""
                continue
            }
            if (isMetadataTagLine(trimmed)) {
                out += line
                continue
            }
            val body = stripLrcAndWordTags(trimmed).trim()
            if (body.isEmpty()) {
                if (!removeBlankLines) out += line
                continue
            }
            val isFirst = !seenContent
            seenContent = true
            if (removeCredits && isCreditLine(body)) continue
            if (removeSections && isSectionHeader(body, isFirst)) continue
            out += line
        }
        return out.joinToString("\n")
    }
}
