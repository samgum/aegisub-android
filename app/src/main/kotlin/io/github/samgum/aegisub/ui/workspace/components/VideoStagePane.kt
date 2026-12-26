package io.github.samgum.aegisub.ui.workspace.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AdsClick
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Polyline
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.ZoomInMap
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.domain.edit.VisualTags
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.preview.SubtitleRenderInfo
import io.github.samgum.aegisub.feature.preview.PlaybackState
import io.github.samgum.aegisub.feature.preview.VideoPlayer
import io.github.samgum.aegisub.feature.preview.components.PlayerSurface
import io.github.samgum.aegisub.feature.preview.components.SubtitleOverlay
import io.github.samgum.aegisub.feature.preview.components.VisualToolMode
import io.github.samgum.aegisub.feature.preview.components.VisualTypesettingOverlay
import kotlin.math.roundToInt

/**
 * 定比视频预览与可视化排版舞台（支持触控捏合缩放 + 鼠标滚轮缩放 + 单击播放暂停 + 8 大排版工具）。
 *
 * @author 伤感咩吖
 */
@Composable
fun VideoStagePane(
    script: AssScript,
    activeEvent: AssEvent?,
    renderInfos: List<SubtitleRenderInfo>,
    hasMedia: Boolean,
    playback: PlaybackState,
    player: VideoPlayer,
    visualToolMode: VisualToolMode,
    visualOverlayEnabled: Boolean,
    onVisualOverlayEnabledChange: (Boolean) -> Unit,
    onVisualToolModeChange: (VisualToolMode) -> Unit,
    onPickVideo: () -> Unit,
    onPlayPause: () -> Unit,
    onPlayLine: () -> Unit,
    onSeek: (Long) -> Unit,
    onFrameBack: () -> Unit,
    onFrameForward: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    onPosChange: (Int, Int) -> Unit,
    onMoveChange: (Int, Int, Int, Int) -> Unit,
    onMoveChangeWithTimes: ((Int, Int, Int, Int, Int, Int) -> Unit)? = null,
    onRotationZChange: (Int) -> Unit,
    onRotation3dChange: (Int, Int) -> Unit,
    onOriginChange: (Int, Int) -> Unit,
    onScaleChange: (Int, Int) -> Unit,
    onClipRectChange: (Int, Int, Int, Int, Boolean) -> Unit,
    onVectorClipChange: (VisualTags.VectorClip) -> Unit,
    onClearVisualTags: () -> Unit,
    onOpenDummyVideoDialog: () -> Unit = {},
    onOpenJumpToDialog: () -> Unit = {},
    onOpenVideoDetailsDialog: () -> Unit = {},
    onCopyTextToClipboard: (String) -> Unit = {},
    showTypesettingStrip: Boolean = true,
    compactControls: Boolean = false,
    /** 按字体名解析 [Fonts] 内嵌字体；返回 null 时回退系统字体。 */
    fontResolver: (String) -> FontFamily? = { null },
    /** 视频区当前是否由 libass 精确渲染（此时 ViewModel 不必逐帧跑内置解析器）。 */
    onExactPreviewActive: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val playResX = script.getScriptInfo("PlayResX")?.toIntOrNull()?.takeIf { it > 0 } ?: 1920
    val playResY = script.getScriptInfo("PlayResY")?.toIntOrNull()?.takeIf { it > 0 } ?: 1080

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var arOverride by remember { mutableFloatStateOf(0f) }
    var showSafeArea by remember { mutableStateOf(false) }
    var videoContextMenuOpen by remember { mutableStateOf(false) }
    var cursorScriptX by remember { mutableIntStateOf(playResX / 2) }
    var cursorScriptY by remember { mutableIntStateOf(playResY / 2) }
    var inverseClipToggle by remember(activeEvent?.id) {
        mutableStateOf(
            activeEvent?.text?.let { VisualTags.getClip(it)?.inverse ?: VisualTags.getVectorClip(it)?.inverse } ?: false,
        )
    }

    val playableStage = hasMedia || playback.isDummyVideo

    val effectiveAspect = when {
        arOverride > 0f -> arOverride
        playback.videoWidth > 0 && playback.videoHeight > 0 -> playback.videoWidth.toFloat() / playback.videoHeight.toFloat()
        else -> (playResX.toFloat() / playResY.toFloat()).coerceIn(0.4f, 3.0f)
    }

    Column(modifier.background(Color(0xFF0A0D12))) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            // 左侧 8 工具可视化排版条（手机常规预览模式可隐藏以释放全宽画面）
            if (showTypesettingStrip) {
                Column(
                    Modifier
                        .width(38.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    VisualStripIcon(Icons.Filled.AdsClick, stringResource(R.string.stage_tool_crosshair), visualOverlayEnabled && visualToolMode == VisualToolMode.CROSSHAIR) {
                        if (visualOverlayEnabled && visualToolMode == VisualToolMode.CROSSHAIR) onVisualOverlayEnabledChange(false)
                        else { onVisualOverlayEnabledChange(true); onVisualToolModeChange(VisualToolMode.CROSSHAIR) }
                    }
                    VisualStripIcon(Icons.Filled.OpenWith, stringResource(R.string.stage_tool_position), visualOverlayEnabled && visualToolMode == VisualToolMode.POSITION) {
                        if (visualOverlayEnabled && visualToolMode == VisualToolMode.POSITION) onVisualOverlayEnabledChange(false)
                        else { onVisualOverlayEnabledChange(true); onVisualToolModeChange(VisualToolMode.POSITION) }
                    }
                    VisualStripIcon(Icons.Filled.Timeline, stringResource(R.string.stage_tool_move), visualOverlayEnabled && visualToolMode == VisualToolMode.MOVE) {
                        if (visualOverlayEnabled && visualToolMode == VisualToolMode.MOVE) onVisualOverlayEnabledChange(false)
                        else { onVisualOverlayEnabledChange(true); onVisualToolModeChange(VisualToolMode.MOVE) }
                    }
                    VisualStripIcon(Icons.AutoMirrored.Filled.RotateRight, stringResource(R.string.stage_tool_rotate_z), visualOverlayEnabled && visualToolMode == VisualToolMode.ROTATE_Z) {
                        if (visualOverlayEnabled && visualToolMode == VisualToolMode.ROTATE_Z) onVisualOverlayEnabledChange(false)
                        else { onVisualOverlayEnabledChange(true); onVisualToolModeChange(VisualToolMode.ROTATE_Z) }
                    }
                    VisualStripIcon(Icons.AutoMirrored.Filled.RotateLeft, stringResource(R.string.stage_tool_rotate_xy), visualOverlayEnabled && visualToolMode == VisualToolMode.ROTATE_XY) {
                        if (visualOverlayEnabled && visualToolMode == VisualToolMode.ROTATE_XY) onVisualOverlayEnabledChange(false)
                        else { onVisualOverlayEnabledChange(true); onVisualToolModeChange(VisualToolMode.ROTATE_XY) }
                    }
                    VisualStripIcon(Icons.Filled.CropFree, stringResource(R.string.stage_tool_scale), visualOverlayEnabled && visualToolMode == VisualToolMode.SCALE) {
                        if (visualOverlayEnabled && visualToolMode == VisualToolMode.SCALE) onVisualOverlayEnabledChange(false)
                        else { onVisualOverlayEnabledChange(true); onVisualToolModeChange(VisualToolMode.SCALE) }
                    }
                    VisualStripIcon(Icons.Filled.Crop, stringResource(R.string.stage_tool_clip_rect), visualOverlayEnabled && visualToolMode == VisualToolMode.CLIP_RECT) {
                        if (visualOverlayEnabled && visualToolMode == VisualToolMode.CLIP_RECT) onVisualOverlayEnabledChange(false)
                        else { onVisualOverlayEnabledChange(true); onVisualToolModeChange(VisualToolMode.CLIP_RECT) }
                    }
                    VisualStripIcon(Icons.Filled.Polyline, stringResource(R.string.stage_tool_clip_vector), visualOverlayEnabled && visualToolMode == VisualToolMode.CLIP_VECTOR) {
                        if (visualOverlayEnabled && visualToolMode == VisualToolMode.CLIP_VECTOR) onVisualOverlayEnabledChange(false)
                        else { onVisualOverlayEnabledChange(true); onVisualToolModeChange(VisualToolMode.CLIP_VECTOR) }
                    }
                    if (zoomScale != 1f || panOffset != Offset.Zero) {
                        VisualStripIcon(Icons.Filled.ZoomInMap, stringResource(R.string.stage_reset_zoom), false) {
                            zoomScale = 1f; panOffset = Offset.Zero
                        }
                    }
                }
            }

            // 居中定比视口（鼠标滚轮缩放 + 未开启打字时单击播放/暂停、双击复位缩放）
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clipToBounds()
                    .background(Color.Black)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                if (ev.type == PointerEventType.Scroll) {
                                    val deltaY = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                    if (deltaY != 0f && (ev.keyboardModifiers.isCtrlPressed || !visualOverlayEnabled)) {
                                        val factor = if (deltaY < 0f) 1.12f else 0.89f
                                        val nextZoom = (zoomScale * factor).coerceIn(0.5f, 3.0f)
                                        zoomScale = nextZoom
                                        if (nextZoom == 1f) panOffset = Offset.Zero
                                        ev.changes.forEach { it.consume() }
                                    }
                                }
                            }
                        }
                    }
                    .pointerInput(visualOverlayEnabled, playableStage) {
                        if (!visualOverlayEnabled) {
                            detectTapGestures(
                                onTap = { if (playableStage) onPlayPause() },
                                onDoubleTap = { zoomScale = 1f; panOffset = Offset.Zero },
                            )
                        }
                    }
                    .pointerInput(visualOverlayEnabled) {
                        if (!visualOverlayEnabled) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextZoom = (zoomScale * zoom).coerceIn(0.5f, 3.0f)
                                zoomScale = nextZoom
                                panOffset = if (nextZoom == 1f) Offset.Zero else panOffset + pan
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val containerW = maxWidth
                val containerH = maxHeight
                val containerRatio = if (containerH.value > 0f) containerW.value / containerH.value else 1.777f
                val (frameW, frameH) = if (containerRatio > effectiveAspect) {
                    (containerH * effectiveAspect) to containerH
                } else {
                    containerW to (containerW / effectiveAspect)
                }

                Box(
                    modifier = Modifier
                        .width(frameW)
                        .height(frameH)
                        .graphicsLayer {
                            scaleX = zoomScale
                            scaleY = zoomScale
                            translationX = panOffset.x
                            translationY = panOffset.y
                        }
                        .pointerInput(playResX, playResY) {
                            awaitPointerEventScope {
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val pt = ev.changes.firstOrNull()?.position
                                    if (pt != null && size.width > 0 && size.height > 0) {
                                        cursorScriptX = ((pt.x / size.width) * playResX).roundToInt().coerceIn(0, playResX)
                                        cursorScriptY = ((pt.y / size.height) * playResY).roundToInt().coerceIn(0, playResY)
                                    }
                                    if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                        videoContextMenuOpen = true
                                        ev.changes.forEach { it.consume() }
                                    }
                                }
                            }
                        }
                        .background(Color(0xFF141820)),
                ) {
                    if (hasMedia) {
                        PlayerSurface(player = player, modifier = Modifier.fillMaxSize())
                        playback.errorMessage?.let { msg ->
                            Text(
                                text = stringResource(R.string.stage_play_error, msg),
                                color = Color.White,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .background(Color(0xCC000000), MaterialTheme.shapes.small)
                                    .padding(12.dp),
                            )
                        }
                    } else {
                        DummyVideoBackdrop(
                            checkerboard = playback.dummyCheckerboard,
                            solidColorArgb = playback.dummyColorArgb,
                        )
                    }

                    val libassSession = io.github.samgum.aegisub.feature.preview.components.rememberLibassSession()
                    var livePreviewText by remember(activeEvent?.id, activeEvent?.text) { mutableStateOf<String?>(null) }
                    val libassOn = io.github.samgum.aegisub.feature.preview.components.LibassPrefs.enabled && libassSession != null
                    // 正常打字 180ms 防抖；排版手柄实时拖拽时利用 LibassSession 头部前缀缓存做 ~24ms 帧级实时刷新
                    androidx.compose.runtime.LaunchedEffect(libassSession, script) {
                        io.github.samgum.aegisub.feature.preview.components.LibassPrefs.load(context.applicationContext)
                        if (libassSession != null && livePreviewText == null) {
                            kotlinx.coroutines.delay(180)
                            libassSession.setScript(script)
                        }
                    }
                    androidx.compose.runtime.LaunchedEffect(libassSession, script, activeEvent?.id, livePreviewText) {
                        val s = libassSession ?: return@LaunchedEffect
                        val ev = activeEvent
                        val preview = livePreviewText
                        if (ev != null && preview != null) {
                            kotlinx.coroutines.delay(20)
                            s.setScript(script, ev.id to preview)
                        }
                    }
                    androidx.compose.runtime.LaunchedEffect(libassOn) { onExactPreviewActive(libassOn) }
                    if (libassOn && libassSession != null) {
                        io.github.samgum.aegisub.feature.preview.components.LibassSubtitleOverlay(
                            session = libassSession,
                            timeMs = playback.positionMs,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        val effectiveRenderInfos = remember(renderInfos, script, activeEvent?.id, livePreviewText, playback.positionMs) {
                            val ev = activeEvent
                            val preview = livePreviewText
                            if (ev != null && preview != null) {
                                val tempScript = script.withEvents(
                                    script.events.map { if (it.id == ev.id) it.copy(text = preview) else it },
                                )
                                io.github.samgum.aegisub.domain.preview.ActiveSubtitleResolver.renderInfosInDrawOrder(tempScript, playback.positionMs)
                            } else {
                                renderInfos
                            }
                        }
                        SubtitleOverlay(
                            renderInfos = effectiveRenderInfos,
                            modifier = Modifier.fillMaxSize(),
                            // 外层 Box 已按视频宽高比定尺寸：字幕直接映射到整个容器
                            videoAspectRatio = null,
                            scriptWrapStyle = script.getScriptInfo("WrapStyle")?.toIntOrNull()?.coerceIn(0, 3) ?: 0,
                            fontResolver = fontResolver,
                        )
                    }

                    if (showSafeArea) {
                        SafeAreaGuideOverlay()
                    }

                    if (visualOverlayEnabled && activeEvent != null) {
                        VisualTypesettingOverlay(
                            playResX = playResX,
                            playResY = playResY,
                            mode = visualToolMode,
                            currentPos = VisualTags.getPos(activeEvent.text),
                            currentMove = VisualTags.getMove(activeEvent.text),
                            currentRotation = VisualTags.getRotation3d(activeEvent.text),
                            currentOrigin = VisualTags.getOrigin(activeEvent.text),
                            currentScale = VisualTags.getScale(activeEvent.text),
                            currentClipRect = VisualTags.getClip(activeEvent.text)?.copy(inverse = inverseClipToggle),
                            currentVectorClip = VisualTags.getVectorClip(activeEvent.text)?.copy(inverse = inverseClipToggle),
                            onPosChange = onPosChange,
                            onMoveChange = onMoveChange,
                            onMoveChangeWithTimes = onMoveChangeWithTimes,
                            activeEventText = activeEvent.text,
                            onLivePreviewTextChange = { livePreviewText = it },
                            onRotationZChange = onRotationZChange,
                            onRotation3dChange = onRotation3dChange,
                            onOriginChange = onOriginChange,
                            onScaleChange = onScaleChange,
                            onClipRectChange = { x1, y1, x2, y2, _ ->
                                onClipRectChange(x1, y1, x2, y2, inverseClipToggle)
                            },
                            onVectorClipChange = { vc ->
                                onVectorClipChange(vc.copy(inverse = inverseClipToggle))
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    // 视频视口鼠标右键菜单（对标桌面 Aegisub video_context）
                    DropdownMenu(
                        expanded = videoContextMenuOpen,
                        onDismissRequest = { videoContextMenuOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.stage_copy_pos, cursorScriptX, cursorScriptY)) },
                            onClick = {
                                videoContextMenuOpen = false
                                onCopyTextToClipboard("\\pos($cursorScriptX,$cursorScriptY)")
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.stage_move_line_to, cursorScriptX, cursorScriptY)) },
                            enabled = activeEvent != null,
                            onClick = {
                                videoContextMenuOpen = false
                                onPosChange(cursorScriptX, cursorScriptY)
                            },
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.stage_zoom_format, 50)) },
                            onClick = { videoContextMenuOpen = false; zoomScale = 0.5f; panOffset = Offset.Zero },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.stage_zoom_format, 100)) },
                            onClick = { videoContextMenuOpen = false; zoomScale = 1.0f; panOffset = Offset.Zero },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.stage_zoom_format, 200)) },
                            onClick = { videoContextMenuOpen = false; zoomScale = 2.0f },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(if (showSafeArea) R.string.stage_hide_safe_area_guide else R.string.stage_show_safe_area_guide)) },
                            onClick = { videoContextMenuOpen = false; showSafeArea = !showSafeArea },
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.stage_jump_to)) },
                            onClick = { videoContextMenuOpen = false; onOpenJumpToDialog() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.stage_dummy_video_settings)) },
                            onClick = { videoContextMenuOpen = false; onOpenDummyVideoDialog() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.stage_video_details)) },
                            onClick = { videoContextMenuOpen = false; onOpenVideoDetailsDialog() },
                        )
                    }
                }

                // 未加载媒体且未启用虚拟视频时，始终显示打开媒体按钮（有台词时避让至左上角，不遮挡字幕）
                if (!playableStage && !visualOverlayEnabled) {
                    Surface(
                        color = Color(0xCC1E293B),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .align(if (renderInfos.isEmpty()) Alignment.Center else Alignment.TopStart)
                            .padding(8.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = onPickVideo),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Movie, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.stage_open_media), color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                // 右上角 HDR 色彩空间徽标（仅打开真实 HDR/BT.2020 片源时低调呈现）
                if (hasMedia && (playback.isHdr || playback.colorInfoLabel.isNotEmpty())) {
                    Surface(
                        color = if (playback.isHdr) Color(0xCC7C2D12) else Color(0x991E293B),
                        shape = MaterialTheme.shapes.extraSmall,
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                    ) {
                        Text(
                            text = playback.colorInfoLabel.ifEmpty { "HDR" },
                            color = if (playback.isHdr) Color(0xFFFDE68A) else Color(0xFFCBD5E1),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }

                // 处于排版模式时右下角辅助操作胶囊
                if (visualOverlayEnabled && activeEvent != null) {
                    Surface(
                        color = Color(0xCC0F172A),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (visualToolMode == VisualToolMode.CLIP_RECT || visualToolMode == VisualToolMode.CLIP_VECTOR) {
                                TextButton(
                                    onClick = { inverseClipToggle = !inverseClipToggle },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp),
                                ) {
                                    Text(
                                        stringResource(if (inverseClipToggle) R.string.stage_inverse_clip else R.string.stage_forward_clip),
                                        color = Color(0xFF38BDF8),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                            TextButton(
                                onClick = onClearVisualTags,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(26.dp),
                            ) {
                                Text(stringResource(R.string.stage_reset_typesetting), color = Color(0xFFFCA5A5), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }

        if (playableStage || !compactControls) {
            VideoTransportBar(
                playback = playback,
                compact = compactControls,
                showSafeArea = showSafeArea,
                onToggleSafeArea = { showSafeArea = !showSafeArea },
                onArOverrideChange = { arOverride = it },
                onPlayPause = onPlayPause,
                onPlayLine = onPlayLine,
                onSeek = onSeek,
                onFrameBack = onFrameBack,
                onFrameForward = onFrameForward,
                onSpeedChange = onSpeedChange,
                onOpenJumpToDialog = onOpenJumpToDialog,
            )
        }
    }
}

@Composable
private fun VisualStripIcon(
    icon: ImageVector,
    tooltip: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .size(32.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = tooltip,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun DummyVideoBackdrop(
    checkerboard: Boolean = true,
    solidColorArgb: Int = 0xFF181E29.toInt(),
) {
    val base = Color(solidColorArgb or (0xFF shl 24))
    val alt = Color(
        red = (base.red * 0.80f).coerceIn(0f, 1f),
        green = (base.green * 0.80f).coerceIn(0f, 1f),
        blue = (base.blue * 0.80f).coerceIn(0f, 1f),
        alpha = 1f,
    )
    Canvas(Modifier.fillMaxSize()) {
        if (!checkerboard) {
            drawRect(color = base, size = size)
        } else {
            val cell = (size.minDimension / 14f).coerceAtLeast(12f)
            val cols = (size.width / cell).toInt() + 1
            val rows = (size.height / cell).toInt() + 1
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    drawRect(
                        color = if ((r + c) % 2 == 0) base else alt,
                        topLeft = Offset(c * cell, r * cell),
                        size = Size(cell, cell),
                    )
                }
            }
        }
    }
}

@Composable
private fun SafeAreaGuideOverlay() {
    Canvas(Modifier.fillMaxSize()) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
        drawRect(
            color = Color(0x6638BDF8),
            topLeft = Offset(size.width * 0.05f, size.height * 0.05f),
            size = Size(size.width * 0.90f, size.height * 0.90f),
            style = Stroke(width = 1.2f, pathEffect = dash),
        )
        drawRect(
            color = Color(0x66FBBF24),
            topLeft = Offset(size.width * 0.10f, size.height * 0.10f),
            size = Size(size.width * 0.80f, size.height * 0.80f),
            style = Stroke(width = 1.2f, pathEffect = dash),
        )
    }
}

@Composable
private fun VideoTransportBar(
    playback: PlaybackState,
    compact: Boolean,
    showSafeArea: Boolean,
    onToggleSafeArea: () -> Unit,
    onArOverrideChange: (Float) -> Unit,
    onPlayPause: () -> Unit,
    onPlayLine: () -> Unit,
    onSeek: (Long) -> Unit,
    onFrameBack: () -> Unit,
    onFrameForward: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    onOpenJumpToDialog: () -> Unit = {},
) {
    val speeds = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f, 4.0f)
    var speedMenu by remember { mutableStateOf(false) }
    var arMenu by remember { mutableStateOf(false) }

    val fps = if (playback.fps > 0f) playback.fps else 23.976f
    val frameNumber = ((playback.positionMs / 1000f) * fps).roundToInt()

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp)) {
            if (playback.durationMs > 0L) {
                // 拖动时只在本地预览进度，松手后再 seek：逐像素 seek 会不停重建解码器并打断播放区间
                var scrubRatio by remember { mutableStateOf<Float?>(null) }
                Slider(
                    value = scrubRatio ?: (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f),
                    onValueChange = { ratio -> scrubRatio = ratio },
                    onValueChangeFinished = {
                        scrubRatio?.let { ratio -> onSeek((ratio * playback.durationMs).toLong()) }
                        scrubRatio = null
                    },
                    modifier = Modifier.fillMaxWidth().height(36.dp),
                )
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(onClick = onPlayPause, modifier = Modifier.size(34.dp).pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(
                        if (playback.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(R.string.stage_play_pause),
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onPlayLine, modifier = Modifier.size(34.dp).pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.Filled.PlayCircleOutline, contentDescription = stringResource(R.string.stage_play_line), modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onFrameBack, modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.stage_prev_frame), modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onFrameForward, modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.stage_next_frame), modifier = Modifier.size(20.dp))
                }

                Text(
                    text = "${SubTimeFmt.ass(playback.positionMs)} / ${SubTimeFmt.ass(playback.durationMs)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onOpenJumpToDialog)
                        .padding(horizontal = 4.dp),
                )

                if (!compact) {
                    Text(
                        text = stringResource(R.string.stage_frame_format, frameNumber),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = onOpenJumpToDialog)
                            .padding(end = 4.dp),
                    )
                }

                Box {
                    TextButton(
                        onClick = { speedMenu = true },
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text("${playback.speed}x", style = MaterialTheme.typography.labelSmall)
                    }
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        speeds.forEach { r ->
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.stage_speed_format, r)) },
                                onClick = { onSpeedChange(r); speedMenu = false },
                            )
                        }
                    }
                }

                if (!compact) {
                    Box {
                        TextButton(
                            onClick = { arMenu = true },
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Text(stringResource(R.string.stage_aspect_ratio), style = MaterialTheme.typography.labelSmall)
                        }
                        DropdownMenu(expanded = arMenu, onDismissRequest = { arMenu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.stage_ar_auto)) }, onClick = { onArOverrideChange(0f); arMenu = false })
                            DropdownMenuItem(text = { Text(stringResource(R.string.stage_ar_16_9)) }, onClick = { onArOverrideChange(16f / 9f); arMenu = false })
                            DropdownMenuItem(text = { Text(stringResource(R.string.stage_ar_4_3)) }, onClick = { onArOverrideChange(4f / 3f); arMenu = false })
                            DropdownMenuItem(text = { Text(stringResource(R.string.stage_ar_235)) }, onClick = { onArOverrideChange(2.35f); arMenu = false })
                            DropdownMenuItem(text = { Text(stringResource(R.string.stage_ar_9_16)) }, onClick = { onArOverrideChange(9f / 16f); arMenu = false })
                        }
                    }
                    TextButton(
                        onClick = onToggleSafeArea,
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(stringResource(if (showSafeArea) R.string.stage_hide_safe_area else R.string.stage_safe_area), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

internal object SubTimeFmt {
    fun ass(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val cs = (safe / 10L) % 100L
        val totalSec = safe / 1000L
        val s = totalSec % 60L
        val m = (totalSec / 60L) % 60L
        val h = totalSec / 3600L
        return "%d:%02d:%02d.%02d".format(java.util.Locale.US, h, m, s, cs)
    }
}

