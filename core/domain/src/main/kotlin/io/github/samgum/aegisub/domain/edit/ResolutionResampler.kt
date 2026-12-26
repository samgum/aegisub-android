package io.github.samgum.aegisub.domain.edit

import io.github.samgum.aegisub.domain.model.AssColor
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.DialogueBlock
import io.github.samgum.aegisub.domain.model.Margins
import kotlinx.collections.immutable.toPersistentList
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * 分辨率重采样器（完整复刻桌面 Aegisub `src/resolution_resampler.cpp`）：
 *
 * - 支持四种画幅适配模式 [AspectMode]：`STRETCH`（非等比拉伸）、`ADD_BORDER`（加黑边等比置中）、
 *   `REMOVE_BORDER`（裁边等比满屏）、`MANUAL`（手动四周边距偏移）。
 * - 自动跳过 `Comment` 且 `effect` 以 `template` 或 `code` 开头的卡拉OK模板代码行。
 * - 原位保留 `\pos` / `\move` 浮点亚像素精度（整数时仍输出简洁整数）。
 * - 完整缩放 `\fs`、`\fscx`（仅宽高比变化量）、`\fsp`、`\pbo`、`\bord`、`\shad`、`\xbord`、`\ybord`、
 *   `\xshad`、`\yshad`、`\blur`、`\be`、矩形与矢量 `\clip` / `\iclip`、`\p` 矢量绘图块（[DialogueBlock.Drawing]）及 [AssStyle.spacing]。
 * - 更新 `PlayResX` / `PlayResY` 及已存在的 `LayoutResX` / `LayoutResY`（或显式启用 `setLayoutRes`）。
 * - 支持 ITU-R BT.601 / BT.709（TV 有限范围与 PC 全范围）[YCbCrMatrix] 色彩空间重采样（样式四色 + 行内 `\c` / `\1c..\4c`）。
 *
 * @author 伤感咩吖
 */
object ResolutionResampler {

    enum class AspectMode {
        STRETCH,
        ADD_BORDER,
        REMOVE_BORDER,
        MANUAL,
    }

    enum class YCbCrMatrix(val infoValue: String, val kr: Double, val kb: Double, val fullRange: Boolean) {
        NONE("None", 0.0, 0.0, false),
        TV_601("TV.601", 0.299, 0.114, false),
        PC_601("PC.601", 0.299, 0.114, true),
        TV_709("TV.709", 0.2126, 0.0722, false),
        PC_709("PC.709", 0.2126, 0.0722, true);

        companion object {
            fun fromScriptInfo(raw: String?): YCbCrMatrix = when (raw?.trim()?.uppercase(Locale.ROOT)) {
                "TV.601" -> TV_601
                "PC.601" -> PC_601
                "TV.709" -> TV_709
                "PC.709" -> PC_709
                else -> NONE
            }
        }
    }

    data class MarginOffsets(
        val top: Int = 0,
        val bottom: Int = 0,
        val left: Int = 0,
        val right: Int = 0,
    )

    /** 重采样选项（保持旧版两参数构造 100% 兼容）。 */
    data class Options(
        val scalePositions: Boolean = true,
        val scaleBorders: Boolean = true,
        val aspectMode: AspectMode = AspectMode.STRETCH,
        val margins: MarginOffsets = MarginOffsets(),
        val sourceMatrix: YCbCrMatrix = YCbCrMatrix.NONE,
        val destMatrix: YCbCrMatrix = YCbCrMatrix.NONE,
        val setLayoutRes: Boolean = false,
    )

    private data class GeometryTransform(
        val sx: Double,
        val sy: Double,
        val offsetLeft: Double,
        val offsetRight: Double,
        val offsetTop: Double,
        val offsetBottom: Double,
    )

    private fun computeTransform(fromW: Int, fromH: Int, toW: Int, toH: Int, options: Options): GeometryTransform {
        return when (options.aspectMode) {
            AspectMode.STRETCH -> GeometryTransform(
                sx = toW.toDouble() / fromW,
                sy = toH.toDouble() / fromH,
                offsetLeft = 0.0,
                offsetRight = 0.0,
                offsetTop = 0.0,
                offsetBottom = 0.0,
            )
            AspectMode.ADD_BORDER -> {
                val srcAr = fromW.toDouble() / fromH
                val dstAr = toW.toDouble() / toH
                if (dstAr >= srcAr) {
                    val s = toH.toDouble() / fromH
                    val padX = (toW - fromW * s) / 2.0
                    GeometryTransform(s, s, padX, padX, 0.0, 0.0)
                } else {
                    val s = toW.toDouble() / fromW
                    val padY = (toH - fromH * s) / 2.0
                    GeometryTransform(s, s, 0.0, 0.0, padY, padY)
                }
            }
            AspectMode.REMOVE_BORDER -> {
                val srcAr = fromW.toDouble() / fromH
                val dstAr = toW.toDouble() / toH
                if (dstAr >= srcAr) {
                    val s = toW.toDouble() / fromW
                    val cropY = (toH - fromH * s) / 2.0 // 负数偏移
                    GeometryTransform(s, s, 0.0, 0.0, cropY, cropY)
                } else {
                    val s = toH.toDouble() / fromH
                    val cropX = (toW - fromW * s) / 2.0 // 负数偏移
                    GeometryTransform(s, s, cropX, cropX, 0.0, 0.0)
                }
            }
            AspectMode.MANUAL -> {
                val m = options.margins
                val effW = (fromW + m.left + m.right).coerceAtLeast(1)
                val effH = (fromH + m.top + m.bottom).coerceAtLeast(1)
                val sx = toW.toDouble() / effW
                val sy = toH.toDouble() / effH
                GeometryTransform(
                    sx = sx,
                    sy = sy,
                    offsetLeft = m.left * sx,
                    offsetRight = m.right * sx,
                    offsetTop = m.top * sy,
                    offsetBottom = m.bottom * sy,
                )
            }
        }
    }

    private fun isAutomationTemplateOrCode(e: AssEvent): Boolean {
        if (!e.comment) return false
        val eff = e.effect.trim().lowercase(Locale.ROOT)
        return eff == "template" || eff.startsWith("template ") || eff == "code" || eff.startsWith("code ")
    }

    /** 将 [AssColor] 从 [from] YCbCr 色彩矩阵转换到 [to] 矩阵（Alpha 保持不变）。 */
    fun convertColor(color: AssColor, from: YCbCrMatrix, to: YCbCrMatrix): AssColor {
        if (from == YCbCrMatrix.NONE || to == YCbCrMatrix.NONE || from == to) return color

        val rNorm = color.r / 255.0
        val gNorm = color.g / 255.0
        val bNorm = color.b / 255.0

        // 1. RGB -> YCbCr (using sourceMatrix)
        val kr1 = from.kr
        val kb1 = from.kb
        val kg1 = 1.0 - kr1 - kb1
        val luma1 = kr1 * rNorm + kg1 * gNorm + kb1 * bNorm
        val cbUnit1 = 0.5 * (bNorm - luma1) / (1.0 - kb1)
        val crUnit1 = 0.5 * (rNorm - luma1) / (1.0 - kr1)

        val yVal: Double
        val cbVal: Double
        val crVal: Double
        if (from.fullRange) {
            yVal = 255.0 * luma1
            cbVal = 128.0 + 255.0 * cbUnit1
            crVal = 128.0 + 255.0 * crUnit1
        } else {
            yVal = 16.0 + 219.0 * luma1
            cbVal = 128.0 + 224.0 * cbUnit1
            crVal = 128.0 + 224.0 * crUnit1
        }

        // 2. YCbCr -> RGB (using destMatrix)
        val yNorm2: Double
        val cbUnit2: Double
        val crUnit2: Double
        if (to.fullRange) {
            yNorm2 = yVal / 255.0
            cbUnit2 = (cbVal - 128.0) / 255.0
            crUnit2 = (crVal - 128.0) / 255.0
        } else {
            yNorm2 = (yVal - 16.0) / 219.0
            cbUnit2 = (cbVal - 128.0) / 224.0
            crUnit2 = (crVal - 128.0) / 224.0
        }

        val kr2 = to.kr
        val kb2 = to.kb
        val kg2 = 1.0 - kr2 - kb2
        val outR = yNorm2 + 2.0 * (1.0 - kr2) * crUnit2
        val outB = yNorm2 + 2.0 * (1.0 - kb2) * cbUnit2
        val outG = (yNorm2 - kr2 * outR - kb2 * outB) / kg2

        return AssColor(
            r = (outR * 255.0).roundToInt().coerceIn(0, 255),
            g = (outG * 255.0).roundToInt().coerceIn(0, 255),
            b = (outB * 255.0).roundToInt().coerceIn(0, 255),
            a = color.a,
        )
    }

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
        val tf = computeTransform(fromW, fromH, toW, toH, options)
        val styleMap = script.styles.associateBy { it.name }
        val resampleColors = options.sourceMatrix != YCbCrMatrix.NONE &&
            options.destMatrix != YCbCrMatrix.NONE &&
            options.sourceMatrix != options.destMatrix

        val newEvents = script.events.map { e ->
            if (isAutomationTemplateOrCode(e)) return@map e

            val m = e.margins
            val baseAlign = VisualTags.getAlignment(e.text) ?: styleMap[e.style]?.alignment ?: 2
            val vOff = verticalMarginOffsetForAlignment(baseAlign, tf)
            val newMargins = if (m == Margins.ZERO) {
                m
            } else {
                Margins(
                    left = if (m.left != 0) (m.left * tf.sx + tf.offsetLeft).roundToInt().coerceAtLeast(0) else 0,
                    right = if (m.right != 0) (m.right * tf.sx + tf.offsetRight).roundToInt().coerceAtLeast(0) else 0,
                    vertical = if (m.vertical != 0) (m.vertical * tf.sy + vOff).roundToInt().coerceAtLeast(0) else 0,
                )
            }
            var newText = scaleInlineTagsWithOffset(
                text = e.text,
                sx = tf.sx,
                sy = tf.sy,
                offsetX = tf.offsetLeft,
                offsetY = tf.offsetTop,
                scalePositions = options.scalePositions,
                scaleBorders = options.scaleBorders,
            )
            if (resampleColors && newText.contains('c', ignoreCase = true)) {
                newText = resampleInlineColors(newText, options.sourceMatrix, options.destMatrix)
            }
            e.copy(margins = newMargins, text = newText)
        }.toPersistentList()

        val newStyles = script.styles.map { st ->
            scaleStyle(st, tf, options.scaleBorders, options.sourceMatrix, options.destMatrix)
        }.toPersistentList()

        var info = ScriptInfoOps.set(script.info, "PlayResX", toW.toString())
        info = ScriptInfoOps.set(info, "PlayResY", toH.toString())
        if (options.setLayoutRes || ScriptInfoOps.get(info, "LayoutResX") != null) {
            info = ScriptInfoOps.set(info, "LayoutResX", toW.toString())
        }
        if (options.setLayoutRes || ScriptInfoOps.get(info, "LayoutResY") != null) {
            info = ScriptInfoOps.set(info, "LayoutResY", toH.toString())
        }
        if (options.destMatrix != YCbCrMatrix.NONE) {
            info = ScriptInfoOps.set(info, "YCbCr Matrix", options.destMatrix.infoValue)
        }

        return script.copy(events = newEvents, styles = newStyles, info = info.toPersistentList())
    }

    private fun verticalMarginOffsetForAlignment(alignment: Int, tf: GeometryTransform): Double = when {
        alignment in 7..9 -> tf.offsetTop
        alignment in 1..3 -> tf.offsetBottom
        else -> 0.0
    }

    private val posRe = Regex("""\\pos\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)""")
    private val moveRe = Regex("""\\move\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)(?:\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?))?\s*\)""")
    private val orgRe = Regex("""\\org\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)""")
    private val rectClipRe = Regex("""\\(i?clip)\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)""")
    private val vecClipRe = Regex("""\\(i?clip)\(\s*(?:(\d+)\s*,\s*)?(m\s+[^)]+)\)""", RegexOption.IGNORE_CASE)
    private val drawingTokenRe = Regex("""[mnlbspcMNLBSPC]|-?\d+(?:\.\d+)?""")
    private val inlineColorRe = Regex("""\\([1-4]?c)(&?[Hh][0-9A-Fa-f]{1,8}&?)""")

    fun scaleInlineTags(
        text: String,
        sx: Double,
        sy: Double,
        scalePositions: Boolean,
        scaleBorders: Boolean,
    ): String = scaleInlineTagsWithOffset(
        text = text,
        sx = sx,
        sy = sy,
        offsetX = 0.0,
        offsetY = 0.0,
        scalePositions = scalePositions,
        scaleBorders = scaleBorders,
    )

    internal fun scaleInlineTagsWithOffset(
        text: String,
        sx: Double,
        sy: Double,
        offsetX: Double,
        offsetY: Double,
        scalePositions: Boolean,
        scaleBorders: Boolean,
    ): String {
        if (!text.contains('\\')) return text

        // 先按结构块切分，以准确缩放 \p 矢量绘图块 (DialogueBlock.Drawing) 且不误伤普通数字文本
        val blocks = DialogueBlock.parse(text)
        val hasDrawing = blocks.any { it is DialogueBlock.Drawing }
        var t = if (hasDrawing) {
            DialogueBlock.toText(
                blocks.map { blk ->
                    if (blk is DialogueBlock.Drawing) {
                        DialogueBlock.Drawing(scaleVectorCommands(blk.text, sx, sy, 0.0, 0.0), blk.scale)
                    } else {
                        blk
                    }
                },
            )
        } else {
            text
        }

        if (scalePositions) {
            t = posRe.replace(t) { m ->
                val x = m.groupValues[1].toDouble() * sx + offsetX
                val y = m.groupValues[2].toDouble() * sy + offsetY
                "\\pos(${fmt(x)},${fmt(y)})"
            }
            t = moveRe.replace(t) { m ->
                val g = m.groupValues
                val x1 = g[1].toDouble() * sx + offsetX
                val y1 = g[2].toDouble() * sy + offsetY
                val x2 = g[3].toDouble() * sx + offsetX
                val y2 = g[4].toDouble() * sy + offsetY
                if (g[5].isNotEmpty() && g[6].isNotEmpty()) {
                    "\\move(${fmt(x1)},${fmt(y1)},${fmt(x2)},${fmt(y2)},${g[5]},${g[6]})"
                } else {
                    "\\move(${fmt(x1)},${fmt(y1)},${fmt(x2)},${fmt(y2)})"
                }
            }
            t = orgRe.replace(t) { m ->
                val x = m.groupValues[1].toDouble() * sx + offsetX
                val y = m.groupValues[2].toDouble() * sy + offsetY
                "\\org(${fmt(x)},${fmt(y)})"
            }
            t = rectClipRe.replace(t) { m ->
                val g = m.groupValues
                val x1 = g[2].toDouble() * sx + offsetX
                val y1 = g[3].toDouble() * sy + offsetY
                val x2 = g[4].toDouble() * sx + offsetX
                val y2 = g[5].toDouble() * sy + offsetY
                "\\${g[1]}(${fmt(x1)},${fmt(y1)},${fmt(x2)},${fmt(y2)})"
            }
            t = vecClipRe.replace(t) { m ->
                val cmdName = m.groupValues[1]
                val scaleStr = m.groupValues[2]
                val clipScale = scaleStr.toIntOrNull()?.coerceAtLeast(1) ?: 1
                val subDiv = (1 shl (clipScale - 1).coerceIn(0, 20)).toDouble()
                val scaledCmds = scaleVectorCommands(
                    commands = m.groupValues[3],
                    sx = sx,
                    sy = sy,
                    offsetX = offsetX * subDiv,
                    offsetY = offsetY * subDiv,
                )
                if (scaleStr.isNotEmpty()) "\\$cmdName($scaleStr,$scaledCmds)" else "\\$cmdName($scaledCmds)"
            }
        }

        t = scaleTag(t, "fs", sy)
        val aspectRatio = sx / sy
        if (abs(aspectRatio - 1.0) > 1e-6) {
            t = scaleTag(t, "fscx", aspectRatio)
        }
        t = scaleTag(t, "fsp", sx)
        t = scaleTag(t, "pbo", sy)
        if (scaleBorders) {
            t = scaleTag(t, "bord", sy)
            t = scaleTag(t, "xbord", sx)
            t = scaleTag(t, "ybord", sy)
            t = scaleTag(t, "shad", sy)
            t = scaleTag(t, "xshad", sx)
            t = scaleTag(t, "yshad", sy)
            t = scaleTag(t, "blur", sy)
            t = scaleTag(t, "be", sy)
        }
        return t
    }

    /** 缩放 ASS 矢量绘图指令串（`m / n / l / b / s / p / c`），偶数参数按 X 轴，奇数参数按 Y 轴。 */
    fun scaleVectorCommands(
        commands: String,
        sx: Double,
        sy: Double,
        offsetX: Double = 0.0,
        offsetY: Double = 0.0,
    ): String {
        val tokens = drawingTokenRe.findAll(commands).map { it.value }.toList()
        if (tokens.isEmpty()) return commands
        val sb = StringBuilder(commands.length + 16)
        var coordParity = 0
        for ((idx, tk) in tokens.withIndex()) {
            if (idx > 0) sb.append(' ')
            val first = tk[0]
            if (first.isLetter()) {
                sb.append(tk)
                coordParity = 0
            } else {
                val num = tk.toDoubleOrNull()
                if (num == null) {
                    sb.append(tk)
                } else {
                    val transformed = if (coordParity % 2 == 0) num * sx + offsetX else num * sy + offsetY
                    sb.append(fmt(transformed))
                    coordParity++
                }
            }
        }
        return sb.toString()
    }

    private fun resampleInlineColors(text: String, from: YCbCrMatrix, to: YCbCrMatrix): String =
        inlineColorRe.replace(text) { m ->
            val tagPrefix = m.groupValues[1]
            val parsed = AssColor.parseAssOrNull(m.groupValues[2]) ?: return@replace m.value
            val converted = convertColor(parsed, from, to)
            "\\$tagPrefix${converted.toBgrTagString()}"
        }

    private fun scaleTag(text: String, tag: String, factor: Double): String =
        Regex("""\\$tag(?![a-zA-Z])(-?\d+(?:\.\d+)?)""").replace(text) { m ->
            val v = m.groupValues[1].toDouble()
            "\\$tag${fmt(v * factor)}"
        }

    private fun fmt(v: Double): String {
        val r = v.roundToInt()
        return if (abs(v - r) < 1e-6) r.toString()
        else "%.3f".format(Locale.US, v).trimEnd('0').trimEnd('.')
    }

    private fun round2(v: Double): Double = round(v * 100.0) / 100.0

    /** 缩放单个样式的字号 / 横向缩放比 / 字距 / 描边 / 阴影 / 边距，并在指定时重采样四色。 */
    private fun scaleStyle(
        s: AssStyle,
        tf: GeometryTransform,
        scaleBorders: Boolean,
        srcMatrix: YCbCrMatrix,
        dstMatrix: YCbCrMatrix,
    ): AssStyle {
        val vOff = verticalMarginOffsetForAlignment(s.alignment, tf)
        val newMargins = Margins(
            left = (s.margins.left * tf.sx + tf.offsetLeft).roundToInt().coerceAtLeast(0),
            right = (s.margins.right * tf.sx + tf.offsetRight).roundToInt().coerceAtLeast(0),
            vertical = (s.margins.vertical * tf.sy + vOff).roundToInt().coerceAtLeast(0),
        )
        val newScaleX = if (abs(tf.sx - tf.sy) > 1e-6) round2(s.scaleX * (tf.sx / tf.sy)) else s.scaleX
        val newSpacing = if (s.spacing == 0.0) 0.0 else round2(s.spacing * tf.sx)
        return s.copy(
            fontSize = s.fontSize * tf.sy,
            scaleX = newScaleX,
            spacing = newSpacing,
            primary = convertColor(s.primary, srcMatrix, dstMatrix),
            secondary = convertColor(s.secondary, srcMatrix, dstMatrix),
            outline = convertColor(s.outline, srcMatrix, dstMatrix),
            shadow = convertColor(s.shadow, srcMatrix, dstMatrix),
            outlineWidth = if (scaleBorders) s.outlineWidth * tf.sy else s.outlineWidth,
            shadowWidth = if (scaleBorders) s.shadowWidth * tf.sy else s.shadowWidth,
            margins = newMargins,
        )
    }
}
