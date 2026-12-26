package io.github.samgum.aegisub.feature.preview.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.samgum.aegisub.domain.audio.AudioAnalysis
import io.github.samgum.aegisub.domain.audio.Spectrogram
import io.github.samgum.aegisub.domain.audio.SpectrogramData
import io.github.samgum.aegisub.domain.audio.Waveform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import javax.inject.Inject
import kotlin.math.abs

/**
 * 音频波形/频谱与视频关键帧提取器：
 * - 流式分桶提取高精度峰值波形（零整段 PCM OOM 风险，支持 2 小时以上长片与 96kHz Hi-Res 音频）
 * - 快速扫描视频轨道 `SAMPLE_FLAG_SYNC` 提取全部关键帧毫秒时间戳，直接驱动桌面级关键帧吸附
 *
 * @author 伤感咩吖
 */
interface WaveformExtractor {
    suspend fun extract(uri: String, bucketCount: Int): Waveform?
    suspend fun extractFull(uri: String, bucketCount: Int, frameCount: Int, bins: Int): AudioAnalysis?
    suspend fun extractKeyframesMs(uri: String): List<Long> = emptyList()
}

class MediaCodecWaveformExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
) : WaveformExtractor {

    override suspend fun extract(uri: String, bucketCount: Int): Waveform? = withContext(Dispatchers.IO) {
        val isCancelled: () -> Boolean = { !coroutineContext.isActive }
        extractStreamingAnalysis(uri, bucketCount.coerceAtLeast(256), computeSpectrogram = false, frameCount = 0, bins = 0, isCancelled)?.waveform
    }

    override suspend fun extractFull(
        uri: String,
        bucketCount: Int,
        frameCount: Int,
        bins: Int,
    ): AudioAnalysis? = withContext(Dispatchers.IO) {
        val isCancelled: () -> Boolean = { !coroutineContext.isActive }
        extractStreamingAnalysis(
            uri = uri,
            bucketCount = bucketCount.coerceAtLeast(512),
            computeSpectrogram = true,
            frameCount = frameCount.coerceAtLeast(128),
            bins = bins.coerceAtLeast(32),
            isCancelled = isCancelled,
        )
    }

    override suspend fun extractKeyframesMs(uri: String): List<Long> = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, Uri.parse(uri), null)
            var videoTrack = -1
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    videoTrack = i
                    break
                }
            }
            if (videoTrack < 0) return@withContext emptyList()
            extractor.selectTrack(videoTrack)
            val keyframes = ArrayList<Long>(512)
            var guard = 0
            while (guard < 3_000_000) {
                if (guard % 256 == 0 && !coroutineContext.isActive) throw kotlinx.coroutines.CancellationException("keyframe scan cancelled")
                val flags = extractor.sampleFlags
                val timeUs = extractor.sampleTime
                if (timeUs < 0) break
                if ((flags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    keyframes.add(timeUs / 1_000L)
                }
                if (!extractor.advance()) break
                guard++
            }
            keyframes.distinct().sorted()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun extractStreamingAnalysis(
        uri: String,
        bucketCount: Int,
        computeSpectrogram: Boolean,
        frameCount: Int,
        bins: Int,
        isCancelled: () -> Boolean = { false },
    ): AudioAnalysis? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(context, Uri.parse(uri), null)
            val (trackIndex, format) = selectAudioTrack(extractor) ?: return null
            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 1
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1_000L)
            } else 0L
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
            } else 48_000
            var pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else AudioFormat.ENCODING_PCM_16BIT

            val peaks = FloatArray(bucketCount)
            // 频谱降采样缓冲：最多保留约 262,144 个单声道样本用于全局概览频谱，杜绝长视频 OOM
            val maxSpecSamples = 262_144
            val specRing = if (computeSpectrogram) FloatArray(maxSpecSamples) else FloatArray(0)
            // 固定每 8 帧取一个样本只能覆盖开头约 44 秒；按总时长计算抽取步长，让频谱样本铺满整条音频
            fun computeSpecStride(sr: Int): Long {
                val totalFramesEst = if (durationUs > 0L) durationUs * sr / 1_000_000L else 0L
                return if (totalFramesEst > maxSpecSamples) {
                    ((totalFramesEst + maxSpecSamples - 1) / maxSpecSamples).coerceAtLeast(1L)
                } else 1L
            }
            var specStride = computeSpecStride(sampleRate)
            var specWriteCount = 0
            var totalFramesDecoded = 0L
            var lastPtsUs = 0L

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var postEosStalls = 0
            val timeoutUs = 10_000L

            // 若容器未给出 durationUs，用临时块列表收集峰值并在解码完成后重分桶
            val fallbackChunkPeaks = if (durationUs <= 0L) ArrayList<Float>(2048) else null

            while (!outputDone) {
                // 工程关闭或重新挂载媒体后及时退出，避免几小时的长片在后台继续解码
                if (isCancelled()) throw kotlinx.coroutines.CancellationException("audio extraction cancelled")
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(timeoutUs)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf == null) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                        } else {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime.coerceAtLeast(0L), 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, timeoutUs)
                when {
                    outIdx >= 0 -> {
                        postEosStalls = 0
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            lastPtsUs = maxOf(lastPtsUs, info.presentationTimeUs)
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val sliced = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN)
                            val floatBuf = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) sliced.asFloatBuffer() else null
                            val intBuf = if (pcmEncoding == PCM_ENCODING_32BIT) sliced.asIntBuffer() else null
                            val shortBuf = if (
                                pcmEncoding != AudioFormat.ENCODING_PCM_FLOAT &&
                                pcmEncoding != AudioFormat.ENCODING_PCM_8BIT &&
                                pcmEncoding != PCM_ENCODING_24BIT_PACKED &&
                                pcmEncoding != PCM_ENCODING_32BIT
                            ) sliced.asShortBuffer() else null

                            val framesHere = when (pcmEncoding) {
                                AudioFormat.ENCODING_PCM_FLOAT -> (floatBuf?.remaining() ?: 0) / channels
                                AudioFormat.ENCODING_PCM_8BIT -> sliced.remaining() / channels
                                PCM_ENCODING_24BIT_PACKED -> sliced.remaining() / (3 * channels)
                                PCM_ENCODING_32BIT -> (intBuf?.remaining() ?: 0) / channels
                                else -> (shortBuf?.remaining() ?: 0) / channels
                            }

                            if (framesHere > 0) {
                                var chunkMax = 0f
                                for (f in 0 until framesHere) {
                                    var monoSum = 0f
                                    var maxAbs = 0f
                                    val base = f * channels
                                    for (c in 0 until channels) {
                                        val idx = base + c
                                        val v = when (pcmEncoding) {
                                            AudioFormat.ENCODING_PCM_FLOAT -> {
                                                val raw = floatBuf!!.get(idx)
                                                val clean = if (raw.isFinite()) raw else 0f
                                                clean.coerceIn(-1f, 1f)
                                            }
                                            AudioFormat.ENCODING_PCM_8BIT -> {
                                                (((sliced.get(idx).toInt() and 0xFF) - 128) / 128f).coerceIn(-1f, 1f)
                                            }
                                            PCM_ENCODING_24BIT_PACKED -> {
                                                val off = idx * 3
                                                val s24 = (sliced.get(off).toInt() and 0xFF) or
                                                    ((sliced.get(off + 1).toInt() and 0xFF) shl 8) or
                                                    (sliced.get(off + 2).toInt() shl 16)
                                                (s24 / 8_388_608f).coerceIn(-1f, 1f)
                                            }
                                            PCM_ENCODING_32BIT -> {
                                                (intBuf!!.get(idx).toFloat() / 2_147_483_648f).coerceIn(-1f, 1f)
                                            }
                                            else -> {
                                                (shortBuf!!.get(idx).toInt() / 32_768f).coerceIn(-1f, 1f)
                                            }
                                        }
                                        monoSum += v
                                        val av = abs(v)
                                        if (av > maxAbs) maxAbs = av
                                    }
                                    val normPeak = maxAbs.coerceIn(0f, 1f)
                                    if (normPeak > chunkMax) chunkMax = normPeak

                                    if (durationUs > 0L) {
                                        val estUs = info.presentationTimeUs + (f * 1_000_000L) / sampleRate
                                        val bIdx = ((estUs.toDouble() / durationUs.toDouble()) * bucketCount)
                                            .toInt().coerceIn(0, bucketCount - 1)
                                        if (normPeak > peaks[bIdx]) peaks[bIdx] = normPeak
                                    }

                                    if (computeSpectrogram && (totalFramesDecoded % specStride == 0L) && specWriteCount < maxSpecSamples) {
                                        specRing[specWriteCount++] = (monoSum / channels).coerceIn(-1f, 1f)
                                    }
                                    totalFramesDecoded++
                                }
                                fallbackChunkPeaks?.add(chunkMax)
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        postEosStalls = 0
                        val outFormat = codec.outputFormat
                        if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            val newRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
                            if (newRate != sampleRate) {
                                sampleRate = newRate
                                specStride = computeSpecStride(sampleRate)
                            }
                        }
                        if (outFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputDone && ++postEosStalls >= MAX_POST_EOS_STALLS) {
                            outputDone = true
                        }
                    }
                }
            }

            if (fallbackChunkPeaks != null && fallbackChunkPeaks.isNotEmpty()) {
                for (b in 0 until bucketCount) {
                    val s = (b * fallbackChunkPeaks.size) / bucketCount
                    val e = (((b + 1) * fallbackChunkPeaks.size) / bucketCount).coerceAtLeast(s + 1)
                    var m = 0f
                    for (k in s until e.coerceAtMost(fallbackChunkPeaks.size)) {
                        if (fallbackChunkPeaks[k] > m) m = fallbackChunkPeaks[k]
                    }
                    peaks[b] = m
                }
            }

            val finalDurationMs = (if (durationUs > 0L) durationUs else lastPtsUs) / 1_000L
            val waveform = Waveform(peaks, finalDurationMs)
            val specData = if (computeSpectrogram && specWriteCount > SPECTROGRAM_FFT_SIZE) {
                val monoSlice = specRing.copyOf(specWriteCount)
                val hop = ((monoSlice.size - SPECTROGRAM_FFT_SIZE) / (frameCount - 1).coerceAtLeast(1)).coerceAtLeast(1)
                val frames = Spectrogram.compute(monoSlice, fftSize = SPECTROGRAM_FFT_SIZE, hop = hop, bins = bins)
                SpectrogramData(frames, finalDurationMs)
            } else {
                SpectrogramData(emptyArray(), finalDurationMs)
            }
            AudioAnalysis(waveform, specData)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun selectAudioTrack(extractor: MediaExtractor): Pair<Int, MediaFormat>? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i to format
        }
        return null
    }

    private companion object {
        const val SPECTROGRAM_FFT_SIZE = 512
        const val MAX_POST_EOS_STALLS = 100
        // API 31+ AudioFormat.ENCODING_PCM_24BIT_PACKED / ENCODING_PCM_32BIT 常量（兼容 minSdk 26）
        const val PCM_ENCODING_24BIT_PACKED = 21
        const val PCM_ENCODING_32BIT = 22
    }
}
