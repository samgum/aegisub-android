package io.github.samgum.aegisub.domain.format

import io.github.samgum.aegisub.domain.edit.ScriptInfoOps
import io.github.samgum.aegisub.domain.edit.VisualTags
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.DialogueBlock
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * EBU Tech 3264 (`.stl`) 欧洲广播联盟二进制字幕编解码器（复刻桌面 Aegisub `subtitle_format_ebu3264.cpp`）：
 * - 结构：`1024` 字节 GSI（General Subtitle Information）文件头 + 若干个 `128` 字节 TTI（Text and Timing Information）块
 * - 支持 `STL25.01`（25 fps PAL）与 `STL30.01`（29.97 / 30 fps NTSC）时间码
 * - 支持 EBN（Extension Block Number `0x00..0xFE` → `0xFF`）超长字幕多 TTI 块拼接与切分
 * - 支持 `CCT = "00"`（ISO 6937-2 含组合重音符 `0xC1..0xCF`）、`"01".."04"`（ISO-8859-5..8）及 `"FE"`（UTF-8 无损扩展）
 * - 支持控制码 `0x80/0x81`（斜体 `\i1/\i0`）、`0x82/0x83`（下划线 `\u1/\u0`）、`0x8A`（换行 `\N`）、`0x8F`（填充字节）、
 *   `JC` 水平对齐 + `VP` 垂直行号 ⇄ `\an1..9`，以及 `CF` 注释标志 ⇄ `AssEvent.comment`。
 *
 * 二进制首选入口为 [readBytes] 与 [writeBytes]；[SubtitleFormat.read] / [SubtitleFormat.write] 以 ISO-8859-1 单字节透明桥接。
 *
 * @author 伤感咩吖
 */
object Ebu3264Format : SubtitleFormat {
    override val name = "stl"
    override val extensions = listOf(".stl")

    const val GSI_SIZE = 1024
    const val TTI_SIZE = 128
    private const val TF_SIZE = 112

    private val DFC_RE = Regex("""^STL(\d{2})\.\d{2}$""")

    /** 二进制内容嗅探：长度至少 1024 字节且偏移 3..10 为 `STLxx.xx`（如 `STL25.01` / `STL30.01`）。 */
    fun canReadBytes(bytes: ByteArray): Boolean {
        if (bytes.size < GSI_SIZE) return false
        val dfc = String(bytes, 3, 8, Charsets.US_ASCII)
        return DFC_RE.matches(dfc)
    }

    override fun canRead(content: String): Boolean {
        if (content.length < GSI_SIZE) return false
        val dfc = content.substring(3, 11)
        return DFC_RE.matches(dfc)
    }

    override fun read(text: String, options: ReadOptions): AssScript =
        readBytes(text.toByteArray(Charsets.ISO_8859_1), options)

    override fun write(script: AssScript, options: WriteOptions): String =
        String(writeBytes(script, options), Charsets.ISO_8859_1)

    // ISO 6937-2 组合重音前导字节 (0xC1..0xCF) -> Unicode 组合附加符号
    private val ISO6937_COMBINING: Map<Int, Char> = mapOf(
        0xC1 to '\u0300', // Grave `
        0xC2 to '\u0301', // Acute ´
        0xC3 to '\u0302', // Circumflex ^
        0xC4 to '\u0303', // Tilde ~
        0xC5 to '\u0304', // Macron ¯
        0xC6 to '\u0306', // Breve ˘
        0xC7 to '\u0307', // Dot above ˙
        0xC8 to '\u0308', // Diaeresis ¨
        0xCA to '\u030A', // Ring above ˚
        0xCB to '\u0327', // Cedilla ¸
        0xCD to '\u030B', // Double acute ˝
        0xCE to '\u0328', // Ogonek ˛
        0xCF to '\u030C', // Caron ˇ
    )

    private val COMBINING_TO_ISO6937: Map<Char, Int> =
        ISO6937_COMBINING.entries.associate { (k, v) -> v to k }

    private fun charsetForCct(cct: String): Charset? = when (cct) {
        "01" -> runCatching { Charset.forName("ISO-8859-5") }.getOrNull()
        "02" -> runCatching { Charset.forName("ISO-8859-6") }.getOrNull()
        "03" -> runCatching { Charset.forName("ISO-8859-7") }.getOrNull()
        "04" -> runCatching { Charset.forName("ISO-8859-8") }.getOrNull()
        "FE", "FF" -> Charsets.UTF_8
        else -> null // "00" -> ISO 6937-2
    }

    fun readBytes(bytes: ByteArray, options: ReadOptions = ReadOptions()): AssScript {
        require(bytes.size >= GSI_SIZE) { "Invalid EBU STL: file shorter than 1024-byte GSI header (${bytes.size})" }
        val dfc = String(bytes, 3, 8, Charsets.US_ASCII)
        val dfcMatch = DFC_RE.matchEntire(dfc)
            ?: throw IllegalArgumentException("Invalid EBU STL Disk Format Code: '$dfc'")
        val nominalRate = dfcMatch.groupValues[1].toIntOrNull() ?: 25
        val defaultFps = if (nominalRate == 30) 29.97 else nominalRate.toDouble()
        val fps = options.fps?.takeIf { it.isFinite() && it > 0.0 } ?: defaultFps
        val dropFrame = SmpteCodec.isNtscDropFrameFps(fps)

        val cct = String(bytes, 12, 2, Charsets.US_ASCII).uppercase(Locale.US)
        val rawTitle = decodeHeaderField(bytes, 16, 32, cct)

        val events = ArrayList<AssEvent>()
        val pendingTf = ByteArrayOutputStream()
        var blockOffset = GSI_SIZE
        var curStartMs = 0L
        var curEndMs = 0L
        var curVp = 22
        var curJc = 2
        var curComment = false
        var hasStartedSub = false

        while (blockOffset + TTI_SIZE <= bytes.size) {
            val ebn = bytes[blockOffset + 3].toInt() and 0xFF
            if (!hasStartedSub) {
                curStartMs = decodeTtiTimecode(bytes, blockOffset + 5, fps, dropFrame)
                curEndMs = decodeTtiTimecode(bytes, blockOffset + 9, fps, dropFrame)
                curVp = bytes[blockOffset + 13].toInt() and 0xFF
                curJc = bytes[blockOffset + 14].toInt() and 0xFF
                curComment = (bytes[blockOffset + 15].toInt() and 0xFF) != 0
                hasStartedSub = true
            }

            // 读取 112 字节 TF（0x8F 为块内未使用尾部填充）
            val tfStart = blockOffset + 16
            val tfEnd = tfStart + TF_SIZE
            var p = tfStart
            while (p < tfEnd) {
                val b = bytes[p].toInt() and 0xFF
                if (b == 0x8F) break
                pendingTf.write(b)
                p++
            }

            if (ebn == 0xFF) {
                val decodedText = decodeTextField(pendingTf.toByteArray(), cct)
                val an = mapVpJcToAlignment(curVp, curJc)
                val finalText = if (an != 2 && decodedText.isNotEmpty()) {
                    VisualTags.insertTag(decodedText, "\\an$an")
                } else {
                    decodedText
                }
                val id = events.size.toLong()
                events += AssEvent(
                    id = id,
                    row = events.size,
                    comment = curComment,
                    start = SubTime.ofMillis(curStartMs),
                    end = SubTime.ofMillis(curEndMs.coerceAtLeast(curStartMs)),
                    text = finalText,
                )
                pendingTf.reset()
                hasStartedSub = false
            }
            blockOffset += TTI_SIZE
        }

        if (hasStartedSub && pendingTf.size() > 0) {
            val decodedText = decodeTextField(pendingTf.toByteArray(), cct)
            val an = mapVpJcToAlignment(curVp, curJc)
            val finalText = if (an != 2 && decodedText.isNotEmpty()) {
                VisualTags.insertTag(decodedText, "\\an$an")
            } else {
                decodedText
            }
            events += AssEvent(
                id = events.size.toLong(),
                row = events.size,
                comment = curComment,
                start = SubTime.ofMillis(curStartMs),
                end = SubTime.ofMillis(curEndMs.coerceAtLeast(curStartMs)),
                text = finalText,
            )
        }

        val base = AssScript.default()
        val infoList: List<AssInfo> = if (rawTitle.isNotEmpty()) {
            ScriptInfoOps.set(base.info, "Title", rawTitle)
        } else {
            base.info
        }
        return base.copy(info = infoList.toPersistentList()).withEvents(events.toPersistentList())
    }

    private fun decodeHeaderField(bytes: ByteArray, offset: Int, len: Int, cct: String): String {
        val slice = bytes.copyOfRange(offset, offset + len)
        val cs = charsetForCct(cct) ?: Charsets.ISO_8859_1
        return String(slice, cs).trim()
    }

    private fun decodeTtiTimecode(bytes: ByteArray, offset: Int, fps: Double, dropFrame: Boolean): Long {
        val hh = bytes[offset].toInt() and 0xFF
        val mm = bytes[offset + 1].toInt() and 0xFF
        val ss = bytes[offset + 2].toInt() and 0xFF
        val ff = bytes[offset + 3].toInt() and 0xFF
        val sep = if (dropFrame) ';' else ':'
        val tcStr = String.format(Locale.US, "%02d:%02d:%02d%c%02d", hh, mm, ss, sep, ff)
        return SmpteCodec.fromSmpte(tcStr, fps, dropFrame = dropFrame)
    }

    private fun mapVpJcToAlignment(vp: Int, jc: Int): Int {
        val hCol = when (jc) {
            1 -> 0 // left
            3 -> 2 // right
            else -> 1 // center (0 = unchanged, 2 = centered)
        }
        val vRow = when {
            vp in 1..7 -> 2 // top
            vp in 8..15 -> 1 // middle
            else -> 0 // bottom
        }
        return vRow * 3 + hCol + 1
    }

    private fun mapAlignmentToVpJc(an: Int): Pair<Int, Int> {
        val safeAn = if (an in 1..9) an else 2
        val jc = when ((safeAn - 1) % 3) {
            0 -> 1 // left
            2 -> 3 // right
            else -> 2 // center
        }
        val vp = when ((safeAn - 1) / 3) {
            2 -> 2  // top
            1 -> 12 // middle
            else -> 22 // bottom
        }
        return vp to jc
    }

    private fun decodeTextField(tf: ByteArray, cct: String): String {
        val out = StringBuilder()
        var italic = false
        var underline = false
        val textRun = ByteArrayOutputStream()
        val extCharset = charsetForCct(cct)

        fun flushRun() {
            if (textRun.size() == 0) return
            val raw = textRun.toByteArray()
            textRun.reset()
            if (extCharset != null) {
                out.append(String(raw, extCharset))
            } else {
                out.append(decodeIso6937Bytes(raw))
            }
        }

        fun appendTag(tag: String) {
            flushRun()
            if (out.isNotEmpty() && out.last() == '}') {
                val open = out.lastIndexOf('{')
                if (open >= 0 && open + 1 < out.length && out[open + 1] == '\\') {
                    out.setLength(out.length - 1)
                    out.append(tag).append('}')
                    return
                }
            }
            out.append('{').append(tag).append('}')
        }

        var i = 0
        while (i < tf.size) {
            val b = tf[i].toInt() and 0xFF
            val isControlCode = if (cct == "FE" || cct == "FF") {
                // UTF-8 扩展模式下，0x80..0xBF 若紧跟在 UTF-8 多字节前导字节之后则属于字符续字节，独立出现才是控制码
                // 为彻底消除与 UTF-8 续字节冲突，writeBytes 在 UTF-8 模式下仅在 flushRun 边界外写入控制码；
                // 读取时若当前 textRun 中存在未完结的 UTF-8 多字节序列，则优先归入 UTF-8 字符。
                !hasIncompleteUtf8Sequence(textRun.toByteArray()) &&
                    (b == 0x80 || b == 0x81 || b == 0x82 || b == 0x83 || b == 0x84 || b == 0x85 || b == 0x8A)
            } else {
                b in 0x80..0x9F || b in 0x00..0x1F
            }

            if (isControlCode) {
                when (b) {
                    0x80 -> if (!italic) { appendTag("\\i1"); italic = true }
                    0x81 -> if (italic) { appendTag("\\i0"); italic = false }
                    0x82 -> if (!underline) { appendTag("\\u1"); underline = true }
                    0x83 -> if (underline) { appendTag("\\u0"); underline = false }
                    0x8A -> { flushRun(); out.append("\\N") }
                    else -> flushRun() // 其余 teletext / boxing 控制码安全忽略
                }
            } else {
                textRun.write(b)
            }
            i++
        }
        flushRun()
        return out.toString()
    }

    private fun hasIncompleteUtf8Sequence(buf: ByteArray): Boolean {
        if (buf.isEmpty()) return false
        var contCount = 0
        var idx = buf.lastIndex
        while (idx >= 0 && (buf[idx].toInt() and 0xC0) == 0x80) {
            contCount++
            idx--
        }
        if (idx < 0) return false
        val lead = buf[idx].toInt() and 0xFF
        val expectedFollowers = when {
            lead < 0x80 -> 0
            lead in 0xC2..0xDF -> 1
            lead in 0xE0..0xEF -> 2
            lead in 0xF0..0xF4 -> 3
            else -> 0
        }
        return contCount < expectedFollowers
    }

    private fun decodeIso6937Bytes(raw: ByteArray): String = buildString(raw.size) {
        var i = 0
        while (i < raw.size) {
            val b = raw[i].toInt() and 0xFF
            val comb = ISO6937_COMBINING[b]
            if (comb != null && i + 1 < raw.size) {
                val baseChar = (raw[i + 1].toInt() and 0xFF).toChar()
                val composed = Normalizer.normalize("$baseChar$comb", Normalizer.Form.NFC)
                append(composed)
                i += 2
                continue
            }
            val ch = when (b) {
                0xA0 -> '\u00A0'
                0xA4 -> '$'
                0xA9 -> '\u2018'
                0xAA -> '\u201C'
                0xAB -> '\u00AB'
                0xB9 -> '\u2019'
                0xBA -> '\u201D'
                0xBB -> '\u00BB'
                0xE1 -> '\u00C6'
                0xE9 -> '\u00D8'
                0xEA -> '\u0152'
                0xF1 -> '\u00E6'
                0xF9 -> '\u00F8'
                0xFA -> '\u0153'
                0xFB -> '\u00DF'
                else -> b.toChar()
            }
            append(ch)
            i++
        }
    }

    private fun canEncodeAllIso6937(script: AssScript): Boolean {
        for (ev in script.events) {
            val plain = ev.strippedText.replace("\\N", "").replace("\\n", "").replace("\\h", " ")
            for (ch in plain) {
                if (ch.code in 0x20..0x7E) continue
                val nfd = Normalizer.normalize(ch.toString(), Normalizer.Form.NFD)
                if (nfd.length == 2 && nfd[0].code in 0x20..0x7E && nfd[1] in COMBINING_TO_ISO6937) continue
                if (ch in setOf('\u00A0', '\u00AB', '\u00BB', '\u00C6', '\u00D8', '\u0152', '\u00E6', '\u00F8', '\u0153', '\u00DF')) continue
                return false
            }
        }
        return true
    }

    private fun encodeIso6937Text(plain: String, out: ByteArrayOutputStream) {
        for (ch in plain) {
            if (ch.code in 0x20..0x7E) {
                out.write(ch.code)
                continue
            }
            when (ch) {
                '\u00A0' -> { out.write(0xA0); continue }
                '\u00AB' -> { out.write(0xAB); continue }
                '\u00BB' -> { out.write(0xBB); continue }
                '\u00C6' -> { out.write(0xE1); continue }
                '\u00D8' -> { out.write(0xE9); continue }
                '\u0152' -> { out.write(0xEA); continue }
                '\u00E6' -> { out.write(0xF1); continue }
                '\u00F8' -> { out.write(0xF9); continue }
                '\u0153' -> { out.write(0xFA); continue }
                '\u00DF' -> { out.write(0xFB); continue }
            }
            val nfd = Normalizer.normalize(ch.toString(), Normalizer.Form.NFD)
            if (nfd.length == 2 && nfd[0].code in 0x20..0x7E) {
                val accentByte = COMBINING_TO_ISO6937[nfd[1]]
                if (accentByte != null) {
                    out.write(accentByte)
                    out.write(nfd[0].code)
                    continue
                }
            }
            out.write('?'.code)
        }
    }

    private fun encodeEventToTfBytes(event: AssEvent, useUtf8: Boolean, stripTags: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        var curI = false
        var curU = false
        var wantI = false
        var wantU = false

        fun emitPlainChunk(chunk: String) {
            if (chunk.isEmpty()) return
            if (!stripTags) {
                if (curI && !wantI) { out.write(0x81); curI = false }
                if (curU && !wantU) { out.write(0x83); curU = false }
                if (!curI && wantI) { out.write(0x80); curI = true }
                if (!curU && wantU) { out.write(0x82); curU = true }
            }
            val lines = chunk.replace("\r\n", "\n").replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ").split('\n')
            for ((idx, ln) in lines.withIndex()) {
                if (idx > 0) out.write(0x8A)
                if (ln.isNotEmpty()) {
                    if (useUtf8) out.write(ln.toByteArray(Charsets.UTF_8))
                    else encodeIso6937Text(ln, out)
                }
            }
        }

        if (stripTags) {
            emitPlainChunk(event.strippedText)
            return out.toByteArray()
        }

        for (block in DialogueBlock.parse(event.text)) {
            when (block) {
                is DialogueBlock.Plain -> emitPlainChunk(block.text)
                is DialogueBlock.Override -> for (tag in block.tags) {
                    val v = tag.rawValue.trim()
                    when (tag.name.lowercase(Locale.ROOT)) {
                        "r" -> { wantI = false; wantU = false }
                        "i" -> wantI = v == "1" || (v.toIntOrNull() ?: 0) > 0
                        "u" -> wantU = v == "1" || (v.toIntOrNull() ?: 0) > 0
                    }
                }
                else -> Unit
            }
        }
        if (curU) out.write(0x83)
        if (curI) out.write(0x81)
        return out.toByteArray()
    }

    private fun encodeTimecodeBytes(ms: Long, fps: Double, dropFrame: Boolean): ByteArray {
        val sep = if (dropFrame) ';' else ':'
        val tc = SmpteCodec.toSmpte(ms, fps, sep, dropFrame)
        val p = tc.split(':', ';')
        return byteArrayOf(
            (p.getOrNull(0)?.toIntOrNull() ?: 0).coerceIn(0, 99).toByte(),
            (p.getOrNull(1)?.toIntOrNull() ?: 0).coerceIn(0, 59).toByte(),
            (p.getOrNull(2)?.toIntOrNull() ?: 0).coerceIn(0, 59).toByte(),
            (p.getOrNull(3)?.toIntOrNull() ?: 0).coerceIn(0, 59).toByte(),
        )
    }

    fun writeBytes(script: AssScript, options: WriteOptions = WriteOptions()): ByteArray {
        val fps = options.fps?.takeIf { it.isFinite() && it > 0.0 } ?: 25.0
        val is30 = abs(fps - 29.97) < 0.1 || abs(fps - 30.0) < 0.1
        val dropFrame = SmpteCodec.isNtscDropFrameFps(fps)
        val dfc = if (is30) "STL30.01" else "STL25.01"
        val useUtf8 = !canEncodeAllIso6937(script)
        val cct = if (useUtf8) "FE" else "00"
        val styleMap = script.styles.associateBy { it.name }

        val ttiBlocks = ArrayList<ByteArray>(script.events.size)
        var subtitleNumber = 0
        for (ev in script.events) {
            subtitleNumber++
            val sn = subtitleNumber.coerceIn(0, 65535)
            val an = VisualTags.getAlignment(ev.text) ?: styleMap[ev.style]?.alignment ?: 2
            val (vp, jc) = mapAlignmentToVpJc(an)
            val tci = encodeTimecodeBytes(ev.start.millis, fps, dropFrame)
            val tco = encodeTimecodeBytes(ev.end.millis, fps, dropFrame)
            val tfPayload = encodeEventToTfBytes(ev, useUtf8 = useUtf8, stripTags = options.stripTags)

            // 每 112 字节切一个 TTI 块；最后一块 EBN = 0xFF，前序块 EBN = 0x00..0xFE
            val totalChunks = if (tfPayload.isEmpty()) 1 else ((tfPayload.size + TF_SIZE - 1) / TF_SIZE).coerceAtMost(255)
            for (chunkIdx in 0 until totalChunks) {
                val block = ByteArray(TTI_SIZE)
                block[0] = 0x00 // SGN
                block[1] = (sn and 0xFF).toByte() // SN little-endian low
                block[2] = ((sn ushr 8) and 0xFF).toByte() // SN little-endian high
                block[3] = (if (chunkIdx == totalChunks - 1) 0xFF else chunkIdx).toByte() // EBN
                block[4] = 0x00 // CS
                System.arraycopy(tci, 0, block, 5, 4)
                System.arraycopy(tco, 0, block, 9, 4)
                block[13] = vp.toByte() // VP
                block[14] = jc.toByte() // JC
                block[15] = (if (ev.comment) 0x01 else 0x00).toByte() // CF

                block.fill(0x8F.toByte(), 16, TTI_SIZE)
                if (tfPayload.isNotEmpty()) {
                    val srcStart = chunkIdx * TF_SIZE
                    val copyLen = minOf(TF_SIZE, tfPayload.size - srcStart)
                    if (copyLen > 0) {
                        System.arraycopy(tfPayload, srcStart, block, 16, copyLen)
                    }
                }
                ttiBlocks += block
            }
        }

        // 构建 1024 字节 GSI 文件头（默认全空格 0x20 填充）
        val gsi = ByteArray(GSI_SIZE) { 0x20 }
        fun putAscii(offset: Int, len: Int, value: String) {
            val bytes = value.toByteArray(Charsets.US_ASCII)
            val n = minOf(len, bytes.size)
            System.arraycopy(bytes, 0, gsi, offset, n)
        }
        fun putHeaderText(offset: Int, len: Int, value: String) {
            val cs = if (useUtf8) Charsets.UTF_8 else Charsets.ISO_8859_1
            val bytes = value.toByteArray(cs)
            val n = minOf(len, bytes.size)
            System.arraycopy(bytes, 0, gsi, offset, n)
        }

        putAscii(0, 3, "850") // CPN
        putAscii(3, 8, dfc) // DFC
        gsi[11] = '0'.code.toByte() // DSC: Open subtitling
        putAscii(12, 2, cct) // CCT
        putAscii(14, 2, "09") // LC: English/Default
        putHeaderText(16, 32, script.getScriptInfo("Title").orEmpty()) // OPT
        putHeaderText(144, 32, script.getScriptInfo("Original Translation").orEmpty()) // TN
        putAscii(224, 6, "260101") // CD
        putAscii(230, 6, "260101") // RD
        putAscii(236, 2, "01") // RN
        putAscii(238, 5, String.format(Locale.US, "%05d", ttiBlocks.size.coerceAtMost(99999))) // TNB
        putAscii(243, 5, String.format(Locale.US, "%05d", subtitleNumber.coerceAtMost(99999))) // TNS
        putAscii(248, 3, "001") // TNG
        putAscii(251, 2, "40") // MNC
        putAscii(253, 2, "23") // MNR
        gsi[255] = '1'.code.toByte() // TCS
        putAscii(256, 8, "00000000") // TCP
        val firstInTc = script.events.firstOrNull()?.let { ev ->
            val tci = encodeTimecodeBytes(ev.start.millis, fps, dropFrame)
            String.format(Locale.US, "%02d%02d%02d%02d", tci[0].toInt() and 0xFF, tci[1].toInt() and 0xFF, tci[2].toInt() and 0xFF, tci[3].toInt() and 0xFF)
        } ?: "00000000"
        putAscii(264, 8, firstInTc) // TCF
        gsi[272] = '1'.code.toByte() // TND
        gsi[273] = '1'.code.toByte() // DSN
        putAscii(274, 3, "GBR") // CO
        putAscii(277, 32, "Aegisub") // PUB
        putHeaderText(309, 32, script.getScriptInfo("Script Updated By").orEmpty()) // EN

        val out = ByteArray(GSI_SIZE + ttiBlocks.size * TTI_SIZE)
        System.arraycopy(gsi, 0, out, 0, GSI_SIZE)
        ttiBlocks.forEachIndexed { idx, blk ->
            System.arraycopy(blk, 0, out, GSI_SIZE + idx * TTI_SIZE, TTI_SIZE)
        }
        return out
    }
}
