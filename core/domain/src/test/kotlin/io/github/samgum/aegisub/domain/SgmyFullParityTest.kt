package io.github.samgum.aegisub.domain

import io.github.samgum.aegisub.domain.collab.CollabFieldMask
import io.github.samgum.aegisub.domain.collab.CollabOp
import io.github.samgum.aegisub.domain.collab.CollabTarget
import io.github.samgum.aegisub.domain.collab.applyCollabOpsToEvents
import io.github.samgum.aegisub.domain.collab.diffEvents
import io.github.samgum.aegisub.domain.collab.merge3WayLine
import io.github.samgum.aegisub.domain.collab.parseCollabTarget
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.sgmy.AssTagProtector
import io.github.samgum.aegisub.domain.sgmy.ChineseConverter
import io.github.samgum.aegisub.domain.sgmy.FuriganaAnnotator
import io.github.samgum.aegisub.domain.sgmy.LrcTtmlWorkbench
import io.github.samgum.aegisub.domain.sgmy.LyricScrollGenerator
import io.github.samgum.aegisub.domain.sgmy.PairedPunctuationChecker
import io.github.samgum.aegisub.domain.sgmy.StitchTimings
import io.github.samgum.aegisub.domain.sgmy.SubtitleTextCleaner
import io.github.samgum.aegisub.domain.time.SubTime
import io.github.samgum.aegisub.domain.undo.SnapshotUndoStack
import kotlinx.collections.immutable.persistentListOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SgmyFullParityTest {

    @Test
    fun chineseConverter_trieDisambiguatesPolysemousPhrases_and_supportsRegionalVariants() {
        val polysemous = "皇后以后理发发财，干净干部不干涉，心脏肮脏，北斗战斗，轻松松树，宿舍舍弃，冲突冲洗，收获获得，朴素朴槿惠，困难犯困"
        val trad = ChineseConverter.convertText(polysemous, ChineseConverter.Variant.S2T)
        assertEquals(
            "皇后以後理髮發財，乾淨幹部不干涉，心臟骯髒，北斗戰鬥，輕鬆松樹，宿舍捨棄，衝突沖洗，收穫獲得，樸素朴槿惠，困難犯睏",
            trad,
        )

        val simpRoundTrip = ChineseConverter.convertText(trad, ChineseConverter.Variant.T2S)
        assertEquals(polysemous, simpRoundTrip)

        val itLine = "{\\b1}这个软件的视频和音频默认质量很高，保存在内存、剪贴板和文件里{\\b0}"
        val twRes = ChineseConverter.apply(
            listOf(AssEvent(id = 1, text = itLine)),
            ChineseConverter.Config(variant = ChineseConverter.Variant.S2TWP),
        )
        assertEquals(
            "{\\b1}這個軟體的影片和音訊預設品質很高，保存在記憶體、剪貼簿和檔案裡{\\b0}",
            twRes.events[0].text,
        )

        val backToSimp = ChineseConverter.apply(
            twRes.events,
            ChineseConverter.Config(variant = ChineseConverter.Variant.TW2SP),
        )
        assertEquals(itLine, backToSimp.events[0].text)

        val hkText = ChineseConverter.convertText("出租车里的网络视频质量", ChineseConverter.Variant.S2HK)
        assertEquals("的士裏的網絡影片質素", hkText)
        assertEquals("出租车里的网络视频质量", ChineseConverter.convertText(hkText, ChineseConverter.Variant.HK2S))
    }

    @Test
    fun subtitleTextCleaner_removesChinesePeriodBeforeClosingQuotesBracketsAndEscapes() {
        val events = listOf(
            AssEvent(id = 1, text = "他说“你好。”然后问「真的吗。」（是的。）下一句。\\N末尾。"),
            AssEvent(id = 2, text = "“跨标签句号。{\\i0}”继续"),
        )
        val res = SubtitleTextCleaner.apply(
            events,
            SubtitleTextCleaner.Config(
                replaceChineseCommas = true,
                cleanChinesePeriods = true,
                replaceSmartQuotes = false,
            ),
        )
        assertEquals("他说“你好”然后问「真的吗」（是的）下一句\\N末尾", res.events[0].text)
        assertEquals("“跨标签句号{\\i0}”继续", res.events[1].text)
        assertEquals(6, res.stats.periodsRemoved)
        assertEquals(0, res.stats.periodsSpaced)
    }

    @Test
    fun pairedPunctuationChecker_treatsTypographicApostropheBetweenLettersAsContraction() {
        val okReport = PairedPunctuationChecker.check(
            listOf(
                AssEvent(id = 1, text = "Don’t worry, I’m sure it’s fine."),
                AssEvent(id = 2, text = "‘正常单引号对话’与“双引号”"),
            ),
        )
        assertTrue(okReport.ok)

        val badReport = PairedPunctuationChecker.check(
            listOf(AssEvent(id = 3, text = "句末多余右单引号hello’")),
        )
        assertFalse(badReport.ok)
        assertEquals(1, badReport.issues.size)
    }

    @Test
    fun furiganaAnnotator_supportsSubCompounds_bothOverrideSyntaxes_extB_and_multiLineAlignment() {
        // 1. Sub-compound longest-prefix matching: 東京大学 -> 東京 + 大学
        val compoundScript = AssScript.default().withEvents(
            persistentListOf(
                AssEvent(id = 1, text = "東京大学と東京\\N大阪の海"),
            ),
        )
        val readings = """
            東京=とうきょう
            大学=だいがく
            大阪=おおさか
            1#2 東京=とうきょうと
        """.trimIndent()

        val applied = FuriganaAnnotator.apply(
            compoundScript,
            readings,
            FuriganaAnnotator.Config(position = FuriganaAnnotator.Position.ABOVE),
        )
        assertEquals(1, applied.annotatedLines)
        val annotatedText = applied.events[0].text
        assertTrue(annotatedText.contains("とうきょうだいがく"))
        assertTrue(annotatedText.contains("とうきょうと"))
        assertTrue(annotatedText.contains("おおさか"))
        // 两个 \N 逻辑行各自配对注音行 -> 共 4 个 \N 段
        assertEquals(4, annotatedText.split("\\N").size)

        // 幂等剥离还原多行原文
        val (restoredBase, strippedFlag) = FuriganaAnnotator.stripExistingFurigana(annotatedText)
        assertTrue(strippedFlag)
        assertEquals("東京大学と東京\\N大阪の海", restoredBase)

        // 2. Legacy {sgmy-furigana} 标记同样可剥离
        val (legacyRestored, legacyFlag) = FuriganaAnnotator.stripExistingFurigana("{sgmy-furigana}{\\fs24}かな\\N{\\r}漢字")
        assertTrue(legacyFlag)
        assertEquals("漢字", legacyRestored)

        // 3. CJK Extension B 补充平面汉字 (U+2000B 𠀋) 识别与模板头参数化
        val extBChar = String(Character.toChars(0x2000B))
        assertTrue(FuriganaAnnotator.isKanji(0x2000B))
        assertEquals(listOf(extBChar), FuriganaAnnotator.collectKanjiOccurrences("a${extBChar}b"))
        val tpl = FuriganaAnnotator.buildReadingTemplate(
            events = listOf(AssEvent(id = 1, text = "東京")),
            sectionComment = "# --- Custom Header ---",
        )
        assertTrue(tpl.contains("# --- Custom Header ---"))
    }

    @Test
    fun lyricScroll_and_stitchTimings_supportStyleSelectorsMotionCleanAndVfrFrames() {
        val script = AssScript.default().withEvents(
            persistentListOf(
                AssEvent(id = 1, start = SubTime.ofMillis(1_000), end = SubTime.ofMillis(3_000), style = "JP", text = "{\\pos(100,200)\\b1}君の名は{\\b0}"),
                AssEvent(id = 2, start = SubTime.ofMillis(1_020), end = SubTime.ofMillis(3_000), style = "CN", text = "你的名字"),
                AssEvent(id = 3, start = SubTime.ofMillis(3_000), end = SubTime.ofMillis(5_000), style = "Other", text = "无关注释行"),
            ),
        )
        val scrollRes = LyricScrollGenerator.generate(
            script,
            LyricScrollGenerator.Settings(
                languageMode = LyricScrollGenerator.LanguageMode.BILINGUAL,
                primaryStyle = "JP",
                secondaryStyle = "CN",
                stripTags = false,
                cleanMotionConflicts = true,
                wrapAfter = 12,
                animate = false,
            ),
        )
        assertEquals(1, scrollRes.sourceRowCount)
        val generatedLine = scrollRes.script.events.first { it.effect == LyricScrollGenerator.EFFECT_GENERATED }
        assertFalse(generatedLine.text.contains("\\pos(100,200)"))
        assertTrue(generatedLine.text.contains("{\\b1}君の名は"))
        assertTrue(generatedLine.text.contains("你的名字"))

        // VFR 帧时间表缝合测试（prev.end=1010 落在第 5 帧 1000ms 与第 6 帧 1042ms 之间 -> 下一行精确吸附到第 6 帧 1042ms）
        val vfrTimecodes = listOf(0L, 42L, 83L, 125L, 500L, 1000L, 1042L, 1090L, 1150L, 2000L)
        val stitchEvents = listOf(
            AssEvent(id = 1, start = SubTime.ofMillis(0), end = SubTime.ofMillis(1010), text = "A"),
            AssEvent(id = 2, start = SubTime.ofMillis(1090), end = SubTime.ofMillis(2000), text = "B"),
        )
        val stitched = StitchTimings.apply(
            stitchEvents,
            StitchTimings.Config(
                anchor = StitchTimings.Anchor.PREVIOUS_LINE_END,
                unitMode = StitchTimings.UnitMode.FRAMES,
                maxGapMs = 200L,
                timecodesMs = vfrTimecodes,
            ),
        )
        assertEquals(1, stitched.changedCount)
        assertEquals(1042L, stitched.events[1].start.millis)
    }

    @Test
    fun lrcTtmlWorkbench_coversAllSixOperations() {
        // 1. scanTimingIssues & repairTimestampSyntax
        val brokenLrc = """
            [ti:Test Song]
            【00:10.00】第一句
            [00.20.50]第二句
            [00:20.50]重复时间戳
            [00:15.00]倒退时间戳
        """.trimIndent()
        val rawIssues = LrcTtmlWorkbench.scanTimingIssues(brokenLrc)
        assertTrue(rawIssues.any { it.kind == LrcTtmlWorkbench.TimingIssueKind.MALFORMED_SYNTAX })

        val repaired = LrcTtmlWorkbench.repairTimestampSyntax(brokenLrc)
        assertTrue(repaired.contains("[00:10.00]第一句"))
        assertTrue(repaired.contains("[00:20.50]第二句"))

        val postRepairIssues = LrcTtmlWorkbench.scanTimingIssues(repaired)
        assertTrue(postRepairIssues.any { it.kind == LrcTtmlWorkbench.TimingIssueKind.DUPLICATE_TIMESTAMP })
        assertTrue(postRepairIssues.any { it.kind == LrcTtmlWorkbench.TimingIssueKind.TIMESTAMP_REGRESSION })

        val eventIssues = LrcTtmlWorkbench.scanTimingIssues(
            listOf(
                AssEvent(id = 1, start = SubTime.ofMillis(2_000), end = SubTime.ofMillis(2_000), text = "零时长"),
                AssEvent(id = 2, start = SubTime.ofMillis(1_500), end = SubTime.ofMillis(3_000), text = "倒退"),
            ),
        )
        assertEquals(2, eventIssues.size)

        // 2. applyUntimedTranslation (skipping credits & section headers)
        val baseLyrics = listOf(
            AssEvent(id = 1, start = SubTime.ofMillis(0), end = SubTime.ofMillis(1_000), text = "作词: 方文山"),
            AssEvent(id = 2, start = SubTime.ofMillis(1_000), end = SubTime.ofMillis(2_000), text = "[Verse 1]"),
            AssEvent(id = 3, start = SubTime.ofMillis(2_000), end = SubTime.ofMillis(4_000), text = "Hello world"),
            AssEvent(id = 4, start = SubTime.ofMillis(4_000), end = SubTime.ofMillis(6_000), text = "Sing along"),
        )
        val untimedTrans = """
            Lyrics by: Someone
            【副歌】
            你好世界
            一起歌唱
        """.trimIndent()
        val mergedBottom = LrcTtmlWorkbench.applyUntimedTranslation(
            baseLyrics,
            untimedTrans,
            LrcTtmlWorkbench.TranslationMergeMode.BILINGUAL_BOTTOM,
        )
        assertEquals("作词: 方文山", mergedBottom[0].text)
        assertEquals("[Verse 1]", mergedBottom[1].text)
        assertEquals("Hello world\\N你好世界", mergedBottom[2].text)
        assertEquals("Sing along\\N一起歌唱", mergedBottom[3].text)

        val dualTrack = LrcTtmlWorkbench.applyUntimedTranslation(
            baseLyrics.drop(2),
            "你好世界\n一起歌唱",
            LrcTtmlWorkbench.TranslationMergeMode.SAME_TIMESTAMP_DUAL_ROW,
        )
        assertEquals(4, dualTrack.size)
        assertEquals(dualTrack[0].start, dualTrack[1].start)
        assertEquals("你好世界", dualTrack[1].text)

        // 3. splitBilingualLines
        val split = LrcTtmlWorkbench.splitBilingualLines(mergedBottom.drop(2), "\\N")
        assertEquals(4, split.size)
        assertEquals("Hello world", split[0].text)
        assertEquals("你好世界", split[1].text)

        // 4. linearTransformTimes
        val transformed = LrcTtmlWorkbench.linearTransformTimes(
            events = listOf(
                AssEvent(id = 1, start = SubTime.ofMillis(1_000), end = SubTime.ofMillis(2_000), text = "Before threshold"),
                AssEvent(id = 2, start = SubTime.ofMillis(10_000), end = SubTime.ofMillis(12_000), text = "Drifted"),
            ),
            scaleFactor = 1.05,
            offsetMs = -200L,
            fromMs = 5_000L,
        )
        assertEquals(1_000L, transformed[0].start.millis)
        assertEquals(10_300L, transformed[1].start.millis)
        assertEquals(12_400L, transformed[1].end.millis)

        // 5. wordLevelToLineLevel
        val karaLine = AssEvent(id = 1, text = "{\\pos(960,1000)\\kf30}君{\\kf45}の{\\k20}名{\\ko50}は{\\K40}！")
        val lineTimed = LrcTtmlWorkbench.wordLevelToLineLevel(listOf(karaLine))
        assertEquals("{\\pos(960,1000)}君の名は！", lineTimed[0].text)

        // 6. cleanLyricsText
        val dirtyLyrics = "[Song Lyrics]\n作词：测试\n\n[Chorus]\n真正的歌词第一行\n【间奏】\n真正的歌词第二行\n"
        val cleanedLyrics = LrcTtmlWorkbench.cleanLyricsText(dirtyLyrics)
        assertEquals("真正的歌词第一行\n真正的歌词第二行", cleanedLyrics)
    }

    @Test
    fun assTagProtector_protectsAndRestoresTagsDeterministically() {
        val original = "{\\pos(960,1020)\\fad(120,150)}Hello\\h{\\c&H00FFFF&}World{\\r}\\NSecond line"
        val protectedLine = AssTagProtector.protect(original)
        assertEquals("⟦0⟧Hello⟦1⟧⟦2⟧World⟦3⟧⟦4⟧Second line", protectedLine.maskedText)
        assertEquals(5, protectedLine.placeholders.size)

        // 正常带占位符返回
        val normalAi = "⟦0⟧你好⟦1⟧⟦2⟧世界⟦3⟧⟦4⟧第二行"
        assertEquals(
            "{\\pos(960,1020)\\fad(120,150)}你好\\h{\\c&H00FFFF&}世界{\\r}\\N第二行",
            AssTagProtector.restore(normalAi, protectedLine),
        )

        // 弱模型输出含 <think> 思考块 + Markdown 围栏，且漏掉了行首 ⟦0⟧ 定位标签
        val noisyAi = """
            <think>
            Let me translate this line carefully...
            </think>
            ```text
            你好⟦1⟧⟦2⟧世界⟦3⟧⟦4⟧第二行
            ```
        """.trimIndent()
        assertEquals(
            "{\\pos(960,1020)\\fad(120,150)}你好\\h{\\c&H00FFFF&}世界{\\r}\\N第二行",
            AssTagProtector.restore(noisyAi, protectedLine),
        )
    }

    @Test
    fun collabModels_threeWayMerge_diffEvents_and_parseTarget() {
        val base = AssEvent(
            id = 10,
            start = SubTime.ofMillis(1_000),
            end = SubTime.ofMillis(3_000),
            style = "Default",
            text = "Original line",
        )
        // 打轴员平移了起止时间
        val localTimed = base.copy(start = SubTime.ofMillis(1_250), end = SubTime.ofMillis(3_400))
        // 翻译修改了字幕正文与说话人
        val remoteTranslated = base.copy(actor = "Alice", text = "翻译后的台词")

        val mergedRes = merge3WayLine(base, localTimed, remoteTranslated)
        assertFalse(mergedRes.hasConflict)
        assertTrue(mergedRes.autoMerged)
        assertEquals(1_250L, mergedRes.merged.start.millis)
        assertEquals(3_400L, mergedRes.merged.end.millis)
        assertEquals("Alice", mergedRes.merged.actor)
        assertEquals("翻译后的台词", mergedRes.merged.text)

        // 双方同时修改了同一字段为不同内容 -> 精确标记冲突位
        val conflictRes = merge3WayLine(base, base.copy(text = "本地译文"), base.copy(text = "远端译文"))
        assertTrue(conflictRes.hasConflict)
        assertEquals(CollabFieldMask.TEXT, conflictRes.conflictMask)
        assertEquals("远端译文", conflictRes.merged.text)

        // diffEvents & applyCollabOpsToEvents 往返一致性（含修改、删除、插入、重排）
        val oldList = listOf(
            AssEvent(id = 1, row = 0, text = "Line 1"),
            AssEvent(id = 2, row = 1, text = "Line 2"),
            AssEvent(id = 3, row = 2, text = "Line 3"),
        )
        val newList = listOf(
            AssEvent(id = 3, row = 0, text = "Line 3 moved"),
            AssEvent(id = 1, row = 1, text = "Line 1"),
            AssEvent(id = 4, row = 2, text = "Line 4 inserted"),
        )
        val ops = diffEvents(oldList, newList)
        assertTrue(ops.any { it is CollabOp.LineDelete && it.eventId == 2L })
        assertTrue(ops.any { it is CollabOp.LineInsert && it.event.id == 4L })
        val applied = applyCollabOpsToEvents(oldList, ops)
        assertEquals(newList, applied)

        // parseCollabTarget 多格式解析
        val wsTarget = parseCollabTarget("wss://collab.example.com:8443/ws?room=k7m9p2x4")
        assertTrue(wsTarget.isValid)
        assertTrue(wsTarget.secure)
        assertEquals("K7M9-P2X4", wsTarget.roomCode)

        val syncUriTarget = parseCollabTarget("aegisub-sync://v1/join?relay=https%3A%2F%2Fsync.example.org&room=ABCD1234#k=secretkey")
        assertEquals(CollabTarget.Mode.RELAY_JOIN, syncUriTarget.mode)
        assertEquals("ABCD-1234", syncUriTarget.roomCode)
        assertEquals("secretkey", syncUriTarget.keyFragment)
        assertTrue(syncUriTarget.wsUrl.startsWith("wss://sync.example.org"))

        val lanTarget = parseCollabTarget("192.168.1.88:36921")
        assertEquals(CollabTarget.Mode.DIRECT_WS, lanTarget.mode)
        assertEquals("192.168.1.88", lanTarget.host)
        assertEquals(36921, lanTarget.port)

        val roomOnly = parseCollabTarget("k7m9-p2x4")
        assertEquals(CollabTarget.Mode.ROOM_CODE, roomOnly.mode)
        assertEquals("K7M9-P2X4", roomOnly.roomCode)
    }

    @Test
    fun snapshotUndoStack_tracksUndoAndRedoDescriptionsAcrossLifecycle() {
        val stack = SnapshotUndoStack("init", limit = 2)
        assertNull(stack.undoDescription)
        assertNull(stack.redoDescription)

        stack.commit("v1", "edit line 1")
        assertEquals("edit line 1", stack.undoDescription)
        assertNull(stack.redoDescription)

        stack.amend("v1-amended")
        assertEquals("v1-amended", stack.current)
        assertEquals("edit line 1", stack.undoDescription)

        stack.commit("v2", "shift times")
        assertEquals("shift times", stack.undoDescription)

        assertEquals("v1-amended", stack.undo())
        assertEquals("edit line 1", stack.undoDescription)
        assertEquals("shift times", stack.redoDescription)

        assertEquals("init", stack.undo())
        assertNull(stack.undoDescription)
        assertEquals("edit line 1", stack.redoDescription)

        assertEquals("v1-amended", stack.redo())
        assertEquals("edit line 1", stack.undoDescription)
        assertEquals("shift times", stack.redoDescription)

        // 环形容量驱逐后，抵达栈底时 undoDescription 准确归零为 null
        stack.commit("v3", "step 3")
        stack.commit("v4", "step 4")
        assertEquals("step 4", stack.undoDescription)
        stack.undo()
        assertEquals("step 3", stack.undoDescription)
        stack.undo()
        assertFalse(stack.canUndo)
        assertNull(stack.undoDescription)
        assertEquals("step 3", stack.redoDescription)
    }
}
