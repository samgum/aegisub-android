package io.github.samgum.aegisub.domain

import io.github.samgum.aegisub.domain.automation.AutomationEngine
import io.github.samgum.aegisub.domain.automation.lua.LuaAutomation
import io.github.samgum.aegisub.domain.edit.ExportPipeline
import io.github.samgum.aegisub.domain.edit.FontsCollectorAnalyzer
import io.github.samgum.aegisub.domain.edit.FramerateConverter
import io.github.samgum.aegisub.domain.edit.KanaTable
import io.github.samgum.aegisub.domain.edit.KanjiTimer
import io.github.samgum.aegisub.domain.edit.KaraokeMatcher
import io.github.samgum.aegisub.domain.edit.PasteOverFields
import io.github.samgum.aegisub.domain.edit.ResolutionResampler
import io.github.samgum.aegisub.domain.edit.SelectLines
import io.github.samgum.aegisub.domain.edit.ShiftHistoryEntry
import io.github.samgum.aegisub.domain.edit.ShiftTarget
import io.github.samgum.aegisub.domain.edit.TimeShift
import io.github.samgum.aegisub.domain.edit.VisualTags
import io.github.samgum.aegisub.domain.edit.shiftToCurrentFrame
import io.github.samgum.aegisub.domain.edit.snapToScene
import io.github.samgum.aegisub.domain.format.AssFormat
import io.github.samgum.aegisub.domain.format.Ebu3264Format
import io.github.samgum.aegisub.domain.format.EncoreFormat
import io.github.samgum.aegisub.domain.format.FormatRegistry
import io.github.samgum.aegisub.domain.format.LrcFormat
import io.github.samgum.aegisub.domain.format.MicroDvdFormat
import io.github.samgum.aegisub.domain.format.ReadOptions
import io.github.samgum.aegisub.domain.format.SrtFormat
import io.github.samgum.aegisub.domain.format.TimedText
import io.github.samgum.aegisub.domain.format.TranStationFormat
import io.github.samgum.aegisub.domain.format.TtmlFormat
import io.github.samgum.aegisub.domain.format.TtxtFormat
import io.github.samgum.aegisub.domain.format.TxtFormat
import io.github.samgum.aegisub.domain.format.VttFormat
import io.github.samgum.aegisub.domain.format.WriteOptions
import io.github.samgum.aegisub.domain.format.mkv.MatroskaDemuxer
import io.github.samgum.aegisub.domain.format.mkv.MkvSubtitleImport
import io.github.samgum.aegisub.domain.model.AssColor
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.Margins
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.persistentListOf
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.ZipInputStream

/**
 * 桌面 Aegisub 100% 核心领域对等回归测试套件：
 * 覆盖 Automation 4 / 原版 `kara-templater.lua`、ASS Project Garbage & Extradata、MicroDVD 双向标签、
 * SRT `<font>` 栈、WebVTT 设置与 `<v>` 说话人、Apple Music TTML & LRC 清屏/双语、EBU Tech 3264 (`.stl`)、
 * NTSC 29.97 丢帧 SMPTE、GPAC TTXT、Matroska `CodecPrivate` + `zlib`/头部剥离、`KaraokeMatcher` 日语汉字计时、
 * `TimeShift.shiftByFrames` (CFR/VFR)、`FontsCollectorAnalyzer` 及 `ResolutionResampler` (`\p` + `YCbCr`)。
 *
 * @author 伤感咩吖
 */
class DesktopFullParityTest {

    // =========================================================================
    // 1. Automation 4: kara-templater.lua + LuaAutomation (setfenv, subs, re)
    // =========================================================================

    @Test
    fun karaokeTemplater_runsUpstreamLua_codeOnceLineSyl_retime_relayer_and_bangExpr() {
        val script = AssScript(
            info = persistentListOf(
                AssInfo("ScriptType", "v4.00+"),
                AssInfo("PlayResX", "1920"),
                AssInfo("PlayResY", "1080"),
            ),
            styles = persistentListOf(AssStyle(name = "Romaji", fontSize = 48.0)),
            events = persistentListOf(
                AssEvent(
                    id = 1,
                    comment = true,
                    style = "Romaji",
                    effect = "code once",
                    text = "base_layer = 7; pad_end = 120",
                ),
                AssEvent(
                    id = 2,
                    comment = true,
                    style = "Romaji",
                    effect = "code line",
                    text = "line_tag = 'L' .. _G.tostring(line.i)",
                ),
                AssEvent(
                    id = 3,
                    comment = true,
                    style = "Romaji",
                    effect = "code syl",
                    text = "syl_scale = 100 + syl.i * 10",
                ),
                AssEvent(
                    id = 4,
                    comment = true,
                    style = "Romaji",
                    effect = "template syl noblank",
                    text = "{!retime('syl', 0, pad_end)!!relayer(base_layer)!\\fscx!syl_scale!\\*!line_tag!}",
                ),
                AssEvent(
                    id = 5,
                    comment = false,
                    style = "Romaji",
                    start = SubTime.ofMillis(1_000),
                    end = SubTime.ofMillis(2_000),
                    text = "{\\k40}ka{\\k60}ra",
                ),
            ),
        )

        val res = AutomationEngine.applyKaraokeTemplater(script)
        assertEquals(4, res.templateCount)
        assertEquals(2, res.generatedLines)

        val fxLines = res.script.events.filter { !it.comment && it.effect == "fx" }
        assertEquals(2, fxLines.size)

        // 第 1 个音节: 1000..1400 -> retime('syl', 0, 120) => 1000..1520, layer = 7, fscx = 110
        assertEquals(7, fxLines[0].layer)
        assertEquals(1_000L, fxLines[0].start.millis)
        assertEquals(1_520L, fxLines[0].end.millis)
        assertTrue(fxLines[0].text.contains("\\fscx110"), fxLines[0].text)
        assertTrue(fxLines[0].text.endsWith("ka"), fxLines[0].text)

        // 第 2 个音节: 1400..2000 -> retime('syl', 0, 120) => 1400..2120, layer = 7, fscx = 120
        assertEquals(7, fxLines[1].layer)
        assertEquals(1_400L, fxLines[1].start.millis)
        assertEquals(2_120L, fxLines[1].end.millis)
        assertTrue(fxLines[1].text.contains("\\fscx120"), fxLines[1].text)
        assertTrue(fxLines[1].text.endsWith("ra"), fxLines[1].text)
    }

    @Test
    fun luaAutomation_setfenv_subsMetatable_extradata_and_aegisubRe() {
        val luaSrc = """
            local re = require("aegisub.re")
            aegisub.register_macro("FullTest", "Verify Auto4 parity", function(subs, sel, act)
              -- 1. setfenv 隔离：修改沙箱表不污染全局环境
              local fn = loadstring("secret = 42; return secret + x")
              local env = { x = 8 }
              setfenv(fn, env)
              assert(fn() == 50, "setfenv eval")
              assert(_G.secret == nil and env.secret == 42, "setfenv isolation")

              -- 2. aegisub.re UTF-8 正则查找、分组替换与切分
              local subbed, cnt = re.sub("星12空34", "(\\d+)", "[\\1]")
              assert(cnt == 2 and subbed == "星[12]空[34]", "re.sub got: " .. tostring(subbed))
              local parts = re.split("a,b,,c", ",", true)
              assert(#parts == 3 and parts[3] == "c", "re.split skipEmpty")
              local matches = re.find("あいう123", "\\d+")
              assert(matches and matches[1].str == "123" and matches[1].first == 10, "UTF-8 byte offset")

              -- 3. subs 元表：subs.n / subs[0] 追加 / 多下标离散 delete / section 感知 append / extra
              local initial_n = subs.n
              assert(initial_n == #subs)
              subs.append({ class = "style", name = "AddedStyle", fontname = "Arial", fontsize = 36 })
              local dKeep = subs[#subs - 1]
              dKeep.extra["tool_key"] = "val_1"
              subs[#subs - 1] = dKeep

              local newLine = { class = "dialogue", style = "AddedStyle", text = "Appended via [0]", start_time = 2000, end_time = 3000 }
              subs[0] = newLine
              -- 删除第一条和第三条 dialogue（保留中间第二条与新追加的第四条）
              local firstDiaIdx = -1
              for idx, ln in ipairs(subs) do
                if ln.class == "dialogue" then firstDiaIdx = idx; break end
              end
              subs.delete(firstDiaIdx, firstDiaIdx + 2)
              return { firstDiaIdx, firstDiaIdx + 1 }, firstDiaIdx + 1
            end)
        """.trimIndent()

        val base = AssScript(
            info = persistentListOf(AssInfo("ScriptType", "v4.00+"), AssInfo("PlayResX", "1280"), AssInfo("PlayResY", "720")),
            styles = persistentListOf(AssStyle()),
            events = persistentListOf(
                AssEvent(id = 10, text = "Row1"),
                AssEvent(id = 11, text = "Row2"),
                AssEvent(id = 12, text = "Row3"),
            ),
        )
        val loaded = LuaAutomation.load(luaSrc, "parity.lua")
        assertTrue(loaded.ok) { loaded.error }
        val res = loaded.run(0, base, setOf(10L), 10L, LuaAutomation.DefaultHost)
        assertNull(res.error) { res.error }
        assertTrue(res.script.styles.any { it.name == "AddedStyle" })
        assertEquals(listOf("Row2", "Appended via [0]"), res.script.events.map { it.text })
        assertEquals("val_1", res.script.events[0].extradata["tool_key"])
        assertEquals(setOf(0L, 1L), res.selectedIds)
        assertEquals(1L, res.activeId)
    }

    // =========================================================================
    // 2. AssFormat: [Aegisub Project Garbage] & [Aegisub Extradata]
    // =========================================================================

    @Test
    fun assFormat_roundTrips_projectGarbage_and_extradata_inlineAndUu() {
        val longBinaryLike = "LineA\nLineB|#comma,colon:\t" + "LongPayload_".repeat(30)
        val original = AssScript.default()
            .withProperties(
                linkedMapOf(
                    "Audio File" to "ep01.mkv",
                    "Video File" to "ep01.mkv",
                    "Active Line" to "1",
                ),
            )
            .withEvents(
                listOf(
                    AssEvent(
                        id = 0,
                        start = SubTime.ofMillis(500),
                        end = SubTime.ofMillis(2_500),
                        text = "Extradata carrier",
                        extradata = linkedMapOf(
                            "short_note" to "val,with:special#chars",
                            "blob_data" to longBinaryLike,
                        ),
                    ),
                ),
            )

        val serialized = AssFormat.write(original)
        assertTrue(serialized.contains("[Aegisub Project Garbage]"), serialized)
        assertTrue(serialized.contains("Video File: ep01.mkv"), serialized)
        assertTrue(serialized.contains("[Aegisub Extradata]"), serialized)
        assertTrue(serialized.contains("{=0=1}Extradata carrier"), serialized)

        val reparsed = AssFormat.read(serialized)
        assertEquals("ep01.mkv", reparsed.properties["Video File"])
        assertEquals("1", reparsed.properties["Active Line"])
        val ev = reparsed.events.single()
        assertEquals("Extradata carrier", ev.text)
        assertEquals("val,with:special#chars", ev.extradata["short_note"])
        assertEquals(longBinaryLike, ev.extradata["blob_data"])
    }

    // =========================================================================
    // 3. MicroDVD / SRT Stack / WebVTT / TTML / LRC / EBU STL / Drop-Frame / TTXT / TXT
    // =========================================================================

    @Test
    fun microDvd_supportsBracketFrames_fpsHeader_and_bidirectionalStyleTags() {
        val subInput = """
            {1}{1}25
            {25}{75}{P:320,240}{Y:bi}{C:${'$'}0088FF}{F:SimHei}{S:36}Top Line|{y:u}{c:${'$'}0000FF}Second Subline
            [100][150]Bracket Frame Line
        """.trimIndent()

        assertTrue(MicroDvdFormat.canRead(subInput))
        assertTrue(MicroDvdFormat.canRead("[10][50]Bracket first"))
        val script = MicroDvdFormat.read(subInput)
        assertEquals(2, script.events.size)

        val first = script.events[0]
        assertEquals(1_000L, first.start.millis)
        assertEquals(3_000L, first.end.millis)
        assertEquals(320 to 240, VisualTags.getPos(first.text))
        assertTrue(first.text.contains("\\b1") && first.text.contains("\\i1"), first.text)
        assertTrue(first.text.contains("\\c&H0088FF&"), first.text)
        assertTrue(first.text.contains("\\fnSimHei") && first.text.contains("\\fs36"), first.text)
        assertTrue(first.text.contains("\\N") && first.text.contains("\\u1") && first.text.contains("\\c&H0000FF&"), first.text)

        val second = script.events[1]
        assertEquals(4_000L, second.start.millis)
        assertEquals(6_000L, second.end.millis)
        assertEquals("Bracket Frame Line", second.text)

        // 显式 options.fps 覆盖头部帧率
        val overridden = MicroDvdFormat.read(subInput, ReadOptions(fps = 50.0))
        assertEquals(500L, overridden.events[0].start.millis)

        // 写出含 {1}{1}fps 与 MicroDVD 标签并可无损读回
        val written = MicroDvdFormat.write(script, WriteOptions(fps = 25.0))
        assertTrue(written.startsWith("{1}{1}25"), written)
        assertTrue(written.contains("{P:320,240}") && written.contains("{Y:bi}"), written)
        val roundTrip = MicroDvdFormat.read(written)
        assertEquals(2, roundTrip.events.size)
        assertEquals(1_000L, roundTrip.events[0].start.millis)
        assertEquals("Top Line\\NSecond Subline", roundTrip.events[0].strippedText)
    }

    @Test
    fun srtTagParser_fontStack_shortHex_namedColors_entities_and_toHtmlTextFontAndWeights() {
        val srt = """
            1
            00:00:01,000 --> 00:00:04,000
            <font face="KaiTi" size="38" color="#F00">Outer &amp; <font color="yellow">Inner &lt;ok&gt;</font> BackRed</font> Plain&#x266A;
        """.trimIndent()

        val parsed = SrtFormat.read(srt)
        val assText = parsed.events.single().text
        assertEquals(
            "{\\fnKaiTi\\fs38\\c&H0000FF&}Outer & {\\c&H00FFFF&}Inner <ok>{\\c&H0000FF&} BackRed{\\fn\\fs\\c} Plain♪",
            assText,
        )

        // 验证 toHtmlText：{\b} / {\b0} / {\b400} 正确关闭 </b>，并在 !stripTags 时导出 <font>
        val weightEvent = AssEvent(
            text = "{\\b700}Heavy{\\b400}Normal{\\b1}BoldAgain{\\b}Reset {\\fnArial\\fs32\\c&H00FF00&}Green",
        )
        val html = TimedText.toHtmlText(weightEvent, stripTags = false)
        assertEquals(
            "<b>Heavy</b>Normal<b>BoldAgain</b>Reset <font face=\"Arial\" size=\"32\" color=\"#00FF00\">Green</font>",
            html,
        )
        assertEquals(
            "HeavyNormalBoldAgainReset Green",
            TimedText.toHtmlText(weightEvent, stripTags = true),
        )
    }

    @Test
    fun vttFormat_skipsNoteStyleRegionBlocks_extractsVoiceSpeaker_and_mapsSettings() {
        val vtt = """
            WEBVTT
            Kind: captions

            STYLE
            ::cue {
              color: yellow; /* 00:00:00.000 --> 00:00:01.000 */
            }

            NOTE This comment contains 00:00:01.000 --> 00:00:02.000 and must be skipped!

            REGION
            id:topregion width:80%

            cue-1
            00:00:02.000 --> 00:00:05.000 align:start line:10% position:50%
            <v.loud Alice>Hello WebVTT!</v>
        """.trimIndent()

        val script = VttFormat.read(vtt)
        assertEquals(1, script.events.size)
        val ev = script.events.single()
        assertEquals("Alice", ev.actor)
        assertEquals(7, VisualTags.getAlignment(ev.text))
        assertEquals(192 to 29, VisualTags.getPos(ev.text))
        assertEquals("Hello WebVTT!", ev.strippedText)

        val exported = VttFormat.write(script)
        assertTrue(exported.contains("align:start") && exported.contains("position:50%"), exported)
        assertTrue(exported.contains("<v Alice>Hello WebVTT!</v>"), exported)

        val reparsed = VttFormat.read(exported)
        assertEquals("Alice", reparsed.events.single().actor)
        assertEquals(7, VisualTags.getAlignment(reparsed.events.single().text))
    }

    @Test
    fun ttml_and_lrc_appleMusicNestedBg_metadata_clearMarker_and_bilingualLookahead() {
        val ttml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!-- Apple Music Lyric Preamble -->
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:ttm="http://www.w3.org/ns/ttml#metadata"
                xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
              <head>
                <metadata>
                  <ttm:title>Starlight</ttm:title>
                  <ttm:agent xml:id="v1" type="person"><ttm:name type="full">Vocalist A</ttm:name></ttm:agent>
                  <iTunesMetadata>
                    <translations>
                      <translation type="subtitle" xml:lang="zh-Hans">
                        <text for="L1">星光闪烁</text>
                      </translation>
                    </translations>
                  </iTunesMetadata>
                </metadata>
              </head>
              <body>
                <div itunes:songPart="Chorus">
                  <p begin="00:00:01.000" end="00:00:04.000" itunes:key="L1" ttm:agent="v1">
                    <span begin="00:00:01.000" end="00:00:02.500">Star </span>
                    <span begin="00:00:02.500" end="00:00:04.000">light</span>
                    <span ttm:role="x-bg" begin="00:00:02.000" end="00:00:04.000">
                      <span begin="00:00:02.000" end="00:00:03.000">(shine </span>
                      <span begin="00:00:03.000" end="00:00:04.000">on)</span>
                    </span>
                  </p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        assertTrue(TtmlFormat.canRead(ttml))
        val ttmlScript = TtmlFormat.read(ttml)
        assertEquals("Starlight", ttmlScript.getScriptInfo("Title"))
        // 主唱 + 双词和声 (hasTimedChildSpan 保留两个 \kf100) + iTunes 翻译 = 3 条事件
        assertEquals(3, ttmlScript.events.size)
        val lead = ttmlScript.events.first { it.strippedText.startsWith("Star") }
        val bg = ttmlScript.events.first { it.strippedText.startsWith("(shine") }
        val trans = ttmlScript.events.first { it.strippedText == "星光闪烁" }
        assertEquals("Vocalist A", lead.actor)
        assertEquals("Chorus", lead.effect)
        assertEquals("{\\kf100}(shine {\\kf100}on)", bg.text)
        assertEquals("translation:zh-Hans", trans.effect)

        val richTtmlOut = TtmlFormat.write(ttmlScript)
        assertTrue(richTtmlOut.contains("<ttm:title>Starlight</ttm:title>"), richTtmlOut)
        assertTrue(richTtmlOut.contains("itunes:songPart=\"Chorus\""), richTtmlOut)
        assertTrue(richTtmlOut.contains("ttm:agent=\"v1\""), richTtmlOut)

        // LRC：同时间戳双语行前瞻 + 空时间戳清屏标记 + 多行 \N 导出
        val lrc = """
            [ti:双语歌曲]
            [ar:歌手甲]
            [00:01.00]君の名は
            [00:01.00]你的名字
            [00:03.50]
            [00:08.00]次の行
        """.trimIndent()
        val lrcScript = LrcFormat.read(lrc)
        assertEquals("双语歌曲", lrcScript.getScriptInfo("Title"))
        assertEquals("歌手甲", lrcScript.getScriptInfo("Artist"))
        assertEquals(3, lrcScript.events.size)
        // 双语首轨与次轨均以空清屏标记 [00:03.50] 为终点，绝不被截断成 500ms！
        assertEquals(3_500L, lrcScript.events[0].end.millis)
        assertEquals(3_500L, lrcScript.events[1].end.millis)

        val multilineAss = AssScript.default().withEvents(
            listOf(AssEvent(start = SubTime.ofMillis(2_000), end = SubTime.ofMillis(5_000), text = "LineA\\NLineB")),
        )
        val writtenLrc = LrcFormat.write(multilineAss)
        assertTrue(writtenLrc.contains("[00:02.00]LineA\n[00:02.00]LineB") || writtenLrc.contains("[00:02.00]LineA\r\n[00:02.00]LineB"), writtenLrc)
    }

    @Test
    fun extraFormats_ntscDropFrame_gpacTtxt_txtExclusion_and_binaryEbu3264Stl() {
        // 1. NTSC 29.97 SMPTE 12M 丢帧时间码：第 1800 帧 (60_060ms) 必须跳过 ;00 和 ;01 编码为 00:01:00;02
        val dfScript = AssScript.default().withEvents(
            listOf(
                AssEvent(
                    start = SubTime.ofMillis(60_060L),
                    end = SubTime.ofMillis(600_000L),
                    text = "Drop-frame check",
                ),
            ),
        )
        val encoreOut = EncoreFormat.write(dfScript)
        assertTrue(encoreOut.contains("00:01:00;02"), encoreOut)
        val encoreBack = EncoreFormat.read(encoreOut)
        assertEquals(60_060L, encoreBack.events.single().start.millis)

        // 2. GPAC TTXT 写出必须包含 <FontTable>、<TextBox>、<Style>
        val ttxtOut = TtxtFormat.write(dfScript)
        assertTrue(ttxtOut.contains("<FontTable>") && ttxtOut.contains("<TextBox") && ttxtOut.contains("<Style "), ttxtOut)

        // 3. TxtFormat 排除 .encore.txt / .transtation.txt 并支持说话人与注释前缀
        assertTrue(TxtFormat.canWrite("dialogue.txt"))
        assertFalse(TxtFormat.canWrite("movie.encore.txt"))
        assertFalse(TxtFormat.canWrite("movie.transtation.txt"))
        assertEquals("encore", FormatRegistry.detectByExtension("movie.encore.txt")?.name)
        assertEquals("transtation", FormatRegistry.detectByExtension("movie.transtation.txt")?.name)

        val txtScript = TxtFormat.read("# Scene 1\nAlice: Hello there\nBob: General Kenobi", actorSeparator = ":", commentStarter = "#")
        assertEquals(3, txtScript.events.size)
        assertTrue(txtScript.events[0].comment)
        assertEquals("Alice", txtScript.events[1].actor)
        assertEquals("Hello there", txtScript.events[1].text)
        val txtOut = TxtFormat.write(txtScript, actorSeparator = ":", commentStarter = "# ")
        assertTrue(txtOut.contains("# Scene 1") && txtOut.contains("Alice: Hello there"), txtOut)

        // 4. EBU Tech 3264 (.stl) 二进制 GSI + TTI 往返（含斜体、下划线、\an8 顶部对齐、超 112 字节多 EBN 块与注释标志）
        val longLine = "Broadcast subtitle ".repeat(8).trim()
        val stlSrc = AssScript(
            info = persistentListOf(AssInfo("ScriptType", "v4.00+"), AssInfo("Title", "EBU Test Programme")),
            styles = persistentListOf(AssStyle()),
            events = persistentListOf(
                AssEvent(id = 0, start = SubTime.ofMillis(1_000), end = SubTime.ofMillis(3_200), text = "{\\an8}{\\i1}Italic{\\i0}\\N{\\u1}Under{\\u0}"),
                AssEvent(id = 1, comment = true, start = SubTime.ofMillis(4_000), end = SubTime.ofMillis(5_000), text = longLine),
            ),
        )
        val stlBytes = ExportPipeline.runExport(stlSrc, Ebu3264Format, WriteOptions())
        assertTrue(stlBytes.size >= Ebu3264Format.GSI_SIZE + 3 * Ebu3264Format.TTI_SIZE)
        assertEquals("stl", FormatRegistry.detectBytes(stlBytes)?.name)
        assertFalse(Ebu3264Format.canRead("1\n00:00:01,000 --> 00:00:02,000\nNormal SRT"))

        val stlParsed = Ebu3264Format.readBytes(stlBytes)
        assertEquals("EBU Test Programme", stlParsed.getScriptInfo("Title"))
        assertEquals(2, stlParsed.events.size)
        assertEquals(8, VisualTags.getAlignment(stlParsed.events[0].text))
        assertTrue(stlParsed.events[0].text.contains("\\i1") && stlParsed.events[0].text.contains("\\u1"))
        assertTrue(stlParsed.events[1].comment)
        assertEquals(longLine, stlParsed.events[1].strippedText)
    }

    // =========================================================================
    // 4. Matroska: CodecPrivate ASS Header + zlib ContentCompression + ReadOrder
    // =========================================================================

    private fun ebmlEl(id: Long, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val idBytes = mutableListOf<Byte>()
        var v = id
        do {
            idBytes.add(0, (v and 0xFF).toByte())
            v = v ushr 8
        } while (v != 0L)
        idBytes.forEach { out.write(it.toInt()) }
        val s = payload.size
        out.write(0x10 or ((s ushr 24) and 0x0F))
        out.write((s ushr 16) and 0xFF)
        out.write((s ushr 8) and 0xFF)
        out.write(s and 0xFF)
        out.write(payload)
        return out.toByteArray()
    }

    private fun uintB(v: Long, len: Int): ByteArray =
        ByteArray(len) { i -> ((v ushr (8 * (len - 1 - i))) and 0xFF).toByte() }

    private fun joinBytes(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun zlibCompress(raw: ByteArray): ByteArray {
        val deflater = Deflater()
        return try {
            deflater.setInput(raw)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n) else break
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    @Test
    fun matroska_codecPrivateStyles_zlibBlocks_readOrderSort_and_whitespacePreservation() {
        val codecPrivateAss = """
            [Script Info]
            ScriptType: v4.00+
            Title: MKV Embedded ASS
            PlayResX: 1920
            PlayResY: 1080

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: SignTop,Noto Sans JP,64,&H0000FFFF,&H000000FF,&H00112233,&H00000000,-1,0,0,0,100,100,2.5,0,1,3,0,8,20,20,30,1
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val contentCompression = ebmlEl(
            0x5034L,
            ebmlEl(0x4254L, uintB(0, 1)), // CompAlgo = 0 (zlib)
        )
        val contentEncodings = ebmlEl(
            0x6D80L,
            ebmlEl(
                0x6240L,
                joinBytes(
                    ebmlEl(0x5031L, uintB(0, 1)),
                    ebmlEl(0x5032L, uintB(3, 1)), // Scope = 1 (frames) | 2 (CodecPrivate)
                    ebmlEl(0x5033L, uintB(0, 1)),
                    contentCompression,
                ),
            ),
        )

        val trackEntry = ebmlEl(
            0xAEL,
            joinBytes(
                ebmlEl(0xD7L, uintB(1, 1)),
                ebmlEl(0x83L, uintB(0x11, 1)),
                ebmlEl(0x86L, "S_TEXT/ASS".toByteArray()),
                ebmlEl(0x63A2L, zlibCompress(codecPrivateAss)),
                contentEncodings,
            ),
        )

        // 同一时间戳 (1000ms) 的两个块故意按 ReadOrder=5 在前、ReadOrder=2 在后乱序封装，且末尾带空格
        val blkLateOrder = zlibCompress("5,0,SignTop,,0,0,0,,  Trailing Spaces  ".toByteArray(Charsets.UTF_8))
        val blkEarlyOrder = zlibCompress("2,1,SignTop,,0,0,0,,First By ReadOrder".toByteArray(Charsets.UTF_8))

        val bgA = ebmlEl(
            0xA0L,
            joinBytes(
                ebmlEl(0xA1L, joinBytes(byteArrayOf(0x81.toByte()), uintB(1000, 2), byteArrayOf(0), blkLateOrder)),
                ebmlEl(0x9BL, uintB(2000, 2)),
            ),
        )
        val bgB = ebmlEl(
            0xA0L,
            joinBytes(
                ebmlEl(0xA1L, joinBytes(byteArrayOf(0x81.toByte()), uintB(1000, 2), byteArrayOf(0), blkEarlyOrder)),
                ebmlEl(0x9BL, uintB(2000, 2)),
            ),
        )
        val cluster = ebmlEl(0x1F43B675L, joinBytes(ebmlEl(0xE7L, uintB(0, 1)), bgA, bgB))
        val mkv = joinBytes(
            ebmlEl(0x1A45DFA3L, byteArrayOf()),
            ebmlEl(0x18538067L, joinBytes(ebmlEl(0x1654AE6BL, trackEntry), cluster)),
        )

        val info = MatroskaDemuxer.readInfo(ByteArrayInputStream(mkv))
        val track = info.subtitleTracks.single()
        assertTrue(track.codecPrivate.isNotEmpty())

        val cues = MatroskaDemuxer.extractTrack(ByteArrayInputStream(mkv), 1)
        val imported = MkvSubtitleImport.toScript(track, cues)

        assertEquals("1920", imported.script.getScriptInfo("PlayResX"))
        assertEquals("MKV Embedded ASS", imported.script.getScriptInfo("Title"))
        val signStyle = imported.script.styles.first { it.name == "SignTop" }
        assertEquals("Noto Sans JP", signStyle.font)
        assertEquals(64.0, signStyle.fontSize)
        assertEquals(8, signStyle.alignment)
        assertTrue(signStyle.bold)

        // ReadOrder=2 必须排在 ReadOrder=5 之前，且 "  Trailing Spaces  " 首尾空格丝毫不丢
        assertEquals(2, imported.script.events.size)
        assertEquals("First By ReadOrder", imported.script.events[0].text)
        assertEquals("  Trailing Spaces  ", imported.script.events[1].text)
    }

    // =========================================================================
    // 5. KanaTable, KaraokeMatcher, TimeShift, FontsCollector & ResolutionResampler
    // =========================================================================

    @Test
    fun kanaTable_and_karaokeMatcher_autoMatchJapanese_and_interactiveLinking() {
        assertEquals("きみのなは", KanaTable.romajiToHiragana("kiminonawa").replace("わ", "は"))
        assertEquals("トウキョウ", KanaTable.romajiToKatakana("toukyou"))

        // 罗马音 -> 汉字+助词前瞻自动插值（助词 は 识别为 wa，を 识别为 o）
        val romaji = "{\\k20}ki{\\k20}mi{\\k15}no{\\k30}na{\\k25}wa"
        assertEquals("{\\k40}君{\\k15}の{\\k30}名{\\k25}は", KanjiTimer.projectKaraokeToTarget(romaji, "君の名は"))

        // 送り仮名消歧：新しい = 新(a-ta-ra=60) + し(shi=20) + い(i=20)
        val atarashii = "{\\k20}a{\\k20}ta{\\k20}ra{\\k20}shi{\\k20}i"
        assertEquals("{\\k60}新{\\k20}し{\\k20}い", KaraokeMatcher.matchKaraoke(atarashii, "新しい"))

        // 交互式分组链接状态机：手动将前 2 个音节链接到第 1 个字，支持撤销后再一键自动完成剩余部分
        var state = KaraokeMatcher.startInteractive(romaji, "君の名は", autoMatch = false)
        state = state.increaseSourceSelection().acceptGroup()
        assertEquals(1, state.matchedGroups.size)
        assertEquals("{\\k40}君", state.matchedGroups.single().toAssSegment())

        val undone = state.undoGroup()
        assertTrue(undone.matchedGroups.isEmpty())
        assertEquals(2, undone.sourceSelectionLength)

        val finished = undone.acceptGroup().autoMatchRemaining()
        assertTrue(finished.isComplete)
        assertEquals("{\\k40}君{\\k15}の{\\k30}名{\\k25}は", finished.buildOutputText())
    }

    @Test
    fun timeShift_framesCfrVfr_selectionOnward_inlineTags_history_and_sceneHelpers() {
        val events = listOf(
            AssEvent(id = 1, start = SubTime.ofMillis(40), end = SubTime.ofMillis(200), text = "Row 0"),
            AssEvent(
                id = 2,
                start = SubTime.ofMillis(200),
                end = SubTime.ofMillis(1_000),
                text = "{\\move(0,0,100,100,100,500)\\t(50,300,\\fscx120)\\fad(120,200)}Row 1",
            ),
            AssEvent(id = 3, start = SubTime.ofMillis(80), end = SubTime.ofMillis(500), text = "Row 2 (earlier timestamp but after Row 1)"),
        )
        val vfr = listOf(0L, 40L, 80L, 200L, 500L, 1_000L, 1_500L, 2_200L)

        // SELECTION_ONWARD：从选中首行 (id=2, row index 1) 起按行号向后全部平移 +2 帧（Row 2 即使时间更早也一并平移！）
        val vfrShifted = TimeShift.shiftByFrames(
            events = events,
            deltaFrames = 2,
            timecodesMs = vfr,
            scope = TimeShift.Scope.SELECTION_ONWARD,
            selectedIds = setOf(2L),
        )
        assertEquals(40L, vfrShifted[0].start.millis) // Row 0 不动
        assertEquals(1_000L, vfrShifted[1].start.millis) // frame 3 (200) + 2 -> frame 5 (1000)
        assertEquals(2_200L, vfrShifted[1].end.millis)   // frame 5 (1000) + 2 -> frame 7 (2200)
        assertEquals(500L, vfrShifted[2].start.millis)   // frame 2 (80) + 2 -> frame 4 (500)

        // 仅平移 START (-50ms) 且启用 shiftInlineTags：\move/\t/\fad 自动反向补偿 +50ms 以锁定画面帧
        val inlineAdjusted = TimeShift.apply(
            events = listOf(events[1]),
            deltaMs = -50L,
            target = ShiftTarget.START,
            shiftInlineTags = true,
        ).single()
        assertEquals(150L, inlineAdjusted.start.millis)
        assertTrue(inlineAdjusted.text.contains("\\move(0,0,100,100,150,550)"), inlineAdjusted.text)
        assertTrue(inlineAdjusted.text.contains("\\t(100,350,"), inlineAdjusted.text)
        assertTrue(inlineAdjusted.text.contains("\\fad(170,200)"), inlineAdjusted.text)

        // ShiftHistoryEntry 序列化往返与初始 "[]" 兼容
        assertTrue(ShiftHistoryEntry.deserialize("[]").isEmpty())
        val historyRaw = TimeShift.appendHistory(
            "[]",
            ShiftHistoryEntry(amount = 2, byFrames = true, fps = 23.976, target = ShiftTarget.BOTH, scope = TimeShift.Scope.SELECTION_ONWARD),
        )
        val decodedHistory = ShiftHistoryEntry.deserialize(historyRaw)
        assertEquals(1, decodedHistory.size)
        assertTrue(decodedHistory.single().byFrames)
        assertEquals(TimeShift.Scope.SELECTION_ONWARD, decodedHistory.single().scope)

        // snapToScene & shiftToCurrentFrame (VFR)
        val snapped = snapToScene(events, setOf(2L), currentMs = 250L, keyframesFrames = listOf(0, 2, 6), timecodesMs = vfr)
        assertEquals(80L, snapped[1].start.millis)    // keyframe 2 = 80ms
        assertEquals(1_500L, snapped[1].end.millis)   // keyframe 6 = 1500ms

        val shiftedCur = shiftToCurrentFrame(events, setOf(1L), currentMs = 520L, alignStart = true, timecodesMs = vfr)
        assertEquals(500L, shiftedCur[0].start.millis) // frame 4 start = 500ms -> delta = +460ms
        assertEquals(660L, shiftedCur[0].end.millis)
    }

    @Test
    fun selectLinesInvalidRegex_pasteOverSpaces_fontsCollector_and_exportFixStyles() {
        val rows = listOf(AssEvent(id = 1, text = "Alpha"), AssEvent(id = 2, text = "Beta"))
        assertFalse(SelectLines.isValidRegex("[unclosed"))
        assertTrue(SelectLines.isValidRegex("^Alpha$"))
        // 非法正则即使开启 invertMatch = true 也绝不误选所有行
        val badSel = SelectLines.evaluate(
            rows,
            emptySet(),
            SelectLines.Criteria(pattern = "[unclosed", matchMode = SelectLines.MatchMode.REGEX, invertMatch = true),
        )
        assertTrue(badSel.isEmpty())

        // PasteOverFields 保留台词首尾空格
        val pasted = PasteOverFields.apply(
            rows,
            listOf(1L),
            listOf("Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,  keep spaces  "),
            PasteOverFields.PRESET_TEXT_ONLY,
        )
        assertEquals("  keep spaces  ", pasted[0].text)

        // FontsCollectorAnalyzer：\r<Style>、粗斜体变体、码点统计、打包 Zip 与嵌入 [Fonts]
        val fontBytes = byteArrayOf(1, 2, 3, 4, 5, 6)
        val baseScript = AssScript(
            styles = persistentListOf(
                AssStyle(name = "Main", font = "Noto Sans"),
                AssStyle(name = "Alt", font = "Source Han Serif", bold = true),
                AssStyle(name = "UnusedStyle", font = "NeverUsedFont"),
            ),
            events = persistentListOf(
                AssEvent(id = 1, style = "Main", text = "AB{\\rAlt\\i1}漢字{\\fnCustomFont}Z"),
                AssEvent(id = 2, style = "missing_style", text = "{\\rmain}Test"),
            ),
        )
        val embeddedScript = FontsCollectorAnalyzer.embedFonts(baseScript, listOf("NotoSans.ttf" to fontBytes))
        val usages = FontsCollectorAnalyzer.analyze(embeddedScript)
        assertFalse(usages.any { it.fontName == "NeverUsedFont" })
        val altUsage = usages.first { it.fontName == "Source Han Serif" }
        assertTrue("Alt" in altUsage.usedInStyles)
        assertTrue(altUsage.variants.contains(FontsCollectorAnalyzer.FontVariant("Source Han Serif", bold = true, italic = true)))
        assertTrue('漢'.code in altUsage.usedCodePoints && '字'.code in altUsage.usedCodePoints)
        assertTrue(usages.first { it.fontName == "Noto Sans" }.isEmbedded)

        val zipBytes = FontsCollectorAnalyzer.buildFontsZip(listOf("NotoSans.ttf" to fontBytes))
        val unzippedNames = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                unzippedNames += entry.name
                assertArrayEquals(fontBytes, zis.readBytes())
                entry = zis.nextEntry
            }
        }
        assertEquals(listOf("NotoSans.ttf"), unzippedNames)

        // ExportPipeline fixStyles：修复未定义样式与大小写不一致的 \r<style>
        val fixed = ExportPipeline.fixStyles(baseScript)
        assertEquals("Main", fixed.events[1].style)
        assertEquals("{\\rMain}Test", fixed.events[1].text)
    }

    @Test
    fun resolutionResampler_drawings_vectorClips_aspectBorders_ycbcrMatrix_and_vfrFramerateConverter() {
        val redStyle = AssStyle(
            name = "Default",
            fontSize = 40.0,
            spacing = 2.0,
            primary = AssColor(255, 0, 0, 255),
            margins = Margins(20, 20, 30),
        )
        val srcScript = AssScript(
            info = persistentListOf(
                AssInfo("ScriptType", "v4.00+"),
                AssInfo("PlayResX", "640"),
                AssInfo("PlayResY", "480"),
                AssInfo("LayoutResX", "640"),
                AssInfo("LayoutResY", "480"),
                AssInfo("YCbCr Matrix", "TV.601"),
            ),
            styles = persistentListOf(redStyle),
            events = persistentListOf(
                AssEvent(
                    id = 1,
                    comment = true,
                    effect = "template syl",
                    text = "{\\pos(\$x,\$y)\\fs40}",
                ),
                AssEvent(
                    id = 2,
                    text = "{\\pos(320.5,240.5)\\xbord2\\ybord4\\blur1.5\\be2\\1c&H0000FF&\\clip(m 0 0 l 100 50)\\p1}m 0 0 l 20 10{\\p0}",
                ),
            ),
        )

        // 640x480 (4:3) -> 1920x1080 (16:9) ADD_BORDER: sy = sx = 2.25, 左右黑边各 padX = (1920 - 1440)/2 = 240
        val resampled = ResolutionResampler.rescale(
            script = srcScript,
            fromW = 640,
            fromH = 480,
            toW = 1920,
            toH = 1080,
            options = ResolutionResampler.Options(
                aspectMode = ResolutionResampler.AspectMode.ADD_BORDER,
                sourceMatrix = ResolutionResampler.YCbCrMatrix.TV_601,
                destMatrix = ResolutionResampler.YCbCrMatrix.TV_709,
            ),
        )

        assertEquals("1920", resampled.getScriptInfo("PlayResX"))
        assertEquals("1920", resampled.getScriptInfo("LayoutResX"))
        assertEquals("1080", resampled.getScriptInfo("LayoutResY"))
        assertEquals("TV.709", resampled.getScriptInfo("YCbCr Matrix"))

        // Comment template 行绝不能被重采样破坏
        assertEquals("{\\pos(\$x,\$y)\\fs40}", resampled.events[0].text)

        // 样式字距、字号与 TV.601 -> TV.709 红色色彩转换
        val dstStyle = resampled.styles.single()
        assertEquals(90.0, dstStyle.fontSize, 1e-6)
        assertEquals(4.5, dstStyle.spacing, 1e-6)
        assertEquals(285, dstStyle.margins.left) // 20 * 2.25 + 240 = 285
        assertNotEquals(AssColor(255, 0, 0), dstStyle.primary)
        assertEquals(255, dstStyle.primary.r)
        assertTrue(dstStyle.primary.g in 20..30, "BT.601->BT.709 red shifts G to ~25, got ${dstStyle.primary.g}")

        // 行内浮点 \pos、\xbord/\ybord/\blur/\be、矢量 \clip（含黑边偏移 +240）与 \p1 绘图坐标缩放
        val scaledLine = resampled.events[1].text
        // 320.5 * 2.25 + 240 = 961.125; 240.5 * 2.25 = 541.125
        assertTrue(scaledLine.contains("\\pos(961.125,541.125)"), scaledLine)
        assertTrue(scaledLine.contains("\\xbord4.5\\ybord9\\blur3.375\\be4.5"), scaledLine)
        assertTrue(scaledLine.contains("\\clip(m 240 0 l 465 112.5)"), scaledLine)
        assertTrue(scaledLine.endsWith("m 0 0 l 45 22.5{\\p0}"), scaledLine)

        // FramerateConverter VFR + reverse 往返
        val cfrEvents = listOf(AssEvent(start = SubTime.ofMillis(100), end = SubTime.ofMillis(200), text = "VFR Sync"))
        val vfrOutTcs = listOf(0L, 50L, 100L, 250L, 600L, 1_100L) // 20fps CFR: 100ms=frame 2, 200ms=frame 4
        val toVfr = FramerateConverter.rescale(
            events = cfrEvents,
            fromFps = 20.0,
            toFps = 20.0,
            outputTimecodesMs = vfrOutTcs,
            reverse = false,
        )
        assertEquals(100L, toVfr[0].start.millis)
        assertEquals(600L, toVfr[0].end.millis)

        val reversedBack = FramerateConverter.rescale(
            events = toVfr,
            fromFps = 20.0,
            toFps = 20.0,
            outputTimecodesMs = vfrOutTcs,
            reverse = true,
        )
        assertEquals(100L, reversedBack[0].start.millis)
        assertEquals(200L, reversedBack[0].end.millis)
    }
}
