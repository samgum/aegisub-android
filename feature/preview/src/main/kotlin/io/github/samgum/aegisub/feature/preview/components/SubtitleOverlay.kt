package io.github.samgum.aegisub.feature.preview.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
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
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * ASS 视频画面字幕渲染叠加层（在 Compose Canvas 上按 libass 语义近似实现，无需 libass）。
 *
 * - 画面映射：字幕坐标按 **视频实际显示矩形**（letterbox / pillarbox 之后的区域）映射到 PlayRes，
 *   而不是整个容器；这样 `\pos`、边距、字号都与视频画面一致。
 * - 行内标签：`\an1..9`、`\pos`/`\move`、`\fad`/`\fade`、`\frz`（绕 `\org`）、`\fscx/\fscy`、
 *   逐段 `\fs \fsp \bord \shad \1c..\4c \1a..\4a`、`\clip/\iclip`（矩形与矢量）、卡拉OK `\k/\ko/\kf`、`\q` 换行模式。
 * - `\kf` 扫词按**字形宽度**推进（裁剪填充层），而不是按字符数切换颜色。
 * - `\p1` 矢量绘图（`m l b s p c n`）以填充 + 描边 + 阴影绘制。
 * - 无 `\pos`/`\move`/`\org`/`\t` 的行做简单的行碰撞避让（与 VSFilter/libass 相同的视觉效果）。
 * - `\frx/\fry` 以 cos 压缩近似透视；`\blur/\be` 以半透明外描边近似。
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
    val composeDensity = androidx.compose.ui.platform.LocalDensity.current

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
            val plan = layoutLine(info, frame, measurer, cache, scriptWrapStyle, fontResolver, composeDensity.density, composeDensity.fontScale) ?: continue
            if (plan.collidable) resolveCollision(plan, occupied)
            plans += plan
        }
        for (plan in plans) drawLine(plan, frame)
    }
}

/** 文本排版结果的小型 LRU 缓存：静态行在播放刷新时不必重新测量。 */
private class LayoutCache {
    private val map = object : LinkedHashMap<String, TextLayoutResult>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean = size > 128
    }
    private val strings = object : LinkedHashMap<String, LineStrings>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LineStrings>?): Boolean = size > 64
    }
    fun get(key: String): TextLayoutResult? = map[key]
    fun put(key: String, value: TextLayoutResult) { map[key] = value }
    fun getStrings(key: String): LineStrings? = strings[key]
    fun putStrings(key: String, value: LineStrings) { strings[key] = value }
}

/** 一行字幕的排版结果与锚点。 */
private class LinePlan(
    val info: SubtitleRenderInfo,
    /** 按描边宽度分组的描边层（同层内只有该宽度的段可见）。 */
    val outlineGroups: List<Pair<Float, TextLayoutResult>>,
    /** 按 (阴影偏移, 描边宽度) 分组的阴影层。 */
    val shadowGroups: List<Pair<Pair<Float, Float>, TextLayoutResult>>,
    val fill: TextLayoutResult,
    val fillSweep: TextLayoutResult,
    val spanOffsets: IntArray,
    val anchor: Offset,
    var topLeft: Offset,
    val collidable: Boolean,
    val band: Int,
    val blur: Double,
)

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

    val wrapStyle = info.wrapStyle ?: scriptWrapStyle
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

    // 可用宽度：受左右边距限制（\pos 行也一样，锚点决定对齐方式）；\q2 不换行。
    // 不按锚点位置逐帧计算，否则 \move 行每帧都会打乱排版缓存。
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

    // 排版签名：正文、样式、逐段 \t 颜色/透明度动画、卡拉OK 唱满状态、字体解析器、字号比例（\fad/\fade 整行透明度在绘制层应用）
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
                .append(',').append(s.bold).append(',').append(s.italic).append(',').append(s.underline).append(',').append(s.strikeout)
                .append(',').append(s.primaryColor).append(',').append(s.secondaryColor)
                .append(',').append(s.outlineColor).append(',').append(s.shadowColor)
                .append(',').append(kState)
        }
    }

    fun measure(str: AnnotatedString, tag: String): TextLayoutResult {
        val key = "$tag|$signature"
        cache.get(key)?.let { return it }
        return measurer.measure(text = str, style = baseStyle, constraints = Constraints(maxWidth = maxWidthPx), overflow = TextOverflow.Visible)
            .also { cache.put(key, it) }
    }

    val strings = cache.getStrings(signature) ?: buildStrings(info, scaleX, scaleY, spDivisor, noWrap, fontResolver).also { cache.putStrings(signature, it) }
    val emptyLayout = { measurer.measure(text = AnnotatedString(""), style = baseStyle, constraints = Constraints()) }
    val fill = if (hasText) measure(strings.fill, "fill") else emptyLayout()
    val fillSweep = if (hasText) measure(strings.fillSweep, "sweep") else fill
    val outlineGroups = if (hasText) strings.outline.map { (w, s) -> w to measure(s, "o${w}") } else emptyList()
    val shadowGroups = if (hasText) strings.shadow.map { (k, s) -> k to measure(s, "s${k}") } else emptyList()

    val anchor = computeAnchorPointPx(info.alignment, pos, scaleX, scaleY, frame, marginLeftPx, marginRightPx, marginVertPx)
    val layoutWidth = if (hasText) fill.size.width.toFloat() else 0f
    val layoutHeight = if (hasText) fill.size.height.toFloat() else 0f
    val topLeft = computeTopLeftFromAnchor(info.alignment, anchor, layoutWidth, layoutHeight)

    val collidable = pos == null && !info.hasAnimation && info.origin == null && hasText
    val band = (info.alignment - 1) / 3
    val blur = info.spans.maxOfOrNull { it.blur } ?: 0.0
    return LinePlan(info, outlineGroups, shadowGroups, fill, fillSweep, strings.spanOffsets, anchor, topLeft, collidable, band, blur)
}

private class LineStrings(
    val fill: AnnotatedString,
    val fillSweep: AnnotatedString,
    val outline: List<Pair<Float, AnnotatedString>>,
    val shadow: List<Pair<Pair<Float, Float>, AnnotatedString>>,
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
    noWrap: Boolean,
    fontResolver: (String) -> FontFamily?,
): LineStrings {
    val wrapStyle = if (noWrap) 2 else (info.wrapStyle ?: 0)
    fun AssColor.col() = toColor(1f)

    val outlineWidths = info.spans.map { it.outlineWidth.toFloat() }.distinct()
    val shadowKeys = info.spans.map { it.shadowWidth.toFloat() to it.outlineWidth.toFloat() }.distinct()

    fun build(pass: Pass, outlineWidth: Float? = null, shadowKey: Pair<Float, Float>? = null): AnnotatedString = buildAnnotatedString {
        if (info.spans.isEmpty()) {
            val clean = spanText(info.text, wrapStyle)
            val s = info.style
            val color = when (pass) {
                Pass.OUTLINE -> s.outline.col(); Pass.SHADOW -> s.shadow.col(); else -> s.primary.col()
            }
            append(AnnotatedString(clean, SpanStyle(color = color)))
            return@buildAnnotatedString
        }
        for (span in info.spans) {
            val clean = spanText(span.text, wrapStyle)
            if (clean.isEmpty()) continue
            val fsPx = (span.fontSize * scaleY).coerceAtLeast(4.0).toFloat()
            val deco = when {
                span.underline && span.strikeout -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                span.underline -> TextDecoration.Underline
                span.strikeout -> TextDecoration.LineThrough
                else -> TextDecoration.None
            }
            val base = SpanStyle(
                fontSize = (fsPx / spDivisor).sp,
                fontWeight = if (span.bold) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (span.italic) FontStyle.Italic else FontStyle.Normal,
                fontFamily = resolveComposeFontFamily(span.font, fontResolver),
                textDecoration = deco,
                letterSpacing = ((span.spacing * scaleX) / spDivisor).sp,
            )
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

    var n = 0
    val offsets = IntArray(info.spans.size * 2)
    info.spans.forEachIndexed { i, span ->
        offsets[i * 2] = n
        n += spanText(span.text, wrapStyle).length
        offsets[i * 2 + 1] = n
    }
    return LineStrings(build(Pass.FILL), build(Pass.SWEEP), outline, shadow, offsets)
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

private fun DrawScope.drawLine(plan: LinePlan, frame: Rect) {
    val info = plan.info
    val opacity = info.opacityMultiplier.coerceIn(0f, 1f)
    if (opacity <= 0f) return
    val useOpacityLayer = opacity < 0.999f
    val drawingAlpha = if (useOpacityLayer) 1f else opacity

    val scaleX = frame.width / info.playResX.coerceAtLeast(1).toFloat()
    val scaleY = frame.height / info.playResY.coerceAtLeast(1).toFloat()

    val baseSx = (info.scaleX / 100f).coerceIn(0.05f, 10f)
    val baseSy = (info.scaleY / 100f).coerceIn(0.05f, 10f)
    val sx = baseSx * cos(Math.toRadians(info.rotationY.toDouble())).toFloat()
    val sy = baseSy * cos(Math.toRadians(info.rotationX.toDouble())).toFloat()
    val pivot = info.origin?.let { Offset(frame.left + it.first * scaleX, frame.top + it.second * scaleY) } ?: plan.anchor

    val drawContent: DrawScope.() -> Unit = {
        withTransform({
            if (abs(sx - 1f) > 0.001f || abs(sy - 1f) > 0.001f) scale(scaleX = sx, scaleY = sy, pivot = pivot)
            if (info.rotationZ != 0f) rotate(degrees = -info.rotationZ, pivot = pivot)
        }) {
            // 阴影：轮廓剪影（描边 + 填充），偏移 \shad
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
            // 描边：2 × \bord
            for ((bordPx, layout) in plan.outlineGroups) {
                if (bordPx <= 0.05f) continue
                drawText(textLayoutResult = layout, topLeft = plan.topLeft, drawStyle = Stroke(width = bordPx * 2f * scaleY))
            }
            // \blur / \be 近似：用逐级加宽、逐级减淡的描边模拟柔和的边缘
            if (plan.blur > 0.05 && plan.outlineGroups.isNotEmpty()) {
                val blurPx = (plan.blur * scaleY).toFloat()
                for ((bordPx, layout) in plan.outlineGroups) {
                    for (k in 1..3) {
                        drawText(
                            textLayoutResult = layout,
                            topLeft = plan.topLeft,
                            drawStyle = Stroke(width = bordPx * 2f * scaleY + blurPx * 2f * k),
                            alpha = 0.22f / k,
                        )
                    }
                }
            }
            // 填充（卡拉OK 段先画次色）
            drawText(textLayoutResult = plan.fill, topLeft = plan.topLeft)
            // 卡拉OK扫词：按字形宽度裁剪后重画主色（已唱满的段在填充层就是主色，不必重画）
            info.spans.forEachIndexed { i, span ->
                val k = span.karaokeProgress ?: return@forEachIndexed
                if (k <= 0.001f) return@forEachIndexed
                if (k >= 0.999f) return@forEachIndexed
                val r = karaokeRectOf(plan.fill, plan.spanOffsets[i * 2], plan.spanOffsets[i * 2 + 1], plan.topLeft) ?: return@forEachIndexed
                val right = r.left + (r.right - r.left) * k
                clipRect(left = r.left - 2f, top = r.top - 2f, right = right, bottom = r.bottom + 2f) {
                    drawText(textLayoutResult = plan.fillSweep, topLeft = plan.topLeft)
                }
            }
            // 矢量绘图
            for (d in info.drawings) drawDrawing(d, plan, scaleX, scaleY, baseSx, baseSy, drawingAlpha)
        }
    }

    // 行内裁剪
    val vec = info.vectorClip
    val rect = info.clipRect
    val drawClipped: DrawScope.() -> Unit = {
        when {
            vec != null && vec.points.size >= 3 -> {
                val div = (1 shl (vec.scale - 1).coerceIn(0, 8)).toFloat()
                val path = Path().apply {
                    val p0 = vec.points.first()
                    moveTo(frame.left + (p0.x / div) * scaleX, frame.top + (p0.y / div) * scaleY)
                    for (idx in 1 until vec.points.size) {
                        val pt = vec.points[idx]
                        lineTo(frame.left + (pt.x / div) * scaleX, frame.top + (pt.y / div) * scaleY)
                    }
                    close()
                }
                clipPath(path, clipOp = if (vec.inverse) ClipOp.Difference else ClipOp.Intersect) { drawContent() }
            }
            rect != null -> {
                clipRect(
                    left = frame.left + min(rect.x1, rect.x2) * scaleX,
                    top = frame.top + min(rect.y1, rect.y2) * scaleY,
                    right = frame.left + max(rect.x1, rect.x2) * scaleX,
                    bottom = frame.top + max(rect.y1, rect.y2) * scaleY,
                    clipOp = if (rect.inverse) ClipOp.Difference else ClipOp.Intersect,
                ) { drawContent() }
            }
            else -> drawContent()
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

private val drawingToken = Regex("""[mlbscpn]|[+-]?(?:\d+\.?\d*|\.\d+)""")

/** 解析 `\p` 绘图指令并绘制（填充 + 描边 + 阴影）。坐标单位 = 2^(1-p) 脚本像素，再乘相对于整行缩放的局部 \fscx/\fscy。 */
private fun DrawScope.drawDrawing(
    d: DrawingSpec,
    plan: LinePlan,
    scaleX: Float,
    scaleY: Float,
    baseSx: Float,
    baseSy: Float,
    alphaMultiplier: Float,
) {
    val unit = (1 shl (d.scale - 1).coerceIn(0, 12)).toFloat()
    val ux = scaleX / unit * ((d.scaleX / 100.0).toFloat() / baseSx)
    val uy = scaleY / unit * ((d.scaleY / 100.0).toFloat() / baseSy)
    val path = Path()
    var minx = Float.MAX_VALUE; var miny = Float.MAX_VALUE; var maxx = -Float.MAX_VALUE; var maxy = -Float.MAX_VALUE
    val tokens = drawingToken.findAll(d.commands).map { it.value }.toList()
    var i = 0
    var cx = 0f; var cy = 0f
    fun track(x: Float, y: Float) {
        minx = min(minx, x); maxx = max(maxx, x); miny = min(miny, y); maxy = max(maxy, y)
    }
    var started = false
    fun isNum(idx: Int) = idx < tokens.size && tokens[idx].let { it[0].isDigit() || it[0] == '-' || it[0] == '+' || it[0] == '.' }
    while (i < tokens.size) {
        val cmd = tokens[i]
        fun num(): Float { val v = tokens.getOrNull(i)?.toFloatOrNull() ?: 0f; i++; return v }
        when (cmd) {
            // ASS 绘图指令后可跟任意多组坐标：`l x y x y x y` 等价于连续多条线段
            "m" -> {
                i++
                if (started) path.close()
                var first = true
                while (isNum(i) && isNum(i + 1)) {
                    cx = num(); cy = num()
                    if (first) { path.moveTo(cx * ux, cy * uy); first = false; started = true } else path.lineTo(cx * ux, cy * uy)
                    track(cx, cy)
                }
            }
            "n" -> { i++; while (isNum(i) && isNum(i + 1)) { cx = num(); cy = num(); path.moveTo(cx * ux, cy * uy); track(cx, cy) } }
            "l" -> { i++; while (isNum(i) && isNum(i + 1)) { cx = num(); cy = num(); path.lineTo(cx * ux, cy * uy); track(cx, cy) } }
            "b", "s" -> {
                i++
                while ((0..5).all { isNum(i + it) }) {
                    val x1 = num(); val y1 = num(); val x2 = num(); val y2 = num()
                    val x3 = num(); val y3 = num()
                    // `b` 为三次贝塞尔；`s` 为 B 样条，这里以 (x2,y2) 为控制点的二次曲线近似
                    if (cmd == "b") path.cubicTo(x1 * ux, y1 * uy, x2 * ux, y2 * uy, x3 * ux, y3 * uy)
                    else path.quadraticBezierTo(x2 * ux, y2 * uy, x3 * ux, y3 * uy)
                    track(x1, y1); track(x2, y2); track(x3, y3)
                    cx = x3; cy = y3
                }
            }
            "p" -> {
                i++
                while (isNum(i) && isNum(i + 1)) {
                    val x = num(); val y = num()
                    path.quadraticBezierTo(cx * ux, cy * uy, x * ux, y * uy); cx = x; cy = y; track(cx, cy)
                }
            }
            "c" -> { path.close(); i++ }
            else -> i++ // 游离的数字或未知记号：跳过
        }
    }
    if (minx == Float.MAX_VALUE) return
    path.close()
    val bw = (maxx - minx) * ux
    val bh = (maxy - miny) * uy
    val info = plan.info
    // 绘图包围盒按 \an 锚定（libass 把绘图当作字形，惯用 \an7\pos）
    val anchor = plan.anchor
    val left = when ((info.alignment - 1) % 3) { 0 -> anchor.x; 2 -> anchor.x - bw; else -> anchor.x - bw / 2f }
    val top = when (info.alignment) { in 7..9 -> anchor.y; in 4..6 -> anchor.y - bh / 2f; else -> anchor.y - bh }
    val origin = Offset(left - minx * ux, top - miny * uy - d.pbo * uy)
    val outlinePx = (d.outlineWidth * scaleY).toFloat().coerceAtLeast(0f)
    val shadowPx = (d.shadowWidth * scaleY).toFloat().coerceAtLeast(0f)
    translate(origin.x, origin.y) {
        val fill = d.primaryColor.toColor(alphaMultiplier)
        val stroke = d.outlineColor.toColor(alphaMultiplier)
        val shadow = d.shadowColor.toColor(alphaMultiplier)
        if (shadowPx > 0.2f) {
            translate(shadowPx, shadowPx) {
                if (outlinePx > 0.05f) drawPath(path, shadow, style = Stroke(width = outlinePx * 2f))
                drawPath(path, shadow)
            }
        }
        if (outlinePx > 0.05f) drawPath(path, stroke, style = Stroke(width = outlinePx * 2f))
        drawPath(path, fill)
    }
}

/** 行碰撞避让：同一带（底部 / 中部 / 顶部）内的行互相让位，后出现的行把先出现的行推开。 */
private fun resolveCollision(plan: LinePlan, occupied: HashMap<Int, MutableList<Pair<LinePlan, Rect>>>) {
    val list = occupied.getOrPut(plan.band) { mutableListOf() }
    var rect = Rect(plan.topLeft, Size(plan.fill.size.width.toFloat(), plan.fill.size.height.toFloat()))
    var guard = 0
    while (guard++ < 64) {
        val hit = list.firstOrNull { it.second.overlaps(rect) } ?: break
        when (plan.band) {
            0 -> { // 底部对齐：已占用的行整体上移
                val delta = rect.bottom - hit.second.top + 2f
                for (j in list.indices) list[j] = list[j].let { p -> p.first to p.second.shift(0f, -delta) }
            }
            2 -> { // 顶部对齐：已占用的行整体下移
                val delta = hit.second.bottom - rect.top + 2f
                for (j in list.indices) list[j] = list[j].let { p -> p.first to p.second.shift(0f, delta) }
            }
            else -> rect = rect.shift(0f, hit.second.bottom - rect.top + 2f) // 中部：当前行下移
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
