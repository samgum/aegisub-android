package io.github.samgum.aegisub.domain

import io.github.samgum.aegisub.domain.automation.lua.LuaAutomation
import io.github.samgum.aegisub.domain.edit.FramerateConverter
import io.github.samgum.aegisub.domain.edit.ResolutionResampler
import io.github.samgum.aegisub.domain.edit.TimePostProcess
import io.github.samgum.aegisub.domain.edit.VisualTags
import io.github.samgum.aegisub.domain.format.AssFormat
import io.github.samgum.aegisub.domain.format.EncoreFormat
import io.github.samgum.aegisub.domain.format.FormatRegistry
import io.github.samgum.aegisub.domain.format.LrcFormat
import io.github.samgum.aegisub.domain.format.MicroDvdFormat
import io.github.samgum.aegisub.domain.format.SrtFormat
import io.github.samgum.aegisub.domain.format.TranStationFormat
import io.github.samgum.aegisub.domain.format.VttFormat
import io.github.samgum.aegisub.domain.format.mkv.MatroskaDemuxer
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssOverrideTag
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.DialogueBlock
import io.github.samgum.aegisub.domain.model.Margins
import io.github.samgum.aegisub.domain.parse.DialogueTokenType
import io.github.samgum.aegisub.domain.parse.DialogueTokenizer
import io.github.samgum.aegisub.domain.sgmy.PairedPunctuationChecker
import io.github.samgum.aegisub.domain.time.LrcTimeFormat
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale

class CoreDomainBugFixTest {

    // ---- AssFormat: uppercase [EVENTS] after [Fonts] ----

    @Test fun ass_format_recognizes_uppercase_events_header_after_fonts() {
        val ass = """
            [Script Info]
            ScriptType: v4.00+

            [Fonts]
            fontname: test.ttf
            !@#${'$'}%^&*()_+1234567890
            [EVENTS]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Hello after fonts
        """.trimIndent()
        val script = AssFormat.read(ass)
        assertEquals(1, script.attachments.size)
        assertEquals(1, script.events.size)
        assertEquals("Hello after fonts", script.events.first().text)
    }

    // ---- VttFormat & SrtFormat: UTF-8 BOM handling ----

    @Test fun bom_prefixed_vtt_is_detected_as_vtt_not_srt() {
        val vtt = "\uFEFFWEBVTT\n\n00:00:01.000 --> 00:00:03.000\nHello BOM VTT\n"
        assertTrue(VttFormat.canRead(vtt))
        assertFalse(SrtFormat.canRead(vtt))
        assertEquals("vtt", FormatRegistry.detect(vtt)?.name)
    }

    // ---- DialogueBlock: comment, \1c..\4a, \t(...), \p drawing ----

    @Test fun dialogue_block_preserves_plain_comment_without_backslash() {
        val blocks = DialogueBlock.parse("{translator note}Hello")
        assertEquals(2, blocks.size)
        assertEquals(DialogueBlock.Comment("translator note"), blocks[0])
        assertEquals(DialogueBlock.Plain("Hello"), blocks[1])
        assertEquals("{translator note}Hello", DialogueBlock.toText(blocks))
    }

    @Test fun dialogue_block_parses_indexed_color_alpha_and_transform_parens() {
        val src = "{\\1c&H00FF00&\\4a&H80&\\t(0,500,\\fscx120\\1a&HFF&)\\b1}Hi"
        val blocks = DialogueBlock.parse(src)
        val ov = blocks[0] as DialogueBlock.Override
        assertEquals(
            listOf(
                AssOverrideTag("1c", "&H00FF00&"),
                AssOverrideTag("4a", "&H80&"),
                AssOverrideTag("t", "(0,500,\\fscx120\\1a&HFF&)"),
                AssOverrideTag("b", "1"),
            ),
            ov.tags,
        )
        assertEquals(src, DialogueBlock.toText(blocks))
    }

    @Test fun dialogue_block_tracks_drawing_mode_and_excludes_from_stripped_text() {
        val src = "{\\p1}m 0 0 l 100 0 100 100{\\p0}Visible"
        val blocks = DialogueBlock.parse(src)
        assertEquals(4, blocks.size)
        assertEquals(DialogueBlock.Drawing("m 0 0 l 100 0 100 100", 1), blocks[1])
        assertEquals(DialogueBlock.Plain("Visible"), blocks[3])
        assertEquals(src, DialogueBlock.toText(blocks))
        assertEquals("Visible", AssEvent(text = src).strippedText)
    }

    // ---- ResolutionResampler: \fscy untouched, \fscx scaled only by sx/sy ----

    @Test fun resampler_does_not_double_scale_fscx_fscy() {
        // Same aspect ratio 1280x720 -> 1920x1080 (sx=1.5, sy=1.5, sx/sy=1.0)
        val sameAr = ResolutionResampler.scaleInlineTags("{\\fs40\\fscx100\\fscy100}Hi", 1.5, 1.5, true, true)
        assertEquals("{\\fs60\\fscx100\\fscy100}Hi", sameAr)

        // Different aspect ratio: sx=2.0, sy=1.0 -> fs stays 40, fscx scales by 2.0, fscy stays 100
        val diffAr = ResolutionResampler.scaleInlineTags("{\\fs40\\fscx100\\fscy100}Hi", 2.0, 1.0, true, true)
        assertEquals("{\\fs40\\fscx200\\fscy100}Hi", diffAr)
    }

    // ---- VisualTags: locale-independent \blur ----

    @Test fun visual_tags_set_blur_uses_us_decimal_dot() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("{\\blur1.5}Hello", VisualTags.setBlur("Hello", 1.5))
        } finally {
            Locale.setDefault(prev)
        }
    }

    // ---- TimePostProcess: 0ms gap resolves overlaps ----

    @Test fun time_post_process_zero_gap_resolves_overlaps() {
        val events = listOf(
            AssEvent(id = 1, start = SubTime.ofMillis(1000), end = SubTime.ofMillis(3000)),
            AssEvent(id = 2, start = SubTime.ofMillis(2500), end = SubTime.ofMillis(4000)),
        )
        val res = TimePostProcess.applyGap(events, gapMs = 0L)
        assertEquals(2500L, res[0].end.millis)
        assertEquals(4000L, res[1].end.millis)
    }

    // ---- FramerateConverter: safe \fade / \move parsing ----

    @Test fun framerate_converter_handles_float_and_malformed_fade_move_args() {
        val events = listOf(
            AssEvent(
                id = 1,
                start = SubTime.ofMillis(0),
                end = SubTime.ofMillis(2000),
                text = "{\\move(0,0,100,100,100.6,500.4)\\fade(255,0,255,0,100.2,900.8,1000)}Ok",
            ),
            AssEvent(
                id = 2,
                start = SubTime.ofMillis(0),
                end = SubTime.ofMillis(2000),
                text = "{\\move(0,0,100,100,bad,500)\\fade(255,0,255,0,oops,900,1000)}Bad",
            ),
        )
        val res = FramerateConverter.rescale(events, 24.0, 25.0)
        assertTrue(res[0].text.contains("\\move(0,0,100,100,"))
        assertTrue(res[0].text.contains("\\fade(255,0,255,"))
        assertEquals(events[1].text, res[1].text)
    }

    // ---- SubTime.parseLrc: 1-digit and 4+-digit fractional seconds ----

    @Test fun subtime_parse_lrc_handles_one_and_four_digit_fractions() {
        assertEquals(1_500_000L, SubTime.parseLrc("[00:01.5]").micros)
        assertEquals(1_123_400L, SubTime.parseLrc("[00:01.1234]").micros)
        assertEquals(1_250_000L, SubTime.parseLrc("[00:01.25]").micros)
        assertEquals(1_255_000L, SubTime.parseLrc("[00:01.255]").micros)
    }

    // ---- LuaAutomation: parse_karaoke_data & subs.insert ----

    @Test fun lua_parse_karaoke_data_does_not_duplicate_k_tag_in_previous_syllable() {
        val src = """
            aegisub.register_macro("K", "", function(subs)
              local line = subs[#subs]
              local kara = aegisub.parse_karaoke_data(line)
              assert(kara[0].text == "", "syl 0 text was: " .. kara[0].text)
              assert(kara[1].text == "{\\k50}Ka", "syl 1 text was: " .. kara[1].text)
              assert(kara[2].text == "{\\k40}ra", "syl 2 text was: " .. kara[2].text)
            end)
        """.trimIndent()
        val script = AssScript(
            info = persistentListOf(AssInfo("PlayResX", "640"), AssInfo("PlayResY", "480")),
            styles = persistentListOf(AssStyle()),
            events = persistentListOf(AssEvent(id = 0, text = "{\\k50}Ka{\\k40}ra")),
        )
        val r = LuaAutomation.load(src).run(0, script, emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        assertNull(r.error) { r.error }
    }

    @Test fun lua_subs_insert_clamps_pos_and_supports_varargs() {
        val src = """
            aegisub.register_macro("I", "", function(subs)
              local a = { class = "dialogue", text = "A", start_time = 0, end_time = 1000, style = "Default", actor = "", margin_l = 0, margin_r = 0, margin_v = 0, effect = "", layer = 0, comment = false }
              local b = { class = "dialogue", text = "B", start_time = 0, end_time = 1000, style = "Default", actor = "", margin_l = 0, margin_r = 0, margin_v = 0, effect = "", layer = 0, comment = false }
              subs.insert(0, a, b)
            end)
        """.trimIndent()
        val script = AssScript(
            info = persistentListOf(),
            styles = persistentListOf(),
            events = persistentListOf(AssEvent(id = 0, text = "Orig")),
        )
        val r = LuaAutomation.load(src).run(0, script, emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        assertNull(r.error) { r.error }
        assertEquals(listOf("A", "B", "Orig"), r.script.events.map { it.text })
    }

    // ---- PairedPunctuationChecker: stateless details ----

    @Test fun paired_punctuation_checker_returns_details_without_shared_state() {
        val events = listOf(
            AssEvent(id = 1, text = "（未闭合"),
            AssEvent(id = 2, text = "正常（配对）"),
            AssEvent(id = 3, text = "多余）"),
        )
        val report = PairedPunctuationChecker.check(events)
        assertEquals(3, report.checkedLines)
        assertEquals(2, report.issues.size)
        assertEquals(PairedPunctuationChecker.IssueKind.UNCLOSED, report.issues[0].details.single().kind)
        assertEquals(PairedPunctuationChecker.IssueKind.STRAY_CLOSE, report.issues[1].details.single().kind)
    }

    // ---- MatroskaDemuxer: lacing bitmask, Xiph >255, relTime scaling, overlapping BlockDuration ----

    private fun ebmlElement(id: Long, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        // Write ID bytes (1..4)
        val idBytes = mutableListOf<Byte>()
        var v = id
        do {
            idBytes.add(0, (v and 0xFF).toByte())
            v = v ushr 8
        } while (v != 0L)
        idBytes.forEach { out.write(it.toInt()) }
        // Write size as 4-byte vint (0x10_00_00_00 | size)
        val s = payload.size
        out.write(0x10 or ((s ushr 24) and 0x0F))
        out.write((s ushr 16) and 0xFF)
        out.write((s ushr 8) and 0xFF)
        out.write(s and 0xFF)
        out.write(payload)
        return out.toByteArray()
    }

    private fun uintBytes(v: Long, len: Int): ByteArray =
        ByteArray(len) { i -> ((v ushr (8 * (len - 1 - i))) and 0xFF).toByte() }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    @Test fun matroska_demuxer_xiph_lacing_reltime_scale_and_overlapping_duration() {
        // TimestampScale = 2_000_000 ns (2 ms per tick)
        val infoEl = ebmlElement(0x1549A966L, ebmlElement(0x2AD7B1L, uintBytes(2_000_000L, 4)))
        val trackEntry = ebmlElement(
            0xAEL,
            concat(
                ebmlElement(0xD7L, uintBytes(2, 1)), // trackNumber = 2
                ebmlElement(0x83L, uintBytes(0x11, 1)), // subtitle
                ebmlElement(0x86L, "S_TEXT/UTF8".toByteArray()),
            ),
        )
        val tracksEl = ebmlElement(0x1654AE6BL, trackEntry)

        // Video SimpleBlock on track 1 (should be skipped without decoding)
        val videoBlock = ebmlElement(0xA3L, byteArrayOf(0x81.toByte(), 0, 0, 0, 1, 2, 3, 4))

        // BlockGroup 1: track 2, relTime = 500 ticks (= 1000 ms), BlockDuration = 2000 ticks (= 4000 ms),
        // Xiph lacing (flags = 0x02 => (flags shr 1) and 0x03 == 1), 2 frames: first frame 260 bytes ('A'*260), second "B"
        val frame1 = "A".repeat(260).toByteArray()
        val frame2 = "B".toByteArray()
        val block1Payload = concat(
            byteArrayOf(0x82.toByte()), // track 2 vint
            uintBytes(500, 2),          // relTime = 500 ticks -> 1000ms
            byteArrayOf(0x02),          // flags: Xiph lacing (bit 1 = 1)
            byteArrayOf(0x01),          // lace count - 1 = 1 (2 frames)
            byteArrayOf(0xFF.toByte(), 0x05), // Xiph size = 255 + 5 = 260
            frame1,
            frame2,
        )
        val bg1 = ebmlElement(
            0xA0L,
            concat(
                ebmlElement(0xA1L, block1Payload),
                ebmlElement(0x9BL, uintBytes(2000, 2)), // 2000 ticks = 4000ms (overlaps cue 2 at 2000ms)
            ),
        )

        // BlockGroup 2: track 2, relTime = 1000 ticks (= 2000 ms), BlockDuration = 500 ticks (= 1000 ms)
        val block2Payload = concat(
            byteArrayOf(0x82.toByte()),
            uintBytes(1000, 2),
            byteArrayOf(0x00), // no lacing
            "Second".toByteArray(),
        )
        val bg2 = ebmlElement(
            0xA0L,
            concat(
                ebmlElement(0xA1L, block2Payload),
                ebmlElement(0x9BL, uintBytes(500, 2)),
            ),
        )

        val clusterEl = ebmlElement(
            0x1F43B675L,
            concat(
                ebmlElement(0xE7L, uintBytes(0, 1)), // cluster timestamp = 0
                videoBlock,
                bg1,
                bg2,
            ),
        )

        val mkv = concat(
            ebmlElement(0x1A45DFA3L, byteArrayOf()),
            ebmlElement(0x18538067L, concat(infoEl, tracksEl, clusterEl)),
        )

        val cues = MatroskaDemuxer.extractTrack(ByteArrayInputStream(mkv), 2)
        assertEquals(2, cues.size)
        assertEquals(1000L, cues[0].timeMs)
        assertEquals(4000L, cues[0].durationMs)
        assertEquals("A".repeat(260) + "\nB", cues[0].raw)
        assertEquals(2000L, cues[1].timeMs)
        assertEquals(1000L, cues[1].durationMs)
        assertEquals("Second", cues[1].raw)
    }

    // ---- Second-pass regression tests ----

    @Test fun lua_plain_find_brace_unicode_charwidth_and_relative_karaoke_data() {
        val src = """
            include("karaskel.lua")
            aegisub.register_macro("Check", "", function(subs)
              local f1, f2 = string.find("a}b", "}", 1, true)
              assert(f1 == 2 and f2 == 2, "plain string.find failed: " .. tostring(f1))
              local m1, m2 = ("a}b"):find("}", 1, true)
              assert(m1 == 2 and m2 == 2, "plain method :find failed: " .. tostring(m1))

              assert(aegisub.unicode.charwidth("＃a", 1) == 3, "UTF-8 3-byte charwidth")
              assert(aegisub.unicode.charwidth("＃a", 4) == 1, "ASCII charwidth at offset")
              assert(aegisub.unicode.charwidth("", 1) == 0, "empty charwidth")

              local line = subs[#subs]
              local kara = aegisub.parse_karaoke_data(line)
              assert(kara[0].start_time == 0 and kara[0].end_time == 0 and kara[0].tag == "", "syl 0")
              assert(kara[1].start_time == 0 and kara[1].end_time == 500 and kara[1].tag == "k", "syl 1")
              assert(kara[2].start_time == 500 and kara[2].end_time == 1300 and kara[2].tag == "kf", "syl 2")

              local meta, styles = karaskel.collect_head(subs, true)
              karaskel.preproc_line(subs, meta, styles, line)
              assert(line.kara.n == 1, "＃ should merge multi-highlight into syl 1, got " .. tostring(line.kara.n))
              assert(line.kara[1].duration == 1300, "merged duration")
            end)
        """.trimIndent()
        val script = AssScript(
            info = persistentListOf(AssInfo("PlayResX", "640"), AssInfo("PlayResY", "480")),
            styles = persistentListOf(AssStyle()),
            events = persistentListOf(
                AssEvent(id = 0, start = SubTime.ofMillis(2000), end = SubTime.ofMillis(4000), text = "{\\k50}歌|！うた{\\kf80}＃"),
            ),
        )
        val r = LuaAutomation.load(src).run(0, script, emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        assertNull(r.error) { r.error }
    }

    @Test fun dialogue_block_parses_fn_r_note_prefix_and_resets_drawing_on_r() {
        val raw = "{note\\fn微软雅黑\\rSign\\rnd10\\pos(10,20)}Hi"
        val blocks = DialogueBlock.parse(raw)
        val ov = blocks[0] as DialogueBlock.Override
        assertEquals("note", ov.prefix)
        assertEquals(
            listOf(
                AssOverrideTag("fn", "微软雅黑"),
                AssOverrideTag("r", "Sign"),
                AssOverrideTag("rnd", "10"),
                AssOverrideTag("pos", "(10,20)"),
            ),
            ov.tags,
        )
        assertEquals(raw, DialogueBlock.toText(blocks))

        val emptySlash = DialogueBlock.parse("{note\\}")
        assertEquals(listOf(DialogueBlock.Comment("note\\")), emptySlash)

        val resetDrawing = "{\\p1}m 0 0 l 10 10{\\rDefault}PlainAfterReset"
        val dBlocks = DialogueBlock.parse(resetDrawing)
        assertEquals(DialogueBlock.Drawing("m 0 0 l 10 10", 1), dBlocks[1])
        assertEquals(DialogueBlock.Plain("PlainAfterReset"), dBlocks[3])
        assertEquals("PlainAfterReset", AssEvent(text = resetDrawing).strippedText)
    }

    @Test fun dialogue_tokenizer_stops_unclosed_paren_at_brace_and_parses_indexed_tags() {
        val unclosed = "{\\pos(100,200}Hello"
        val toks = DialogueTokenizer.tokenize(unclosed)
        assertEquals(unclosed.length, toks.sumOf { it.length })
        assertTrue(toks.any { it.type == DialogueTokenType.OVR_END })
        assertEquals(DialogueTokenType.TEXT, toks.last().type)
        assertEquals(5, toks.last().length)

        val indexed = "{\\1c&H00FF00&\\4a&H80&}"
        val idxToks = DialogueTokenizer.tokenize(indexed)
        assertEquals(indexed.length, idxToks.sumOf { it.length })
        val tagNames = idxToks.filter { it.type == DialogueTokenType.TAG_NAME }
        assertEquals(listOf(2, 2), tagNames.map { it.length })
    }

    @Test fun matroska_demuxer_handles_scaled_overlap_unknown_size_cluster_and_bad_vint() {
        fun unknownSizeCluster(payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75))
            out.write(0xFF) // 1-byte all-ones unknown size
            out.write(payload)
            return out.toByteArray()
        }

        val infoEl = ebmlElement(0x1549A966L, ebmlElement(0x2AD7B1L, uintBytes(2_000_000L, 4)))
        val tracksEl = ebmlElement(
            0x1654AE6BL,
            ebmlElement(
                0xAEL,
                concat(
                    ebmlElement(0xD7L, uintBytes(2, 1)),
                    ebmlElement(0x83L, uintBytes(0x11, 1)),
                    ebmlElement(0x86L, "S_TEXT/UTF8".toByteArray()),
                ),
            ),
        )

        // Malformed SimpleBlock: size=4, first byte 0x02 claims 7-byte VINT (must not read past c.end)
        val badVintBlock = ebmlElement(0xA3L, byteArrayOf(0x02, 0x00, 0x00, 0x00))

        // Cue 1 at 1000ms (500 ticks), BlockDuration = 2000 ticks (= 4000ms -> ends at 5000ms).
        // Note: unscaled raw 2000 satisfies 1000 + 2000 <= 3500 (cue 2 start), so unscaled fallback would wrongly pick 2000ms!
        val bg1 = ebmlElement(
            0xA0L,
            concat(
                ebmlElement(0xA1L, concat(byteArrayOf(0x82.toByte()), uintBytes(500, 2), byteArrayOf(0), "First".toByteArray())),
                ebmlElement(0x9BL, uintBytes(2000, 2)),
            ),
        )
        // Non-target track Block inside BlockGroup (pre-filtered by track number)
        val videoBg = ebmlElement(
            0xA0L,
            ebmlElement(0xA1L, concat(byteArrayOf(0x81.toByte()), uintBytes(600, 2), byteArrayOf(0), ByteArray(64))),
        )
        val cluster1 = unknownSizeCluster(
            concat(ebmlElement(0xE7L, uintBytes(0, 1)), badVintBlock, videoBg, bg1),
        )

        // Sibling Cluster 2 starting at 1750 ticks (= 3500ms)
        val sb2 = ebmlElement(
            0xA3L,
            concat(byteArrayOf(0x82.toByte()), uintBytes(0, 2), byteArrayOf(0), "Second".toByteArray()),
        )
        val cluster2 = ebmlElement(
            0x1F43B675L,
            concat(ebmlElement(0xE7L, uintBytes(1750, 2)), sb2),
        )

        val mkv = concat(
            ebmlElement(0x1A45DFA3L, byteArrayOf()),
            ebmlElement(0x18538067L, concat(infoEl, tracksEl, cluster1, cluster2)),
        )
        val cues = MatroskaDemuxer.extractTrack(ByteArrayInputStream(mkv), 2)
        assertEquals(2, cues.size)
        assertEquals(1000L, cues[0].timeMs)
        assertEquals(4000L, cues[0].durationMs)
        assertEquals("First", cues[0].raw)
        assertEquals(3500L, cues[1].timeMs)
        assertEquals("Second", cues[1].raw)
    }

    @Test fun bom_prefixed_formats_and_compact_vtt_header_parse_first_cue() {
        val ass = "\uFEFF[Script Info]\nTitle: BOM\n[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Hi ASS"
        assertEquals("BOM", AssFormat.read(ass).getScriptInfo("Title"))
        assertEquals("Hi ASS", AssFormat.read(ass).events.single().text)

        val vttNoBlank = "\uFEFFWEBVTT - Compact\n00:00:01.000 --> 00:00:02.000\nHi VTT\n"
        val vttEv = VttFormat.read(vttNoBlank).events.single()
        assertEquals("", vttEv.actor)
        assertEquals("Hi VTT", vttEv.text)

        val srt = "\uFEFF1\n00:00:01,000 --> 00:00:02,000\nHi SRT\n"
        assertEquals("Hi SRT", SrtFormat.read(srt).events.single().text)

        val lrc = "\uFEFF[00:01.00]First LRC\n[00:02.00]Second LRC\n"
        assertTrue(LrcFormat.canRead(lrc))
        assertEquals(listOf("First LRC", "Second LRC"), LrcFormat.read(lrc).events.map { it.text })

        val sub = "\uFEFF{0}{25}First SUB\n"
        assertTrue(MicroDvdFormat.canRead(sub))
        assertEquals("First SUB", MicroDvdFormat.read(sub).events.single().text)

        val tran = "\uFEFFSUB[0 N 00:00:01:00>00:00:02:00]\nHi Tran\n\nSUB[\n"
        assertTrue(TranStationFormat.canRead(tran))
        assertEquals("Hi Tran", TranStationFormat.read(tran).events.single().text)

        val enc = "\uFEFF1 00:00:01;00 00:00:02;00 Hi Encore\n"
        assertTrue(EncoreFormat.canRead(enc))
        assertEquals("Hi Encore", EncoreFormat.read(enc).events.single().text)
    }

    @Test fun resampler_scales_style_scalex_and_nonzero_event_margins() {
        val script = AssScript(
            info = persistentListOf(AssInfo("PlayResX", "384"), AssInfo("PlayResY", "288")),
            styles = persistentListOf(AssStyle(scaleX = 100.0, scaleY = 100.0)),
            events = persistentListOf(
                AssEvent(id = 1, margins = Margins(10, 0, 20), text = "Hi"),
            ),
        )
        val res = ResolutionResampler.rescale(script, 384, 288, 1920, 1080)
        assertEquals(133.33, res.styles.single().scaleX, 1e-6)
        assertEquals(Margins(50, 0, 75), res.events.single().margins)
    }

    @Test fun subtime_uses_us_locale_digits_and_rounds_lrc_fractional_micros() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ar"))
            val t = SubTime.ofMillis(1_500)
            assertEquals("00:00:01,500", t.toSrtString())
            assertEquals("[00:01.50]", t.toLrcString(LrcTimeFormat.XX))
            assertEquals("0:00:01.50", t.toAssString(msPrecision = false))
            assertEquals("0:00:01.500", t.toAssString(msPrecision = true))
        } finally {
            Locale.setDefault(prev)
        }
        // 0.0157 * 1_000_000 == 15699.999999999998 in IEEE-754
        assertEquals(15_700L, SubTime.parseLrc("[00:00.0157]").micros)
    }
}
