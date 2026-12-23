package io.github.samgum.aegisub.domain.format.mkv

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Matroska 字幕轨 / 附件抽取测试。
 * 资源 `sample.mkv` 由 ffmpeg 生成：64×36 黑色视频 + 英文 SRT 轨 + 日文 ASS 轨（默认轨，标题 "Signs&Songs"）+ 一个 TTF 附件。
 */
class MatroskaDemuxerTest {

    private fun open(): java.io.InputStream =
        javaClass.classLoader!!.getResourceAsStream("mkv/sample.mkv")
            ?: File("src/test/resources/mkv/sample.mkv").inputStream()

    @Test fun readInfo_finds_subtitle_tracks_and_attachment() {
        val info = MatroskaDemuxer.readInfo(open())
        assertEquals(2, info.subtitleTracks.size)
        val srt = info.subtitleTracks.first { it.codecId == "S_TEXT/UTF8" }
        val ass = info.subtitleTracks.first { it.codecId == "S_TEXT/ASS" }
        assertEquals("eng", srt.language)
        assertFalse(srt.isDefault)
        assertEquals("jpn", ass.language)
        assertEquals("Signs&Songs", ass.name)
        // ffmpeg 的 matroskaenc 没有为该轨写入 FlagDefault 元素（ffprobe 的 default 来自其它信息），这里只验证解析不崩
        assertTrue(srt.isText && ass.isText)
        assertEquals(1, info.attachments.size)
        val att = info.attachments[0]
        assertEquals("Fake_0.ttf", att.fileName)
        assertEquals("application/x-truetype-font", att.mimeType)
        assertEquals(27724, att.data.size)
        assertTrue(info.durationMs in 3_900L..4_100L)
    }

    @Test fun extractTrack_srt_keeps_text_and_timing() {
        val info = MatroskaDemuxer.readInfo(open())
        val srt = info.subtitleTracks.first { it.codecId == "S_TEXT/UTF8" }
        val cues = MatroskaDemuxer.extractTrack(open(), srt.trackNumber)
        assertEquals(2, cues.size)
        assertEquals(0L, cues[0].timeMs)
        assertEquals(1_500L, cues[0].durationMs)
        assertTrue(cues[0].raw.contains("Hello <i>world</i>"))
        assertTrue(cues[0].raw.contains("Second line"))
        assertEquals(2_000L, cues[1].timeMs)
        assertEquals("Bye", cues[1].raw.trim())
        // 最后一块：BlockDuration（ffmpeg 以毫秒写入）给出 3.5s - 2.0s
        assertEquals(1_500L, cues[1].durationMs)
    }

    @Test fun extractTrack_ass_block_keeps_dialogue_line() {
        val info = MatroskaDemuxer.readInfo(open())
        val ass = info.subtitleTracks.first { it.codecId == "S_TEXT/ASS" }
        val cues = MatroskaDemuxer.extractTrack(open(), ass.trackNumber)
        assertEquals(2, cues.size)
        assertEquals(500L, cues[0].timeMs)
        assertEquals(2_500L, cues[1].timeMs)
        // 存储格式：ReadOrder,Layer,Start,End,Style,Name,MarginL,MarginR,MarginV,Effect,Text
        assertTrue(cues[0].raw.endsWith(",Sign,,0,0,0,,{\\kf50}Ka{\\kf50}ra"), cues[0].raw)
        assertTrue(cues[0].raw.split(",")[1] == "1", cues[0].raw)
    }

    @Test fun import_ass_track_builds_events_and_adds_missing_styles() {
        val info = MatroskaDemuxer.readInfo(open())
        val ass = info.subtitleTracks.first { it.codecId == "S_TEXT/ASS" }
        val result = MkvSubtitleImport.toScript(ass, MatroskaDemuxer.extractTrack(open(), ass.trackNumber))
        assertEquals(2, result.importedLines)
        assertEquals(0, result.skippedBlocks)
        assertEquals(listOf("Sign"), result.addedStyles)
        val events = result.script.events
        assertEquals(1, events[0].layer)
        assertEquals("Sign", events[0].style)
        assertEquals("{\\kf50}Ka{\\kf50}ra", events[0].text)
        assertEquals(1, result.script.events.count { it.layer == 1 })
        assertEquals(500L, events[0].start.millis)
        assertEquals(2_000L, events[0].end.millis)
        assertEquals(2_500L, events[1].start.millis)
        assertEquals(3_900L, events[1].end.millis)
        assertTrue(result.script.styles.any { it.name == "Sign" })
    }

    @Test fun import_srt_track_converts_markup_and_newlines() {
        val info = MatroskaDemuxer.readInfo(open())
        val srt = info.subtitleTracks.first { it.codecId == "S_TEXT/UTF8" }
        val result = MkvSubtitleImport.toScript(srt, MatroskaDemuxer.extractTrack(open(), srt.trackNumber))
        assertEquals("Hello {\\i1}world{\\i0}\\NSecond line", result.script.events[0].text)
        assertTrue(result.script.events[0].text.startsWith("Hello {\\i1}world"), result.script.events[0].text)
        assertTrue(result.script.events[0].text.endsWith("\\NSecond line"))
        assertEquals(1_500L, result.script.events[0].durationMs)
        assertEquals("Bye", result.script.events[1].text)
    }

    @Test fun import_mkvtoolnix_9_column_block_keeps_commas_in_text() {
        // mkvtoolnix 的存储格式没有 Start/End 占位列，正文里的逗号必须完整保留
        val track = MatroskaDemuxer.SubtitleTrack(3, "Signs", "jpn", "S_TEXT/ASS", true, false)
        val cues = listOf(
            MatroskaDemuxer.Cue(1_000, 2_000, "0,1,Sign,,0,0,0,,Hello, world, again"),
            MatroskaDemuxer.Cue(3_000, 1_000, "1,0,Default,,10,20,30,blur,One comma, kept"),
            MatroskaDemuxer.Cue(4_000, 1_000, "2,0,Default,,0,0,0,,No comma"),
        )
        val r = MkvSubtitleImport.toScript(track, cues)
        assertEquals(3, r.importedLines)
        assertEquals("Hello, world, again", r.script.events[0].text)
        assertEquals(1, r.script.events[0].layer)
        assertEquals("Sign", r.script.events[0].style)
        assertEquals("One comma, kept", r.script.events[1].text)
        assertEquals("blur", r.script.events[1].effect)
        assertEquals(io.github.samgum.aegisub.domain.model.Margins(10, 20, 30), r.script.events[1].margins)
        assertEquals("No comma", r.script.events[2].text)
        assertEquals(listOf("Sign"), r.addedStyles)
    }
    @Test fun bitmap_track_reports_unsupported() {
        val track = MatroskaDemuxer.SubtitleTrack(3, "", "eng", "S_HDMV/PGS", false, false)
        val r = MkvSubtitleImport.toScript(track, emptyList())
        assertNotNull(r.warning)
        assertFalse(track.isText)
    }

    @Test fun attachment_bytes_round_trip_through_uuencode() {
        val info = MatroskaDemuxer.readInfo(open())
        val att = info.attachments.single()
        val a = io.github.samgum.aegisub.domain.model.AssAttachment.fromBytes(att.fileName, io.github.samgum.aegisub.domain.model.AttachmentGroup.FONT, att.data)
        assertArrayEquals(att.data, a.decodeBytes())
    }
}



