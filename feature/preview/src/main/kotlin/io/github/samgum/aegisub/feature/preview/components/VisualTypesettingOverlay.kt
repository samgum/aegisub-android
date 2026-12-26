package io.github.samgum.aegisub.feature.preview.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.samgum.aegisub.domain.edit.VisualTags
import io.github.samgum.aegisub.feature.preview.R
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 桌面 Aegisub 全部 8 种可视化打字模式（对齐 `default_toolbar.json` 中 `visual_tools`）：
 * - [CROSSHAIR]：标准十字准星坐标探针（点按设 \pos 或查看脚本坐标）
 * - [POSITION]：拖拽定位 `\pos(x,y)`
 * - [MOVE]：两点运动轨迹 `\move(x1,y1,x2,y2[,t1,t2])`
 * - [ROTATE_Z]：Z 轴旋转圆盘手柄 `\frz`
 * - [ROTATE_XY]：3D 透视网格旋转 `\frx`/`\fry` + 原点 `\org(x,y)`
 * - [SCALE]：XY 缩放包围框手柄 `\fscx`/`\fscy`
 * - [CLIP_RECT]：画面直接框选/拖拽四角矩形裁剪 `\clip(x1,y1,x2,y2)`
 * - [CLIP_VECTOR]：桌面级矢量蒙版裁剪 `\clip(m ... l ... b ...)`（含折线、三次贝塞尔切线手柄、de Casteljau 插点与删点）
 *
 * @author 伤感咩吖
 */
enum class VisualToolMode {
    CROSSHAIR,
    POSITION,
    MOVE,
    ROTATE_Z,
    ROTATE_XY,
    SCALE,
    CLIP_RECT,
    CLIP_VECTOR,
}

/**
 * 对齐桌面 Aegisub `VisualToolVectorClip` 的矢量裁剪子工具：
 * - [DRAG]：拖拽锚点、三次贝塞尔切线方框控制柄或整体平移矢量蒙版
 * - [ADD_LINE]：点按/拖拽追加折线顶点 (`m` / `l`)
 * - [ADD_BEZIER]：点按/拖出切线追加平滑三次贝塞尔曲线段 (`b`)
 * - [INSERT]：在线段或三次贝塞尔曲线上精确插点（曲线采用 de Casteljau 无损二分裂）
 * - [DELETE]：点按删除锚点（或将贝塞尔控制柄还原为直线）
 */
enum class VectorClipSubTool {
    DRAG,
    ADD_LINE,
    ADD_BEZIER,
    INSERT,
    DELETE,
}

private enum class VecHandleSlot { ANCHOR, C1, C2 }
private data class VecHandleRef(val cmdIndex: Int, val slot: VecHandleSlot)

@Composable
fun VisualTypesettingOverlay(
    playResX: Int,
    playResY: Int,
    mode: VisualToolMode,
    currentPos: Pair<Int, Int>?,
    currentMove: VisualTags.MoveParams?,
    onPosChange: (x: Int, y: Int) -> Unit,
    onMoveChange: (x1: Int, y1: Int, x2: Int, y2: Int) -> Unit,
    modifier: Modifier = Modifier,
    currentRotation: VisualTags.Rotation3dParams = VisualTags.Rotation3dParams(),
    currentOrigin: Pair<Int, Int>? = null,
    currentScale: VisualTags.ScaleParams = VisualTags.ScaleParams(),
    currentClipRect: VisualTags.ClipRect? = null,
    currentVectorClip: VisualTags.VectorClip? = null,
    onRotationZChange: (deg: Int) -> Unit = {},
    onRotation3dChange: (frx: Int, fry: Int) -> Unit = { _, _ -> },
    onOriginChange: (x: Int, y: Int) -> Unit = { _, _ -> },
    onScaleChange: (scaleX: Int, scaleY: Int) -> Unit = { _, _ -> },
    onClipRectChange: (x1: Int, y1: Int, x2: Int, y2: Int, inverse: Boolean) -> Unit = { _, _, _, _, _ -> },
    onVectorClipChange: (VisualTags.VectorClip) -> Unit = {},
    /** 保留既有 `\move` 中 `t1, t2` 时间参数的可选提交回调；未提供时回退至 [onMoveChange]。 */
    onMoveChangeWithTimes: ((x1: Int, y1: Int, x2: Int, y2: Int, t1: Int, t2: Int) -> Unit)? = null,
    /** 当前活动字幕行原始文本（用于拖拽期间生成零撤销栈污染的实时预览文本）。 */
    activeEventText: String = "",
    /** 拖拽过程中实时回调变换后的事件文本，松手/取消时重置为 `null`。 */
    onLivePreviewTextChange: (String?) -> Unit = {},
    /** 拖拽过程中实时回调纯文本变换函数 `(String) -> String`，松手/取消时重置为 `null`。 */
    onPreviewTextTransform: (((String) -> String)?) -> Unit = {},
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val defaultPos = remember(playResX, playResY) { (playResX / 2) to (playResY * 85 / 100) }
    val hitRadiusPx = with(LocalDensity.current) { 24.dp.toPx() }

    val curOnPosChange by rememberUpdatedState(onPosChange)
    val curOnMoveChange by rememberUpdatedState(onMoveChange)
    val curOnMoveChangeWithTimes by rememberUpdatedState(onMoveChangeWithTimes)
    val curOnRotationZChange by rememberUpdatedState(onRotationZChange)
    val curOnRotation3dChange by rememberUpdatedState(onRotation3dChange)
    val curOnOriginChange by rememberUpdatedState(onOriginChange)
    val curOnScaleChange by rememberUpdatedState(onScaleChange)
    val curOnClipRectChange by rememberUpdatedState(onClipRectChange)
    val curOnVectorClipChange by rememberUpdatedState(onVectorClipChange)
    val curActiveEventText by rememberUpdatedState(activeEventText)
    val curOnLivePreviewTextChange by rememberUpdatedState(onLivePreviewTextChange)
    val curOnPreviewTextTransform by rememberUpdatedState(onPreviewTextTransform)

    val curPos by rememberUpdatedState(currentPos)
    val curMove by rememberUpdatedState(currentMove)
    val curRotation by rememberUpdatedState(currentRotation)
    val curOrigin by rememberUpdatedState(currentOrigin)
    val curScale by rememberUpdatedState(currentScale)
    val curClipRect by rememberUpdatedState(currentClipRect)
    val curVectorClip by rememberUpdatedState(currentVectorClip)

    fun emitLivePreview(transform: (String) -> String) {
        curOnPreviewTextTransform(transform)
        curOnLivePreviewTextChange(transform(curActiveEventText))
    }

    fun clearLivePreview() {
        curOnPreviewTextTransform(null)
        curOnLivePreviewTextChange(null)
    }

    DisposableEffect(mode) {
        onDispose { clearLivePreview() }
    }

    var hoverCoord by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var livePos by remember(currentPos, mode, playResX, playResY) { mutableStateOf(currentPos ?: defaultPos) }

    val initA = currentMove?.let { it.x1 to it.y1 } ?: currentPos ?: defaultPos
    val initB = currentMove?.let { it.x2 to it.y2 } ?: ((defaultPos.first) to (playResY / 2))
    var liveA by remember(currentMove, mode, playResX, playResY) { mutableStateOf(initA) }
    var liveB by remember(currentMove, mode, playResX, playResY) { mutableStateOf(initB) }
    var draggingMovePointA by remember { mutableStateOf(true) }

    var liveFrz by remember(currentRotation.frz, mode) { mutableStateOf(currentRotation.frz.roundToInt()) }
    var liveFrx by remember(currentRotation.frx, mode) { mutableStateOf(currentRotation.frx.roundToInt()) }
    var liveFry by remember(currentRotation.fry, mode) { mutableStateOf(currentRotation.fry.roundToInt()) }
    var liveFrxF by remember { mutableFloatStateOf(0f) }
    var liveFryF by remember { mutableFloatStateOf(0f) }
    var liveOrg by remember(currentOrigin, currentPos, mode, playResX, playResY) {
        mutableStateOf(currentOrigin ?: currentPos ?: defaultPos)
    }
    var draggingOrg by remember { mutableStateOf(false) }

    var liveScaleX by remember(currentScale.scaleX, mode) { mutableStateOf(currentScale.scaleX.roundToInt()) }
    var liveScaleY by remember(currentScale.scaleY, mode) { mutableStateOf(currentScale.scaleY.roundToInt()) }
    var liveScaleXF by remember { mutableFloatStateOf(100f) }
    var liveScaleYF by remember { mutableFloatStateOf(100f) }

    val initRect = currentClipRect ?: VisualTags.ClipRect(
        playResX / 5, playResY / 5, playResX * 4 / 5, playResY * 4 / 5, false,
    )
    var liveClipA by remember(currentClipRect, mode, playResX, playResY) { mutableStateOf(initRect.x1 to initRect.y1) }
    var liveClipB by remember(currentClipRect, mode, playResX, playResY) { mutableStateOf(initRect.x2 to initRect.y2) }
    var draggingClipCornerB by remember { mutableStateOf(true) }

    var liveVecCommands by remember(currentVectorClip, mode) {
        mutableStateOf(currentVectorClip?.effectiveCommands ?: emptyList())
    }
    var vectorSubTool by remember(mode) {
        mutableStateOf(
            if (currentVectorClip?.effectiveCommands.isNullOrEmpty()) VectorClipSubTool.ADD_LINE
            else VectorClipSubTool.DRAG,
        )
    }
    var draggingVecHandle by remember { mutableStateOf<VecHandleRef?>(null) }
    var draggingWholeVec by remember { mutableStateOf(false) }
    var dragLastVecPt by remember { mutableStateOf(VisualTags.VecPoint(0, 0)) }
    var pullingBezierAnchor by remember { mutableStateOf<VisualTags.VecPoint?>(null) }
    var vecDirtyInDrag by remember { mutableStateOf(false) }

    fun vecScaleDiv(): Int = 1 shl ((curVectorClip?.scale ?: 1) - 1).coerceIn(0, 8)

    fun buildCurrentVectorClip(cmds: List<VisualTags.SplineCmd> = liveVecCommands): VisualTags.VectorClip {
        val anchors = cmds.map { anchorOfCmd(it) }
        return VisualTags.VectorClip(
            points = anchors,
            inverse = curVectorClip?.inverse ?: false,
            scale = curVectorClip?.scale ?: 1,
            commands = cmds,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { boxSize = it }
            .pointerHoverIcon(PointerIcon.Crosshair)
            .pointerInput(playResX, playResY) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        if (ev.type == PointerEventType.Move) {
                            ev.changes.firstOrNull()?.position?.let { pos ->
                                hoverCoord = project(pos, boxSize, playResX, playResY)
                            }
                        }
                    }
                }
            }
            .pointerInput(playResX, playResY, mode) {
                detectTapGestures { tapOffset ->
                    val pt = project(tapOffset, boxSize, playResX, playResY)
                    hoverCoord = pt
                    when (mode) {
                        VisualToolMode.CROSSHAIR -> {
                            livePos = pt
                            curOnPosChange(pt.first, pt.second)
                        }
                        VisualToolMode.CLIP_VECTOR -> {
                            val div = vecScaleDiv()
                            val vPt = pxToVecPoint(tapOffset, boxSize, playResX, playResY, div)
                            when (vectorSubTool) {
                                VectorClipSubTool.ADD_LINE -> {
                                    val updated = if (liveVecCommands.isEmpty()) {
                                        listOf(VisualTags.SplineCmd.Move(vPt))
                                    } else {
                                        liveVecCommands + VisualTags.SplineCmd.Line(vPt)
                                    }
                                    liveVecCommands = updated
                                    curOnVectorClipChange(buildCurrentVectorClip(updated))
                                }
                                VectorClipSubTool.ADD_BEZIER -> {
                                    val updated = if (liveVecCommands.isEmpty()) {
                                        listOf(VisualTags.SplineCmd.Move(vPt))
                                    } else {
                                        liveVecCommands + makeSmoothCubicCmd(liveVecCommands, vPt)
                                    }
                                    liveVecCommands = updated
                                    curOnVectorClipChange(buildCurrentVectorClip(updated))
                                }
                                VectorClipSubTool.INSERT -> {
                                    val inserted = insertPointOnNearestSegment(
                                        cmds = liveVecCommands,
                                        tapPx = tapOffset,
                                        size = boxSize,
                                        resX = playResX,
                                        resY = playResY,
                                        div = div,
                                    )
                                    if (inserted !== liveVecCommands) {
                                        liveVecCommands = inserted
                                        curOnVectorClipChange(buildCurrentVectorClip(inserted))
                                    }
                                }
                                VectorClipSubTool.DELETE -> {
                                    val hit = findNearestVecHandle(
                                        cmds = liveVecCommands,
                                        tapPx = tapOffset,
                                        maxDistPx = hitRadiusPx * 1.4f,
                                        size = boxSize,
                                        resX = playResX,
                                        resY = playResY,
                                        div = div,
                                    )
                                    if (hit != null) {
                                        val updated = deleteVecHandle(liveVecCommands, hit)
                                        liveVecCommands = updated
                                        curOnVectorClipChange(buildCurrentVectorClip(updated))
                                    }
                                }
                                VectorClipSubTool.DRAG -> Unit
                            }
                        }
                        else -> Unit
                    }
                }
            }
            .pointerInput(playResX, playResY, mode) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val pt = project(offset, boxSize, playResX, playResY)
                        hoverCoord = pt
                        when (mode) {
                            VisualToolMode.CROSSHAIR, VisualToolMode.POSITION -> {
                                livePos = pt
                                val (px, py) = livePos
                                emitLivePreview { VisualTags.setPos(it, px, py) }
                            }
                            VisualToolMode.MOVE -> {
                                val a = toPx(liveA, boxSize, playResX, playResY)
                                val b = toPx(liveB, boxSize, playResX, playResY)
                                draggingMovePointA = hypot(offset.x - a.x, offset.y - a.y) <= hypot(offset.x - b.x, offset.y - b.y)
                                if (draggingMovePointA) liveA = pt else liveB = pt
                                val (ax, ay) = liveA
                                val (bx, by) = liveB
                                val t1 = curMove?.t1 ?: 0
                                val t2 = curMove?.t2 ?: 0
                                emitLivePreview { txt ->
                                    if (t1 != 0 || t2 != 0) VisualTags.setMove(txt, ax, ay, bx, by, t1, t2)
                                    else VisualTags.setMovePreservingTimes(txt, ax, ay, bx, by)
                                }
                            }
                            VisualToolMode.ROTATE_Z -> {
                                val center = toPx(liveOrg, boxSize, playResX, playResY)
                                val angleRad = atan2(-(offset.y - center.y), offset.x - center.x)
                                liveFrz = ((Math.toDegrees(angleRad.toDouble()).roundToInt()) % 360 + 360) % 360
                                val deg = liveFrz
                                emitLivePreview { VisualTags.setRotation(it, deg) }
                            }
                            VisualToolMode.ROTATE_XY -> {
                                val orgPx = toPx(liveOrg, boxSize, playResX, playResY)
                                draggingOrg = hypot(offset.x - orgPx.x, offset.y - orgPx.y) < hitRadiusPx
                                liveFrxF = liveFrx.toFloat()
                                liveFryF = liveFry.toFloat()
                            }
                            VisualToolMode.SCALE -> {
                                liveScaleXF = liveScaleX.toFloat()
                                liveScaleYF = liveScaleY.toFloat()
                            }
                            VisualToolMode.CLIP_RECT -> {
                                val pa = toPx(liveClipA, boxSize, playResX, playResY)
                                val pb = toPx(liveClipB, boxSize, playResX, playResY)
                                draggingClipCornerB = hypot(offset.x - pb.x, offset.y - pb.y) <= hypot(offset.x - pa.x, offset.y - pa.y)
                            }
                            VisualToolMode.CLIP_VECTOR -> {
                                val div = vecScaleDiv()
                                val vPt = pxToVecPoint(offset, boxSize, playResX, playResY, div)
                                draggingVecHandle = null
                                draggingWholeVec = false
                                pullingBezierAnchor = null
                                vecDirtyInDrag = false

                                when (vectorSubTool) {
                                    VectorClipSubTool.DRAG -> {
                                        val hit = findNearestVecHandle(
                                            cmds = liveVecCommands,
                                            tapPx = offset,
                                            maxDistPx = hitRadiusPx,
                                            size = boxSize,
                                            resX = playResX,
                                            resY = playResY,
                                            div = div,
                                        )
                                        if (hit != null) {
                                            draggingVecHandle = hit
                                        } else if (liveVecCommands.isNotEmpty()) {
                                            draggingWholeVec = true
                                            dragLastVecPt = vPt
                                        }
                                    }
                                    VectorClipSubTool.ADD_LINE -> {
                                        val hit = findNearestVecHandle(
                                            cmds = liveVecCommands,
                                            tapPx = offset,
                                            maxDistPx = hitRadiusPx * 0.7f,
                                            size = boxSize,
                                            resX = playResX,
                                            resY = playResY,
                                            div = div,
                                        )
                                        if (hit != null) {
                                            draggingVecHandle = hit
                                        } else {
                                            val updated = if (liveVecCommands.isEmpty()) {
                                                listOf(VisualTags.SplineCmd.Move(vPt))
                                            } else {
                                                liveVecCommands + VisualTags.SplineCmd.Line(vPt)
                                            }
                                            liveVecCommands = updated
                                            draggingVecHandle = VecHandleRef(updated.lastIndex, VecHandleSlot.ANCHOR)
                                            vecDirtyInDrag = true
                                            val snapClip = buildCurrentVectorClip(updated)
                                            emitLivePreview { VisualTags.setVectorClip(it, snapClip) }
                                        }
                                    }
                                    VectorClipSubTool.ADD_BEZIER -> {
                                        if (liveVecCommands.isEmpty()) {
                                            val updated = listOf(VisualTags.SplineCmd.Move(vPt))
                                            liveVecCommands = updated
                                            draggingVecHandle = VecHandleRef(0, VecHandleSlot.ANCHOR)
                                            vecDirtyInDrag = true
                                            val snapClip = buildCurrentVectorClip(updated)
                                            emitLivePreview { VisualTags.setVectorClip(it, snapClip) }
                                        } else {
                                            val cubic = makeSmoothCubicCmd(liveVecCommands, vPt)
                                            val updated = liveVecCommands + cubic
                                            liveVecCommands = updated
                                            pullingBezierAnchor = vPt
                                            vecDirtyInDrag = true
                                            val snapClip = buildCurrentVectorClip(updated)
                                            emitLivePreview { VisualTags.setVectorClip(it, snapClip) }
                                        }
                                    }
                                    VectorClipSubTool.INSERT, VectorClipSubTool.DELETE -> Unit
                                }
                            }
                        }
                    },
                    onDragEnd = {
                        clearLivePreview()
                        when (mode) {
                            VisualToolMode.CROSSHAIR, VisualToolMode.POSITION -> {
                                curOnPosChange(livePos.first, livePos.second)
                            }
                            VisualToolMode.MOVE -> {
                                val t1 = curMove?.t1 ?: 0
                                val t2 = curMove?.t2 ?: 0
                                val withTimes = curOnMoveChangeWithTimes
                                if (withTimes != null) {
                                    withTimes(liveA.first, liveA.second, liveB.first, liveB.second, t1, t2)
                                } else {
                                    curOnMoveChange(liveA.first, liveA.second, liveB.first, liveB.second)
                                }
                            }
                            VisualToolMode.ROTATE_Z -> curOnRotationZChange(liveFrz)
                            VisualToolMode.ROTATE_XY -> {
                                if (draggingOrg) curOnOriginChange(liveOrg.first, liveOrg.second)
                                else curOnRotation3dChange(liveFrx, liveFry)
                            }
                            VisualToolMode.SCALE -> curOnScaleChange(liveScaleX, liveScaleY)
                            VisualToolMode.CLIP_RECT -> curOnClipRectChange(
                                minOf(liveClipA.first, liveClipB.first),
                                minOf(liveClipA.second, liveClipB.second),
                                maxOf(liveClipA.first, liveClipB.first),
                                maxOf(liveClipA.second, liveClipB.second),
                                curClipRect?.inverse ?: false,
                            )
                            VisualToolMode.CLIP_VECTOR -> {
                                if (vecDirtyInDrag && liveVecCommands.isNotEmpty()) {
                                    curOnVectorClipChange(buildCurrentVectorClip(liveVecCommands))
                                }
                                draggingVecHandle = null
                                draggingWholeVec = false
                                pullingBezierAnchor = null
                                vecDirtyInDrag = false
                            }
                        }
                    },
                    onDragCancel = {
                        clearLivePreview()
                        livePos = curPos ?: defaultPos
                        liveA = curMove?.let { it.x1 to it.y1 } ?: curPos ?: defaultPos
                        liveB = curMove?.let { it.x2 to it.y2 } ?: (defaultPos.first to (playResY / 2))
                        liveFrz = curRotation.frz.roundToInt()
                        liveFrx = curRotation.frx.roundToInt()
                        liveFry = curRotation.fry.roundToInt()
                        liveFrxF = liveFrx.toFloat()
                        liveFryF = liveFry.toFloat()
                        liveOrg = curOrigin ?: curPos ?: defaultPos
                        draggingOrg = false
                        liveScaleX = curScale.scaleX.roundToInt()
                        liveScaleY = curScale.scaleY.roundToInt()
                        liveScaleXF = liveScaleX.toFloat()
                        liveScaleYF = liveScaleY.toFloat()
                        val resetRect = curClipRect ?: VisualTags.ClipRect(
                            playResX / 5, playResY / 5, playResX * 4 / 5, playResY * 4 / 5, false,
                        )
                        liveClipA = resetRect.x1 to resetRect.y1
                        liveClipB = resetRect.x2 to resetRect.y2
                        liveVecCommands = curVectorClip?.effectiveCommands ?: emptyList()
                        draggingVecHandle = null
                        draggingWholeVec = false
                        pullingBezierAnchor = null
                        vecDirtyInDrag = false
                    },
                ) { change, dragAmount ->
                    val pt = project(change.position, boxSize, playResX, playResY)
                    hoverCoord = pt
                    when (mode) {
                        VisualToolMode.CROSSHAIR, VisualToolMode.POSITION -> {
                            livePos = pt
                            val (px, py) = livePos
                            emitLivePreview { VisualTags.setPos(it, px, py) }
                        }
                        VisualToolMode.MOVE -> {
                            if (draggingMovePointA) liveA = pt else liveB = pt
                            val (ax, ay) = liveA
                            val (bx, by) = liveB
                            val t1 = curMove?.t1 ?: 0
                            val t2 = curMove?.t2 ?: 0
                            emitLivePreview { txt ->
                                if (t1 != 0 || t2 != 0) VisualTags.setMove(txt, ax, ay, bx, by, t1, t2)
                                else VisualTags.setMovePreservingTimes(txt, ax, ay, bx, by)
                            }
                        }
                        VisualToolMode.ROTATE_Z -> {
                            val center = toPx(liveOrg, boxSize, playResX, playResY)
                            val angleRad = atan2(-(change.position.y - center.y), change.position.x - center.x)
                            liveFrz = ((Math.toDegrees(angleRad.toDouble()).roundToInt()) % 360 + 360) % 360
                            val deg = liveFrz
                            emitLivePreview { VisualTags.setRotation(it, deg) }
                        }
                        VisualToolMode.ROTATE_XY -> {
                            if (draggingOrg) {
                                liveOrg = pt
                                val (ox, oy) = liveOrg
                                emitLivePreview { VisualTags.setOrigin(it, ox, oy) }
                            } else {
                                liveFryF = (liveFryF + dragAmount.x * 0.4f).coerceIn(-180f, 180f)
                                liveFrxF = (liveFrxF - dragAmount.y * 0.4f).coerceIn(-180f, 180f)
                                liveFry = liveFryF.roundToInt()
                                liveFrx = liveFrxF.roundToInt()
                                val rx = liveFrx
                                val ry = liveFry
                                emitLivePreview { VisualTags.setRotation3d(it, rx, ry) }
                            }
                        }
                        VisualToolMode.SCALE -> {
                            liveScaleXF = (liveScaleXF + dragAmount.x * 0.6f).coerceIn(10f, 500f)
                            liveScaleYF = (liveScaleYF - dragAmount.y * 0.6f).coerceIn(10f, 500f)
                            liveScaleX = liveScaleXF.roundToInt()
                            liveScaleY = liveScaleYF.roundToInt()
                            val sx = liveScaleX
                            val sy = liveScaleY
                            emitLivePreview { VisualTags.setScale(it, sx, sy) }
                        }
                        VisualToolMode.CLIP_RECT -> {
                            if (draggingClipCornerB) liveClipB = pt else liveClipA = pt
                            val x1 = minOf(liveClipA.first, liveClipB.first)
                            val y1 = minOf(liveClipA.second, liveClipB.second)
                            val x2 = maxOf(liveClipA.first, liveClipB.first)
                            val y2 = maxOf(liveClipA.second, liveClipB.second)
                            val inv = curClipRect?.inverse ?: false
                            emitLivePreview { VisualTags.setClip(it, x1, y1, x2, y2, inv) }
                        }
                        VisualToolMode.CLIP_VECTOR -> {
                            val div = vecScaleDiv()
                            val vPt = pxToVecPoint(change.position, boxSize, playResX, playResY, div)
                            val pullAnchor = pullingBezierAnchor
                            val activeHandle = draggingVecHandle
                            when {
                                pullAnchor != null && liveVecCommands.isNotEmpty() -> {
                                    val lastIdx = liveVecCommands.lastIndex
                                    val lastCmd = liveVecCommands[lastIdx]
                                    if (lastCmd is VisualTags.SplineCmd.Cubic) {
                                        val mirroredC2 = VisualTags.VecPoint(
                                            2 * pullAnchor.x - vPt.x,
                                            2 * pullAnchor.y - vPt.y,
                                        )
                                        val mut = liveVecCommands.toMutableList()
                                        mut[lastIdx] = lastCmd.copy(c2 = mirroredC2)
                                        liveVecCommands = mut
                                        vecDirtyInDrag = true
                                        val snapClip = buildCurrentVectorClip(mut)
                                        emitLivePreview { VisualTags.setVectorClip(it, snapClip) }
                                    }
                                }
                                activeHandle != null && activeHandle.cmdIndex in liveVecCommands.indices -> {
                                    val updated = moveVecHandle(liveVecCommands, activeHandle, vPt)
                                    liveVecCommands = updated
                                    vecDirtyInDrag = true
                                    val snapClip = buildCurrentVectorClip(updated)
                                    emitLivePreview { VisualTags.setVectorClip(it, snapClip) }
                                }
                                draggingWholeVec && liveVecCommands.isNotEmpty() -> {
                                    val dx = vPt.x - dragLastVecPt.x
                                    val dy = vPt.y - dragLastVecPt.y
                                    if (dx != 0 || dy != 0) {
                                        dragLastVecPt = vPt
                                        val updated = translateAllVecCmds(liveVecCommands, dx, dy)
                                        liveVecCommands = updated
                                        vecDirtyInDrag = true
                                        val snapClip = buildCurrentVectorClip(updated)
                                        emitLivePreview { VisualTags.setVectorClip(it, snapClip) }
                                    }
                                }
                            }
                        }
                    }
                    change.consume()
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (size.width <= 0f || size.height <= 0f || playResX <= 0 || playResY <= 0) return@Canvas
            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
            val tangentDash = PathEffect.dashPathEffect(floatArrayOf(6f, 5f), 0f)

            when (mode) {
                VisualToolMode.CROSSHAIR -> {
                    val p = toPx(hoverCoord ?: livePos, boxSize, playResX, playResY)
                    drawLine(Color(0xAA00E5FF), Offset(0f, p.y), Offset(size.width, p.y), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                    drawLine(Color(0xAA00E5FF), Offset(p.x, 0f), Offset(p.x, size.height), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                    drawCircle(Color(0xFF00E5FF), radius = 4.dp.toPx(), center = p, style = Stroke(width = 1.5.dp.toPx()))
                }
                VisualToolMode.POSITION -> {
                    val p = toPx(livePos, boxSize, playResX, playResY)
                    drawLine(Color(0x66FFFFFF), Offset(0f, p.y), Offset(size.width, p.y), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                    drawLine(Color(0x66FFFFFF), Offset(p.x, 0f), Offset(p.x, size.height), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                    val r = 8.dp.toPx()
                    drawCircle(Color(0x88000000), radius = r, center = p)
                    drawCircle(Color(0xFFFF5252), radius = r, center = p, style = Stroke(width = 2.dp.toPx()))
                    drawCircle(Color.White, radius = 2.dp.toPx(), center = p)
                }
                VisualToolMode.MOVE -> {
                    val pa = toPx(liveA, boxSize, playResX, playResY)
                    val pb = toPx(liveB, boxSize, playResX, playResY)
                    val r = 7.5.dp.toPx()
                    drawLine(Color(0xFFFFD54F), pa, pb, strokeWidth = 1.5.dp.toPx(), pathEffect = dash)
                    drawCircle(Color(0x88000000), radius = r, center = pa)
                    drawCircle(Color(0xFF4CAF50), radius = r, center = pa, style = Stroke(width = 2.dp.toPx()))
                    drawCircle(Color(0x88000000), radius = r, center = pb)
                    drawCircle(Color(0xFFFF9800), radius = r, center = pb, style = Stroke(width = 2.dp.toPx()))
                }
                VisualToolMode.ROTATE_Z -> {
                    val c = toPx(liveOrg, boxSize, playResX, playResY)
                    val radius = minOf(size.width, size.height) * 0.24f
                    drawCircle(Color(0xAA40C4FF), radius = radius, center = c, style = Stroke(width = 1.5.dp.toPx(), pathEffect = dash))
                    val rad = Math.toRadians(liveFrz.toDouble())
                    val handle = Offset(c.x + (radius * cos(rad)).toFloat(), c.y - (radius * sin(rad)).toFloat())
                    drawLine(Color(0xFF40C4FF), c, handle, strokeWidth = 2.dp.toPx())
                    drawCircle(Color(0xFF40C4FF), radius = 6.dp.toPx(), center = handle)
                    drawCircle(Color.White, radius = 3.dp.toPx(), center = c)
                }
                VisualToolMode.ROTATE_XY -> {
                    val c = toPx(liveOrg, boxSize, playResX, playResY)
                    val gridHalf = minOf(size.width, size.height) * 0.22f
                    val skewX = sin(Math.toRadians(liveFry.toDouble())).toFloat() * 0.45f
                    val scaleY = cos(Math.toRadians(liveFrx.toDouble())).toFloat().coerceIn(0.25f, 1f)
                    for (g in -2..2) {
                        val t = g / 2f
                        val yOff = t * gridHalf * scaleY
                        drawLine(
                            Color(0xAAAB47BC),
                            Offset(c.x - gridHalf + yOff * skewX, c.y + yOff),
                            Offset(c.x + gridHalf + yOff * skewX, c.y + yOff),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                    drawCircle(Color(0xFFFFCA28), radius = 5.5.dp.toPx(), center = c, style = Stroke(width = 2.dp.toPx()))
                }
                VisualToolMode.SCALE -> {
                    val c = toPx(livePos, boxSize, playResX, playResY)
                    val bw = (size.width * 0.20f) * (liveScaleX / 100f)
                    val bh = (size.height * 0.12f) * (liveScaleY / 100f)
                    drawRect(
                        color = Color(0xFF69F0AE),
                        topLeft = Offset(c.x - bw / 2f, c.y - bh / 2f),
                        size = Size(bw, bh),
                        style = Stroke(width = 1.5.dp.toPx(), pathEffect = dash),
                    )
                    drawCircle(Color(0xFF69F0AE), radius = 5.dp.toPx(), center = Offset(c.x + bw / 2f, c.y - bh / 2f))
                }
                VisualToolMode.CLIP_RECT -> {
                    val pa = toPx(liveClipA, boxSize, playResX, playResY)
                    val pb = toPx(liveClipB, boxSize, playResX, playResY)
                    val left = minOf(pa.x, pb.x); val top = minOf(pa.y, pb.y)
                    val w = abs(pb.x - pa.x); val h = abs(pb.y - pa.y)
                    val isInverse = curClipRect?.inverse ?: false
                    val maskPath = Path().apply {
                        fillType = PathFillType.EvenOdd
                        if (!isInverse) {
                            addRect(Rect(0f, 0f, size.width, size.height))
                        }
                        addRect(Rect(left, top, left + w, top + h))
                    }
                    drawPath(maskPath, Color(0x55000000))
                    val r = 6.dp.toPx()
                    drawRect(Color(0xFF00E5FF), topLeft = Offset(left, top), size = Size(w, h), style = Stroke(width = 1.5.dp.toPx()))
                    drawCircle(Color(0xFF00E5FF), radius = r, center = pa)
                    drawCircle(Color(0xFFFFAB40), radius = r, center = pb)
                }
                VisualToolMode.CLIP_VECTOR -> {
                    if (liveVecCommands.isNotEmpty()) {
                        val div = vecScaleDiv()
                        val shapePath = buildSplineCanvasPath(
                            cmds = liveVecCommands,
                            size = boxSize,
                            resX = playResX,
                            resY = playResY,
                            div = div,
                            closeContours = liveVecCommands.size >= 3 || liveVecCommands.any { it is VisualTags.SplineCmd.Cubic },
                        )

                        // 仿桌面 Aegisub VisualToolVectorClip：使用 EvenOdd 填充将裁掉的外部（或反向 \iclip 内部）区域压暗
                        if (liveVecCommands.size >= 3 || (liveVecCommands.size >= 2 && liveVecCommands.any { it is VisualTags.SplineCmd.Cubic })) {
                            val isInverse = curVectorClip?.inverse ?: false
                            val shadePath = Path().apply {
                                fillType = PathFillType.EvenOdd
                                if (!isInverse) {
                                    addRect(Rect(0f, 0f, size.width, size.height))
                                }
                                addPath(shapePath)
                            }
                            drawPath(shadePath, Color(0x58000000))
                        }

                        drawPath(shapePath, Color(0xFFFF4081), style = Stroke(width = 1.6.dp.toPx()))

                        // 绘制三次贝塞尔切线虚线与方形控制柄
                        val sqHalf = 3.5.dp.toPx()
                        val sqSize = Size(sqHalf * 2f, sqHalf * 2f)
                        var prevAnchorPx: Offset? = null
                        for (cmd in liveVecCommands) {
                            when (cmd) {
                                is VisualTags.SplineCmd.Move -> {
                                    prevAnchorPx = vecPointToPx(cmd.p, boxSize, playResX, playResY, div)
                                }
                                is VisualTags.SplineCmd.Line -> {
                                    prevAnchorPx = vecPointToPx(cmd.p, boxSize, playResX, playResY, div)
                                }
                                is VisualTags.SplineCmd.Cubic -> {
                                    val p1 = vecPointToPx(cmd.c1, boxSize, playResX, playResY, div)
                                    val p2 = vecPointToPx(cmd.c2, boxSize, playResX, playResY, div)
                                    val pEnd = vecPointToPx(cmd.end, boxSize, playResX, playResY, div)
                                    prevAnchorPx?.let { pStart ->
                                        drawLine(Color(0xCC38BDF8), pStart, p1, strokeWidth = 1.2.dp.toPx(), pathEffect = tangentDash)
                                    }
                                    drawLine(Color(0xCC38BDF8), pEnd, p2, strokeWidth = 1.2.dp.toPx(), pathEffect = tangentDash)

                                    drawRect(Color(0xFF0F172A), topLeft = Offset(p1.x - sqHalf, p1.y - sqHalf), size = sqSize)
                                    drawRect(Color(0xFF38BDF8), topLeft = Offset(p1.x - sqHalf, p1.y - sqHalf), size = sqSize, style = Stroke(width = 1.4.dp.toPx()))
                                    drawRect(Color(0xFF0F172A), topLeft = Offset(p2.x - sqHalf, p2.y - sqHalf), size = sqSize)
                                    drawRect(Color(0xFF38BDF8), topLeft = Offset(p2.x - sqHalf, p2.y - sqHalf), size = sqSize, style = Stroke(width = 1.4.dp.toPx()))
                                    prevAnchorPx = pEnd
                                }
                            }
                        }

                        // 绘制圆形顶点锚点
                        val r = 4.5.dp.toPx()
                        liveVecCommands.forEachIndexed { idx, cmd ->
                            val anchor = anchorOfCmd(cmd)
                            val px = vecPointToPx(anchor, boxSize, playResX, playResY, div)
                            val isStart = cmd is VisualTags.SplineCmd.Move
                            val strokeCol = if (isStart) Color(0xFFFFD54F) else Color(0xFFFF4081)
                            val rad = if (idx == 0) r * 1.15f else r
                            drawCircle(Color.White, radius = rad, center = px)
                            drawCircle(strokeCol, radius = rad, center = px, style = Stroke(width = 1.6.dp.toPx()))
                        }
                    }
                }
            }
        }

        // 左上角脚本坐标 HUD + CLIP_VECTOR 桌面级悬浮子工具胶囊栏
        val cubicCount = if (mode == VisualToolMode.CLIP_VECTOR) {
            liveVecCommands.count { it is VisualTags.SplineCmd.Cubic }
        } else 0

        val hudText = when (mode) {
            VisualToolMode.CROSSHAIR -> {
                val c = hoverCoord ?: livePos
                "(${c.first}, ${c.second})"
            }
            VisualToolMode.POSITION -> stringResource(R.string.types_hud_position, livePos.first, livePos.second)
            VisualToolMode.MOVE -> stringResource(R.string.types_hud_move, liveA.first, liveA.second, liveB.first, liveB.second)
            VisualToolMode.ROTATE_Z -> stringResource(R.string.types_hud_rotate_z, liveFrz)
            VisualToolMode.ROTATE_XY -> stringResource(
                R.string.types_hud_rotate_xy, liveFrx, liveFry, liveOrg.first, liveOrg.second,
            )
            VisualToolMode.SCALE -> stringResource(R.string.types_hud_scale, liveScaleX, liveScaleY)
            VisualToolMode.CLIP_RECT -> stringResource(
                R.string.types_hud_clip_rect,
                minOf(liveClipA.first, liveClipB.first), minOf(liveClipA.second, liveClipB.second),
                maxOf(liveClipA.first, liveClipB.first), maxOf(liveClipA.second, liveClipB.second),
            )
            VisualToolMode.CLIP_VECTOR -> if (cubicCount > 0) {
                stringResource(R.string.types_hud_clip_vector_bezier, liveVecCommands.size, cubicCount)
            } else {
                stringResource(R.string.types_hud_clip_vector, liveVecCommands.size)
            }
        }

        Column(
            modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Surface(
                color = Color(0xB8101418),
                shape = MaterialTheme.shapes.extraSmall,
            ) {
                Text(
                    text = hudText,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }

            if (mode == VisualToolMode.CLIP_VECTOR) {
                Surface(
                    color = Color(0xD80F172A),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VectorSubToolPill(
                            label = stringResource(R.string.types_vec_drag),
                            selected = vectorSubTool == VectorClipSubTool.DRAG,
                            onClick = { vectorSubTool = VectorClipSubTool.DRAG },
                        )
                        VectorSubToolPill(
                            label = stringResource(R.string.types_vec_add_line),
                            selected = vectorSubTool == VectorClipSubTool.ADD_LINE,
                            onClick = { vectorSubTool = VectorClipSubTool.ADD_LINE },
                        )
                        VectorSubToolPill(
                            label = stringResource(R.string.types_vec_add_bezier),
                            selected = vectorSubTool == VectorClipSubTool.ADD_BEZIER,
                            onClick = { vectorSubTool = VectorClipSubTool.ADD_BEZIER },
                        )
                        VectorSubToolPill(
                            label = stringResource(R.string.types_vec_insert),
                            selected = vectorSubTool == VectorClipSubTool.INSERT,
                            onClick = { vectorSubTool = VectorClipSubTool.INSERT },
                        )
                        VectorSubToolPill(
                            label = stringResource(R.string.types_vec_delete),
                            selected = vectorSubTool == VectorClipSubTool.DELETE,
                            onClick = { vectorSubTool = VectorClipSubTool.DELETE },
                        )
                        VectorSubToolPill(
                            label = stringResource(R.string.types_vec_clear),
                            selected = false,
                            accentColor = Color(0xFFFCA5A5),
                            onClick = {
                                clearLivePreview()
                                liveVecCommands = emptyList()
                                vectorSubTool = VectorClipSubTool.ADD_LINE
                                curOnVectorClipChange(
                                    VisualTags.VectorClip(
                                        points = emptyList(),
                                        inverse = curVectorClip?.inverse ?: false,
                                        scale = curVectorClip?.scale ?: 1,
                                        commands = emptyList(),
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VectorSubToolPill(
    label: String,
    selected: Boolean,
    accentColor: Color = Color(0xFFE2E8F0),
    onClick: () -> Unit,
) {
    val bg = if (selected) Color(0xFF0284C7) else Color(0x331E293B)
    val fg = if (selected) Color.White else accentColor
    Box(
        modifier = Modifier
            .clip(MaterialTheme.shapes.extraSmall)
            .background(bg)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
        )
    }
}

private fun anchorOfCmd(cmd: VisualTags.SplineCmd): VisualTags.VecPoint = when (cmd) {
    is VisualTags.SplineCmd.Move -> cmd.p
    is VisualTags.SplineCmd.Line -> cmd.p
    is VisualTags.SplineCmd.Cubic -> cmd.end
}

private fun makeSmoothCubicCmd(
    existing: List<VisualTags.SplineCmd>,
    target: VisualTags.VecPoint,
): VisualTags.SplineCmd.Cubic {
    val prevCmd = existing.last()
    val prev = anchorOfCmd(prevCmd)
    val c1 = if (prevCmd is VisualTags.SplineCmd.Cubic) {
        VisualTags.VecPoint(2 * prev.x - prevCmd.c2.x, 2 * prev.y - prevCmd.c2.y)
    } else {
        VisualTags.VecPoint(prev.x + (target.x - prev.x) / 3, prev.y + (target.y - prev.y) / 3)
    }
    val c2 = VisualTags.VecPoint(prev.x + (target.x - prev.x) * 2 / 3, prev.y + (target.y - prev.y) * 2 / 3)
    return VisualTags.SplineCmd.Cubic(c1, c2, target)
}

private fun buildSplineCanvasPath(
    cmds: List<VisualTags.SplineCmd>,
    size: IntSize,
    resX: Int,
    resY: Int,
    div: Int,
    closeContours: Boolean,
): Path {
    val path = Path()
    var hasContour = false
    var contourNodes = 0
    for (cmd in cmds) {
        when (cmd) {
            is VisualTags.SplineCmd.Move -> {
                if (hasContour && closeContours && contourNodes >= 2) path.close()
                val p = vecPointToPx(cmd.p, size, resX, resY, div)
                path.moveTo(p.x, p.y)
                hasContour = true
                contourNodes = 1
            }
            is VisualTags.SplineCmd.Line -> {
                val p = vecPointToPx(cmd.p, size, resX, resY, div)
                if (!hasContour) {
                    path.moveTo(p.x, p.y)
                    hasContour = true
                    contourNodes = 1
                } else {
                    path.lineTo(p.x, p.y)
                    contourNodes++
                }
            }
            is VisualTags.SplineCmd.Cubic -> {
                val p1 = vecPointToPx(cmd.c1, size, resX, resY, div)
                val p2 = vecPointToPx(cmd.c2, size, resX, resY, div)
                val pEnd = vecPointToPx(cmd.end, size, resX, resY, div)
                if (!hasContour) {
                    path.moveTo(pEnd.x, pEnd.y)
                    hasContour = true
                    contourNodes = 1
                } else {
                    path.cubicTo(p1.x, p1.y, p2.x, p2.y, pEnd.x, pEnd.y)
                    contourNodes += 2
                }
            }
        }
    }
    if (hasContour && closeContours && contourNodes >= 3) {
        path.close()
    }
    return path
}

private fun findNearestVecHandle(
    cmds: List<VisualTags.SplineCmd>,
    tapPx: Offset,
    maxDistPx: Float,
    size: IntSize,
    resX: Int,
    resY: Int,
    div: Int,
): VecHandleRef? {
    var bestRef: VecHandleRef? = null
    var bestDist = maxDistPx
    // 先检测贝塞尔切线方形手柄，重合时优先拉开切线控制柄
    cmds.forEachIndexed { idx, cmd ->
        if (cmd is VisualTags.SplineCmd.Cubic) {
            val c1Px = vecPointToPx(cmd.c1, size, resX, resY, div)
            val d1 = hypot(tapPx.x - c1Px.x, tapPx.y - c1Px.y)
            if (d1 < bestDist) {
                bestDist = d1
                bestRef = VecHandleRef(idx, VecHandleSlot.C1)
            }
            val c2Px = vecPointToPx(cmd.c2, size, resX, resY, div)
            val d2 = hypot(tapPx.x - c2Px.x, tapPx.y - c2Px.y)
            if (d2 < bestDist) {
                bestDist = d2
                bestRef = VecHandleRef(idx, VecHandleSlot.C2)
            }
        }
    }
    cmds.forEachIndexed { idx, cmd ->
        val aPx = vecPointToPx(anchorOfCmd(cmd), size, resX, resY, div)
        val d = hypot(tapPx.x - aPx.x, tapPx.y - aPx.y)
        if (d + 1.5f < bestDist || (bestRef == null && d < bestDist)) {
            bestDist = d
            bestRef = VecHandleRef(idx, VecHandleSlot.ANCHOR)
        }
    }
    return bestRef
}

private fun moveVecHandle(
    cmds: List<VisualTags.SplineCmd>,
    ref: VecHandleRef,
    newPt: VisualTags.VecPoint,
): List<VisualTags.SplineCmd> {
    if (ref.cmdIndex !in cmds.indices) return cmds
    val mut = cmds.toMutableList()
    val target = mut[ref.cmdIndex]
    when (ref.slot) {
        VecHandleSlot.C1 -> if (target is VisualTags.SplineCmd.Cubic) {
            mut[ref.cmdIndex] = target.copy(c1 = newPt)
        }
        VecHandleSlot.C2 -> if (target is VisualTags.SplineCmd.Cubic) {
            mut[ref.cmdIndex] = target.copy(c2 = newPt)
        }
        VecHandleSlot.ANCHOR -> {
            val oldAnchor = anchorOfCmd(target)
            val dx = newPt.x - oldAnchor.x
            val dy = newPt.y - oldAnchor.y
            mut[ref.cmdIndex] = when (target) {
                is VisualTags.SplineCmd.Move -> VisualTags.SplineCmd.Move(newPt)
                is VisualTags.SplineCmd.Line -> VisualTags.SplineCmd.Line(newPt)
                is VisualTags.SplineCmd.Cubic -> target.copy(
                    c2 = VisualTags.VecPoint(target.c2.x + dx, target.c2.y + dy),
                    end = newPt,
                )
            }
            val nextIdx = ref.cmdIndex + 1
            if (nextIdx in mut.indices) {
                val nextCmd = mut[nextIdx]
                if (nextCmd is VisualTags.SplineCmd.Cubic) {
                    mut[nextIdx] = nextCmd.copy(
                        c1 = VisualTags.VecPoint(nextCmd.c1.x + dx, nextCmd.c1.y + dy),
                    )
                }
            }
        }
    }
    return mut
}

private fun translateAllVecCmds(
    cmds: List<VisualTags.SplineCmd>,
    dx: Int,
    dy: Int,
): List<VisualTags.SplineCmd> = cmds.map { cmd ->
    when (cmd) {
        is VisualTags.SplineCmd.Move -> VisualTags.SplineCmd.Move(VisualTags.VecPoint(cmd.p.x + dx, cmd.p.y + dy))
        is VisualTags.SplineCmd.Line -> VisualTags.SplineCmd.Line(VisualTags.VecPoint(cmd.p.x + dx, cmd.p.y + dy))
        is VisualTags.SplineCmd.Cubic -> VisualTags.SplineCmd.Cubic(
            c1 = VisualTags.VecPoint(cmd.c1.x + dx, cmd.c1.y + dy),
            c2 = VisualTags.VecPoint(cmd.c2.x + dx, cmd.c2.y + dy),
            end = VisualTags.VecPoint(cmd.end.x + dx, cmd.end.y + dy),
        )
    }
}

private fun deleteVecHandle(
    cmds: List<VisualTags.SplineCmd>,
    ref: VecHandleRef,
): List<VisualTags.SplineCmd> {
    if (ref.cmdIndex !in cmds.indices) return cmds
    val mut = cmds.toMutableList()
    val cmd = mut[ref.cmdIndex]
    // 点击三次贝塞尔切线控制柄：将该段曲线退化还原为直线段
    if ((ref.slot == VecHandleSlot.C1 || ref.slot == VecHandleSlot.C2) && cmd is VisualTags.SplineCmd.Cubic) {
        mut[ref.cmdIndex] = VisualTags.SplineCmd.Line(cmd.end)
        return mut
    }
    val wasMove = cmd is VisualTags.SplineCmd.Move
    mut.removeAt(ref.cmdIndex)
    if (mut.isEmpty()) return emptyList()
    if (wasMove && ref.cmdIndex in mut.indices && mut[ref.cmdIndex] !is VisualTags.SplineCmd.Move) {
        mut[ref.cmdIndex] = VisualTags.SplineCmd.Move(anchorOfCmd(mut[ref.cmdIndex]))
    } else if (mut[0] !is VisualTags.SplineCmd.Move) {
        mut[0] = VisualTags.SplineCmd.Move(anchorOfCmd(mut[0]))
    }
    return mut
}

private fun insertPointOnNearestSegment(
    cmds: List<VisualTags.SplineCmd>,
    tapPx: Offset,
    size: IntSize,
    resX: Int,
    resY: Int,
    div: Int,
): List<VisualTags.SplineCmd> {
    if (cmds.size < 2) return cmds

    var bestIdx = -1
    var bestT = 0.5f
    var bestDist = Float.MAX_VALUE
    var bestIsClosingSeg = false
    var contourStartVec = anchorOfCmd(cmds.first())
    var prevVec = contourStartVec

    for (i in 1 until cmds.size) {
        when (val cmd = cmds[i]) {
            is VisualTags.SplineCmd.Move -> {
                contourStartVec = cmd.p
                prevVec = cmd.p
            }
            is VisualTags.SplineCmd.Line -> {
                val aPx = vecPointToPx(prevVec, size, resX, resY, div)
                val bPx = vecPointToPx(cmd.p, size, resX, resY, div)
                val (dist, t) = projectOntoSegment(tapPx, aPx, bPx)
                if (dist < bestDist) {
                    bestDist = dist
                    bestIdx = i
                    bestT = t.coerceIn(0.1f, 0.9f)
                    bestIsClosingSeg = false
                }
                prevVec = cmd.p
            }
            is VisualTags.SplineCmd.Cubic -> {
                val p0 = vecPointToPx(prevVec, size, resX, resY, div)
                val p1 = vecPointToPx(cmd.c1, size, resX, resY, div)
                val p2 = vecPointToPx(cmd.c2, size, resX, resY, div)
                val p3 = vecPointToPx(cmd.end, size, resX, resY, div)
                val samples = 24
                for (s in 1 until samples) {
                    val t = s.toFloat() / samples.toFloat()
                    val bx = evalCubic(p0.x, p1.x, p2.x, p3.x, t)
                    val by = evalCubic(p0.y, p1.y, p2.y, p3.y, t)
                    val d = hypot(tapPx.x - bx, tapPx.y - by)
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                        bestT = t.coerceIn(0.1f, 0.9f)
                        bestIsClosingSeg = false
                    }
                }
                prevVec = cmd.end
            }
        }
    }

    // 检查末点回到起点 Move 的隐式闭合边
    if (prevVec != contourStartVec) {
        val aPx = vecPointToPx(prevVec, size, resX, resY, div)
        val bPx = vecPointToPx(contourStartVec, size, resX, resY, div)
        val (dist, t) = projectOntoSegment(tapPx, aPx, bPx)
        if (dist < bestDist) {
            bestDist = dist
            bestIdx = cmds.size
            bestT = t.coerceIn(0.1f, 0.9f)
            bestIsClosingSeg = true
        }
    }

    if (bestIdx < 0) return cmds
    val mut = cmds.toMutableList()
    if (bestIsClosingSeg) {
        val mid = lerpVec(prevVec, contourStartVec, bestT)
        mut.add(VisualTags.SplineCmd.Line(mid))
        return mut
    }

    val startAnchor = anchorOfCmd(cmds[bestIdx - 1])
    when (val target = cmds[bestIdx]) {
        is VisualTags.SplineCmd.Line -> {
            val mid = lerpVec(startAnchor, target.p, bestT)
            mut.add(bestIdx, VisualTags.SplineCmd.Line(mid))
        }
        is VisualTags.SplineCmd.Cubic -> {
            // de Casteljau 三次贝塞尔无损二分裂
            val p01 = lerpVec(startAnchor, target.c1, bestT)
            val p12 = lerpVec(target.c1, target.c2, bestT)
            val p23 = lerpVec(target.c2, target.end, bestT)
            val p012 = lerpVec(p01, p12, bestT)
            val p123 = lerpVec(p12, p23, bestT)
            val mid = lerpVec(p012, p123, bestT)
            mut[bestIdx] = VisualTags.SplineCmd.Cubic(p01, p012, mid)
            mut.add(bestIdx + 1, VisualTags.SplineCmd.Cubic(p123, p23, target.end))
        }
        is VisualTags.SplineCmd.Move -> Unit
    }
    return mut
}

private fun projectOntoSegment(p: Offset, a: Offset, b: Offset): Pair<Float, Float> {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val lenSq = dx * dx + dy * dy
    if (lenSq <= 1e-4f) return hypot(p.x - a.x, p.y - a.y) to 0.5f
    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
    val projX = a.x + t * dx
    val projY = a.y + t * dy
    return hypot(p.x - projX, p.y - projY) to t
}

private fun evalCubic(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
    val u = 1f - t
    return u * u * u * p0 + 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t * p3
}

private fun lerpVec(a: VisualTags.VecPoint, b: VisualTags.VecPoint, t: Float): VisualTags.VecPoint =
    VisualTags.VecPoint(
        x = (a.x + (b.x - a.x) * t).roundToInt(),
        y = (a.y + (b.y - a.y) * t).roundToInt(),
    )

private fun vecPointToPx(
    vp: VisualTags.VecPoint,
    size: IntSize,
    resX: Int,
    resY: Int,
    div: Int,
): Offset {
    if (size.width == 0 || size.height == 0 || resX <= 0 || resY <= 0) return Offset.Zero
    val d = div.coerceAtLeast(1).toFloat()
    return Offset(
        ((vp.x / d) / resX) * size.width,
        ((vp.y / d) / resY) * size.height,
    )
}

private fun pxToVecPoint(
    offset: Offset,
    size: IntSize,
    resX: Int,
    resY: Int,
    div: Int,
): VisualTags.VecPoint {
    val (sx, sy) = project(offset, size, resX, resY)
    val d = div.coerceAtLeast(1)
    return VisualTags.VecPoint(sx * d, sy * d)
}

private fun toPx(
    pos: Pair<Int, Int>,
    size: IntSize,
    resX: Int,
    resY: Int,
): Offset {
    if (size.width == 0 || size.height == 0) return Offset.Zero
    return Offset(
        (pos.first.toFloat() / resX) * size.width,
        (pos.second.toFloat() / resY) * size.height,
    )
}

private fun project(offset: Offset, size: IntSize, resX: Int, resY: Int): Pair<Int, Int> {
    if (size.width == 0 || size.height == 0) return (resX / 2) to resY
    val x = ((offset.x / size.width) * resX).roundToInt().coerceIn(-resX / 2, resX + resX / 2)
    val y = ((offset.y / size.height) * resY).roundToInt().coerceIn(-resY / 2, resY + resY / 2)
    return x to y
}
