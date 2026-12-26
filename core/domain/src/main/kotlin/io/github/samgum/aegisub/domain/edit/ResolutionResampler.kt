package io.github.samgum.aegisub.domain.edit

import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.Margins
import kotlinx.collections.immutable.toPersistentList
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * 分辨率重采样器（复刻桌面 Aegisub Resolution Resampler）。
 *
 * 改变脚本分辨率（PlayResX/Y）并按比例缩放：
 * - **{\pos}/{\move}** 坐标（[Options.scalePositions]，按各自轴比例）。
 * - **样式字号**（按 Y 轴）、**描边/阴影**（[Options.scaleBorders]，按 Y 轴）、
 *   **边距**（L/R 按 X 轴，V 按 Y 轴）。
 * - **[Script Info] 的 PlayResX/PlayResY** 更新为目标值。
 *
 * 不改时间/文本/其它字段。纯函数；通过 `session.editScript` 接入，单撤销点。
 *
 * @author 伤感咩吖
 */
object ResolutionResampler {

    /** 重采样选项。 */
    data class Options(
        val scalePositions: Boolean = true,
        val scaleBorders: Boolean = true,
    )

    fun rescale(
        script: AssScript,
        fromW: Int,
        fromH: Int,
        toW: Int,
        toH: Int,
        options: Options = Options(),
    ): AssScript {
        require(fromW > 0 && fromH > 0 && toW > 0 && toH > 0) {
            "分辨率必须为正：from=${fromW}x$fromH to=${toW}x$toH"
        }
        val sx = toW.toDouble() / fromW
        val sy = toH.toDouble() / fromH

        val newEvents = script.events.map { e ->
            val m = e.margins
            val newMargins = if (m == Margins.ZERO) m else Margins(
                left = (m.left * sx).roundToInt(),
                right = (m.right * sx).roundToInt(),
                vertical = (m.vertical * sy).roundToInt(),
            )
            e.copy(
                margins = newMargins,
                text = scaleInlineTags(e.text, sx, sy, options.scalePositions, options.scaleBorders),
            )
        }.toPersistentList()
        val newStyles = script.styles.map { scaleStyle(it, sx, sy, options.scaleBorders) }.toPersistentList()
        var info = ScriptInfoOps.set(script.info, "PlayResX", toW.toString())
        info = ScriptInfoOps.set(info, "PlayResY", toH.toString())

        return script.copy(events = newEvents, styles = newStyles, info = info.toPersistentList())
    }

    /**
     * 缩放行内标签（与桌面 Aegisub 的 `dialog_resample.cpp` 一致）：
     * - 位置类（[scalePositions]）：`\pos`、`\move`、`\org`、矩形 `\clip`/`\iclip`（按各自轴）；
     * - 尺寸类（[scaleBorders] 控制描边/阴影）：`\fs`/`\fscy` 按 Y 轴，`\fscx` 按 X 轴，`\fsp` 按 X 轴，
     *   `\bord`/`\shad` 按 Y 轴；矢量 `\clip(m …)` 的坐标在桌面端不缩放（以 `\(i)clip(scale,…)` 的 scale 表达）。
     */
    fun scaleInlineTags(text: String, sx: Double, sy: Double, scalePositions: Boolean, scaleBorders: Boolean): String {
        if (!text.contains('\\')) return text
        var t = text
        if (scalePositions) {
            VisualTags.getPos(t)?.let { (x, y) ->
                t = VisualTags.setPos(t, (x * sx).roundToInt(), (y * sy).roundToInt())
            }
            VisualTags.getMove(t)?.let { m ->
                t = VisualTags.setMove(
                    t,
                    (m.x1 * sx).roundToInt(), (m.y1 * sy).roundToInt(),
                    (m.x2 * sx).roundToInt(), (m.y2 * sy).roundToInt(),
                    m.t1, m.t2,
                )
            }
            t = Regex("""\\org\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)""").replace(t) { m ->
                "\\org(${fmt(m.groupValues[1].toDouble() * sx)},${fmt(m.groupValues[2].toDouble() * sy)})"
            }
            t = Regex("""\\(i?clip)\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)""").replace(t) { m ->
                val g = m.groupValues
                "\\${g[1]}(${fmt(g[2].toDouble() * sx)},${fmt(g[3].toDouble() * sy)},${fmt(g[4].toDouble() * sx)},${fmt(g[5].toDouble() * sy)})"
            }
        }
        // 字号按 Y 轴缩放，\fscx 仅按宽高比变化 (sx / sy) 缩放（避免与 \fs 双重缩放），\fscy 不缩放；描边/阴影受 scaleBorders 控制
        t = scaleTag(t, "fs", sy)
        val aspectRatio = sx / sy
        if (abs(aspectRatio - 1.0) > 1e-6) {
            t = scaleTag(t, "fscx", aspectRatio)
        }
        t = scaleTag(t, "fsp", sx)
        if (scaleBorders) {
            t = scaleTag(t, "bord", sy)
            t = scaleTag(t, "shad", sy)
        }
        return t
    }

    private fun scaleTag(text: String, tag: String, factor: Double): String =
        Regex("""\\$tag(-?\d+(?:\.\d+)?)""").replace(text) { m ->
            val v = m.groupValues[1].toDouble()
            "\\$tag${fmt(v * factor)}"
        }

    private fun fmt(v: Double): String {
        val r = v.roundToInt()
        return if (abs(v - r) < 1e-6) r.toString() else "%.2f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.')
    }

    private fun round2(v: Double): Double = round(v * 100.0) / 100.0

    /** 缩放单个样式的字号/横向缩放比/描边/阴影/边距。 */
    private fun scaleStyle(s: AssStyle, sx: Double, sy: Double, scaleBorders: Boolean): AssStyle {
        val newMargins = Margins(
            left = (s.margins.left * sx).roundToInt(),
            right = (s.margins.right * sx).roundToInt(),
            vertical = (s.margins.vertical * sy).roundToInt(),
        )
        val newScaleX = if (abs(sx - sy) > 1e-6) round2(s.scaleX * (sx / sy)) else s.scaleX
        return s.copy(
            fontSize = s.fontSize * sy,
            scaleX = newScaleX,
            outlineWidth = if (scaleBorders) s.outlineWidth * sy else s.outlineWidth,
            shadowWidth = if (scaleBorders) s.shadowWidth * sy else s.shadowWidth,
            margins = newMargins,
        )
    }
}
