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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import java.util.WeakHashMap
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 高分辨率音频附加数据弱引用注册表：
 * 在完全保留 `:core:domain` 既有 [AudioAnalysis] / [Waveform] / [SpectrogramData] 构造签名向后兼容的同时，
 * 为解码产出的实例无泄漏挂载 **5 ms/桶 RMS 内核包络** 与 **流式抗混叠 96-bin 紧凑 FFT 频谱** [Spectrogram.PackedSpectrogram]。
 * 当媒体关闭、宿主释放引用时自动随 GC 回收，零常驻内存泄漏。
 */
internal object HighResAudioRegistry {
    private val waveformRms = WeakHashMap<Waveform, FloatArray>()
    private val spectrogramPacked = WeakHashMap<SpectrogramData, Spectrogram.PackedSpectrogram>()
    private val analysisExtras = WeakHashMap<AudioAnalysis, Pair<FloatArray, Spectrogram.PackedSpectrogram?>>()

    @Synchronized
    fun attachWaveformRms(waveform: Waveform, rms: FloatArray) {
        waveformRms[waveform] = rms
    }

    @Synchronized
    fun attach(
        analysis: AudioAnalysis,
        rmsPeaks: FloatArray,
        packedSpectrogram: Spectrogram.PackedSpectrogram?,
    ) {
        waveformRms[analysis.waveform] = rmsPeaks
        if (packedSpectrogram != null) {
            spectrogramPacked[analysis.spectrogram] = packedSpectrogram
        }
        analysisExtras[analysis] = rmsPeaks to packedSpectrogram
    }

    @Synchronized
    fun rmsOf(waveform: Waveform?): FloatArray? = if (waveform != null) waveformRms[waveform] else null

    @Synchronized
    fun packedOf(spectrogram: SpectrogramData?): Spectrogram.PackedSpectrogram? =
        if (spectrogram != null) spectrogramPacked[spectrogram] else null

    @Synchronized
    fun extrasOf(analysis: AudioAnalysis?): Pair<FloatArray, Spectrogram.PackedSpectrogram?>? =
        if (analysis != null) analysisExtras[analysis] else null
}

/** 波形外峰值对应的 5 ms/桶 RMS 均方根能量包络（用于复刻桌面 `audio_renderer_waveform.cpp` 双层波形）。 */
val Waveform.rmsPeaks: FloatArray
    get() = HighResAudioRegistry.rmsOf(this) ?: FloatArray(0)

/** 频谱对象关联的高分辨率紧凑抗混叠 STFT 频谱（~16 ms/列 × 96 频率 bin）。 */
val SpectrogramData.packedSpectrogram: Spectrogram.PackedSpectrogram?
    get() = HighResAudioRegistry.packedOf(this)

/** 兼容快捷访问峰值包络。 */
val AudioAnalysis.peaks: FloatArray
    get() = waveform.peaks

/** 5 ms/桶 RMS 均方根内层能量包络。 */
val AudioAnalysis.rmsPeaks: FloatArray
    get() = HighResAudioRegistry.extrasOf(this)?.first ?: HighResAudioRegistry.rmsOf(waveform) ?: FloatArray(0)

/** 流式解码期间同步产出的零混叠高分辨率紧凑频谱。 */
val AudioAnalysis.packedSpectrogram: Spectrogram.PackedSpectrogram?
    get() = HighResAudioRegistry.extrasOf(this)?.second ?: HighResAudioRegistry.packedOf(spectrogram)

/**
 * 音频波形/频谱与视频关键帧提取器：
 * - 流式分桶提取 **5 ms/桶** 高密度峰值外包络 + RMS 均方根内包络（最高 240,000 桶，零整段 PCM OOM 风险）
 * - 在同一遍 `MediaCodec` 解码中通过 [Spectrogram.StreamingBuilder] 同步产出零混叠高分辨率紧凑 FFT 频谱（`fftSize=512, hop=256, bins=96`，约 16 ms/列）
 * - 快速扫描视频轨道 `SAMPLE_FLAG_SYNC` 提取全部关键帧毫秒时间戳，直接驱动桌面级像素比例关键帧吸附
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
        extractStreamingAnalysis(
            uri = uri,
            bucketCount = bucketCount.coerceAtLeast(256),
            computeSpectrogram = false,
            frameCount = 0,
            bins = 0,
            isCancelled = isCancelled,
        )?.waveform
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
                if (guard % 256 == 0 && !coroutineContext.isActive) {
                    throw CancellationException("keyframe scan cancelled")
                }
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
        } catch (e: CancellationException) {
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

            // 动态升级至 5 ms/桶高密度分辨率（上限 240,000 桶 ≈ 20 分钟精确 5ms，24 分钟番剧 6ms，仅占 <2 MB 内存）
            val effectiveBuckets = if (durationUs > 0L) {
                val durationMsEst = (durationUs / 1_000L).coerceAtLeast(1L)
                val dense5msBuckets = min(MAX_WAVEFORM_BUCKETS, (durationMsEst / 5L).toInt().coerceAtLeast(1))
                maxOf(bucketCount.coerceIn(256, MAX_WAVEFORM_BUCKETS), dense5msBuckets)
            } else {
                bucketCount.coerceIn(256, MAX_WAVEFORM_BUCKETS)
            }

            var peaks = FloatArray(effectiveBuckets)
            val rmsSumSq = if (durationUs > 0L) FloatArray(effectiveBuckets) else FloatArray(0)
            val rmsCounts = if (durationUs > 0L) IntArray(effectiveBuckets) else IntArray(0)

            // 流式抗混叠高分辨率 STFT 频谱构建器（~16 ms/列 × 96 频率 bin，零抽取混叠）
            var streamingSpecBuilder = if (computeSpectrogram) {
                Spectrogram.StreamingBuilder(
                    sampleRate = sampleRate,
                    fftSize = HIGH_RES_FFT_SIZE,
                    hop = HIGH_RES_HOP_SIZE,
                    bins = HIGH_RES_BINS,
                )
            } else null

            // 向后兼容旧版粗粒度 SpectrogramData.frames
            val maxLegacySpecSamples = 131_072
            val legacySpecRing = if (computeSpectrogram) FloatArray(maxLegacySpecSamples) else FloatArray(0)
            fun computeLegacyStride(sr: Int): Long {
                val totalFramesEst = if (durationUs > 0L) durationUs * sr / 1_000_000L else 0L
                return if (totalFramesEst > maxLegacySpecSamples) {
                    ((totalFramesEst + maxLegacySpecSamples - 1) / maxLegacySpecSamples).coerceAtLeast(1L)
                } else 1L
            }
            var legacyStride = computeLegacyStride(sampleRate)
            var legacyWriteCount = 0
            var totalFramesDecoded = 0L
            var lastPtsUs = 0L

            // 容器无 durationUs 时，以 ~5ms 帧块流式收集峰值与 RMS（原生 FloatArray 自动扩容，无装箱开销）
            var fallbackCap = if (durationUs <= 0L) 4096 else 0
            var fallbackPeaks = if (durationUs <= 0L) FloatArray(fallbackCap) else null
            var fallbackRms = if (durationUs <= 0L) FloatArray(fallbackCap) else null
            var fallbackSize = 0
            var subChunkMax = 0f
            var subChunkSqSum = 0f
            var subChunkCount = 0
            var subChunkTargetFrames = (sampleRate / 200).coerceAtLeast(1) // 5ms

            fun flushFallbackSubChunk() {
                val fp = fallbackPeaks ?: return
                val fr = fallbackRms ?: return
                if (subChunkCount <= 0 || fallbackSize >= MAX_WAVEFORM_BUCKETS) return
                if (fallbackSize >= fallbackCap) {
                    val nextCap = (fallbackCap * 2).coerceAtMost(MAX_WAVEFORM_BUCKETS)
                    fallbackPeaks = fp.copyOf(nextCap)
                    fallbackRms = fr.copyOf(nextCap)
                    fallbackCap = nextCap
                }
                fallbackPeaks!![fallbackSize] = subChunkMax
                fallbackRms!![fallbackSize] = sqrt((subChunkSqSum / subChunkCount).toDouble()).toFloat().coerceIn(0f, subChunkMax)
                fallbackSize++
                subChunkMax = 0f
                subChunkSqSum = 0f
                subChunkCount = 0
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var postEosStalls = 0
            val timeoutUs = 10_000L

            while (!outputDone) {
                if (isCancelled()) throw CancellationException("audio extraction cancelled")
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
                                val invDurationUs = if (durationUs > 0L) effectiveBuckets.toDouble() / durationUs.toDouble() else 0.0
                                val usPerFrame = 1_000_000.0 / sampleRate.toDouble()
                                val basePtsUs = info.presentationTimeUs.toDouble()
                                val invChannels = 1f / channels.toFloat()

                                for (f in 0 until framesHere) {
                                    var monoSum = 0f
                                    var chanSqSum = 0f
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
                                        chanSqSum += v * v
                                        val av = abs(v)
                                        if (av > maxAbs) maxAbs = av
                                    }

                                    val normPeak = maxAbs.coerceIn(0f, 1f)
                                    val meanSq = (chanSqSum * invChannels).coerceIn(0f, 1f)
                                    val monoSample = (monoSum * invChannels).coerceIn(-1f, 1f)

                                    if (durationUs > 0L) {
                                        val estUs = basePtsUs + f * usPerFrame
                                        val bIdx = (estUs * invDurationUs).toInt().coerceIn(0, effectiveBuckets - 1)
                                        if (normPeak > peaks[bIdx]) peaks[bIdx] = normPeak
                                        rmsSumSq[bIdx] += meanSq
                                        rmsCounts[bIdx]++
                                    } else {
                                        if (normPeak > subChunkMax) subChunkMax = normPeak
                                        subChunkSqSum += meanSq
                                        subChunkCount++
                                        if (subChunkCount >= subChunkTargetFrames) {
                                            flushFallbackSubChunk()
                                        }
                                    }

                                    if (computeSpectrogram) {
                                        streamingSpecBuilder?.pushMonoSample(monoSample)
                                        if ((totalFramesDecoded % legacyStride == 0L) && legacyWriteCount < maxLegacySpecSamples) {
                                            legacySpecRing[legacyWriteCount++] = monoSample
                                        }
                                    }
                                    totalFramesDecoded++
                                }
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
                                subChunkTargetFrames = (sampleRate / 200).coerceAtLeast(1)
                                legacyStride = computeLegacyStride(sampleRate)
                                if (computeSpectrogram && totalFramesDecoded == 0L) {
                                    streamingSpecBuilder = Spectrogram.StreamingBuilder(
                                        sampleRate = sampleRate,
                                        fftSize = HIGH_RES_FFT_SIZE,
                                        hop = HIGH_RES_HOP_SIZE,
                                        bins = HIGH_RES_BINS,
                                    )
                                }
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

            val rmsPeaks: FloatArray
            if (durationUs > 0L) {
                rmsPeaks = FloatArray(effectiveBuckets)
                for (b in 0 until effectiveBuckets) {
                    val cnt = rmsCounts[b]
                    if (cnt > 0) {
                        rmsPeaks[b] = sqrt((rmsSumSq[b] / cnt).toDouble()).toFloat().coerceIn(0f, peaks[b])
                    }
                }
            } else {
                flushFallbackSubChunk()
                if (fallbackSize > 0) {
                    peaks = fallbackPeaks!!.copyOf(fallbackSize)
                    rmsPeaks = fallbackRms!!.copyOf(fallbackSize)
                } else {
                    rmsPeaks = FloatArray(peaks.size)
                }
            }

            val estimatedFromFramesMs = if (sampleRate > 0) (totalFramesDecoded * 1_000L) / sampleRate else 0L
            val finalDurationMs = maxOf(
                (if (durationUs > 0L) durationUs else lastPtsUs) / 1_000L,
                estimatedFromFramesMs,
            )

            val waveform = Waveform(peaks, finalDurationMs)
            HighResAudioRegistry.attachWaveformRms(waveform, rmsPeaks)

            val packedSpec = streamingSpecBuilder?.finish()?.takeIf { it.columns > 0 }
            val specData = if (computeSpectrogram && legacyWriteCount > HIGH_RES_FFT_SIZE) {
                val monoSlice = legacySpecRing.copyOf(legacyWriteCount)
                val hop = ((monoSlice.size - HIGH_RES_FFT_SIZE) / (frameCount - 1).coerceAtLeast(1)).coerceAtLeast(1)
                val frames = Spectrogram.compute(monoSlice, fftSize = HIGH_RES_FFT_SIZE, hop = hop, bins = bins)
                SpectrogramData(frames, finalDurationMs)
            } else {
                SpectrogramData(emptyArray(), finalDurationMs)
            }

            AudioAnalysis(waveform, specData).also { analysis ->
                HighResAudioRegistry.attach(analysis, rmsPeaks, packedSpec)
            }
        } catch (e: CancellationException) {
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
        const val MAX_WAVEFORM_BUCKETS = 240_000
        const val HIGH_RES_FFT_SIZE = 512
        const val HIGH_RES_HOP_SIZE = 256
        const val HIGH_RES_BINS = 96
        const val MAX_POST_EOS_STALLS = 100
        // API 31+ AudioFormat.ENCODING_PCM_24BIT_PACKED / ENCODING_PCM_32BIT 常量（兼容 minSdk 26）
        const val PCM_ENCODING_24BIT_PACKED = 21
        const val PCM_ENCODING_32BIT = 22
    }
}
