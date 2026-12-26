package io.github.samgum.aegisub.domain.edit

/**
 * 卡拉OK日语汉字自动配对器与交互式分组状态机（完整移植自桌面 Aegisub `src/karaoke_matcher.cpp` 与 `DialogKanjiTimer`）：
 * 1. [autoMatchJapanese]：使用 [KanaTable] 锚定平假名/片假名/助词，并通过前瞻窗口（最多 5 个汉字 × 每字 5 个音节）
 *    将中间的汉字词组与罗马音音节精确对齐插值（如 `{\k20}ki{\k20}mi{\k15}no{\k30}na{\k25}wa` + `君の名は` → `{\k40}君{\k15}の{\k30}名{\k25}は`）。
 * 2. [InteractiveState]：面向 `KanjiTimer` 界面的不可变逐组配对状态机（调整源音节选区长度、调整目标字选区长度、
 *    确认当前分组、撤销上一分组、对剩余未配对部分一键自动匹配、导出 ASS 卡拉OK行）。
 *
 * @author 伤感咩吖
 */
object KaraokeMatcher {

    private const val KANJI_LOOKAHEAD = 5
    private const val SYLLABLES_PER_KANJI = 5

    private val TRAILING_PUNCTUATION = setOf(
        ' ', '\u3000', '、', '。', '，', '．', ',', '.', '！', '？', '!', '?',
        '」', '』', '）', ')', '】', ']', '”', '"', '\'', '…', '・', '〜', '~',
    )
    private val LEADING_PUNCTUATION = setOf(
        '「', '『', '（', '(', '【', '[', '“',
    )

    data class MatchedGroup(
        val sourceSyllables: List<KaraokeSyllables.Syllable>,
        val destinationText: String,
    ) {
        val durationCs: Long get() = sourceSyllables.sumOf { it.centiseconds }
        val tag: String get() = sourceSyllables.firstOrNull()?.tag ?: "k"

        fun toAssSegment(): String {
            if (sourceSyllables.isEmpty()) return destinationText
            return "{\\$tag$durationCs}$destinationText"
        }
    }

    /** 面向 Kanji Timer UI 的不可变逐组链接状态机。 */
    data class InteractiveState(
        val sourceSyllables: List<KaraokeSyllables.Syllable>,
        val destinationText: String,
        val matchedGroups: List<MatchedGroup> = emptyList(),
        val sourceIndex: Int = 0,
        val sourceSelectionLength: Int = if (sourceSyllables.isNotEmpty()) 1 else 0,
        val destinationIndex: Int = 0,
        val destinationSelectionLength: Int = defaultDestSelection(destinationText, 0),
    ) {
        val isComplete: Boolean
            get() = sourceIndex >= sourceSyllables.size && destinationIndex >= destinationText.length

        val selectedSourceSyllables: List<KaraokeSyllables.Syllable>
            get() {
                if (sourceIndex >= sourceSyllables.size || sourceSelectionLength <= 0) return emptyList()
                val end = (sourceIndex + sourceSelectionLength).coerceAtMost(sourceSyllables.size)
                return sourceSyllables.subList(sourceIndex, end)
            }

        val selectedDestinationText: String
            get() {
                if (destinationIndex >= destinationText.length || destinationSelectionLength <= 0) return ""
                val end = (destinationIndex + destinationSelectionLength).coerceAtMost(destinationText.length)
                return destinationText.substring(destinationIndex, end)
            }

        fun setSourceSelection(length: Int): InteractiveState {
            val rem = (sourceSyllables.size - sourceIndex).coerceAtLeast(0)
            if (rem == 0) return copy(sourceSelectionLength = 0)
            return copy(sourceSelectionLength = length.coerceIn(1, rem))
        }

        fun increaseSourceSelection(): InteractiveState = setSourceSelection(sourceSelectionLength + 1)

        fun decreaseSourceSelection(): InteractiveState = setSourceSelection(sourceSelectionLength - 1)

        fun setDestinationSelection(length: Int): InteractiveState {
            val rem = (destinationText.length - destinationIndex).coerceAtLeast(0)
            return copy(destinationSelectionLength = length.coerceIn(0, rem))
        }

        fun increaseDestinationSelection(): InteractiveState {
            val rem = destinationText.length - destinationIndex
            if (destinationSelectionLength >= rem) return this
            val pos = destinationIndex + destinationSelectionLength
            val step = if (pos < destinationText.length && Character.isHighSurrogate(destinationText[pos]) &&
                pos + 1 < destinationText.length && Character.isLowSurrogate(destinationText[pos + 1])
            ) 2 else 1
            return setDestinationSelection(destinationSelectionLength + step)
        }

        fun decreaseDestinationSelection(): InteractiveState {
            if (destinationSelectionLength <= 0) return this
            val endPos = destinationIndex + destinationSelectionLength
            val step = if (endPos >= 2 && Character.isLowSurrogate(destinationText[endPos - 1]) &&
                Character.isHighSurrogate(destinationText[endPos - 2])
            ) 2 else 1
            return setDestinationSelection(destinationSelectionLength - step)
        }

        /** 确认当前选中的源音节 ↔ 目标字符配对组，并自动推进到下一未配对位置。 */
        fun acceptGroup(): InteractiveState {
            val srcSel = selectedSourceSyllables
            val dstSel = selectedDestinationText
            if (srcSel.isEmpty() && dstSel.isEmpty()) return this

            val nextSrcIdx = (sourceIndex + srcSel.size).coerceAtMost(sourceSyllables.size)
            val nextDstIdx = (destinationIndex + dstSel.length).coerceAtMost(destinationText.length)
            val nextSrcLen = if (nextSrcIdx < sourceSyllables.size) 1 else 0
            val nextDstLen = if (nextSrcIdx >= sourceSyllables.size) {
                destinationText.length - nextDstIdx
            } else {
                defaultDestSelection(destinationText, nextDstIdx)
            }
            return copy(
                matchedGroups = matchedGroups + MatchedGroup(srcSel, dstSel),
                sourceIndex = nextSrcIdx,
                sourceSelectionLength = nextSrcLen,
                destinationIndex = nextDstIdx,
                destinationSelectionLength = nextDstLen,
            )
        }

        /** 撤销最后一个已确认分组，并将选区恢复到该分组上。 */
        fun undoGroup(): InteractiveState {
            if (matchedGroups.isEmpty()) return this
            val last = matchedGroups.last()
            val prevSrcIdx = (sourceIndex - last.sourceSyllables.size).coerceAtLeast(0)
            val prevDstIdx = (destinationIndex - last.destinationText.length).coerceAtLeast(0)
            return copy(
                matchedGroups = matchedGroups.dropLast(1),
                sourceIndex = prevSrcIdx,
                sourceSelectionLength = last.sourceSyllables.size.coerceAtLeast(if (prevSrcIdx < sourceSyllables.size) 1 else 0),
                destinationIndex = prevDstIdx,
                destinationSelectionLength = last.destinationText.length,
            )
        }

        /** 对剩余未配对的音节与目标文本自动执行日语汉字/假名前瞻匹配并完成全部配对。 */
        fun autoMatchRemaining(): InteractiveState {
            if (isComplete) return this
            val remSyls = sourceSyllables.subList(sourceIndex, sourceSyllables.size)
            val remDst = destinationText.substring(destinationIndex)
            val autoGroups = autoMatchJapanese(remSyls, remDst)
            return copy(
                matchedGroups = matchedGroups + autoGroups,
                sourceIndex = sourceSyllables.size,
                sourceSelectionLength = 0,
                destinationIndex = destinationText.length,
                destinationSelectionLength = 0,
            )
        }

        fun reset(): InteractiveState = InteractiveState(
            sourceSyllables = sourceSyllables,
            destinationText = destinationText,
        )

        /** 导出最终卡拉OK ASS 行文本（若有未确认尾部则一并按自动匹配合并）。 */
        fun buildOutputText(): String {
            val completed = if (isComplete) matchedGroups else autoMatchRemaining().matchedGroups
            return groupsToAssText(completed)
        }
    }

    private fun defaultDestSelection(text: String, from: Int): Int {
        if (from >= text.length) return 0
        return if (Character.isHighSurrogate(text[from]) &&
            from + 1 < text.length &&
            Character.isLowSurrogate(text[from + 1])
        ) 2 else 1
    }

    fun startInteractive(
        sourceKaraokeText: String,
        destinationText: String,
        autoMatch: Boolean = false,
    ): InteractiveState {
        val syls = KaraokeSyllables.parse(sourceKaraokeText)
            .filterNot { it.centiseconds == 0L && it.strippedText.isEmpty() }
        val init = InteractiveState(sourceSyllables = syls, destinationText = destinationText.trim())
        return if (autoMatch) init.autoMatchRemaining() else init
    }

    fun groupsToAssText(groups: List<MatchedGroup>): String =
        groups.joinToString("") { it.toAssSegment() }

    /** 将带 `\k`/`\kf`/`\ko` 标签的源行自动投射到目标文本。 */
    fun matchKaraoke(sourceKaraokeText: String, destinationText: String): String {
        val rawSyls = KaraokeSyllables.parse(sourceKaraokeText)
            .filterNot { it.centiseconds == 0L && it.strippedText.isEmpty() }
        val cleanDst = destinationText.trim()
        if (rawSyls.isEmpty() || cleanDst.isEmpty()) return destinationText
        return groupsToAssText(autoMatchJapanese(rawSyls, cleanDst))
    }

    /** 将 UTF-16 字符串拆分为完整 Unicode 码点切片列表（正确保留增补平面汉字）。 */
    private fun splitCodePointSlices(s: String): List<String> {
        if (s.isEmpty()) return emptyList()
        val out = ArrayList<String>(s.length)
        var i = 0
        while (i < s.length) {
            val step = if (Character.isHighSurrogate(s[i]) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) 2 else 1
            out += s.substring(i, i + step)
            i += step
        }
        return out
    }

    /** 把一段无假名锚点的目标文本均匀插值分配到一段源音节列表上。 */
    private fun interpolateSpan(
        syls: List<KaraokeSyllables.Syllable>,
        dstSpan: String,
    ): List<MatchedGroup> {
        if (syls.isEmpty()) return if (dstSpan.isEmpty()) emptyList() else listOf(MatchedGroup(emptyList(), dstSpan))
        if (dstSpan.isEmpty()) return listOf(MatchedGroup(syls, ""))

        val chars = splitCodePointSlices(dstSpan)
        return if (chars.size <= syls.size) {
            // 汉字数 <= 音节数：把多个音节合并到每个汉字上（如 [ki, mi] -> 君；[tou, kyou] -> 東, 京）
            chars.indices.map { cIdx ->
                val sStart = (cIdx * syls.size) / chars.size
                val sEnd = (((cIdx + 1) * syls.size) / chars.size).coerceAtLeast(sStart + 1)
                MatchedGroup(syls.subList(sStart, sEnd.coerceAtMost(syls.size)), chars[cIdx])
            }
        } else {
            // 字符数 > 音节数：每个音节覆盖若干字符
            syls.indices.map { sIdx ->
                val cStart = (sIdx * chars.size) / syls.size
                val cEnd = if (sIdx == syls.lastIndex) chars.size else ((sIdx + 1) * chars.size) / syls.size
                val slice = if (cEnd > cStart) chars.subList(cStart, cEnd).joinToString("") else ""
                MatchedGroup(listOf(syls[sIdx]), slice)
            }
        }
    }

    /**
     * 核心日语前瞻自动配对算法（移植自 `KaraokeMatcher::AutoMatchJapanese`）：
     * - 保留纯停顿空音节（如 `{\k50}` 前奏空白）不吞并文字；
     * - 当前音节可直接与目标假名/字面量前缀匹配时，1:1 生成分组并附带紧随标点/空格；
     * - 遇到汉字时向前扫描最多 [KANJI_LOOKAHEAD] 个字符寻找下一个假名锚点，同时在源音节流中寻找匹配的罗马音锚点
     *   （若后续相邻假名亦能连续验证则优先选中），将锚点前的音节切片插值分配给前置汉字串。
     */
    fun autoMatchJapanese(
        sourceSyllables: List<KaraokeSyllables.Syllable>,
        destination: String,
    ): List<MatchedGroup> {
        val syls = sourceSyllables.filterNot { it.centiseconds == 0L && it.strippedText.isEmpty() }
        if (syls.isEmpty()) return emptyList()
        if (destination.isEmpty()) return syls.map { MatchedGroup(listOf(it), "") }

        val groups = ArrayList<MatchedGroup>(syls.size)
        var sIdx = 0
        var dPos = 0

        fun consumeLeadingPunctuation(): String {
            val start = dPos
            while (dPos < destination.length && destination[dPos] in LEADING_PUNCTUATION) {
                dPos++
            }
            return destination.substring(start, dPos)
        }

        fun consumeTrailingPunctuationIfUnmatched(nextSrcIndex: Int): String {
            val start = dPos
            while (dPos < destination.length && destination[dPos] in TRAILING_PUNCTUATION) {
                // 若下一个源音节本身就是该标点或空白音节，则留给下一个音节匹配
                val nextSylText = syls.getOrNull(nextSrcIndex)?.strippedText
                if (nextSylText != null && nextSylText.isNotEmpty() && nextSylText.trim().isEmpty() && destination[dPos].isWhitespace()) {
                    break
                }
                if (nextSylText != null && nextSylText.trim() == destination[dPos].toString()) {
                    break
                }
                dPos++
            }
            return destination.substring(start, dPos)
        }

        while (sIdx < syls.size && dPos < destination.length) {
            val curSyl = syls[sIdx]
            val rawSylText = curSyl.strippedText

            // 1. 空文本停顿音节（如 {\k30}）原样保留为空音节，不消耗目标汉字
            if (rawSylText.isEmpty()) {
                groups += MatchedGroup(listOf(curSyl), "")
                sIdx++
                continue
            }
            // 纯空格音节对应目标空白
            if (rawSylText.isBlank()) {
                val wsStart = dPos
                while (dPos < destination.length && destination[dPos].isWhitespace()) dPos++
                val ws = if (dPos > wsStart) destination.substring(wsStart, dPos) else " "
                groups += MatchedGroup(listOf(curSyl), ws)
                sIdx++
                continue
            }

            val leadingPunct = consumeLeadingPunctuation()
            if (dPos >= destination.length) {
                groups += MatchedGroup(syls.subList(sIdx, syls.size), leadingPunct)
                sIdx = syls.size
                break
            }

            // 2. 尝试当前位置直接假名 / 字面量匹配
            val directLen = KanaTable.matchesRomajiPrefix(rawSylText, destination, dPos)
            if (directLen > 0) {
                val matchedBody = destination.substring(dPos, dPos + directLen)
                dPos += directLen
                val trailingPunct = consumeTrailingPunctuationIfUnmatched(sIdx + 1)
                groups += MatchedGroup(listOf(curSyl), leadingPunct + matchedBody + trailingPunct)
                sIdx++
                continue
            }

            // 3. 当前字符为汉字（或未直接命中）：前瞻搜索下一个假名/字面量锚点
            var foundDstAnchor = -1
            var foundSrcAnchor = -1
            val maxDstOffset = minOf(destination.length - 1, dPos + KANJI_LOOKAHEAD)

            var probeDst = dPos + 1
            while (probeDst <= maxDstOffset) {
                val ch = destination[probeDst]
                // 跳过前置汉字，仅在假名或非汉字处尝试锚定
                if (!KanaTable.isKanji(ch) && ch !in TRAILING_PUNCTUATION && ch !in LEADING_PUNCTUATION) {
                    val kanjiCount = probeDst - dPos
                    val minSrc = sIdx + 1
                    val maxSrc = minOf(syls.lastIndex, sIdx + kanjiCount * SYLLABLES_PER_KANJI)
                    var bestCandidate = -1
                    for (probeSrc in minSrc..maxSrc) {
                        val anchorLen = KanaTable.matchesRomajiPrefix(syls[probeSrc].strippedText, destination, probeDst)
                        if (anchorLen > 0) {
                            // 若后续还有假名，优先选择后续音节也能连续命中的锚点（消除送り仮名重名歧义）
                            val nextDst = probeDst + anchorLen
                            val nextSrc = probeSrc + 1
                            val nextAlsoKana = nextDst < destination.length && KanaTable.isKana(destination[nextDst])
                            if (!nextAlsoKana || nextSrc >= syls.size ||
                                KanaTable.matchesRomajiPrefix(syls[nextSrc].strippedText, destination, nextDst) > 0
                            ) {
                                bestCandidate = probeSrc
                                break
                            }
                            if (bestCandidate < 0) bestCandidate = probeSrc
                        }
                    }
                    if (bestCandidate >= 0) {
                        foundDstAnchor = probeDst
                        foundSrcAnchor = bestCandidate
                        break
                    }
                }
                probeDst++
            }

            if (foundDstAnchor > dPos && foundSrcAnchor > sIdx) {
                val kanjiSpan = leadingPunct + destination.substring(dPos, foundDstAnchor)
                val kanjiSyls = syls.subList(sIdx, foundSrcAnchor)
                val interpolated = interpolateSpan(kanjiSyls, kanjiSpan).toMutableList()
                dPos = foundDstAnchor
                sIdx = foundSrcAnchor
                // 若汉字与锚点假名之间夹了标点则吸附到汉字组末尾
                if (interpolated.isNotEmpty()) {
                    val punct = consumeTrailingPunctuationIfUnmatched(sIdx)
                    if (punct.isNotEmpty()) {
                        val last = interpolated.removeAt(interpolated.lastIndex)
                        interpolated += last.copy(destinationText = last.destinationText + punct)
                    }
                }
                groups += interpolated
                continue
            }

            // 4. 整段尾部均无假名锚点（如纯汉字词 "東京" 或中英文译文）：将剩余音节与剩余文字整体均匀插值
            val remSpan = leadingPunct + destination.substring(dPos)
            val remSyls = syls.subList(sIdx, syls.size)
            groups += interpolateSpan(remSyls, remSpan)
            sIdx = syls.size
            dPos = destination.length
        }

        // 处理残余目标字符或残余音节
        if (dPos < destination.length) {
            val tail = destination.substring(dPos)
            if (groups.isNotEmpty()) {
                val last = groups.removeAt(groups.lastIndex)
                groups += last.copy(destinationText = last.destinationText + tail)
            } else {
                groups += MatchedGroup(emptyList(), tail)
            }
        }
        while (sIdx < syls.size) {
            groups += MatchedGroup(listOf(syls[sIdx]), "")
            sIdx++
        }

        return groups
    }
}
