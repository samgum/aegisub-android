package io.github.samgum.aegisub.domain.collab

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * SGMY 实时多人协同编辑领域模型与三路无冲突合并引擎
 * （纯 Kotlin JVM 实现，复刻 samgum/Aegisub `collab_state.h`、`collab_engine.h` 与 `protocol.h`）。
 *
 * @author 伤感咩吖
 */
enum class CollabRole {
    HOST,
    EDITOR,
    TIMER,
    TRANSLATOR,
    TYPESETTER,
    VIEWER,
    ;

    val canEditText: Boolean
        get() = this == HOST || this == EDITOR || this == TRANSLATOR || this == TYPESETTER

    val canEditTiming: Boolean
        get() = this == HOST || this == EDITOR || this == TIMER

    val canEditStylesAndInfo: Boolean
        get() = this == HOST || this == EDITOR || this == TYPESETTER

    val canInsertOrDeleteLines: Boolean
        get() = this == HOST || this == EDITOR || this == TIMER
}

data class CollabPeer(
    val peerId: String,
    val nickname: String,
    val role: CollabRole = CollabRole.EDITOR,
    val colorArgb: Long = 0xFF4FC3F7L,
    val activeEventId: Long? = null,
    val activeRow: Int = -1,
    val videoPositionMs: Long = -1L,
    val isSelf: Boolean = false,
    val isHost: Boolean = role == CollabRole.HOST,
)

data class CollabChatMessage(
    val id: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val timestampMs: Long,
    val isSystem: Boolean = false,
)

data class LineLock(
    val eventId: Long,
    val ownerPeerId: String,
    val ownerName: String = "",
    val acquiredAtMs: Long = 0L,
)

/** 对齐桌面 `agi::collab::FieldMask` 的字段变更位掩码。 */
object CollabFieldMask {
    const val NONE: Int = 0
    const val COMMENT: Int = 1 shl 0
    const val LAYER: Int = 1 shl 1
    const val MARGINS: Int = 1 shl 2
    const val START: Int = 1 shl 3
    const val END: Int = 1 shl 4
    const val STYLE: Int = 1 shl 5
    const val ACTOR: Int = 1 shl 6
    const val EFFECT: Int = 1 shl 7
    const val TEXT: Int = 1 shl 8
    const val ALL: Int = 0x1FF

    const val TIMING_FIELDS: Int = START or END
    const val TEXT_AND_META_FIELDS: Int = COMMENT or LAYER or MARGINS or STYLE or ACTOR or EFFECT or TEXT

    fun diffMask(a: AssEvent, b: AssEvent): Int {
        var mask = NONE
        if (a.comment != b.comment) mask = mask or COMMENT
        if (a.layer != b.layer) mask = mask or LAYER
        if (a.margins != b.margins) mask = mask or MARGINS
        if (a.start != b.start) mask = mask or START
        if (a.end != b.end) mask = mask or END
        if (a.style != b.style) mask = mask or STYLE
        if (a.actor != b.actor) mask = mask or ACTOR
        if (a.effect != b.effect) mask = mask or EFFECT
        if (a.text != b.text) mask = mask or TEXT
        return mask
    }

    fun applyMask(target: AssEvent, donor: AssEvent, mask: Int): AssEvent {
        if (mask == NONE) return target
        return target.copy(
            comment = if (mask and COMMENT != 0) donor.comment else target.comment,
            layer = if (mask and LAYER != 0) donor.layer else target.layer,
            margins = if (mask and MARGINS != 0) donor.margins else target.margins,
            start = if (mask and START != 0) donor.start else target.start,
            end = if (mask and END != 0) donor.end else target.end,
            style = if (mask and STYLE != 0) donor.style else target.style,
            actor = if (mask and ACTOR != 0) donor.actor else target.actor,
            effect = if (mask and EFFECT != 0) donor.effect else target.effect,
            text = if (mask and TEXT != 0) donor.text else target.text,
        )
    }

    fun describe(mask: Int): String {
        if (mask == NONE) return "None"
        val names = mutableListOf<String>()
        if (mask and COMMENT != 0) names += "Comment"
        if (mask and LAYER != 0) names += "Layer"
        if (mask and MARGINS != 0) names += "Margins"
        if (mask and START != 0) names += "Start"
        if (mask and END != 0) names += "End"
        if (mask and STYLE != 0) names += "Style"
        if (mask and ACTOR != 0) names += "Actor"
        if (mask and EFFECT != 0) names += "Effect"
        if (mask and TEXT != 0) names += "Text"
        return names.joinToString(", ")
    }
}

sealed interface CollabOp {
    data class LinePatch(
        val eventId: Long,
        val fieldMask: Int,
        val patch: AssEvent,
    ) : CollabOp

    data class LineInsert(
        val afterEventId: Long?,
        val event: AssEvent,
    ) : CollabOp

    data class LineDelete(
        val eventId: Long,
    ) : CollabOp

    data class StylesReplace(
        val styles: List<AssStyle>,
    ) : CollabOp

    data class InfoReplace(
        val info: List<AssInfo>,
    ) : CollabOp
}

data class Merge3WayResult(
    val merged: AssEvent,
    val conflictMask: Int = CollabFieldMask.NONE,
    val appliedMask: Int = CollabFieldMask.NONE,
) {
    val hasConflict: Boolean get() = conflictMask != CollabFieldMask.NONE
    val autoMerged: Boolean get() = !hasConflict
}

data class CollabTarget(
    val mode: Mode,
    val wsUrl: String = "",
    val host: String = "",
    val port: Int = DEFAULT_COLLAB_PORT,
    val secure: Boolean = false,
    val roomCode: String = "",
    val hostSecret: String = "",
    val inviteCode: String = "",
    val keyFragment: String = "",
) {
    enum class Mode {
        INVALID,
        DIRECT_WS,
        RELAY_JOIN,
        RELAY_HOST,
        RELAY_INVITE,
        ROOM_CODE,
    }

    val isValid: Boolean get() = mode != Mode.INVALID

    companion object {
        const val DEFAULT_COLLAB_PORT: Int = 36921
    }
}

/**
 * 计算从 [old] 到 [new] 的最小协同差分操作序列 [CollabOp]（包含行重排检测与字段级局部补丁）。
 */
fun diffEvents(old: List<AssEvent>, new: List<AssEvent>): List<CollabOp> {
    if (old === new) return emptyList()
    val oldById = HashMap<Long, AssEvent>(old.size * 2)
    val oldIndexById = HashMap<Long, Int>(old.size * 2)
    old.forEachIndexed { index, ev ->
        oldById[ev.id] = ev
        oldIndexById[ev.id] = index
    }
    val newIds = HashSet<Long>(new.size * 2)
    for (ev in new) newIds += ev.id

    // 计算存活旧行的最长递增下标子序列（LIS），保持不动骨架仅发 LinePatch，移动过的行发 Delete + Insert
    val survivingOldIndices = new.mapNotNull { oldIndexById[it.id] }
    val stationaryOldIndices = longestIncreasingIndicesSet(survivingOldIndices)
    val movedIds = HashSet<Long>()
    for (ev in new) {
        val oldIdx = oldIndexById[ev.id]
        if (oldIdx != null && oldIdx !in stationaryOldIndices) {
            movedIds += ev.id
        }
    }

    val ops = mutableListOf<CollabOp>()
    for (ev in old) {
        if (ev.id !in newIds || ev.id in movedIds) {
            ops += CollabOp.LineDelete(ev.id)
        }
    }

    var prevId: Long? = null
    for (ev in new) {
        val oldEv = oldById[ev.id]
        if (oldEv == null || ev.id in movedIds) {
            ops += CollabOp.LineInsert(afterEventId = prevId, event = ev)
        } else {
            val mask = CollabFieldMask.diffMask(oldEv, ev)
            if (mask != CollabFieldMask.NONE) {
                ops += CollabOp.LinePatch(eventId = ev.id, fieldMask = mask, patch = ev)
            }
        }
        prevId = ev.id
    }
    return ops
}

/** 计算整份 [AssScript] 的协同操作序列（含 Info、Styles 与 Events）。 */
fun diffScripts(old: AssScript, new: AssScript): List<CollabOp> {
    if (old == new) return emptyList()
    val ops = mutableListOf<CollabOp>()
    if (old.info != new.info) {
        ops += CollabOp.InfoReplace(new.info)
    }
    if (old.styles != new.styles) {
        ops += CollabOp.StylesReplace(new.styles)
    }
    ops += diffEvents(old.events, new.events)
    return ops
}

/** 将协同操作序列 [ops] 应用到事件列表 [events]，并规范化每行的 `row` 下标。 */
fun applyCollabOpsToEvents(events: List<AssEvent>, ops: List<CollabOp>): List<AssEvent> {
    if (ops.isEmpty()) return events
    val working = events.toMutableList()
    for (op in ops) {
        when (op) {
            is CollabOp.LineDelete -> {
                val idx = working.indexOfFirst { it.id == op.eventId }
                if (idx >= 0) working.removeAt(idx)
            }
            is CollabOp.LineInsert -> {
                val existingIdx = working.indexOfFirst { it.id == op.event.id }
                if (existingIdx >= 0) working.removeAt(existingIdx)
                val insertPos = if (op.afterEventId == null) {
                    0
                } else {
                    val afterIdx = working.indexOfFirst { it.id == op.afterEventId }
                    if (afterIdx >= 0) afterIdx + 1 else working.size
                }
                working.add(insertPos.coerceIn(0, working.size), op.event)
            }
            is CollabOp.LinePatch -> {
                val idx = working.indexOfFirst { it.id == op.eventId }
                if (idx >= 0) {
                    working[idx] = CollabFieldMask.applyMask(working[idx], op.patch, op.fieldMask)
                }
            }
            is CollabOp.StylesReplace, is CollabOp.InfoReplace -> Unit
        }
    }
    return working.mapIndexed { idx, ev -> if (ev.row == idx) ev else ev.copy(row = idx) }
}

/** 将协同操作序列 [ops] 应用到 [AssScript]。 */
fun applyCollabOps(script: AssScript, ops: List<CollabOp>): AssScript {
    if (ops.isEmpty()) return script
    var cur = script
    val eventOps = mutableListOf<CollabOp>()
    for (op in ops) {
        when (op) {
            is CollabOp.InfoReplace -> cur = cur.withInfo(op.info)
            is CollabOp.StylesReplace -> cur = cur.withStyles(op.styles)
            else -> eventOps += op
        }
    }
    if (eventOps.isNotEmpty()) {
        cur = cur.withEvents(applyCollabOpsToEvents(cur.events, eventOps))
    }
    return cur
}

/**
 * 同一字幕行的三路字段级自动合并（复刻 `ResolveProposalWith3WayMerge`）：
 * - 打轴员改时间（Start/End）与翻译改文本（Text）等不相交字段并发修改时零冲突无损合并
 * - 双方对同一字段做出完全相同的修改（收敛编辑）时亦视为无冲突
 * - 同一字段被改为不同值时标记到 [Merge3WayResult.conflictMask]，并以权威远端值作为收敛基准
 */
fun merge3WayLine(base: AssEvent, local: AssEvent, remote: AssEvent): Merge3WayResult {
    var conflictMask = CollabFieldMask.NONE
    var appliedMask = CollabFieldMask.NONE

    fun <T> resolveField(bit: Int, baseVal: T, localVal: T, remoteVal: T): T {
        val localChanged = localVal != baseVal
        val remoteChanged = remoteVal != baseVal
        return when {
            !localChanged && !remoteChanged -> baseVal
            localChanged && !remoteChanged -> {
                appliedMask = appliedMask or bit
                localVal
            }
            !localChanged && remoteChanged -> {
                appliedMask = appliedMask or bit
                remoteVal
            }
            localVal == remoteVal -> {
                appliedMask = appliedMask or bit
                remoteVal
            }
            else -> {
                conflictMask = conflictMask or bit
                appliedMask = appliedMask or bit
                remoteVal
            }
        }
    }

    val merged = base.copy(
        comment = resolveField(CollabFieldMask.COMMENT, base.comment, local.comment, remote.comment),
        layer = resolveField(CollabFieldMask.LAYER, base.layer, local.layer, remote.layer),
        margins = resolveField(CollabFieldMask.MARGINS, base.margins, local.margins, remote.margins),
        start = resolveField(CollabFieldMask.START, base.start, local.start, remote.start),
        end = resolveField(CollabFieldMask.END, base.end, local.end, remote.end),
        style = resolveField(CollabFieldMask.STYLE, base.style, local.style, remote.style),
        actor = resolveField(CollabFieldMask.ACTOR, base.actor, local.actor, remote.actor),
        effect = resolveField(CollabFieldMask.EFFECT, base.effect, local.effect, remote.effect),
        text = resolveField(CollabFieldMask.TEXT, base.text, local.text, remote.text),
    )

    return Merge3WayResult(
        merged = merged,
        conflictMask = conflictMask,
        appliedMask = appliedMask,
    )
}

/**
 * 解析协同目标地址（支持 `ws://`、`wss://`、`aegisub-sync://`、`http(s)://.../join/...`、`host:port` 与纯房间码）。
 */
fun parseCollabTarget(raw: String, defaultRelayUrl: String = ""): CollabTarget {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return CollabTarget(CollabTarget.Mode.INVALID)

    val hashIdx = trimmed.indexOf('#')
    val mainPart = if (hashIdx >= 0) trimmed.substring(0, hashIdx) else trimmed
    val fragment = if (hashIdx >= 0) trimmed.substring(hashIdx + 1) else ""
    val fragmentMap = parseQueryMap(fragment)
    val keyFrag = fragmentMap["k"].orEmpty()

    val lower = mainPart.lowercase(Locale.ROOT)

    // 1. aegisub-sync:// 协议链接
    if (lower.startsWith("aegisub-sync://")) {
        val afterScheme = mainPart.substring("aegisub-sync://".length)
        val qIdx = afterScheme.indexOf('?')
        val pathPart = (if (qIdx >= 0) afterScheme.substring(0, qIdx) else afterScheme).trim('/')
        val queryMap = if (qIdx >= 0) parseQueryMap(afterScheme.substring(qIdx + 1)) else emptyMap()
        val relay = (queryMap["relay"] ?: defaultRelayUrl).trim()
        val room = normalizeRoomCode(queryMap["room"].orEmpty())
        val secret = queryMap["secret"].orEmpty()
        val invite = queryMap["code"] ?: fragmentMap["code"].orEmpty()

        return when {
            pathPart.endsWith("host", ignoreCase = true) && relay.isNotEmpty() -> {
                val ws = buildRelayWsUrl(relay, room)
                CollabTarget(
                    mode = CollabTarget.Mode.RELAY_HOST,
                    wsUrl = ws,
                    secure = ws.startsWith("wss://", true),
                    roomCode = room,
                    hostSecret = secret,
                    keyFragment = keyFrag,
                )
            }
            pathPart.endsWith("invite", ignoreCase = true) || invite.isNotEmpty() -> {
                val ws = buildRelayWsUrl(relay, room)
                CollabTarget(
                    mode = CollabTarget.Mode.RELAY_INVITE,
                    wsUrl = ws,
                    secure = ws.startsWith("wss://", true),
                    roomCode = room,
                    inviteCode = invite.trim(),
                    keyFragment = keyFrag,
                )
            }
            relay.isNotEmpty() || room.isNotEmpty() -> {
                val ws = buildRelayWsUrl(relay, room)
                CollabTarget(
                    mode = CollabTarget.Mode.RELAY_JOIN,
                    wsUrl = ws,
                    secure = ws.startsWith("wss://", true),
                    roomCode = room,
                    keyFragment = keyFrag,
                )
            }
            // aegisub-sync://192.168.1.10:36921 或 aegisub-sync://K7M9-P2X4
            pathPart.contains(':') -> parseHostPort(pathPart, keyFrag)
            else -> {
                val normCode = normalizeRoomCode(pathPart)
                if (normCode.length >= 4) {
                    val ws = buildRelayWsUrl(defaultRelayUrl, normCode)
                    CollabTarget(
                        mode = if (ws.isNotEmpty()) CollabTarget.Mode.RELAY_JOIN else CollabTarget.Mode.ROOM_CODE,
                        wsUrl = ws,
                        secure = ws.startsWith("wss://", true),
                        roomCode = normCode,
                        keyFragment = keyFrag,
                    )
                } else {
                    CollabTarget(CollabTarget.Mode.INVALID)
                }
            }
        }
    }

    // 2. ws:// 或 wss:// WebSocket 直连 / 中继地址
    if (lower.startsWith("ws://") || lower.startsWith("wss://")) {
        val secure = lower.startsWith("wss://")
        val afterScheme = mainPart.substring(if (secure) 6 else 5)
        val qIdx = afterScheme.indexOf('?')
        val queryMap = if (qIdx >= 0) parseQueryMap(afterScheme.substring(qIdx + 1)) else emptyMap()
        val hostPath = if (qIdx >= 0) afterScheme.substring(0, qIdx) else afterScheme
        val authority = hostPath.substringBefore('/')
        val (host, port) = splitAuthority(authority, if (secure) 443 else 80)
        if (host.isEmpty()) return CollabTarget(CollabTarget.Mode.INVALID)
        val room = normalizeRoomCode(queryMap["room"].orEmpty())
        return CollabTarget(
            mode = if (room.isNotEmpty()) CollabTarget.Mode.RELAY_JOIN else CollabTarget.Mode.DIRECT_WS,
            wsUrl = mainPart,
            host = host,
            port = port,
            secure = secure,
            roomCode = room,
            keyFragment = keyFrag,
        )
    }

    // 3. https://host/join/XXXX-XXXX 网页分享链接
    if (lower.startsWith("http://") || lower.startsWith("https://")) {
        val secure = lower.startsWith("https://")
        val afterScheme = mainPart.substring(if (secure) 8 else 7)
        val authority = afterScheme.substringBefore('/')
        val path = afterScheme.substringAfter('/', "")
        val (host, port) = splitAuthority(authority, if (secure) 443 else 80)
        if (host.isEmpty()) return CollabTarget(CollabTarget.Mode.INVALID)
        val joinRoom = if (path.startsWith("join/", ignoreCase = true)) {
            normalizeRoomCode(path.removePrefix("join/").removePrefix("JOIN/").substringBefore('?').substringBefore('/'))
        } else {
            ""
        }
        val wsScheme = if (secure) "wss" else "ws"
        val wsUrl = if (joinRoom.isNotEmpty()) "$wsScheme://$authority/ws?room=$joinRoom" else "$wsScheme://$afterScheme"
        return CollabTarget(
            mode = if (joinRoom.isNotEmpty()) CollabTarget.Mode.RELAY_JOIN else CollabTarget.Mode.DIRECT_WS,
            wsUrl = wsUrl,
            host = host,
            port = port,
            secure = secure,
            roomCode = joinRoom,
            keyFragment = keyFrag,
        )
    }

    // 4. host:port 局域网直连（支持 IPv4、域名与 [IPv6]:port）
    if (mainPart.contains(':') && !mainPart.contains(' ')) {
        return parseHostPort(mainPart, keyFrag)
    }

    // 5. 纯房间码或一次性邀请码（如 K7M9-P2X4 / k7m9p2x4 / SGMY-7K9P-M4X2）
    val roomCandidate = normalizeRoomCode(mainPart)
    if (roomCandidate.length in 4..24 && mainPart.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
        val isInvite = mainPart.uppercase(Locale.ROOT).startsWith("SGMY-")
        val ws = buildRelayWsUrl(defaultRelayUrl, if (isInvite) "" else roomCandidate)
        return CollabTarget(
            mode = when {
                isInvite -> CollabTarget.Mode.RELAY_INVITE
                ws.isNotEmpty() -> CollabTarget.Mode.RELAY_JOIN
                else -> CollabTarget.Mode.ROOM_CODE
            },
            wsUrl = ws,
            secure = ws.startsWith("wss://", true),
            roomCode = if (isInvite) "" else roomCandidate,
            inviteCode = if (isInvite) mainPart.uppercase(Locale.ROOT) else "",
            keyFragment = keyFrag,
        )
    }

    return CollabTarget(CollabTarget.Mode.INVALID)
}

fun normalizeRoomCode(raw: String): String {
    val alnum = buildString(raw.length) {
        for (ch in raw) {
            if (ch.isLetterOrDigit()) append(ch.uppercaseChar())
        }
    }
    if (alnum.isEmpty()) return ""
    return if (alnum.length == 8) "${alnum.substring(0, 4)}-${alnum.substring(4, 8)}" else alnum
}

private fun buildRelayWsUrl(relay: String, roomCode: String): String {
    val base = relay.trim().trimEnd('/')
    if (base.isEmpty()) return ""
    val wsBase = when {
        base.startsWith("https://", true) -> "wss://" + base.substring(8)
        base.startsWith("http://", true) -> "ws://" + base.substring(7)
        base.startsWith("ws://", true) || base.startsWith("wss://", true) -> base
        else -> "wss://$base"
    }
    return if (roomCode.isNotEmpty() && !wsBase.contains("room=")) {
        val sep = if (wsBase.contains('?')) '&' else '?'
        "$wsBase${sep}room=$roomCode"
    } else {
        wsBase
    }
}

private fun parseHostPort(rawHostPort: String, keyFrag: String): CollabTarget {
    val cleaned = rawHostPort.substringBefore('/')
    val (host, port) = splitAuthority(cleaned, CollabTarget.DEFAULT_COLLAB_PORT)
    if (host.isEmpty() || port !in 1..65535) return CollabTarget(CollabTarget.Mode.INVALID)
    val bracketHost = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
    return CollabTarget(
        mode = CollabTarget.Mode.DIRECT_WS,
        wsUrl = "ws://$bracketHost:$port/ws",
        host = host.removeSurrounding("[", "]"),
        port = port,
        secure = false,
        keyFragment = keyFrag,
    )
}

private fun splitAuthority(authority: String, defaultPort: Int): Pair<String, Int> {
    if (authority.isEmpty()) return "" to defaultPort
    if (authority.startsWith("[")) {
        val close = authority.indexOf(']')
        if (close <= 1) return "" to defaultPort
        val host = authority.substring(1, close)
        val rest = authority.substring(close + 1)
        val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull() ?: -1 else defaultPort
        return host to port
    }
    val colon = authority.lastIndexOf(':')
    if (colon < 0) return authority to defaultPort
    val host = authority.substring(0, colon).trim()
    val port = authority.substring(colon + 1).trim().toIntOrNull() ?: -1
    return host to port
}

private fun parseQueryMap(query: String): Map<String, String> {
    if (query.isEmpty()) return emptyMap()
    return buildMap {
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val k = if (eq >= 0) pair.substring(0, eq) else pair
            val v = if (eq >= 0) pair.substring(eq + 1) else ""
            val dk = runCatching { URLDecoder.decode(k, StandardCharsets.UTF_8.name()) }.getOrDefault(k)
            val dv = runCatching { URLDecoder.decode(v, StandardCharsets.UTF_8.name()) }.getOrDefault(v)
            if (dk.isNotEmpty()) put(dk, dv)
        }
    }
}

private fun longestIncreasingIndicesSet(values: List<Int>): Set<Int> {
    if (values.isEmpty()) return emptySet()
    val n = values.size
    val tails = IntArray(n)
    val tailPos = IntArray(n)
    val prev = IntArray(n) { -1 }
    var len = 0
    for (i in 0 until n) {
        val x = values[i]
        var lo = 0
        var hi = len
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (tails[mid] < x) lo = mid + 1 else hi = mid
        }
        tails[lo] = x
        tailPos[lo] = i
        if (lo > 0) prev[i] = tailPos[lo - 1]
        if (lo == len) len++
    }
    val result = HashSet<Int>(len * 2)
    var cur = tailPos[len - 1]
    while (cur >= 0) {
        result += values[cur]
        cur = prev[cur]
    }
    return result
}
