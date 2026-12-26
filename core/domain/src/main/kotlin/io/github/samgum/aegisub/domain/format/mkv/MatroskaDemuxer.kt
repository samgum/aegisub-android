package io.github.samgum.aegisub.domain.format.mkv

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.Inflater

/**
 * Matroska（MKV / WebM）字幕轨与附件抽取。
 *
 * 只解析 EBML 结构，不解码音视频：顺序读取 Segment，跳过 Cluster 里的视频 / 音频块，按轨道号收集字幕块。
 * - 字幕轨：`S_TEXT/UTF8`（SRT）、`S_TEXT/ASS` / `S_TEXT/SSA`、`S_TEXT/WEBVTT`；携带完整 `CodecPrivate`（ASS `[Script Info]` + `[V4+ Styles]`）。
 * - 内容编码：`ContentEncodings > ContentEncoding > ContentCompression` 支持 `CompAlgo = 0`（zlib 解压，单帧 16 MiB 防炸弹上限）
 *   与 `CompAlgo = 3`（Header Stripping 头部补回），同时覆盖帧负载（Scope bit 1）与 `CodecPrivate`（Scope bit 2）。
 * - 附件：`Attachments > AttachedFile`（字体 / 图片），原样返回字节。
 * - 块拼接：无拼接 / Xiph / 固定尺寸 / EBML；`BlockDuration`；`TimestampScale`。
 *
 * 纯 Kotlin，无 Android 依赖，可 JVM 单测。
 *
 * @author 伤感咩吖
 */
object MatroskaDemuxer {

    /** 单帧解压最大字节上限（16 MiB，防止畸形 zlib 压缩炸弹耗尽内存）。 */
    const val MAX_DECOMPRESSED_FRAME_BYTES = 16 * 1024 * 1024

    /** 字幕轨信息。 */
    data class SubtitleTrack(
        val trackNumber: Int,
        val name: String,
        val language: String,
        val codecId: String,
        val isDefault: Boolean,
        val isForced: Boolean,
        val codecPrivate: ByteArray = ByteArray(0),
    ) {
        /** 是否可以转换为文本字幕。 */
        val isText: Boolean get() = codecId in TEXT_CODECS
    }

    /** 文件附件（字体 / 图片）。 */
    data class Attachment(val fileName: String, val mimeType: String, val data: ByteArray)

    /** 一个字幕块。[raw] 是该编码的原始负载：ASS 为 `ReadOrder,Layer,Style,Name,MarginL,MarginR,MarginV,Effect,Text`，SRT 为多行文本。 */
    data class Cue(val timeMs: Long, val durationMs: Long, val raw: String)

    /** 扫描结果：字幕轨列表 + 附件 + 时长。 */
    data class Info(
        val subtitleTracks: List<SubtitleTrack>,
        val attachments: List<Attachment>,
        val durationMs: Long,
    )

    private data class TrackCompression(
        val order: Int,
        val scope: Int,
        val algo: Int,
        val settings: ByteArray,
    )

    private val TEXT_CODECS = setOf("S_TEXT/UTF8", "S_TEXT/ASS", "S_TEXT/SSA", "S_TEXT/WEBVTT", "S_TEXT/USF", "S_TEXT/ASCII")

    // EBML 元素 ID（保留前导标记位）
    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_INFO = 0x1549A966L
    private const val ID_TIMESTAMP_SCALE = 0x2AD7B1L
    private const val ID_DURATION = 0x4489L
    private const val ID_TRACKS = 0x1654AE6BL
    private const val ID_TRACK_ENTRY = 0xAEL
    private const val ID_TRACK_NUMBER = 0xD7L
    private const val ID_TRACK_TYPE = 0x83L
    private const val ID_FLAG_DEFAULT = 0x88L
    private const val ID_FLAG_FORCED = 0x55AAL
    private const val ID_NAME = 0x536EL
    private const val ID_LANGUAGE = 0x22B59CL
    private const val ID_LANGUAGE_IETF = 0x22B59DL
    private const val ID_CODEC_ID = 0x86L
    private const val ID_CODEC_PRIVATE = 0x63A2L
    private const val ID_CONTENT_ENCODINGS = 0x6D80L
    private const val ID_CONTENT_ENCODING = 0x6240L
    private const val ID_CONTENT_ENCODING_ORDER = 0x5031L
    private const val ID_CONTENT_ENCODING_SCOPE = 0x5032L
    private const val ID_CONTENT_ENCODING_TYPE = 0x5033L
    private const val ID_CONTENT_COMPRESSION = 0x5034L
    private const val ID_CONTENT_COMP_ALGO = 0x4254L
    private const val ID_CONTENT_COMP_SETTINGS = 0x4255L
    private const val ID_CUES = 0x1C53BB6BL
    private const val ID_ATTACHMENTS = 0x1941A469L
    private const val ID_ATTACHED_FILE = 0x61A7L
    private const val ID_FILE_NAME = 0x466EL
    private const val ID_FILE_MIME = 0x4660L
    private const val ID_FILE_DATA = 0x465CL
    private const val ID_CHAPTERS = 0x1043A770L
    private const val ID_TAGS = 0x1254C367L
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_TIMESTAMP = 0xE7L
    private const val ID_SIMPLE_BLOCK = 0xA3L
    private const val ID_BLOCK_GROUP = 0xA0L
    private const val ID_BLOCK = 0xA1L
    private const val ID_BLOCK_DURATION = 0x9BL
    private const val TRACK_TYPE_SUBTITLE = 0x11L
    private const val DEFAULT_LAST_CUE_MS = 2_000L

    private val SEGMENT_SIBLING_IDS = setOf(
        ID_EBML, ID_SEGMENT, ID_SEEK_HEAD, ID_INFO, ID_TRACKS,
        ID_CUES, ID_ATTACHMENTS, ID_CHAPTERS, ID_TAGS, ID_CLUSTER,
    )

    /** 顺序读取器：EBML 变长整数 + 跳过。 */
    private class Reader(private val input: InputStream) {
        var position: Long = 0
            private set

        fun readByte(): Int {
            val b = input.read()
            if (b < 0) throw EOFException()
            position++
            return b
        }

        fun readBytes(n: Int): ByteArray {
            val out = ByteArray(n)
            var off = 0
            while (off < n) {
                val r = input.read(out, off, n - off)
                if (r < 0) throw EOFException()
                off += r
            }
            position += n
            return out
        }

        private val skipBuf = ByteArray(8192)

        fun skip(n: Long) {
            var remaining = n
            while (remaining > 0) {
                val skipped = input.skip(remaining)
                if (skipped > 0) {
                    remaining -= skipped
                    position += skipped
                } else {
                    val r = input.read(skipBuf, 0, minOf(remaining, skipBuf.size.toLong()).toInt())
                    if (r < 0) throw EOFException()
                    remaining -= r
                    position += r
                }
            }
        }

        /** 首字节前导零个数 → vint 总长度（1..8；全 0 返回 9）。 */
        fun vintLengthOf(first: Int): Int {
            var len = 1
            var mask = 0x80
            while (mask != 0 && (first and mask) == 0) { len++; mask = mask shr 1 }
            return if (mask == 0) 9 else len
        }

        /** EBML ID：1~4 字节，返回值保留标记位。 */
        fun readId(): Long {
            val first = readByte()
            val len = vintLengthOf(first)
            require(len in 1..4) { "Invalid EBML id length $len at $position" }
            var id = first.toLong()
            for (i in 1 until len) id = (id shl 8) or readByte().toLong()
            return id
        }

        /** EBML size：标记位不计入值；全 1 表示未知长度，返回 -1。 */
        fun readSize(): Long {
            val first = readByte()
            val len = vintLengthOf(first)
            require(len in 1..8) { "Invalid EBML size length $len at $position" }
            val keep = (1 shl (8 - len)) - 1
            var value = (first and keep).toLong()
            var allOnes = value == keep.toLong()
            for (i in 1 until len) {
                val b = readByte()
                value = (value shl 8) or b.toLong()
                if (b != 0xFF) allOnes = false
            }
            return if (allOnes) -1L else value
        }

        fun readUint(n: Int): Long {
            var v = 0L
            for (i in 0 until n.coerceAtMost(8)) v = (v shl 8) or readByte().toLong()
            if (n > 8) skip((n - 8).toLong())
            return v
        }

        fun readFloat(n: Int): Double = when (n) {
            4 -> ByteBuffer.wrap(readBytes(4)).float.toDouble()
            8 -> ByteBuffer.wrap(readBytes(8)).double
            else -> { skip(n.toLong()); 0.0 }
        }

        fun readString(n: Int): String = String(readBytes(n), Charsets.UTF_8).trimEnd('\u0000')
    }

    private class Element(val id: Long, val size: Long, val start: Long) {
        val end: Long get() = if (size < 0) Long.MAX_VALUE else start + size
        fun skipPayload(r: Reader) { if (size > 0) r.skip(size) }
    }

    private fun Reader.nextElement(): Element? = try {
        val id = readId()
        val size = readSize()
        Element(id, size, position)
    } catch (e: EOFException) { null }

    private class State {
        var timestampScale = 1_000_000L
        var durationMs = 0L
        val tracks = mutableListOf<SubtitleTrack>()
        val trackCompressions = HashMap<Int, List<TrackCompression>>()
        val attachments = mutableListOf<Attachment>()
        fun toMs(ticks: Long): Long = ticks * timestampScale / 1_000_000L
    }

    private class ParsedBlock(val track: Int, val timeMs: Long, val text: String)

    /** `BlockDuration`：按 Matroska 规范，单位始终为 `TimestampScale` ticks。 */
    private class BlockDuration(private val raw: Long, private val scale: Long) {
        val millis: Long get() = raw * scale / 1_000_000L
    }

    /** 扫描 Tracks / Attachments / Info（遇到第一个 Cluster 即停止，不读取字幕块）。 */
    fun readInfo(input: InputStream): Info {
        val r = Reader(input)
        val st = State()
        walkFile(r, st) { segment -> scanSegment(r, segment, st, null) { _, _ -> } }
        return Info(st.tracks.toList(), st.attachments.toList(), st.durationMs)
    }

    /**
     * 读取指定字幕轨的全部块，按时间排序。
     * 每块的结束时间：`BlockDuration`（若有）→ 下一块开始时间 → 文件结尾；最后一块没有后续时默认 2 秒。
     */
    fun extractTrack(input: InputStream, trackNumber: Int): List<Cue> {
        val r = Reader(input)
        val st = State()
        val blocks = ArrayList<Pair<ParsedBlock, BlockDuration?>>()
        walkFile(r, st) { segment ->
            scanSegment(r, segment, st, trackNumber) { block, duration -> blocks += block to duration }
        }
        val sorted = blocks.sortedBy { it.first.timeMs }
        return sorted.mapIndexed { i, (b, explicit) ->
            val start = b.timeMs
            val nextStart = sorted.getOrNull(i + 1)?.first?.timeMs
            val limit = nextStart ?: st.durationMs.takeIf { it > start }
            val duration = explicit?.millis?.takeIf { it > 0 }
                ?: limit?.let { it - start }
                ?: DEFAULT_LAST_CUE_MS
            Cue(start, duration.coerceAtLeast(1L), b.text)
        }
    }

    private inline fun walkFile(r: Reader, st: State, onSegment: (Element) -> Unit) {
        var headerSeen = false
        while (true) {
            val el = r.nextElement() ?: break
            when (el.id) {
                ID_EBML -> { el.skipPayload(r); headerSeen = true }
                ID_SEGMENT -> {
                    require(headerSeen) { "Not a Matroska/WebM file (missing EBML header)" }
                    onSegment(el)
                    return
                }
                else -> el.skipPayload(r)
            }
        }
    }

    private fun scanSegment(r: Reader, segment: Element, st: State, trackFilter: Int?, onBlock: (ParsedBlock, BlockDuration?) -> Unit) {
        var pending: Element? = null
        while (pending != null || r.position < segment.end) {
            val el = pending ?: r.nextElement() ?: break
            pending = null
            when (el.id) {
                ID_INFO -> readInfoElement(r, el, st)
                ID_TRACKS -> readTracks(r, el, st)
                ID_ATTACHMENTS -> readAttachments(r, el, st)
                ID_CLUSTER -> if (trackFilter != null) pending = readCluster(r, el, st, trackFilter, onBlock) else return
                else -> el.skipPayload(r)
            }
        }
    }

    private fun readInfoElement(r: Reader, el: Element, st: State) {
        while (r.position < el.end) {
            val c = r.nextElement() ?: break
            when (c.id) {
                ID_TIMESTAMP_SCALE -> st.timestampScale = r.readUint(c.size.toInt()).takeIf { it > 0 } ?: 1_000_000L
                ID_DURATION -> st.durationMs = (r.readFloat(c.size.toInt()) * st.timestampScale / 1_000_000.0).toLong()
                else -> c.skipPayload(r)
            }
        }
    }

    private fun readContentEncodings(r: Reader, el: Element): List<TrackCompression> {
        val encodings = mutableListOf<TrackCompression>()
        while (r.position < el.end) {
            val ce = r.nextElement() ?: break
            if (ce.id != ID_CONTENT_ENCODING) {
                ce.skipPayload(r)
                continue
            }
            var order = 0
            var scope = 1
            var encType = 0
            var compAlgo = 0
            var compSettings = ByteArray(0)
            var hasComp = false
            while (r.position < ce.end) {
                val sub = r.nextElement() ?: break
                when (sub.id) {
                    ID_CONTENT_ENCODING_ORDER -> order = r.readUint(sub.size.toInt()).toInt()
                    ID_CONTENT_ENCODING_SCOPE -> scope = r.readUint(sub.size.toInt()).toInt()
                    ID_CONTENT_ENCODING_TYPE -> encType = r.readUint(sub.size.toInt()).toInt()
                    ID_CONTENT_COMPRESSION -> {
                        hasComp = true
                        while (r.position < sub.end) {
                            val cc = r.nextElement() ?: break
                            when (cc.id) {
                                ID_CONTENT_COMP_ALGO -> compAlgo = r.readUint(cc.size.toInt()).toInt()
                                ID_CONTENT_COMP_SETTINGS -> {
                                    compSettings = if (cc.size in 1..MAX_DECOMPRESSED_FRAME_BYTES.toLong()) {
                                        r.readBytes(cc.size.toInt())
                                    } else {
                                        cc.skipPayload(r)
                                        ByteArray(0)
                                    }
                                }
                                else -> cc.skipPayload(r)
                            }
                        }
                    }
                    else -> sub.skipPayload(r)
                }
            }
            if (encType == 0 && hasComp) {
                encodings += TrackCompression(order, scope, compAlgo, compSettings)
            }
        }
        return encodings.sortedBy { it.order }
    }

    private fun decodeCompressedBytes(raw: ByteArray, encodings: List<TrackCompression>, requiredScopeBit: Int): ByteArray {
        if (encodings.isEmpty()) return raw
        var cur = raw
        for (enc in encodings) {
            if ((enc.scope and requiredScopeBit) == 0) continue
            cur = when (enc.algo) {
                0 -> inflateZlibWithCap(cur, MAX_DECOMPRESSED_FRAME_BYTES)
                3 -> {
                    if (enc.settings.isEmpty()) cur
                    else {
                        val total = enc.settings.size.toLong() + cur.size.toLong()
                        require(total <= MAX_DECOMPRESSED_FRAME_BYTES.toLong()) {
                            "Matroska header-stripped frame exceeds 16 MiB cap ($total bytes)"
                        }
                        val combined = ByteArray(total.toInt())
                        System.arraycopy(enc.settings, 0, combined, 0, enc.settings.size)
                        System.arraycopy(cur, 0, combined, enc.settings.size, cur.size)
                        combined
                    }
                }
                else -> cur
            }
        }
        return cur
    }

    private fun inflateZlibWithCap(compressed: ByteArray, maxBytes: Int): ByteArray {
        if (compressed.isEmpty()) return compressed
        val inflater = Inflater()
        return try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream(minOf(maxBytes, maxOf(256, compressed.size * 4)))
            val buf = ByteArray(8192)
            var total = 0
            var guardSteps = 0
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    total += n
                    require(total <= maxBytes) {
                        "Matroska zlib-compressed frame exceeds ${maxBytes / (1024 * 1024)} MiB safety cap"
                    }
                    out.write(buf, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary() || ++guardSteps > 16) {
                    break
                }
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun readTracks(r: Reader, el: Element, st: State) {
        while (r.position < el.end) {
            val c = r.nextElement() ?: break
            if (c.id != ID_TRACK_ENTRY) { c.skipPayload(r); continue }
            var number = 0
            var type = 0L
            var name = ""
            var lang = ""
            var codec = ""
            var isDefault = false
            var isForced = false
            var codecPrivate = ByteArray(0)
            var encodings: List<TrackCompression> = emptyList()
            while (r.position < c.end) {
                val t = r.nextElement() ?: break
                when (t.id) {
                    ID_TRACK_NUMBER -> number = r.readUint(t.size.toInt()).toInt()
                    ID_TRACK_TYPE -> type = r.readUint(t.size.toInt())
                    ID_FLAG_DEFAULT -> isDefault = r.readUint(t.size.toInt()) != 0L
                    ID_FLAG_FORCED -> isForced = r.readUint(t.size.toInt()) != 0L
                    ID_NAME -> name = r.readString(t.size.toInt())
                    ID_LANGUAGE_IETF, ID_LANGUAGE -> lang = r.readString(t.size.toInt())
                    ID_CODEC_ID -> codec = r.readString(t.size.toInt())
                    ID_CODEC_PRIVATE -> {
                        codecPrivate = if (t.size in 1..MAX_DECOMPRESSED_FRAME_BYTES.toLong()) {
                            r.readBytes(t.size.toInt())
                        } else {
                            t.skipPayload(r)
                            ByteArray(0)
                        }
                    }
                    ID_CONTENT_ENCODINGS -> encodings = readContentEncodings(r, t)
                    else -> t.skipPayload(r)
                }
            }
            if (type == TRACK_TYPE_SUBTITLE) {
                if (encodings.isNotEmpty()) {
                    st.trackCompressions[number] = encodings
                    if (codecPrivate.isNotEmpty()) {
                        codecPrivate = decodeCompressedBytes(codecPrivate, encodings, requiredScopeBit = 2)
                    }
                }
                st.tracks += SubtitleTrack(
                    trackNumber = number,
                    name = name,
                    language = lang.ifBlank { "eng" },
                    codecId = codec,
                    isDefault = isDefault,
                    isForced = isForced,
                    codecPrivate = codecPrivate,
                )
            }
        }
    }

    private fun readAttachments(r: Reader, el: Element, st: State) {
        while (r.position < el.end) {
            val c = r.nextElement() ?: break
            if (c.id != ID_ATTACHED_FILE) { c.skipPayload(r); continue }
            var fileName = ""; var mime = ""; var data = ByteArray(0)
            while (r.position < c.end) {
                val t = r.nextElement() ?: break
                when (t.id) {
                    ID_FILE_NAME -> fileName = r.readString(t.size.toInt())
                    ID_FILE_MIME -> mime = r.readString(t.size.toInt())
                    ID_FILE_DATA -> data = r.readBytes(t.size.toInt())
                    else -> t.skipPayload(r)
                }
            }
            if (fileName.isNotBlank() && data.isNotEmpty()) st.attachments += Attachment(fileName, mime, data)
        }
    }

    /**
     * 读取单个 Cluster；若该 Cluster 为未知长度（`el.size < 0`）并撞见下一个 Segment 级兄弟元素
     * （如相邻 `Cluster` / `Cues` / `Tags`），返回该未消费的元素头供 [scanSegment] 继续处理。
     */
    private fun readCluster(r: Reader, el: Element, st: State, trackFilter: Int, onBlock: (ParsedBlock, BlockDuration?) -> Unit): Element? {
        var clusterTimeMs = 0L
        while (r.position < el.end) {
            val c = r.nextElement() ?: break
            if (c.id in SEGMENT_SIBLING_IDS) return c
            when (c.id) {
                ID_TIMESTAMP -> clusterTimeMs = st.toMs(r.readUint(c.size.toInt()))
                ID_SIMPLE_BLOCK -> readFilteredBlock(r, c, clusterTimeMs, st, trackFilter)?.let { onBlock(it, null) }
                ID_BLOCK_GROUP -> readBlockGroup(r, c, clusterTimeMs, st, trackFilter, onBlock)
                else -> c.skipPayload(r)
            }
        }
        return null
    }

    private fun readBlockGroup(r: Reader, el: Element, clusterTimeMs: Long, st: State, trackFilter: Int, onBlock: (ParsedBlock, BlockDuration?) -> Unit) {
        var block: ParsedBlock? = null
        var durationMs: BlockDuration? = null
        while (r.position < el.end) {
            val c = r.nextElement() ?: break
            when (c.id) {
                ID_BLOCK -> block = readFilteredBlock(r, c, clusterTimeMs, st, trackFilter)
                ID_BLOCK_DURATION -> durationMs = BlockDuration(r.readUint(c.size.toInt()), st.timestampScale)
                else -> c.skipPayload(r)
            }
        }
        block?.let { onBlock(it, durationMs) }
    }

    /** 先受控读取 VINT 轨道号（绝不越过 `c.end`），非目标轨道直接 skip，仅在命中 [trackFilter] 时读取剩余负载。 */
    private fun readFilteredBlock(
        r: Reader,
        c: Element,
        clusterTimeMs: Long,
        st: State,
        trackFilter: Int,
    ): ParsedBlock? {
        if (c.size < 4) {
            c.skipPayload(r)
            return null
        }
        val first = r.readByte()
        val vintLen = r.vintLengthOf(first)
        if (vintLen !in 1..8 || vintLen + 3 > c.size) {
            val rem = c.end - r.position
            if (rem > 0) r.skip(rem)
            return null
        }
        val keep = (1 shl (8 - vintLen)) - 1
        var track = (first and keep).toLong()
        for (i in 1 until vintLen) track = (track shl 8) or r.readByte().toLong()
        val remaining = c.size - vintLen
        if (track.toInt() != trackFilter || remaining > Int.MAX_VALUE) {
            if (remaining > 0) r.skip(remaining)
            return null
        }
        return parseBlockRemainder(track.toInt(), r.readBytes(remaining.toInt()), clusterTimeMs, st)
    }

    private fun parseBlockRemainder(
        track: Int,
        payload: ByteArray,
        clusterTimeMs: Long,
        st: State,
        offset: Int = 0,
    ): ParsedBlock? {
        if (offset + 3 > payload.size) return null
        val relTime = (((payload[offset].toInt() and 0xFF) shl 8) or (payload[offset + 1].toInt() and 0xFF)).toShort().toInt()
        val flags = payload[offset + 2].toInt() and 0xFF
        val rawFrames = splitFrames(payload, offset + 3, (flags shr 1) and 0x03)
        val encodings = st.trackCompressions[track].orEmpty()
        val decodedFrames = if (encodings.isEmpty()) {
            rawFrames
        } else {
            rawFrames.map { decodeCompressedBytes(it, encodings, requiredScopeBit = 1) }
        }
        val text = decodedFrames.joinToString("\n") { String(it, Charsets.UTF_8) }.trimEnd('\r', '\n')
        return ParsedBlock(track, (clusterTimeMs + st.toMs(relTime.toLong())).coerceAtLeast(0L), text)
    }

    /** 按 lacing 方式把剩余负载切成帧。 */
    private fun splitFrames(payload: ByteArray, start: Int, lace: Int): List<ByteArray> {
        var p = start
        if (lace == 0 || p >= payload.size) return listOf(payload.copyOfRange(p, payload.size))
        val count = (payload[p++].toInt() and 0xFF) + 1
        if (count <= 0 || count > 4096) return listOf(payload.copyOfRange(p, payload.size))
        val sizes = IntArray(count)
        when (lace) {
            1 -> { // Xiph：前 count-1 帧长度以 0xFF 累加直到 < 0xFF，最后一帧取余下全部
                for (i in 0 until count - 1) {
                    var size = 0
                    while (true) {
                        if (p >= payload.size) return listOf(payload.copyOfRange(start, payload.size))
                        val b = payload[p++].toInt() and 0xFF
                        size += b
                        if (b < 0xFF) break
                    }
                    sizes[i] = size
                }
            }
            2 -> { // 固定尺寸
                val each = (payload.size - p) / count
                for (i in 0 until count) sizes[i] = each
            }
            3 -> { // EBML：前 count-1 帧中首帧为标准 vint，后续为带偏置的相对差值
                if (count > 1) {
                    if (p >= payload.size) return listOf(payload.copyOfRange(start, payload.size))
                    val f = payload[p].toInt() and 0xFF
                    var flen = 1
                    var m = 0x80
                    while (m != 0 && (f and m) == 0) { flen++; m = m shr 1 }
                    if (m == 0 || flen > 8 || p + flen > payload.size) return listOf(payload.copyOfRange(start, payload.size))
                    var v = (f and (m - 1)).toLong()
                    p++
                    for (i in 1 until flen) v = (v shl 8) or (payload[p++].toInt() and 0xFF).toLong()
                    sizes[0] = v.toInt()
                    for (i in 1 until count - 1) {
                        if (p >= payload.size) return listOf(payload.copyOfRange(start, payload.size))
                        val g = payload[p].toInt() and 0xFF
                        var dlen = 1
                        var dm = 0x80
                        while (dm != 0 && (g and dm) == 0) { dlen++; dm = dm shr 1 }
                        if (dm == 0 || dlen > 8 || p + dlen > payload.size) return listOf(payload.copyOfRange(start, payload.size))
                        var raw = (g and (dm - 1)).toLong()
                        p++
                        for (k in 1 until dlen) raw = (raw shl 8) or (payload[p++].toInt() and 0xFF).toLong()
                        sizes[i] = (sizes[i - 1] + raw - (1L shl (7 * dlen - 1)) + 1).toInt()
                    }
                }
            }
        }
        val out = ArrayList<ByteArray>(count)
        for (i in 0 until count) {
            if (i == count - 1) { out += payload.copyOfRange(p, payload.size); break }
            val size = sizes[i].coerceIn(0, payload.size - p)
            out += payload.copyOfRange(p, p + size)
            p += size
        }
        return out
    }
}
