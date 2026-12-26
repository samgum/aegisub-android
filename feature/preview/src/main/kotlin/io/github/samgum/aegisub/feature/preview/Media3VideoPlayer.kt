package io.github.samgum.aegisub.feature.preview

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Media3 ExoPlayer + Dummy Video 双模播放引擎：
 * - 挂载真实音视频时：支持 0.25x–4.0x 保调倍速、BT.2020/HDR10/HLG/Dolby Vision 识别与 1080p 降采样、区间自动停播、
 *   音量控制、多音轨 MKV 枚举切换，并默认禁用 `C.TRACK_TYPE_TEXT` 防止容器内嵌字幕与 `libass` 叠印双重渲染
 * - 未挂载真实媒体或主动开启 Dummy Video 时：内置高精度单调虚拟时钟，使 `\move`、`\fad`、`\t`、卡拉OK与滚动歌词无需视频文件即可实时播放预览！
 *
 * @author 伤感咩吖
 */
@androidx.annotation.OptIn(UnstableApi::class)
class Media3VideoPlayer @Inject constructor(
    @ApplicationContext private val context: Context,
) : VideoPlayer {

    private val trackSelector = DefaultTrackSelector(context).apply {
        // 默认禁用容器内嵌文本/字幕轨，彻底根除 MKV/MP4 内封字幕在 LibassSubtitleOverlay 下方双重渲染
        parameters = buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    val exoPlayer: ExoPlayer = ExoPlayer.Builder(context)
        .setTrackSelector(trackSelector)
        // 更宽松的媒体兼容：解码失败时回退到其它解码器；可选扩展解码器（若打包了）优先
        .setRenderersFactory(
            androidx.media3.exoplayer.DefaultRenderersFactory(context)
                .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                .setEnableDecoderFallback(true),
        )
        .build()

    private val _state = MutableStateFlow(
        PlaybackState(
            isReady = true,
            isDummyVideo = true,
            fps = 23.976f,
            videoWidth = 1920,
            videoHeight = 1080,
            durationMs = 600_000L,
            volume = 1f,
            embeddedSubtitlesEnabled = false,
        ),
    )
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    override val volume: Float
        get() = _state.value.volume

    private var embeddedSubtitlesEnabled: Boolean = false
    private var hdrPreviewOptimizeEnabled: Boolean = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pollJob: Job? = null
    private var dummyClockJob: Job? = null

    @Volatile
    private var stopAtPositionMs: Long? = null

    init {
        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (_state.value.isDummyVideo) return
                _state.value = _state.value.copy(isPlaying = isPlaying)
                if (isPlaying) {
                    startPolling()
                } else {
                    stopPolling()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (_state.value.isDummyVideo) return
                if (playbackState == Player.STATE_READY) {
                    val duration = exoPlayer.duration.coerceAtLeast(0L)
                    _state.value = _state.value.copy(
                        isReady = true,
                        durationMs = duration,
                        positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                    )
                    inspectVideoFormat()
                } else if (playbackState == Player.STATE_ENDED) {
                    stopAtPositionMs = null
                }
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                _state.value = _state.value.copy(speed = playbackParameters.speed)
            }

            override fun onVolumeChanged(volume: Float) {
                _state.value = _state.value.copy(volume = volume.coerceIn(0f, 1f))
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (_state.value.isDummyVideo) return
                _state.value = _state.value.copy(
                    videoWidth = videoSize.width,
                    videoHeight = videoSize.height,
                )
                inspectVideoFormat()
            }

            override fun onPlayerError(error: PlaybackException) {
                if (_state.value.isDummyVideo) return
                // SAF 授权被撤销 / 文件被删除 / 编码不支持：不能停留在"有媒体但黑屏"的状态
                stopPolling()
                _state.value = _state.value.copy(
                    isReady = false,
                    isPlaying = false,
                    durationMs = 0L,
                    positionMs = 0L,
                    videoWidth = 0,
                    videoHeight = 0,
                    colorInfoLabel = "",
                    errorMessage = error.message ?: error.errorCodeName,
                )
            }
        })
    }

    private fun inspectVideoFormat() {
        val vf = exoPlayer.videoFormat
        val formatFps = vf?.frameRate ?: Format.NO_VALUE.toFloat()
        val fps = if (formatFps > 0f) formatFps else 23.976f

        val colorInfo = vf?.colorInfo
        val isBt2020 = colorInfo?.colorSpace == C.COLOR_SPACE_BT2020
        val transfer = colorInfo?.colorTransfer ?: Format.NO_VALUE
        val isPq = transfer == C.COLOR_TRANSFER_ST2084
        val isHlg = transfer == C.COLOR_TRANSFER_HLG
        val isDv = vf?.sampleMimeType?.contains("dolby-vision", ignoreCase = true) == true
        val isHdr = isBt2020 || isPq || isHlg || isDv
        val colorLabel = when {
            isDv -> "Dolby Vision"
            isPq -> "HDR10 (PQ / BT.2020)"
            isHlg -> "HLG (BT.2020)"
            isBt2020 -> "BT.2020"
            vf != null && (vf.width > 0 || vf.height > 0) -> "SDR (BT.709)"
            else -> ""
        }

        _state.value = _state.value.copy(
            fps = fps,
            videoWidth = vf?.width?.takeIf { it > 0 } ?: _state.value.videoWidth,
            videoHeight = vf?.height?.takeIf { it > 0 } ?: _state.value.videoHeight,
            isHdr = isHdr,
            colorInfoLabel = colorLabel,
        )
    }

    override fun setHdrPreviewOptimize(enabled: Boolean) {
        hdrPreviewOptimizeEnabled = enabled
        val builder = trackSelector.buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !embeddedSubtitlesEnabled)
        trackSelector.parameters = if (enabled) {
            builder.setMaxVideoSize(1920, 1080).build()
        } else {
            builder.clearVideoSizeConstraints().build()
        }
    }

    override fun setEmbeddedSubtitlesEnabled(enabled: Boolean) {
        embeddedSubtitlesEnabled = enabled
        trackSelector.parameters = trackSelector.buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            .build()
        _state.value = _state.value.copy(embeddedSubtitlesEnabled = enabled)
    }

    override fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _state.value = _state.value.copy(volume = clamped)
        exoPlayer.volume = clamped
    }

    override fun getAudioTracks(): List<MediaTrackChoice> {
        if (_state.value.isDummyVideo) return emptyList()
        val groups = exoPlayer.currentTracks.groups
        val choices = ArrayList<MediaTrackChoice>()
        for (gIdx in groups.indices) {
            val group = groups[gIdx]
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (tIdx in 0 until group.length) {
                val fmt = group.getTrackFormat(tIdx)
                val parts = ArrayList<String>(5)
                fmt.label?.takeIf { it.isNotBlank() }?.let { parts += it }
                fmt.language?.takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }?.let {
                    parts += "[${it.uppercase(Locale.ROOT)}]"
                }
                fmt.sampleMimeType?.substringAfter('/')?.uppercase(Locale.ROOT)?.takeIf { it.isNotBlank() }?.let {
                    parts += it
                }
                if (fmt.channelCount > 0) parts += "${fmt.channelCount}ch"
                if (fmt.sampleRate > 0) parts += "${fmt.sampleRate / 1000}kHz"
                val label = if (parts.isEmpty()) "Audio #${choices.size + 1}" else parts.joinToString(" · ")
                choices += MediaTrackChoice(
                    groupIndex = gIdx,
                    trackIndex = tIdx,
                    label = label,
                    selected = group.isTrackSelected(tIdx),
                )
            }
        }
        return choices
    }

    override fun selectAudioTrack(groupIndex: Int, trackIndex: Int) {
        if (_state.value.isDummyVideo) return
        val groups = exoPlayer.currentTracks.groups
        if (groupIndex !in groups.indices) return
        val group = groups[groupIndex]
        if (group.type != C.TRACK_TYPE_AUDIO || trackIndex !in 0 until group.length) return
        trackSelector.parameters = trackSelector.buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !embeddedSubtitlesEnabled)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .addOverride(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
            .build()
    }

    override fun setMedia(uri: String) {
        stopPolling()
        stopDummyClock()
        stopAtPositionMs = null
        val builder = trackSelector.buildUponParameters()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !embeddedSubtitlesEnabled)
        trackSelector.parameters = if (hdrPreviewOptimizeEnabled) {
            builder.setMaxVideoSize(1920, 1080).build()
        } else {
            builder.clearVideoSizeConstraints().build()
        }
        _state.value = _state.value.copy(
            isDummyVideo = false,
            isPlaying = false,
            isReady = false,
            durationMs = 0L,
            positionMs = 0L,
            videoWidth = 0,
            videoHeight = 0,
            isHdr = false,
            colorInfoLabel = "",
            errorMessage = null,
        )
        exoPlayer.volume = _state.value.volume
        exoPlayer.playbackParameters = PlaybackParameters(_state.value.speed, 1.0f)
        exoPlayer.setMediaItem(MediaItem.fromUri(uri))
        exoPlayer.prepare()
    }

    override fun openDummyVideo(
        width: Int,
        height: Int,
        fps: Float,
        durationMs: Long,
        colorArgb: Int,
        checkerboard: Boolean,
    ) {
        stopPolling()
        stopDummyClock()
        stopAtPositionMs = null
        exoPlayer.stop()
        _state.value = _state.value.copy(
            isReady = true,
            isPlaying = false,
            isDummyVideo = true,
            videoWidth = width.coerceIn(64, 7680),
            videoHeight = height.coerceIn(64, 4320),
            fps = fps.coerceIn(1f, 240f),
            durationMs = durationMs.coerceIn(1_000L, 35_999_990L),
            positionMs = _state.value.positionMs.coerceIn(0L, durationMs.coerceAtLeast(1_000L)),
            isHdr = false,
            colorInfoLabel = "Dummy Video",
            errorMessage = null,
            dummyColorArgb = colorArgb,
            dummyCheckerboard = checkerboard,
        )
    }

    override fun play() {
        stopAtPositionMs = null
        if (_state.value.isDummyVideo) {
            startDummyClock()
        } else {
            exoPlayer.play()
        }
    }

    override fun playRange(startMs: Long, endMs: Long) {
        val safeStart = startMs.coerceAtLeast(0L)
        val safeEnd = endMs.coerceAtLeast(safeStart + 20L)
        stopAtPositionMs = safeEnd
        if (_state.value.isDummyVideo) {
            if (safeEnd > _state.value.durationMs) {
                _state.value = _state.value.copy(durationMs = safeEnd + 5_000L)
            }
            _state.value = _state.value.copy(positionMs = safeStart)
            startDummyClock()
        } else {
            exoPlayer.seekTo(safeStart)
            _state.value = _state.value.copy(positionMs = safeStart)
            exoPlayer.play()
        }
    }

    override fun pause() {
        stopAtPositionMs = null
        if (_state.value.isDummyVideo) {
            stopDummyClock()
        } else {
            exoPlayer.pause()
        }
    }

    override fun seekTo(positionMs: Long) {
        stopAtPositionMs = null
        val clamped = positionMs.coerceAtLeast(0L)
        if (_state.value.isDummyVideo) {
            val dur = maxOf(_state.value.durationMs, clamped + 1_000L)
            _state.value = _state.value.copy(positionMs = clamped, durationMs = dur)
        } else {
            exoPlayer.seekTo(clamped)
            updatePosition()
        }
    }

    override fun setSpeed(rate: Float) {
        val clamped = rate.coerceIn(0.25f, 4.0f)
        _state.value = _state.value.copy(speed = clamped)
        if (!_state.value.isDummyVideo) {
            exoPlayer.playbackParameters = PlaybackParameters(clamped, 1.0f)
        }
    }

    override fun seekNextFrame() {
        stopAtPositionMs = null
        val fps = _state.value.fps.let { if (it > 0f) it else 23.976f }
        val frameMs = (1000.0 / fps).roundToLong().coerceAtLeast(1L)
        if (_state.value.isDummyVideo) {
            stopDummyClock()
            val maxPos = _state.value.durationMs.coerceAtLeast(0L)
            _state.value = _state.value.copy(positionMs = (_state.value.positionMs + frameMs).coerceAtMost(maxPos))
        } else {
            if (!_state.value.isReady) return
            exoPlayer.pause()
            val maxPos = exoPlayer.duration.coerceAtLeast(0L)
            val target = (exoPlayer.currentPosition + frameMs).coerceAtMost(maxPos)
            exoPlayer.seekTo(target)
            updatePosition()
        }
    }

    override fun seekPreviousFrame() {
        stopAtPositionMs = null
        val fps = _state.value.fps.let { if (it > 0f) it else 23.976f }
        val frameMs = (1000.0 / fps).roundToLong().coerceAtLeast(1L)
        if (_state.value.isDummyVideo) {
            stopDummyClock()
            _state.value = _state.value.copy(positionMs = (_state.value.positionMs - frameMs).coerceAtLeast(0L))
        } else {
            if (!_state.value.isReady) return
            exoPlayer.pause()
            val target = (exoPlayer.currentPosition - frameMs).coerceAtLeast(0L)
            exoPlayer.seekTo(target)
            updatePosition()
        }
    }

    override fun release() {
        stopAtPositionMs = null
        stopPolling()
        stopDummyClock()
        scope.cancel()
        exoPlayer.release()
    }

    private fun startDummyClock() {
        if (dummyClockJob?.isActive == true) return
        _state.value = _state.value.copy(isPlaying = true)
        dummyClockJob = scope.launch {
            var lastRealtime = SystemClock.elapsedRealtime()
            // 以 Double 累计播放位置：每 25ms 截断一次 toLong() 会让 0.25x 慢放累积掉约 4% 的时间
            var positionExact = _state.value.positionMs.toDouble()
            while (isActive) {
                delay(POLL_INTERVAL_MS)
                val now = SystemClock.elapsedRealtime()
                val elapsed = (now - lastRealtime) * _state.value.speed
                lastRealtime = now
                val cur = _state.value
                // 外部 seekTo 改变了位置时以新位置为准
                if (abs(positionExact - cur.positionMs) > 1.0) positionExact = cur.positionMs.toDouble()
                positionExact += elapsed
                val nextPos = positionExact.toLong()
                val limit = stopAtPositionMs
                if (limit != null && nextPos >= limit) {
                    stopAtPositionMs = null
                    _state.value = cur.copy(positionMs = limit, isPlaying = false)
                    break
                }
                if (nextPos >= cur.durationMs) {
                    _state.value = cur.copy(positionMs = cur.durationMs, isPlaying = false)
                    break
                }
                _state.value = cur.copy(positionMs = nextPos)
            }
        }
    }

    private fun stopDummyClock() {
        dummyClockJob?.cancel()
        dummyClockJob = null
        if (_state.value.isDummyVideo && _state.value.isPlaying) {
            _state.value = _state.value.copy(isPlaying = false)
        }
    }

    private fun updatePosition() {
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        _state.value = _state.value.copy(positionMs = pos)
        val limit = stopAtPositionMs
        if (limit != null && pos >= limit) {
            stopAtPositionMs = null
            exoPlayer.pause()
            exoPlayer.seekTo(limit)
            _state.value = _state.value.copy(positionMs = limit, isPlaying = false)
        }
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                delay(POLL_INTERVAL_MS)
                updatePosition()
            }
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private companion object {
        const val POLL_INTERVAL_MS = 25L
    }
}
