package io.github.samgum.aegisub.domain.edit

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.time.SubTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * FramerateConverter 测试：对齐桌面 Aegisub "Transform Framerate"（`export_framerate.cpp`）——
 * 保持帧号不变，时间按 from/to 缩放；起始厘秒截断、结束厘秒上取整；行内相对时间同步换算。
 *
 * @author 伤感咩吖
 */
class FramerateConverterTest {

    private fun ev(startMs: Long, endMs: Long, text: String = "x") = AssEvent(
        start = SubTime.ofMillis(startMs),
        end = SubTime.ofMillis(endMs),
        text = text,
    )

    @Test fun rescale_24_to_25_keeps_frame_number() {
        // 24 → 25：24000ms 是 24fps 的第 576 帧，25fps 下第 576 帧 = 23040ms（不是拉长到 25000ms）
        val r = FramerateConverter.rescale(listOf(ev(24_000, 48_000)), fromFps = 24.0, toFps = 25.0)
        assertEquals(23_040L, r[0].start.millis)
        assertEquals(46_080L, r[0].end.millis)
    }

    @Test fun rescale_25_to_24_keeps_frame_number() {
        val r = FramerateConverter.rescale(listOf(ev(23_040, 46_080)), fromFps = 25.0, toFps = 24.0)
        assertEquals(24_000L, r[0].start.millis)
        assertEquals(48_000L, r[0].end.millis)
    }

    @Test fun rescale_same_fps_is_identity() {
        val r = FramerateConverter.rescale(listOf(ev(1_234, 5_678)), 30.0, 30.0)
        assertEquals(1_234L, r[0].start.millis)
        assertEquals(5_678L, r[0].end.millis)
    }

    @Test fun rescale_rounds_to_centiseconds_start_trunc_end_ceil() {
        val r = FramerateConverter.rescale(listOf(ev(1_001, 2_009)), fromFps = 24.0, toFps = 25.0)
        // 1001 * 24/25 = 960.96 → 960；2009 * 24/25 = 1928.64 +9 → 1937.64 → 1930
        assertEquals(960L, r[0].start.millis)
        assertEquals(1_930L, r[0].end.millis)
    }

    @Test fun rescale_preserves_text_and_other_fields() {
        val e = AssEvent(start = SubTime.ofMillis(1_000), end = SubTime.ofMillis(2_000), text = "Hi", style = "Title")
        val r = FramerateConverter.rescale(listOf(e), 24.0, 25.0)
        assertEquals("Hi", r[0].text)
        assertEquals("Title", r[0].style)
    }

    @Test fun rescale_transforms_karaoke_and_fad_tags() {
        // 行 0–2000ms，{\k50}a{\k50}b + \fad(200,200)，24 → 25：全部 ×24/25
        val e = ev(0, 2_000, """{\fad(200,200)\k50}a{\k50}b""")
        val r = FramerateConverter.rescale(listOf(e), 24.0, 25.0)
        assertEquals("""{\fad(192,192)\k48}a{\k48}b""", r[0].text)
        assertEquals(1_920L, r[0].end.millis)
    }

    @Test fun rescale_invalid_from_fps_throws() {
        assertThrows<IllegalArgumentException> {
            FramerateConverter.rescale(listOf(ev(0, 1)), fromFps = 0.0, toFps = 24.0)
        }
    }

    @Test fun rescale_invalid_to_fps_throws() {
        assertThrows<IllegalArgumentException> {
            FramerateConverter.rescale(listOf(ev(0, 1)), fromFps = 24.0, toFps = -5.0)
        }
    }

    @Test fun rescale_empty_list() {
        assertEquals(emptyList<AssEvent>(), FramerateConverter.rescale(emptyList(), 24.0, 25.0))
    }

    @Test fun frame_at_matches_floor_of_time_times_fps() {
        assertEquals(576L, FramerateConverter.frameAt(24_000, 24.0))
        assertEquals(0L, FramerateConverter.frameAt(41, 24.0))
        assertEquals(1L, FramerateConverter.frameAt(42, 24.0))
    }
}
