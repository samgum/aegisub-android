package io.github.samgum.aegisub.feature.preview.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import io.github.samgum.aegisub.domain.model.AssColor
import io.github.samgum.aegisub.domain.preview.DrawingSpec
import io.github.samgum.aegisub.domain.preview.SubtitleRenderInfo
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * ASS 视频画面字幕渲染叠加层（无需 libass 的高精度纯平台渲染引擎，全面对齐 VSFilter / libass 语义）：
 *
 * - 画面映射：字幕坐标按 **视频实际显示矩形**（letterbox / pillarbox 之后的区域）映射到 PlayRes。
 * - 行内标签：`\an1..9`、`\pos`/`\move`、`\fad`/`\fade`、`\frz`、真实 3D 透视 `\frx/\fry`（`android.graphics.Camera`）、
 *   `\org`、`\fscx/\fscy`、逐段 `\fs \fsp \bord \shad \1c..\4c \1a..\4a`、`\clip/\iclip`（矩形与完整矢量路径）、
 *   卡拉OK `\k/\ko/\kf`（字形级扫词）、`\q0..3` 智能均衡换行、以及 `BorderStyle == 3` 不透明背景底框。
 * - 真实高斯 `\blur` 与 `\be`：通过 `android.graphics.BlurMaskFilter(sigmaPx, NORMAL)` 对阴影、描边（`\bord > 0`）
 *   以及无描边填充层（`\bord == 0`，支持柔光发光字与矢量绘图）执行真实高斯模糊。
 * - 精确三次均匀 B 样条（`s ... p ... c`）：将 ASS B-spline 控制多边形精确转换为 $C^2$ 连续三次贝塞尔段，
 *   并在 `\p` 矢量绘图与结构化 `\clip(m / l / b / s / p / c)` 间共享同一路径构建器。
 *
 * @author 伤感咩吖
 */
@Composable
fun SubtitleOverlay(
    renderInfos: List<SubtitleRenderInfo>,
    modifier: Modifier = Modifier,
    /** 视频宽高比（width/height）；提供时字幕按视频画面矩形映射。 */
    videoAspectRatio: Float? = null,
    /** 脚本 WrapStyle（行内 \q 优先）。 */
    scriptWrapStyle: Int = 0,
    /** 按字体名解析内嵌字体（[Fonts] 附件解包后得到的 FontFamily）；返回 null 回退系统字体。 */
    fontResolver: (String) -> FontFamily? = { null },
) {
    if (renderInfos.isEmpty()) {
        Box(modifier.fillMaxSize())
        return
    }
    val measurer = rememberTextMeasurer()
    val cache = remember { LayoutCache() }
    // 用与 TextMeasurer 相同的 LocalDensity 做 px↔sp 换算：DrawScope 的 density/fontScale 在某些设备上
    // 与组合里的 LocalDensity 不一致（系统字体缩放），会让内置渲染比 libass 大出好几倍
    val composeDensity = LocalDensity.current

    Canvas(modifier = modifier.fillMaxSize()) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas

        // 1. 视频实际显示矩形（保持宽高比，居中）
        val frame: Rect = if (videoAspectRatio != null && videoAspectRatio > 0f && videoAspectRatio.isFinite()) {
            val scale = min(size.width / videoAspectRatio, size.height)
            val w = videoAspectRatio * scale
            Rect(Offset((size.width - w) / 2f, (size.height - scale) / 2f), Size(w, scale))
        } else {
            Rect(Offset.Zero, size)
        }

        // 2. 稳定排序：低层先画，高层后画，同层保持文件顺序
        val ordered = renderInfos.sortedBy { it.layer }

        // 3. 先排版所有行并解决碰撞，再统一绘制
        val plans = ArrayList<LinePlan>(ordered.size)
        val occupied = HashMap<Int, MutableList<Pair<LinePlan, Rect>>>()
        for (info in ordered) {
            val plan = layoutLine(
                info = info,
                frame = frame,
                measurer = measurer,
                cache = cache,
                scriptWrapStyle = scriptWrapStyle,
                fontResolver = fontResolver,
                drawDensity = composeDensity.density,
                fontScale = composeDensity.fontScale,
            ) ?: continue
            if (plan.collidable) resolveCollision(plan, occupied)
            plans += plan
        }
        for (plan in plans) drawLine(plan, frame, cache)
    }
}

private data class CachedAlphaMask(
    val bitmap: android.graphics.Bitmap,
    val padPx: Float,
    val downscale: Float,
)

/** 文本排版结果、智能换行宽度与高斯模糊 ALPHA_8 掩码的小型 LRU 缓存。 */
private class LayoutCache {
    private val map = object : LinkedHashMap<String, TextLayoutResult>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean = size > 160
    }
    private val strings = object : LinkedHashMap<String, LineStrings>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LineStrings>?): Boolean = size > 64
    }
    private val balancedWidths = object : LinkedHashMap<String, Int>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > 96
    }
    private val alphaMasks = object : LinkedHashMap<String, CachedAlphaMask>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedAlphaMask>?): Boolean = size > 36
    }

    fun get(key: String): TextLayoutResult? = map[key]
    fun put(key: String, value: TextLayoutResult) { map[key] = value }
    fun getStrings(key: String): LineStrings? = strings[key]
    fun putStrings(key: String, value: LineStrings) { strings[key] = value }
    fun getBalancedWidth(key: String): Int? = balancedWidths[key]
    fun putBalancedWidth(key: String, value: Int) { balancedWidths[key] = value }
    fun getAlphaMask(key: String): CachedAlphaMask? = alphaMasks[key]
    fun putAlphaMask(key: String, value: CachedAlphaMask) { alphaMasks[key] = value }
}

private class BlurPassGroup(
    val keyTag: String,
    val color: AssColor,
    val sigmaPx: Float,
    val bordPx: Float,
    val shadPx: Float,
    val layout: TextLayoutResult,
)

/** 一行字幕的排版结果与锚点。 */
private class LinePlan(
    val info: SubtitleRenderInfo,
    val signature: String,
    val hasText: Boolean,
    /** 按描边宽度分组的描边层（同层内只有该宽度的段可见）。 */
    val outlineGroups: List<Pair<Float, TextLayoutResult>>,
    /** 按 (阴影偏移, 描边宽度) 分组的阴影层。 */
    val shadowGroups: List<Pair<Pair<Float, Float>, TextLayoutResult>>,
    val fill: TextLayoutResult,
    val fillSweep: TextLayoutResult,
    /** 当存在 \blur 或 \be 时的精确单色模糊分组（阴影、有描边时的描边、以及 \bord==0 时的填充与扫词填充）。 */
    val blurredShadowGroups: List<BlurPassGroup>,
    val blurredOutlineGroups: List<BlurPassGroup>,
    val blurredBorderlessFillGroups: List<BlurPassGroup>,
    val blurredBorderlessSweepGroups: List<BlurPassGroup>,
    val sharpFillForMixedBlur: TextLayoutResult?,
    val sharpSweepForMixedBlur: TextLayoutResult?,
    val spanOffsets: IntArray,
    val anchor: Offset,
    var topLeft: Offset,
    val collidable: Boolean,
    val band: Int,
    val maxSigmaPx: Float,
)

private fun computeSigmaPx(blur: Double, be: Double, scaleY: Float): Float {
    val sBlur = blur.coerceAtLeast(0.0) * scaleY
    val sBe = sqrt(be.coerceAtLeast(0.0) / 2.0) * scaleY
    return hypot(sBlur, sBe).toFloat()
}

private fun layoutLine(
    info: SubtitleRenderInfo,
    frame: Rect,
    measurer: TextMeasurer,
    cache: LayoutCache,
    scriptWrapStyle: Int,
    fontResolver: (String) -> FontFamily?,
    drawDensity: Float,
    fontScale: Float,
): LinePlan? {
    val style = info.style
    val scaleX = frame.width / info.playResX.coerceAtLeast(1).toFloat()
    val scaleY = frame.height / info.playResY.coerceAtLeast(1).toFloat()

    val wrapStyle = (info.wrapStyle ?: scriptWrapStyle).coerceIn(0, 3)
    val noWrap = wrapStyle == 2
    val hasText = info.spans.isNotEmpty() || (info.drawings.isEmpty() && info.text.isNotBlank())

    val marginLeftPx = info.margins.left * scaleX
    val marginRightPx = info.margins.right * scaleX
    val marginVertPx = info.margins.vertical * scaleY

    val textAlign = when ((info.alignment - 1) % 3) {
        0 -> TextAlign.Left
        2 -> TextAlign.Right
        else -> TextAlign.Center
    }
    val spDivisor = drawDensity * fontScale

    val pos = info.effectivePos
    val maxWidthPx: Int = if (!hasText) 1 else when {
        noWrap -> (frame.width * 4f).toInt().coerceAtLeast(1)
        else -> (frame.width - marginLeftPx - marginRightPx).coerceAtLeast(16f).toInt()
    }

    val baseStyle = TextStyle(
        color = Color.White,
        fontSize = ((style.fontSize * scaleY).coerceAtLeast(4.0) / spDivisor).sp,
        fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
        fontFamily = resolveComposeFontFamily(style.font, fontResolver),
        textAlign = textAlign,
    )

    val signature = buildString {
        append(info.text); append('|'); append(style); append('|'); append(maxWidthPx)
        append('|'); append(spDivisor); append('|'); append(wrapStyle); append('|'); append(scaleX); append('|'); append(scaleY)
        append('|'); append(textAlign); append('|'); append(info.alignment)
        append('|'); append(System.identityHashCode(fontResolver))
        for (s in info.spans) {
            val kState = when (val k = s.karaokeProgress) {
                null -> -1
                else -> if (k >= 0.999f) 1 else 0
            }
            append('|').append(s.text).append(',').append(s.font).append(',').append(s.fontSize)
                .append(',').append(s.spacing).append(',').append(s.outlineWidth).append(',').append(s.shadowWidth)
                .append(',').append(s.blur).append(',').append(s.be)
                .append(',').append(s.bold).append(',').append(s.italic).append(',').append(s.underline).append(',').append(s.strikeout)
                .append(',').append(s.primaryColor).append(',').append(s.secondaryColor)
                .append(',').append(s.outlineColor).append(',').append(s.shadowColor)
                .append(',').append(kState)
        }
    }

    val strings = cache.getStrings(signature)
        ?: buildStrings(info, scaleX, scaleY, spDivisor, wrapStyle, fontResolver).also { cache.putStrings(signature, it) }

    // \q0（顶宽均衡换行）与 \q3（底宽均衡换行）：二分搜索保持相同行数 k 的最窄折行宽度
    val effectiveMaxWidthPx: Int = if (!hasText || (wrapStyle != 0 && wrapStyle != 3)) {
        maxWidthPx
    } else {
        cache.getBalancedWidth(signature) ?: computeBalancedWrapWidth(
            str = strings.fill,
            baseStyle = baseStyle,
            maxWidthPx = maxWidthPx,
            wrapStyle = wrapStyle,
            measurer = measurer,
        ).also { cache.putBalancedWidth(signature, it) }
    }

    fun measure(str: AnnotatedString, tag: String): TextLayoutResult {
        val key = "$tag|$effectiveMaxWidthPx|$signature"
        cache.get(key)?.let { return it }
        return measurer.measure(
            text = str,
            style = baseStyle,
            constraints = Constraints(maxWidth = effectiveMaxWidthPx),
            overflow = TextOverflow.Visible,
        ).also { cache.put(key, it) }
    }

    val emptyLayout = { measurer.measure(text = AnnotatedString(""), style = baseStyle, constraints = Constraints()) }
    val fill = if (hasText) measure(strings.fill, "fill") else emptyLayout()
    val fillSweep = if (hasText) measure(strings.fillSweep, "sweep") else fill
    val outlineGroups = if (hasText) strings.outline.map { (w, s) -> w to measure(s, "o$w") } else emptyList()
    val shadowGroups = if (hasText) strings.shadow.map { (k, s) -> k to measure(s, "s$k") } else emptyList()

    val maxSigmaPx = info.spans.maxOfOrNull { computeSigmaPx(it.blur, it.be, scaleY) } ?: 0f
    val hasLineBlur = hasText && maxSigmaPx >= MIN_BLUR_SIGMA_PX && info.style.borderStyle != 3

    val blurredShadowGroups: List<BlurPassGroup>
    val blurredOutlineGroups: List<BlurPassGroup>
    val blurredBorderlessFillGroups: List<BlurPassGroup>
    val blurredBorderlessSweepGroups: List<BlurPassGroup>
    val sharpFillForMixedBlur: TextLayoutResult?
    val sharpSweepForMixedBlur: TextLayoutResult?

    if (hasLineBlur) {
        blurredShadowGroups = strings.blurShadows.map { g ->
            BlurPassGroup(g.keyTag, g.color, g.sigmaPx, g.bordPx, g.shadPx, measure(g.text, g.keyTag))
        }
        blurredOutlineGroups = strings.blurOutlines.map { g ->
            BlurPassGroup(g.keyTag, g.color, g.sigmaPx, g.bordPx, 0f, measure(g.text, g.keyTag))
        }
        blurredBorderlessFillGroups = strings.blurBorderlessFills.map { g ->
            BlurPassGroup(g.keyTag, g.color, g.sigmaPx, 0f, 0f, measure(g.text, g.keyTag))
        }
        blurredBorderlessSweepGroups = strings.blurBorderlessSweeps.map { g ->
            BlurPassGroup(g.keyTag, g.color, g.sigmaPx, 0f, 0f, measure(g.text, g.keyTag))
        }
        sharpFillForMixedBlur = strings.sharpFillWhenBlurred?.let { measure(it, "sharpFillBlur") }
        sharpSweepForMixedBlur = strings.sharpSweepWhenBlurred?.let { measure(it, "sharpSweepBlur") }
    } else {
        blurredShadowGroups = emptyList()
        blurredOutlineGroups = emptyList()
        blurredBorderlessFillGroups = emptyList()
        blurredBorderlessSweepGroups = emptyList()
        sharpFillForMixedBlur = null
        sharpSweepForMixedBlur = null
    }

    val anchor = computeAnchorPointPx(info.alignment, pos, scaleX, scaleY, frame, marginLeftPx, marginRightPx, marginVertPx)
    val layoutWidth = if (hasText) fill.size.width.toFloat() else 0f
    val layoutHeight = if (hasText) fill.size.height.toFloat() else 0f
    val topLeft = computeTopLeftFromAnchor(info.alignment, anchor, layoutWidth, layoutHeight)

    val collidable = pos == null && !info.hasAnimation && info.origin == null && hasText
    val band = (info.alignment - 1) / 3
    return LinePlan(
        info = info,
        signature = "$effectiveMaxWidthPx|$signature",
        hasText = hasText,
        outlineGroups = outlineGroups,
        shadowGroups = shadowGroups,
        fill = fill,
        fillSweep = fillSweep,
        blurredShadowGroups = blurredShadowGroups,
        blurredOutlineGroups = blurredOutlineGroups,
        blurredBorderlessFillGroups = blurredBorderlessFillGroups,
        blurredBorderlessSweepGroups = blurredBorderlessSweepGroups,
        sharpFillForMixedBlur = sharpFillForMixedBlur,
        sharpSweepForMixedBlur = sharpSweepForMixedBlur,
        spanOffsets = strings.spanOffsets,
        anchor = anchor,
        topLeft = topLeft,
        collidable = collidable,
        band = band,
        maxSigmaPx = maxSigmaPx,
    )
}

private fun lineContentWidth(layout: TextLayoutResult, line: Int): Float =
    (layout.getLineRight(line) - layout.getLineLeft(line)).coerceAtLeast(0f)

/**
 * 智能均衡折行（对齐 libass `wrap_lines_smart`）：
 * - 先按 `maxWidthPx` 贪心测量得到行数 `k`
 * - 若发生了软换行（`k >= 2 && k > hardLines`），在 `[totalLineW / k, maxWidthPx]` 中二分搜索维持 `lineCount <= k` 的最窄宽度
 * - 对 `k == 2`：`\q3` 偏好底行 >= 顶行（最窄可行宽度天然最大化底行宽度）；`\q0` 若最窄处底行反而显著宽于顶行，则回退至使顶行 >= 底行的最均衡宽度
 */
private fun computeBalancedWrapWidth(
    str: AnnotatedString,
    baseStyle: TextStyle,
    maxWidthPx: Int,
    wrapStyle: Int,
    measurer: TextMeasurer,
): Int {
    if (str.text.isEmpty() || maxWidthPx <= 32) return maxWidthPx
    val greedy = measurer.measure(
        text = str,
        style = baseStyle,
        constraints = Constraints(maxWidth = maxWidthPx),
        overflow = TextOverflow.Visible,
    )
    val k = greedy.lineCount
    val hardLines = str.text.count { it == '\n' } + 1
    if (k < 2 || k <= hardLines) return maxWidthPx

    var sumLineW = 0f
    for (line in 0 until k) {
        sumLineW += lineContentWidth(greedy, line)
    }
    val minCandidate = ceil(sumLineW / k.toFloat()).toInt().coerceIn(16, maxWidthPx)
    if (minCandidate >= maxWidthPx - 2) return maxWidthPx

    var lo = minCandidate
    var hi = maxWidthPx
    var narrowestWidth = maxWidthPx
    var narrowestLayout = greedy

    while (hi - lo > 2) {
        val mid = (lo + hi) ushr 1
        val candidate = measurer.measure(
            text = str,
            style = baseStyle,
            constraints = Constraints(maxWidth = mid),
            overflow = TextOverflow.Visible,
        )
        if (candidate.lineCount <= k) {
            narrowestWidth = mid
            narrowestLayout = candidate
            hi = mid
        } else {
            lo = mid + 1
        }
    }

    if (wrapStyle == 0 && k == 2 && hardLines == 1) {
        val topW = lineContentWidth(narrowestLayout, 0)
        val botW = lineContentWidth(narrowestLayout, 1)
        if (botW > topW + 2f) {
            // \q0 偏好顶行更宽：在 [narrowestWidth, maxWidthPx] 中寻找使 top >= bottom 的最窄宽度
            var qLo = narrowestWidth
            var qHi = maxWidthPx
            var bestTopWiderWidth = maxWidthPx
            var foundTopWider = lineContentWidth(greedy, 0) >= lineContentWidth(greedy, 1)
            if (foundTopWider) {
                while (qHi - qLo > 2) {
                    val mid = (qLo + qHi) ushr 1
                    val cand = measurer.measure(
                        text = str,
                        style = baseStyle,
                        constraints = Constraints(maxWidth = mid),
                        overflow = TextOverflow.Visible,
                    )
                    if (cand.lineCount <= 2 && lineContentWidth(cand, 0) >= lineContentWidth(cand, 1)) {
                        bestTopWiderWidth = mid
                        qHi = mid
                    } else {
                        qLo = mid + 1
                    }
                }
                return bestTopWiderWidth
            }
        }
    }

    return narrowestWidth
}

private class BlurStringSpec(
    val keyTag: String,
    val color: AssColor,
    val sigmaPx: Float,
    val bordPx: Float,
    val shadPx: Float,
    val text: AnnotatedString,
)

private class LineStrings(
    val fill: AnnotatedString,
    val fillSweep: AnnotatedString,
    val outline: List<Pair<Float, AnnotatedString>>,
    val shadow: List<Pair<Pair<Float, Float>, AnnotatedString>>,
    val blurShadows: List<BlurStringSpec>,
    val blurOutlines: List<BlurStringSpec>,
    val blurBorderlessFills: List<BlurStringSpec>,
    val blurBorderlessSweeps: List<BlurStringSpec>,
    val sharpFillWhenBlurred: AnnotatedString?,
    val sharpSweepWhenBlurred: AnnotatedString?,
    /** 每个段在填充字符串中的 [start,end) 偏移。 */
    val spanOffsets: IntArray,
)

private fun spanText(raw: String, wrapStyle: Int): String {
    val softBreak = if (wrapStyle == 2) "\n" else " "
    return raw.replace("\\N", "\n").replace("\\n", softBreak).replace("\\h", "\u00A0")
}

private enum class Pass { FILL, SWEEP, OUTLINE, SHADOW }

private fun buildStrings(
    info: SubtitleRenderInfo,
    scaleX: Float,
    scaleY: Float,
    spDivisor: Float,
    wrapStyle: Int,
    fontResolver: (String) -> FontFamily?,
): LineStrings {
    fun AssColor.col() = toColor(1f)

    val outlineWidths = info.spans.map { it.outlineWidth.toFloat() }.distinct()
    val shadowKeys = info.spans.map { it.shadowWidth.toFloat() to it.outlineWidth.toFloat() }.distinct()

    fun spanStyleOf(span: io.github.samgum.aegisub.domain.preview.StyledTextSpan): SpanStyle {
        val fsPx = (span.fontSize * scaleY).coerceAtLeast(4.0).toFloat()
        val deco = when {
            span.underline && span.strikeout -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
            span.underline -> TextDecoration.Underline
            span.strikeout -> TextDecoration.LineThrough
            else -> TextDecoration.None
        }
        return SpanStyle(
            fontSize = (fsPx / spDivisor).sp,
            fontWeight = if (span.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (span.italic) FontStyle.Italic else FontStyle.Normal,
            fontFamily = resolveComposeFontFamily(span.font, fontResolver),
            textDecoration = deco,
            letterSpacing = ((span.spacing * scaleX) / spDivisor).sp,
        )
    }

    fun build(pass: Pass, outlineWidth: Float? = null, shadowKey: Pair<Float, Float>? = null): AnnotatedString = buildAnnotatedString {
        if (info.spans.isEmpty()) {
            val clean = spanText(info.text, wrapStyle)
            val s = info.style
            val color = when (pass) {
                Pass.OUTLINE -> s.outline.col()
                Pass.SHADOW -> s.shadow.col()
                else -> s.primary.col()
            }
            append(AnnotatedString(clean, SpanStyle(color = color)))
            return@buildAnnotatedString
        }
        for (span in info.spans) {
            val clean = spanText(span.text, wrapStyle)
            if (clean.isEmpty()) continue
            val base = spanStyleOf(span)
            val color: Color = when (pass) {
                Pass.OUTLINE -> if (span.outlineWidth.toFloat() == outlineWidth) span.outlineColor.col() else Color.Transparent
                Pass.SHADOW -> if ((span.shadowWidth.toFloat() to span.outlineWidth.toFloat()) == shadowKey) span.shadowColor.col() else Color.Transparent
                Pass.SWEEP -> span.primaryColor.col()
                Pass.FILL -> {
                    val k = span.karaokeProgress
                    if (k != null && k < 0.999f) span.secondaryColor.col() else span.primaryColor.col()
                }
            }
            withStyle(base.copy(color = color)) { append(clean) }
        }
    }

    val outline = (if (info.spans.isEmpty()) listOf(info.style.outlineWidth.toFloat()) else outlineWidths)
        .map { it to build(Pass.OUTLINE, outlineWidth = it) }
    val shadow = (if (info.spans.isEmpty()) listOf(info.style.shadowWidth.toFloat() to info.style.outlineWidth.toFloat()) else shadowKeys)
        .map { it to build(Pass.SHADOW, shadowKey = it) }

    val anyBlur = info.spans.any { computeSigmaPx(it.blur, it.be, scaleY) >= MIN_BLUR_SIGMA_PX }
    val blurShadows = ArrayList<BlurStringSpec>()
    val blurOutlines = ArrayList<BlurStringSpec>()
    val blurBorderlessFills = ArrayList<BlurStringSpec>()
    val blurBorderlessSweeps = ArrayList<BlurStringSpec>()
    var sharpFillWhenBlurred: AnnotatedString? = null
    var sharpSweepWhenBlurred: AnnotatedString? = null

    if (anyBlur && info.spans.isNotEmpty()) {
        fun quantSigma(s: Float): Int = (s * 10f).roundToInt()
        fun buildWhiteMask(predicate: (io.github.samgum.aegisub.domain.preview.StyledTextSpan) -> Boolean): AnnotatedString =
            buildAnnotatedString {
                for (span in info.spans) {
                    val clean = spanText(span.text, wrapStyle)
                    if (clean.isEmpty()) continue
                    val col = if (predicate(span)) Color.White else Color.Transparent
                    withStyle(spanStyleOf(span).copy(color = col)) { append(clean) }
                }
            }

        data class ShadGroupKey(val shadPx: Float, val bordPx: Float, val color: AssColor, val qSigma: Int)
        data class OutGroupKey(val bordPx: Float, val color: AssColor, val qSigma: Int)
        data class FillGroupKey(val color: AssColor, val qSigma: Int)

        val shadKeys = info.spans.mapNotNull { sp ->
            if (sp.shadowWidth <= 0.2) null
            else ShadGroupKey(sp.shadowWidth.toFloat(), sp.outlineWidth.toFloat(), sp.shadowColor, quantSigma(computeSigmaPx(sp.blur, sp.be, scaleY)))
        }.distinct()
        shadKeys.forEachIndexed { idx, gk ->
            blurShadows += BlurStringSpec(
                keyTag = "bs_${idx}_${gk.shadPx}_${gk.bordPx}_${gk.qSigma}",
                color = gk.color,
                sigmaPx = gk.qSigma / 10f,
                bordPx = gk.bordPx,
                shadPx = gk.shadPx,
                text = buildWhiteMask { sp ->
                    sp.shadowWidth.toFloat() == gk.shadPx &&
                        sp.outlineWidth.toFloat() == gk.bordPx &&
                        sp.shadowColor == gk.color &&
                        quantSigma(computeSigmaPx(sp.blur, sp.be, scaleY)) == gk.qSigma
                },
            )
        }

        val outKeys = info.spans.mapNotNull { sp ->
            if (sp.outlineWidth <= 0.05) null
            else OutGroupKey(sp.outlineWidth.toFloat(), sp.outlineColor, quantSigma(computeSigmaPx(sp.blur, sp.be, scaleY)))
        }.distinct()
        outKeys.forEachIndexed { idx, gk ->
            blurOutlines += BlurStringSpec(
                keyTag = "bo_${idx}_${gk.bordPx}_${gk.qSigma}",
                color = gk.color,
                sigmaPx = gk.qSigma / 10f,
                bordPx = gk.bordPx,
                shadPx = 0f,
                text = buildWhiteMask { sp ->
                    sp.outlineWidth.toFloat() == gk.bordPx &&
                        sp.outlineColor == gk.color &&
                        quantSigma(computeSigmaPx(sp.blur, sp.be, scaleY)) == gk.qSigma
                },
            )
        }

        // 当 \bord == 0 且存在 \blur/\be 时，填充层本身必须执行真实高斯模糊（修复 \bord0\blur5 发光/柔边字幕）
        val hasBorderlessBlurredSpan = info.spans.any { sp ->
            sp.outlineWidth <= 0.05 && computeSigmaPx(sp.blur, sp.be, scaleY) >= MIN_BLUR_SIGMA_PX
        }
        if (hasBorderlessBlurredSpan) {
            fun fillColorOf(sp: io.github.samgum.aegisub.domain.preview.StyledTextSpan): AssColor {
                val k = sp.karaokeProgress
                return if (k != null && k < 0.999f) sp.secondaryColor else sp.primaryColor
            }

            val bfKeys = info.spans.mapNotNull { sp ->
                val sig = computeSigmaPx(sp.blur, sp.be, scaleY)
                if (sp.outlineWidth <= 0.05 && sig >= MIN_BLUR_SIGMA_PX) {
                    FillGroupKey(fillColorOf(sp), quantSigma(sig))
                } else null
            }.distinct()
            bfKeys.forEachIndexed { idx, gk ->
                blurBorderlessFills += BlurStringSpec(
                    keyTag = "bbf_${idx}_${gk.qSigma}",
                    color = gk.color,
                    sigmaPx = gk.qSigma / 10f,
                    bordPx = 0f,
                    shadPx = 0f,
                    text = buildWhiteMask { sp ->
                        val sig = computeSigmaPx(sp.blur, sp.be, scaleY)
                        sp.outlineWidth <= 0.05 && sig >= MIN_BLUR_SIGMA_PX &&
                            fillColorOf(sp) == gk.color && quantSigma(sig) == gk.qSigma
                    },
                )
            }

            val bsKeys = info.spans.mapNotNull { sp ->
                val sig = computeSigmaPx(sp.blur, sp.be, scaleY)
                if (sp.outlineWidth <= 0.05 && sig >= MIN_BLUR_SIGMA_PX && sp.karaokeProgress != null) {
                    FillGroupKey(sp.primaryColor, quantSigma(sig))
                } else null
            }.distinct()
            bsKeys.forEachIndexed { idx, gk ->
                blurBorderlessSweeps += BlurStringSpec(
                    keyTag = "bbs_${idx}_${gk.qSigma}",
                    color = gk.color,
                    sigmaPx = gk.qSigma / 10f,
                    bordPx = 0f,
                    shadPx = 0f,
                    text = buildWhiteMask { sp ->
                        val sig = computeSigmaPx(sp.blur, sp.be, scaleY)
                        sp.outlineWidth <= 0.05 && sig >= MIN_BLUR_SIGMA_PX &&
                            sp.primaryColor == gk.color && quantSigma(sig) == gk.qSigma
                    },
                )
            }

            // 其余有描边（\bord > 0）或未开模糊的段继续用锐利填充画在顶层
            sharpFillWhenBlurred = buildAnnotatedString {
                for (span in info.spans) {
                    val clean = spanText(span.text, wrapStyle)
                    if (clean.isEmpty()) continue
                    val isBlurredFill = span.outlineWidth <= 0.05 && computeSigmaPx(span.blur, span.be, scaleY) >= MIN_BLUR_SIGMA_PX
                    val col = if (isBlurredFill) {
                        Color.Transparent
                    } else {
                        val k = span.karaokeProgress
                        if (k != null && k < 0.999f) span.secondaryColor.col() else span.primaryColor.col()
                    }
                    withStyle(spanStyleOf(span).copy(color = col)) { append(clean) }
                }
            }
            sharpSweepWhenBlurred = buildAnnotatedString {
                for (span in info.spans) {
                    val clean = spanText(span.text, wrapStyle)
                    if (clean.isEmpty()) continue
                    val isBlurredFill = span.outlineWidth <= 0.05 && computeSigmaPx(span.blur, span.be, scaleY) >= MIN_BLUR_SIGMA_PX
                    val col = if (isBlurredFill) Color.Transparent else span.primaryColor.col()
                    withStyle(spanStyleOf(span).copy(color = col)) { append(clean) }
                }
            }
        }
    }

    var n = 0
    val offsets = IntArray(info.spans.size * 2)
    info.spans.forEachIndexed { i, span ->
        offsets[i * 2] = n
        n += spanText(span.text, wrapStyle).length
        offsets[i * 2 + 1] = n
    }
    return LineStrings(
        fill = build(Pass.FILL),
        fillSweep = build(Pass.SWEEP),
        outline = outline,
        shadow = shadow,
        blurShadows = blurShadows,
        blurOutlines = blurOutlines,
        blurBorderlessFills = blurBorderlessFills,
        blurBorderlessSweeps = blurBorderlessSweeps,
        sharpFillWhenBlurred = sharpFillWhenBlurred,
        sharpSweepWhenBlurred = sharpSweepWhenBlurred,
        spanOffsets = offsets,
    )
}

private fun karaokeRectOf(layout: TextLayoutResult, start: Int, end: Int, topLeft: Offset): Rect? {
    if (end <= start || start < 0 || end > layout.layoutInput.text.length) return null
    var left = Float.MAX_VALUE
    var right = -Float.MAX_VALUE
    var top = Float.MAX_VALUE
    var bottom = -Float.MAX_VALUE
    for (i in start until end) {
        val b = layout.getBoundingBox(i)
        if (b.width <= 0f && b.height <= 0f) continue
        left = min(left, b.left); right = max(right, b.right)
        top = min(top, b.top); bottom = max(bottom, b.bottom)
    }
    if (left == Float.MAX_VALUE) return null
    return Rect(Offset(topLeft.x + left, topLeft.y + top), Offset(topLeft.x + right, topLeft.y + bottom))
}

private fun DrawScope.getOrBuildAlphaMask(
    cache: LayoutCache,
    cacheKey: String,
    layout: TextLayoutResult,
    strokeWidthPx: Float,
    includeFillWithStroke: Boolean,
): CachedAlphaMask? {
    cache.getAlphaMask(cacheKey)?.let { return it }
    val rawW = layout.size.width
    val rawH = layout.size.height
    if (rawW <= 0 || rawH <= 0) return null
    val padPx = ceil(strokeWidthPx + 6f).coerceAtLeast(4f)
    val fullW = rawW + (padPx * 2f).toInt()
    val fullH = rawH + (padPx * 2f).toInt()
    val maxDim = max(fullW, fullH)
    val downscale = if (maxDim > MAX_MASK_BITMAP_DIM) MAX_MASK_BITMAP_DIM.toFloat() / maxDim.toFloat() else 1f
    val bmpW = (fullW * downscale).toInt().coerceAtLeast(1)
    val bmpH = (fullH * downscale).toInt().coerceAtLeast(1)

    val srcBmp = android.graphics.Bitmap.createBitmap(bmpW, bmpH, android.graphics.Bitmap.Config.ARGB_8888)
    val androidCanvas = android.graphics.Canvas(srcBmp)
    if (downscale != 1f) {
        androidCanvas.scale(downscale, downscale)
    }
    val subScope = CanvasDrawScope()
    subScope.draw(
        density = this,
        layoutDirection = layoutDirection,
        canvas = androidx.compose.ui.graphics.Canvas(androidCanvas),
        size = Size(fullW.toFloat(), fullH.toFloat()),
    ) {
        val offset = Offset(padPx, padPx)
        if (strokeWidthPx > 0.05f) {
            drawText(textLayoutResult = layout, topLeft = offset, drawStyle = Stroke(width = strokeWidthPx))
            if (includeFillWithStroke) {
                drawText(textLayoutResult = layout, topLeft = offset, drawStyle = Fill)
            }
        } else {
            drawText(textLayoutResult = layout, topLeft = offset, drawStyle = Fill)
        }
    }
    val alphaBmp = srcBmp.extractAlpha()
    srcBmp.recycle()
    return CachedAlphaMask(alphaBmp, padPx, downscale).also { cache.putAlphaMask(cacheKey, it) }
}

private fun DrawScope.drawBlurPassGroup(
    group: BlurPassGroup,
    planSignature: String,
    topLeft: Offset,
    scaleY: Float,
    alphaMultiplier: Float,
    includeFillWithStroke: Boolean,
    cache: LayoutCache,
    paint: android.graphics.Paint,
    dstRect: android.graphics.RectF,
) {
    val strokePx = if (group.bordPx > 0.05f) group.bordPx * 2f * scaleY else 0f
    val col = group.color.toColor(alphaMultiplier)
    if (col.alpha <= 0.002f) return

    if (group.sigmaPx < MIN_BLUR_SIGMA_PX) {
        // 该分组无模糊：直接走锐利矢量字形绘制
        if (strokePx > 0.05f) {
            drawText(textLayoutResult = group.layout, color = col, topLeft = topLeft, drawStyle = Stroke(width = strokePx))
            if (includeFillWithStroke) {
                drawText(textLayoutResult = group.layout, color = col, topLeft = topLeft)
            }
        } else {
            drawText(textLayoutResult = group.layout, color = col, topLeft = topLeft)
        }
        return
    }

    val maskKey = "mask|${group.keyTag}|$includeFillWithStroke|$planSignature"
    val mask = getOrBuildAlphaMask(cache, maskKey, group.layout, strokePx, includeFillWithStroke) ?: return
    drawIntoCanvas { canvas ->
        paint.reset()
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
        paint.color = col.toArgb()
        val effectiveSigma = (group.sigmaPx * mask.downscale).coerceAtLeast(0.35f)
        paint.maskFilter = android.graphics.BlurMaskFilter(effectiveSigma, android.graphics.BlurMaskFilter.Blur.NORMAL)
        val left = topLeft.x - mask.padPx
        val top = topLeft.y - mask.padPx
        if (mask.downscale == 1f) {
            canvas.nativeCanvas.drawBitmap(mask.bitmap, left, top, paint)
        } else {
            val w = mask.bitmap.width / mask.downscale
            val h = mask.bitmap.height / mask.downscale
            dstRect.set(left, top, left + w, top + h)
            canvas.nativeCanvas.drawBitmap(mask.bitmap, null, dstRect, paint)
        }
        paint.maskFilter = null
    }
}

private fun DrawScope.drawOpaqueBorderBox(
    plan: LinePlan,
    scaleY: Float,
    alphaMultiplier: Float,
    paint: android.graphics.Paint,
) {
    val info = plan.info
    val layout = plan.fill
    if (!plan.hasText || layout.lineCount <= 0) return

    val bordVal = info.spans.maxOfOrNull { it.outlineWidth } ?: info.style.outlineWidth
    val shadVal = info.spans.maxOfOrNull { it.shadowWidth } ?: info.style.shadowWidth
    val padPx = (bordVal.coerceAtLeast(0.0) * scaleY).toFloat()
    val shadPx = (shadVal.coerceAtLeast(0.0) * scaleY).toFloat()

    val boxColor = (info.spans.firstOrNull()?.outlineColor ?: info.style.outline).toColor(alphaMultiplier)
    val shadColor = (info.spans.firstOrNull()?.shadowColor ?: info.style.shadow).toColor(alphaMultiplier)

    // 用 Path.Op.UNION 合并多行背景框，彻底消除半透明底框在行距交叠处的双重叠加黑缝
    val unionPath = android.graphics.Path()
    val linePath = android.graphics.Path()
    var hasAnyRect = false
    for (line in 0 until layout.lineCount) {
        val l = layout.getLineLeft(line)
        val r = layout.getLineRight(line)
        if (r - l <= 0.5f) continue
        val rectLeft = plan.topLeft.x + l - padPx
        val rectTop = plan.topLeft.y + layout.getLineTop(line) - padPx
        val rectRight = plan.topLeft.x + r + padPx
        val rectBottom = plan.topLeft.y + layout.getLineBottom(line) + padPx
        linePath.reset()
        linePath.addRect(rectLeft, rectTop, rectRight, rectBottom, android.graphics.Path.Direction.CW)
        if (!hasAnyRect) {
            unionPath.set(linePath)
            hasAnyRect = true
        } else {
            unionPath.op(linePath, android.graphics.Path.Op.UNION)
        }
    }
    if (!hasAnyRect) return

    val blurFilter = if (plan.maxSigmaPx >= MIN_BLUR_SIGMA_PX && plan.maxSigmaPx.isFinite()) {
        android.graphics.BlurMaskFilter(plan.maxSigmaPx, android.graphics.BlurMaskFilter.Blur.NORMAL)
    } else null

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        if (shadPx > 0.2f && shadColor.alpha > 0.002f) {
            paint.reset()
            paint.isAntiAlias = true
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = shadColor.toArgb()
            paint.maskFilter = blurFilter
            nc.save()
            nc.translate(shadPx, shadPx)
            nc.drawPath(unionPath, paint)
            nc.restore()
        }
        if (boxColor.alpha > 0.002f) {
            paint.reset()
            paint.isAntiAlias = true
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = boxColor.toArgb()
            paint.maskFilter = blurFilter
            nc.drawPath(unionPath, paint)
        }
        paint.maskFilter = null
    }
}

private fun DrawScope.drawLine(plan: LinePlan, frame: Rect, cache: LayoutCache) {
    val info = plan.info
    val opacity = info.opacityMultiplier.coerceIn(0f, 1f)
    if (opacity <= 0f) return
    val useOpacityLayer = opacity < 0.999f
    val drawingAlpha = if (useOpacityLayer) 1f else opacity

    val scaleX = frame.width / info.playResX.coerceAtLeast(1).toFloat()
    val scaleY = frame.height / info.playResY.coerceAtLeast(1).toFloat()

    val baseSx = (info.scaleX / 100f).coerceIn(0.05f, 10f)
    val baseSy = (info.scaleY / 100f).coerceIn(0.05f, 10f)
    val pivot = info.origin?.let { Offset(frame.left + it.first * scaleX, frame.top + it.second * scaleY) } ?: plan.anchor
    val has3dRotation = abs(info.rotationX) > 0.01f || abs(info.rotationY) > 0.01f

    val workPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    val workRect = android.graphics.RectF()

    val drawBody: DrawScope.() -> Unit = {
        val isOpaqueBox = info.style.borderStyle == 3
        val useRealBlurPasses = !isOpaqueBox && plan.maxSigmaPx >= MIN_BLUR_SIGMA_PX &&
            (plan.blurredShadowGroups.isNotEmpty() || plan.blurredOutlineGroups.isNotEmpty() || plan.blurredBorderlessFillGroups.isNotEmpty())

        if (isOpaqueBox) {
            drawOpaqueBorderBox(plan, scaleY, 1f, workPaint)
            drawText(textLayoutResult = plan.fill, topLeft = plan.topLeft)
        } else if (useRealBlurPasses) {
            // 1. 真实高斯模糊阴影层
            for (g in plan.blurredShadowGroups) {
                val off = Offset(plan.topLeft.x + g.shadPx * scaleY, plan.topLeft.y + g.shadPx * scaleY)
                drawBlurPassGroup(g, plan.signature, off, scaleY, 1f, includeFillWithStroke = true, cache, workPaint, workRect)
            }
            // 2. 真实高斯模糊描边层（\bord > 0）
            for (g in plan.blurredOutlineGroups) {
                drawBlurPassGroup(g, plan.signature, plan.topLeft, scaleY, 1f, includeFillWithStroke = false, cache, workPaint, workRect)
            }
            // 3. \bord == 0 时的真实高斯模糊柔光填充层 + 其余段的锐利填充层
            if (plan.blurredBorderlessFillGroups.isNotEmpty()) {
                for (g in plan.blurredBorderlessFillGroups) {
                    drawBlurPassGroup(g, plan.signature, plan.topLeft, scaleY, 1f, includeFillWithStroke = false, cache, workPaint, workRect)
                }
                plan.sharpFillForMixedBlur?.let { sharpFill ->
                    drawText(textLayoutResult = sharpFill, topLeft = plan.topLeft)
                }
            } else {
                drawText(textLayoutResult = plan.fill, topLeft = plan.topLeft)
            }
        } else {
            // 无 \blur/\be 的高速直接绘制路径
            for ((shadowKey, layout) in plan.shadowGroups) {
                val shadowPx = shadowKey.first
                val bordPx = shadowKey.second
                if (shadowPx <= 0.2f) continue
                val shadowTopLeft = Offset(plan.topLeft.x + shadowPx * scaleY, plan.topLeft.y + shadowPx * scaleY)
                if (bordPx > 0.05f) {
                    drawText(textLayoutResult = layout, topLeft = shadowTopLeft, drawStyle = Stroke(width = bordPx * 2f * scaleY))
                }
                drawText(textLayoutResult = layout, topLeft = shadowTopLeft)
            }
            for ((bordPx, layout) in plan.outlineGroups) {
                if (bordPx <= 0.05f) continue
                drawText(textLayoutResult = layout, topLeft = plan.topLeft, drawStyle = Stroke(width = bordPx * 2f * scaleY))
            }
            drawText(textLayoutResult = plan.fill, topLeft = plan.topLeft)
        }

        // 卡拉OK扫词：按字形宽度裁剪后重画主色（兼顾 \bord0\blur 发光卡拉OK段）
        info.spans.forEachIndexed { i, span ->
            val k = span.karaokeProgress ?: return@forEachIndexed
            if (k <= 0.001f || k >= 0.999f) return@forEachIndexed
            val r = karaokeRectOf(plan.fill, plan.spanOffsets[i * 2], plan.spanOffsets[i * 2 + 1], plan.topLeft) ?: return@forEachIndexed
            val padBlur = if (plan.blurredBorderlessSweepGroups.isNotEmpty()) plan.maxSigmaPx * 2.5f else 2f
            val right = r.left + (r.right - r.left) * k
            clipRect(left = r.left - padBlur, top = r.top - padBlur, right = right, bottom = r.bottom + padBlur) {
                if (plan.blurredBorderlessSweepGroups.isNotEmpty()) {
                    for (g in plan.blurredBorderlessSweepGroups) {
                        drawBlurPassGroup(g, plan.signature, plan.topLeft, scaleY, 1f, includeFillWithStroke = false, cache, workPaint, workRect)
                    }
                    plan.sharpSweepForMixedBlur?.let { sharpSweep ->
                        drawText(textLayoutResult = sharpSweep, topLeft = plan.topLeft)
                    }
                } else {
                    drawText(textLayoutResult = plan.fillSweep, topLeft = plan.topLeft)
                }
            }
        }

        // \p 矢量绘图（支持精确 B 样条与真实高斯 \blur / \be）
        for (d in info.drawings) {
            drawDrawing(d, plan, scaleX, scaleY, baseSx, baseSy, drawingAlpha, workPaint)
        }
    }

    val drawTransformed: DrawScope.() -> Unit = {
        if (has3dRotation) {
            // 真实 3D 透视矩阵（对标 libass 3D 投影焦距，绕 \org 或 anchor 先做局部 \fscx/\fscy 再投影）
            val matrix = android.graphics.Matrix()
            val camera = android.graphics.Camera()
            camera.save()
            camera.setLocation(0f, 0f, -(frame.height * 0.87f / 72f).coerceAtLeast(1f))
            if (info.rotationX != 0f) camera.rotateX(info.rotationX)
            if (info.rotationY != 0f) camera.rotateY(info.rotationY)
            if (info.rotationZ != 0f) camera.rotateZ(info.rotationZ)
            camera.getMatrix(matrix)
            camera.restore()
            matrix.preScale(baseSx, baseSy)
            matrix.preTranslate(-pivot.x, -pivot.y)
            matrix.postTranslate(pivot.x, pivot.y)

            drawIntoCanvas { canvas ->
                canvas.save()
                canvas.nativeCanvas.concat(matrix)
                try {
                    drawBody()
                } finally {
                    canvas.restore()
                }
            }
        } else {
            withTransform({
                if (abs(baseSx - 1f) > 0.001f || abs(baseSy - 1f) > 0.001f) {
                    scale(scaleX = baseSx, scaleY = baseSy, pivot = pivot)
                }
                if (info.rotationZ != 0f) {
                    rotate(degrees = -info.rotationZ, pivot = pivot)
                }
            }) {
                drawBody()
            }
        }
    }

    // 行内矩形/矢量裁剪（与 \p 绘图共享包含 m / l / b / s / p / c 的统一路径解析器）
    val vec = info.vectorClip
    val rect = info.clipRect
    val drawClipped: DrawScope.() -> Unit = {
        when {
            vec != null -> {
                val div = (1 shl (vec.scale - 1).coerceIn(0, 8)).toFloat()
                val rawBody = RAW_VEC_CLIP_RE.find(info.text)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
                    ?: vec.toCommandString()
                val parsed = parseAssDrawingToPath(
                    commands = rawBody,
                    ux = scaleX / div,
                    uy = scaleY / div,
                    offsetX = frame.left,
                    offsetY = frame.top,
                    closeFinalContour = true,
                )
                if (parsed.hasGeometry) {
                    clipPath(parsed.path, clipOp = if (vec.inverse) ClipOp.Difference else ClipOp.Intersect) {
                        drawTransformed()
                    }
                } else {
                    drawTransformed()
                }
            }
            rect != null -> {
                clipRect(
                    left = frame.left + min(rect.x1, rect.x2) * scaleX,
                    top = frame.top + min(rect.y1, rect.y2) * scaleY,
                    right = frame.left + max(rect.x1, rect.x2) * scaleX,
                    bottom = frame.top + max(rect.y1, rect.y2) * scaleY,
                    clipOp = if (rect.inverse) ClipOp.Difference else ClipOp.Intersect,
                ) {
                    drawTransformed()
                }
            }
            else -> drawTransformed()
        }
    }

    if (useOpacityLayer) {
        val layerPaint = Paint().apply { alpha = opacity }
        drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(Offset.Zero, size), layerPaint)
            try {
                drawClipped()
            } finally {
                canvas.restore()
            }
        }
    } else {
        drawClipped()
    }
}

private val RAW_VEC_CLIP_RE = Regex("""\\i?clip\(\s*(?:\d+\s*,\s*)?(m\s+[^)]+)""", RegexOption.IGNORE_CASE)
private val DRAWING_TOKEN_RE = Regex("""[mlbscpn]|[+-]?(?:\d+\.?\d*|\.\d+)""", RegexOption.IGNORE_CASE)

private class ParsedAssPath(
    val path: Path,
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
) {
    val hasGeometry: Boolean get() = minX <= maxX && minY <= maxY && minX != Float.MAX_VALUE
}

/**
 * 统一 ASS 矢量路径解析器（同时驱动 `\p` 矢量绘图与 `\clip` / `\iclip` 矢量蒙版）：
 * - 支持 `m`、`n`、`l`、`b`（三次贝塞尔）以及精确三次均匀 B 样条 `s ... p ... c`：
 *   对任意连续 4 个 B-spline 控制点 $(B_0, B_1, B_2, B_3)$（闭合 `c` 时首尾循环补入 `pts[0], pts[1], pts[2]`），
 *   按精确基矩阵转换为三次贝塞尔段：
 *   $C_0 = (B_0 + 4B_1 + B_2)/6,\; C_1 = (2B_1 + B_2)/3,\; C_2 = (B_1 + 2B_2)/3,\; C_3 = (B_1 + 4B_2 + B_3)/6$。
 */
private fun parseAssDrawingToPath(
    commands: String,
    ux: Float,
    uy: Float,
    offsetX: Float = 0f,
    offsetY: Float = 0f,
    closeFinalContour: Boolean = true,
): ParsedAssPath {
    val path = Path()
    if (commands.isBlank()) return ParsedAssPath(path, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)

    var minx = Float.MAX_VALUE
    var miny = Float.MAX_VALUE
    var maxx = -Float.MAX_VALUE
    var maxy = -Float.MAX_VALUE

    fun track(x: Float, y: Float) {
        if (x < minx) minx = x
        if (x > maxx) maxx = x
        if (y < miny) miny = y
        if (y > maxy) maxy = y
    }

    fun mapX(x: Float): Float = offsetX + x * ux
    fun mapY(y: Float): Float = offsetY + y * uy

    val tokens = DRAWING_TOKEN_RE.findAll(commands).map { it.value }.toList()
    var i = 0
    var cx = 0f
    var cy = 0f
    var contourStarted = false
    var contourHasSegments = false

    fun isNum(idx: Int): Boolean = idx < tokens.size && tokens[idx].let {
        val c = it[0]
        c.isDigit() || c == '-' || c == '+' || c == '.'
    }

    fun num(): Float {
        val v = tokens.getOrNull(i)?.toFloatOrNull() ?: 0f
        i++
        return v
    }

    while (i < tokens.size) {
        when (tokens[i].lowercase()) {
            "m" -> {
                i++
                if (contourStarted && contourHasSegments) path.close()
                var first = true
                while (isNum(i) && isNum(i + 1)) {
                    cx = num(); cy = num()
                    if (first) {
                        path.moveTo(mapX(cx), mapY(cy))
                        first = false
                        contourStarted = true
                        contourHasSegments = false
                    } else {
                        path.lineTo(mapX(cx), mapY(cy))
                        contourHasSegments = true
                    }
                    track(cx, cy)
                }
            }
            "n" -> {
                i++
                while (isNum(i) && isNum(i + 1)) {
                    cx = num(); cy = num()
                    path.moveTo(mapX(cx), mapY(cy))
                    contourStarted = true
                    contourHasSegments = false
                    track(cx, cy)
                }
            }
            "l" -> {
                i++
                while (isNum(i) && isNum(i + 1)) {
                    cx = num(); cy = num()
                    if (!contourStarted) {
                        path.moveTo(mapX(cx), mapY(cy))
                        contourStarted = true
                        contourHasSegments = false
                    } else {
                        path.lineTo(mapX(cx), mapY(cy))
                        contourHasSegments = true
                    }
                    track(cx, cy)
                }
            }
            "b" -> {
                i++
                while ((0..5).all { isNum(i + it) }) {
                    val x1 = num(); val y1 = num()
                    val x2 = num(); val y2 = num()
                    val x3 = num(); val y3 = num()
                    if (!contourStarted) {
                        path.moveTo(mapX(cx), mapY(cy))
                        contourStarted = true
                    }
                    path.cubicTo(mapX(x1), mapY(y1), mapX(x2), mapY(y2), mapX(x3), mapY(y3))
                    contourHasSegments = true
                    track(x1, y1); track(x2, y2); track(x3, y3)
                    cx = x3; cy = y3
                }
            }
            "s" -> {
                i++
                val splinePts = ArrayList<Pair<Float, Float>>(8)
                splinePts += cx to cy
                track(cx, cy)
                while (isNum(i) && isNum(i + 1)) {
                    val sx = num(); val sy = num()
                    splinePts += sx to sy
                }
                // 连续吞并紧随其后的 `p`（extend B-spline）指令控制点
                while (i < tokens.size && tokens[i].equals("p", ignoreCase = true)) {
                    i++
                    while (isNum(i) && isNum(i + 1)) {
                        val px = num(); val py = num()
                        splinePts += px to py
                    }
                }
                val closedByC = i < tokens.size && tokens[i].equals("c", ignoreCase = true)
                if (closedByC) i++

                if (splinePts.size >= 4) {
                    val evalPts = if (closedByC) {
                        ArrayList<Pair<Float, Float>>(splinePts.size + 3).apply {
                            addAll(splinePts)
                            add(splinePts[0])
                            add(splinePts[1])
                            add(splinePts[2])
                        }
                    } else {
                        splinePts
                    }
                    val b0 = evalPts[0]; val b1 = evalPts[1]; val b2 = evalPts[2]
                    val c0x = (b0.first + 4f * b1.first + b2.first) / 6f
                    val c0y = (b0.second + 4f * b1.second + b2.second) / 6f
                    track(c0x, c0y)

                    if (!contourStarted || (!contourHasSegments && closedByC)) {
                        path.moveTo(mapX(c0x), mapY(c0y))
                        contourStarted = true
                    } else {
                        path.lineTo(mapX(c0x), mapY(c0y))
                    }

                    for (j in 0..(evalPts.size - 4)) {
                        val p1 = evalPts[j + 1]
                        val p2 = evalPts[j + 2]
                        val p3 = evalPts[j + 3]
                        val c1x = (2f * p1.first + p2.first) / 3f
                        val c1y = (2f * p1.second + p2.second) / 3f
                        val c2x = (p1.first + 2f * p2.first) / 3f
                        val c2y = (p1.second + 2f * p2.second) / 3f
                        val c3x = (p1.first + 4f * p2.first + p3.first) / 6f
                        val c3y = (p1.second + 4f * p2.second + p3.second) / 6f
                        path.cubicTo(mapX(c1x), mapY(c1y), mapX(c2x), mapY(c2y), mapX(c3x), mapY(c3y))
                        track(c1x, c1y); track(c2x, c2y); track(c3x, c3y)
                        cx = c3x; cy = c3y
                        contourHasSegments = true
                    }
                    if (closedByC) {
                        path.close()
                        contourStarted = false
                        contourHasSegments = false
                    }
                } else {
                    for (k in 1 until splinePts.size) {
                        val pt = splinePts[k]
                        path.lineTo(mapX(pt.first), mapY(pt.second))
                        track(pt.first, pt.second)
                        cx = pt.first; cy = pt.second
                        contourHasSegments = true
                    }
                    if (closedByC && contourHasSegments) {
                        path.close()
                        contourStarted = false
                        contourHasSegments = false
                    }
                }
            }
            "p" -> {
                // 孤立的 `p`（未紧跟在 `s` 之后）：退化为折线点
                i++
                while (isNum(i) && isNum(i + 1)) {
                    val x = num(); val y = num()
                    path.lineTo(mapX(x), mapY(y))
                    cx = x; cy = y
                    contourHasSegments = true
                    track(cx, cy)
                }
            }
            "c" -> {
                if (contourStarted) {
                    path.close()
                    contourStarted = false
                    contourHasSegments = false
                }
                i++
            }
            else -> i++
        }
    }
    if (closeFinalContour && contourStarted && contourHasSegments) {
        path.close()
    }
    return ParsedAssPath(path, minx, miny, maxx, maxy)
}

/** 解析 `\p` 绘图指令并绘制（填充 + 描边 + 阴影 + 真实高斯 `\blur` / `\be`）。 */
private fun DrawScope.drawDrawing(
    d: DrawingSpec,
    plan: LinePlan,
    scaleX: Float,
    scaleY: Float,
    baseSx: Float,
    baseSy: Float,
    alphaMultiplier: Float,
    workPaint: android.graphics.Paint,
) {
    val unit = (1 shl (d.scale - 1).coerceIn(0, 12)).toFloat()
    val ux = scaleX / unit * ((d.scaleX / 100.0).toFloat() / baseSx)
    val uy = scaleY / unit * ((d.scaleY / 100.0).toFloat() / baseSy)

    val parsed = parseAssDrawingToPath(d.commands, ux, uy, closeFinalContour = true)
    if (!parsed.hasGeometry) return
    val path = parsed.path

    val bw = (parsed.maxX - parsed.minX) * ux
    val bh = (parsed.maxY - parsed.minY) * uy
    val info = plan.info
    val anchor = plan.anchor
    val left = when ((info.alignment - 1) % 3) {
        0 -> anchor.x
        2 -> anchor.x - bw
        else -> anchor.x - bw / 2f
    }
    val top = when (info.alignment) {
        in 7..9 -> anchor.y
        in 4..6 -> anchor.y - bh / 2f
        else -> anchor.y - bh
    }
    val origin = Offset(left - parsed.minX * ux, top - parsed.minY * uy - d.pbo * uy)
    val outlinePx = (d.outlineWidth * scaleY).toFloat().coerceAtLeast(0f)
    val shadowPx = (d.shadowWidth * scaleY).toFloat().coerceAtLeast(0f)
    val sigmaPx = computeSigmaPx(d.blur, d.be, scaleY)
    val hasBlur = sigmaPx >= MIN_BLUR_SIGMA_PX && sigmaPx.isFinite()

    val fill = d.primaryColor.toColor(alphaMultiplier)
    val stroke = d.outlineColor.toColor(alphaMultiplier)
    val shadow = d.shadowColor.toColor(alphaMultiplier)

    if (!hasBlur) {
        translate(origin.x, origin.y) {
            if (shadowPx > 0.2f) {
                translate(shadowPx, shadowPx) {
                    if (outlinePx > 0.05f) drawPath(path, shadow, style = Stroke(width = outlinePx * 2f))
                    drawPath(path, shadow)
                }
            }
            if (outlinePx > 0.05f) drawPath(path, stroke, style = Stroke(width = outlinePx * 2f))
            drawPath(path, fill)
        }
    } else {
        val androidPath = path.asAndroidPath()
        val blurFilter = android.graphics.BlurMaskFilter(sigmaPx, android.graphics.BlurMaskFilter.Blur.NORMAL)
        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.save()
            nc.translate(origin.x, origin.y)

            if (shadowPx > 0.2f && shadow.alpha > 0.002f) {
                nc.save()
                nc.translate(shadowPx, shadowPx)
                workPaint.reset()
                workPaint.isAntiAlias = true
                workPaint.color = shadow.toArgb()
                workPaint.maskFilter = blurFilter
                if (outlinePx > 0.05f) {
                    workPaint.style = android.graphics.Paint.Style.STROKE
                    workPaint.strokeWidth = outlinePx * 2f
                    workPaint.strokeJoin = android.graphics.Paint.Join.ROUND
                    workPaint.strokeCap = android.graphics.Paint.Cap.ROUND
                    nc.drawPath(androidPath, workPaint)
                }
                workPaint.style = android.graphics.Paint.Style.FILL
                nc.drawPath(androidPath, workPaint)
                nc.restore()
            }

            if (outlinePx > 0.05f) {
                // \bord > 0：模糊描边 + 锐利填充
                if (stroke.alpha > 0.002f) {
                    workPaint.reset()
                    workPaint.isAntiAlias = true
                    workPaint.style = android.graphics.Paint.Style.STROKE
                    workPaint.strokeWidth = outlinePx * 2f
                    workPaint.strokeJoin = android.graphics.Paint.Join.ROUND
                    workPaint.strokeCap = android.graphics.Paint.Cap.ROUND
                    workPaint.color = stroke.toArgb()
                    workPaint.maskFilter = blurFilter
                    nc.drawPath(androidPath, workPaint)
                }
                if (fill.alpha > 0.002f) {
                    workPaint.reset()
                    workPaint.isAntiAlias = true
                    workPaint.style = android.graphics.Paint.Style.FILL
                    workPaint.color = fill.toArgb()
                    workPaint.maskFilter = null
                    nc.drawPath(androidPath, workPaint)
                }
            } else {
                // \bord == 0：直接对填充矢量图形施加真实高斯模糊（支持发光遮罩与柔化图形）
                if (fill.alpha > 0.002f) {
                    workPaint.reset()
                    workPaint.isAntiAlias = true
                    workPaint.style = android.graphics.Paint.Style.FILL
                    workPaint.color = fill.toArgb()
                    workPaint.maskFilter = blurFilter
                    nc.drawPath(androidPath, workPaint)
                }
            }
            workPaint.maskFilter = null
            nc.restore()
        }
    }
}

private const val MIN_BLUR_SIGMA_PX = 0.35f
private const val MAX_MASK_BITMAP_DIM = 2048

/** 行碰撞避让：同一带（底部 / 中部 / 顶部）内的行互相让位，后出现的行把先出现的行推开。 */
private fun resolveCollision(plan: LinePlan, occupied: HashMap<Int, MutableList<Pair<LinePlan, Rect>>>) {
    val list = occupied.getOrPut(plan.band) { mutableListOf() }
    var rect = Rect(plan.topLeft, Size(plan.fill.size.width.toFloat(), plan.fill.size.height.toFloat()))
    var guard = 0
    while (guard++ < 64) {
        val hit = list.firstOrNull { it.second.overlaps(rect) } ?: break
        when (plan.band) {
            0 -> {
                val delta = rect.bottom - hit.second.top + 2f
                for (j in list.indices) list[j] = list[j].let { p -> p.first to p.second.shift(0f, -delta) }
            }
            2 -> {
                val delta = hit.second.bottom - rect.top + 2f
                for (j in list.indices) list[j] = list[j].let { p -> p.first to p.second.shift(0f, delta) }
            }
            else -> rect = rect.shift(0f, hit.second.bottom - rect.top + 2f)
        }
    }
    for ((p, r) in list) p.topLeft = Offset(r.left, r.top)
    list += plan to rect
    plan.topLeft = Offset(rect.left, rect.top)
}

private fun Rect.shift(dx: Float, dy: Float) = Rect(Offset(left + dx, top + dy), Offset(right + dx, bottom + dy))

fun resolveComposeFontFamily(name: String, fontResolver: (String) -> FontFamily? = { null }): FontFamily {
    fontResolver(name)?.let { return it }
    val low = name.lowercase()
    return when {
        "serif" in low && "sans" !in low || "song" in low || "明" in low || "宋" in low || "楷" in low -> FontFamily.Serif
        "mono" in low || "consolas" in low || "courier" in low -> FontFamily.Monospace
        else -> FontFamily.SansSerif
    }
}

private fun AssColor.toColor(alphaMultiplier: Float): Color =
    Color(
        red = r / 255f,
        green = g / 255f,
        blue = b / 255f,
        alpha = ((a / 255f) * alphaMultiplier).coerceIn(0f, 1f),
    )

private fun computeAnchorPointPx(
    alignment: Int,
    effectivePos: Pair<Float, Float>?,
    scaleX: Float,
    scaleY: Float,
    frame: Rect,
    marginLeftPx: Float,
    marginRightPx: Float,
    marginVerticalPx: Float,
): Offset {
    if (effectivePos != null) {
        return Offset(frame.left + effectivePos.first * scaleX, frame.top + effectivePos.second * scaleY)
    }
    val x = when (alignment) {
        1, 4, 7 -> frame.left + marginLeftPx
        3, 6, 9 -> frame.right - marginRightPx
        else -> frame.left + (frame.width + marginLeftPx - marginRightPx) / 2f
    }
    val y = when (alignment) {
        7, 8, 9 -> frame.top + marginVerticalPx
        4, 5, 6 -> frame.top + frame.height / 2f
        else -> frame.bottom - marginVerticalPx
    }
    return Offset(x, y)
}

private fun computeTopLeftFromAnchor(alignment: Int, anchor: Offset, layoutWidth: Float, layoutHeight: Float): Offset {
    val tx = when (alignment) {
        1, 4, 7 -> anchor.x
        3, 6, 9 -> anchor.x - layoutWidth
        else -> anchor.x - layoutWidth / 2f
    }
    val ty = when (alignment) {
        7, 8, 9 -> anchor.y
        4, 5, 6 -> anchor.y - layoutHeight / 2f
        else -> anchor.y - layoutHeight
    }
    return Offset(tx, ty)
}
