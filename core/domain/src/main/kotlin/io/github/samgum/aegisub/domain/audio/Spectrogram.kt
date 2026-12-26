package io.github.samgum.aegisub.domain.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * 短时傅里叶频谱（STFT）：把单声道 PCM 切窗 → 逐窗 FFT → 取频率 bin 的对数幅度，
 * 产出「时间帧 × 频率 bin」的能量矩阵（每个值已归一化到 0..1）。
 *
 * 用于音频频谱热图渲染（复刻 Aegisub 频谱视图的时间×频率着色）。
 * 长度不足一帧的尾部用零补齐，保证最后一帧不丢。
 *
 * @author 伤感咩吖
 */
object Spectrogram {

    /**
     * @param pcm 单声道归一化样本 [-1,1]
     * @param fftSize 窗口长度（须为 2 的幂，默认 512）
     * @param hop 帧移（默认 fftSize/2，50% 重叠）
     * @param bins 返回的频率 bin 数（取低频前 [bins] 个，默认 64；高频对字幕用处小）
     * @return 行=时间帧、列=频率 bin 的能量矩阵，每值 0..1（对数缩放后线性归一）
     */
    fun compute(
        pcm: FloatArray,
        fftSize: Int = 512,
        hop: Int = fftSize / 2,
        bins: Int = 64,
    ): Array<FloatArray> {
        require(fftSize > 0 && fftSize and (fftSize - 1) == 0) { "fftSize 须为 2 的幂" }
        require(hop > 0) { "hop 须为正" }
        require(bins > 0 && bins <= fftSize / 2) { "bins 须在 (0, fftSize/2]" }
        if (pcm.isEmpty()) return emptyArray()

        val window = hannWindow(fftSize)
        val real = FloatArray(fftSize)
        val imag = FloatArray(fftSize)
        val frameCount = if (pcm.size < fftSize) 1 else 1 + (pcm.size - fftSize) / hop
        val result = Array(frameCount) { FloatArray(bins) }

        var maxMag = 1e-10
        val raw = Array(frameCount) { DoubleArray(bins) }
        for (f in 0 until frameCount) {
            val start = f * hop
            for (i in 0 until fftSize) {
                val sample = if (start + i < pcm.size) pcm[start + i] else 0f
                real[i] = sample * window[i]
                imag[i] = 0f
            }
            Fft.fft(real, imag)
            for (b in 0 until bins) {
                val mag = sqrt((real[b] * real[b] + imag[b] * imag[b]).toDouble())
                raw[f][b] = mag
                if (mag > maxMag) maxMag = mag
            }
        }

        // 对数缩放（dB 感）后线性归一到 0..1，用全局最大值作分母
        val logMax = ln(maxMag + 1.0)
        for (f in 0 until frameCount) {
            for (b in 0 until bins) {
                val norm = ln(raw[f][b] + 1.0) / logMax
                result[f][b] = norm.coerceIn(0.0, 1.0).toFloat()
            }
        }
        return result
    }

    /** Hann 窗：0.5 - 0.5·cos(2π i/(N-1))，降低频谱泄漏。 */
    fun hannWindow(n: Int): FloatArray = FloatArray(n) { i ->
        (0.5 - 0.5 * cos(2 * PI * i / (n - 1))).toFloat()
    }

    /**
     * 紧凑高分辨率频谱缓存（对标桌面 Aegisub `AudioSpectrumRenderer`）：
     * 每列使用 `bins` 个 `UByte` (`0..255` 对数幅度量化)，比 `Array<FloatArray>` 节省 8~12 倍堆内存，
     * 支持 24 分钟~2 小时视频保持毫秒级时间分辨率而不产生降采样混叠。
     */
    class PackedSpectrogram(
        val columns: Int,
        val bins: Int,
        val hopMs: Float,
        val magnitudes: ByteArray,
    ) {
        fun getNormalized(col: Int, bin: Int): Float {
            if (col !in 0 until columns || bin !in 0 until bins) return 0f
            return (magnitudes[col * bins + bin].toInt() and 0xFF) / 255f
        }
    }

    /**
     * 流式抗混叠 Hann-FFT 频谱累加器：解码器边输出单声道 PCM 边推进窗口，不驻留整段原始 PCM。
     * 先按整数倍 `downsampleFactor` 做均值低通抗混叠降采样（例如 48kHz -> 16kHz，保留完整 0..8kHz 人声频段），
     * 再按 `hop` 做重叠 Hann 窗 FFT 并对数压缩为 `0..255` 字节列。
     */
    class StreamingBuilder(
        sampleRate: Int,
        val fftSize: Int = 512,
        val hop: Int = 256,
        val bins: Int = 96,
        maxColumns: Int = 120_000,
    ) {
        private val safeRate = sampleRate.coerceAtLeast(8000)
        val downsampleFactor: Int = (safeRate / 16000).coerceAtLeast(1)
        val effectiveRate: Float = safeRate.toFloat() / downsampleFactor.toFloat()
        val hopMs: Float = (hop * 1000f) / effectiveRate

        private val window = hannWindow(fftSize)
        private val ring = FloatArray(fftSize)
        private val real = FloatArray(fftSize)
        private val imag = FloatArray(fftSize)
        private var ringFill = 0
        private var ringHead = 0
        private var hopFill = 0
        private var boxSum = 0f
        private var boxCount = 0

        private var capacityCols = 4096
        private var data = ByteArray(capacityCols * bins)
        var columnCount: Int = 0
            private set
        private val capLimit = maxColumns.coerceAtLeast(1024)
        // 对标桌面 audio_renderer_spectrum.cpp log10(mag * scale + 1)
        private val logDenominator = ln(fftSize * 0.35 + 1.0)

        fun pushMonoSample(sample: Float) {
            if (columnCount >= capLimit) return
            boxSum += sample
            boxCount++
            if (boxCount < downsampleFactor) return
            val filtered = boxSum / boxCount
            boxSum = 0f
            boxCount = 0
            pushFilteredSample(filtered)
        }

        private fun pushFilteredSample(s: Float) {
            if (ringFill < fftSize) {
                ring[ringFill++] = s
                if (ringFill == fftSize) {
                    emitWindow()
                    hopFill = 0
                }
            } else {
                ring[ringHead] = s
                ringHead = (ringHead + 1) and (fftSize - 1)
                hopFill++
                if (hopFill >= hop) {
                    emitWindow()
                    hopFill = 0
                }
            }
        }

        private fun emitWindow() {
            if (columnCount >= capLimit) return
            if (columnCount >= capacityCols) {
                val nextCap = (capacityCols * 2).coerceAtMost(capLimit)
                data = data.copyOf(nextCap * bins)
                capacityCols = nextCap
            }
            val mask = fftSize - 1
            for (i in 0 until fftSize) {
                real[i] = ring[(ringHead + i) and mask] * window[i]
                imag[i] = 0f
            }
            Fft.fft(real, imag)
            val baseOffset = columnCount * bins
            val effectiveBins = bins.coerceAtMost(fftSize / 2)
            for (b in 0 until effectiveBins) {
                val mag = sqrt((real[b] * real[b] + imag[b] * imag[b]).toDouble())
                val norm = (ln(mag * 6.0 + 1.0) / logDenominator).coerceIn(0.0, 1.0)
                data[baseOffset + b] = (norm * 255.0).toInt().coerceIn(0, 255).toByte()
            }
            columnCount++
        }

        fun finish(): PackedSpectrogram {
            if (ringFill in 1 until fftSize && columnCount < capLimit) {
                while (ringFill < fftSize) ring[ringFill++] = 0f
                emitWindow()
            }
            return PackedSpectrogram(
                columns = columnCount,
                bins = bins,
                hopMs = hopMs,
                magnitudes = data.copyOf(columnCount * bins),
            )
        }
    }
}
