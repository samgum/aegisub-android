package io.github.samgum.aegisub.data.collab

import io.github.samgum.aegisub.data.session.ProjectSession
import io.github.samgum.aegisub.domain.collab.CollabChatMessage
import io.github.samgum.aegisub.domain.collab.CollabFieldMask
import io.github.samgum.aegisub.domain.collab.CollabOp
import io.github.samgum.aegisub.domain.collab.CollabPeer
import io.github.samgum.aegisub.domain.collab.CollabRole
import io.github.samgum.aegisub.domain.collab.CollabTarget
import io.github.samgum.aegisub.domain.collab.LineLock
import io.github.samgum.aegisub.domain.collab.applyCollabOps
import io.github.samgum.aegisub.domain.collab.diffScripts
import io.github.samgum.aegisub.domain.collab.merge3WayLine
import io.github.samgum.aegisub.domain.collab.parseCollabTarget
import io.github.samgum.aegisub.domain.format.AssFormat
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.Margins
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * SGMY 实时多人协同编辑会话控制器（复刻 samgum/Aegisub `collab_controller.cpp`）：
 * - 内置零第三方依赖的 RFC 6455 标准 WebSocket 客户端（支持 `ws://` 与 TLS `wss://`、HTTP 101 握手校验、掩码帧发送、分片帧重组与 Ping/Pong 保活）
 * - 支持房间创建/加入、在线成员列表与光标位置同步（Presence）、强制行锁（LineLock）、实时聊天
 * - 绑定 [ProjectSession] 双向增量同步 [CollabOp]，基于 `shadowScript` + `applyingRemote` 护栏彻底消除回声死循环，并对同一行不相交字段并发修改自动执行三路无损合并（[merge3WayLine]）
 *
 * @author 伤感咩吖
 */
@Singleton
class CollabSessionController @Inject constructor() {

    enum class ConnectionState {
        DISCONNECTED,
        CONNECTING,
        CONNECTED,
        ERROR,
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val applyingRemote = AtomicBoolean(false)

    private var wsClient: Rfc6455WebSocketClient? = null
    private var readerJob: Job? = null
    private var sessionCollectJob: Job? = null
    private var boundSession: ProjectSession? = null
    private var shadowScript: AssScript? = null

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _roomCode = MutableStateFlow<String?>(null)
    val roomCode: StateFlow<String?> = _roomCode.asStateFlow()

    private val _selfPeer = MutableStateFlow<CollabPeer?>(null)
    val selfPeer: StateFlow<CollabPeer?> = _selfPeer.asStateFlow()

    private val _peers = MutableStateFlow<List<CollabPeer>>(emptyList())
    val peers: StateFlow<List<CollabPeer>> = _peers.asStateFlow()

    private val _lineLocks = MutableStateFlow<Map<Long, LineLock>>(emptyMap())
    val lineLocks: StateFlow<Map<Long, LineLock>> = _lineLocks.asStateFlow()

    private val _chatMessages = MutableStateFlow<List<CollabChatMessage>>(emptyList())
    val chatMessages: StateFlow<List<CollabChatMessage>> = _chatMessages.asStateFlow()

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** 作为房主在中继或局域网端点创建协同房间并推送初始脚本快照。 */
    fun createRoom(
        session: ProjectSession,
        wsUrl: String,
        nickname: String,
        projectName: String = "Subtitles",
    ) {
        val target = parseCollabTarget(wsUrl)
        if (!target.isValid || target.wsUrl.isBlank()) {
            _lastError.value = "Invalid WebSocket URL: $wsUrl"
            _connectionState.value = ConnectionState.ERROR
            return
        }
        connectInternal(
            session = session,
            target = target,
            nickname = nickname.trim().ifEmpty { "Host" },
            isCreatingRoom = true,
            projectName = projectName,
        )
    }

    /** 解析分享链接 / `ws(s)://` / `aegisub-sync://` / `host:port` / 房间码并加入协同房间。 */
    fun joinRoom(
        session: ProjectSession,
        rawTarget: String,
        nickname: String,
        defaultRelayUrl: String = "",
    ) {
        val target = parseCollabTarget(rawTarget, defaultRelayUrl)
        if (!target.isValid || target.wsUrl.isBlank()) {
            _lastError.value = "Invalid collaboration target: $rawTarget"
            _connectionState.value = ConnectionState.ERROR
            return
        }
        connectInternal(
            session = session,
            target = target,
            nickname = nickname.trim().ifEmpty { "Collaborator" },
            isCreatingRoom = target.mode == CollabTarget.Mode.RELAY_HOST,
            projectName = "",
        )
    }

    /** 主动离开房间并释放底层 Socket 与会话监听。 */
    fun leaveRoom(reason: String = "") {
        val activeClient = wsClient
        val selfId = _selfPeer.value?.peerId.orEmpty()
        val room = _roomCode.value.orEmpty()
        wsClient = null
        readerJob?.cancel()
        readerJob = null
        sessionCollectJob?.cancel()
        sessionCollectJob = null
        boundSession = null
        shadowScript = null

        if (activeClient != null) {
            scope.launch {
                runCatching {
                    val bye = JSONObject()
                        .put("type", "leave_room")
                        .put("room", room)
                        .put("peerId", selfId)
                        .put("reason", reason)
                    activeClient.sendText(bye.toString())
                    activeClient.close()
                }
            }
        }

        _connectionState.value = ConnectionState.DISCONNECTED
        _roomCode.value = null
        _selfPeer.value = null
        _peers.value = emptyList()
        _lineLocks.value = emptyMap()
        _lastError.value = null
    }

    /** 广播当前光标所在事件、行号与视频播放时间戳。 */
    fun updatePresence(activeEventId: Long?, activeRow: Int, videoPositionMs: Long = -1L) {
        val self = _selfPeer.value ?: return
        val updatedSelf = self.copy(
            activeEventId = activeEventId,
            activeRow = activeRow,
            videoPositionMs = videoPositionMs,
        )
        _selfPeer.value = updatedSelf
        _peers.update { list -> list.map { if (it.peerId == self.peerId) updatedSelf else it } }

        sendEnvelopeAsync {
            JSONObject()
                .put("type", "presence")
                .put("room", _roomCode.value.orEmpty())
                .put("peerId", self.peerId)
                .put("activeEventId", activeEventId ?: -1L)
                .put("activeRow", activeRow)
                .put("videoPositionMs", videoPositionMs)
        }
    }

    /** 申请锁定指定字幕行，防止他人并发覆写。 */
    fun lockLine(eventId: Long) {
        val self = _selfPeer.value ?: return
        val existing = _lineLocks.value[eventId]
        if (existing != null && existing.ownerPeerId != self.peerId) return
        val lock = LineLock(
            eventId = eventId,
            ownerPeerId = self.peerId,
            ownerName = self.nickname,
            acquiredAtMs = System.currentTimeMillis(),
        )
        _lineLocks.update { it + (eventId to lock) }
        sendEnvelopeAsync {
            JSONObject()
                .put("type", "lock_line")
                .put("room", _roomCode.value.orEmpty())
                .put("peerId", self.peerId)
                .put("nickname", self.nickname)
                .put("eventId", eventId)
        }
    }

    /** 释放指定字幕行的锁定（本人或房主可解锁）。 */
    fun unlockLine(eventId: Long) {
        val self = _selfPeer.value ?: return
        val existing = _lineLocks.value[eventId] ?: return
        if (existing.ownerPeerId != self.peerId && self.role != CollabRole.HOST) return
        _lineLocks.update { it - eventId }
        sendEnvelopeAsync {
            JSONObject()
                .put("type", "unlock_line")
                .put("room", _roomCode.value.orEmpty())
                .put("peerId", self.peerId)
                .put("eventId", eventId)
        }
    }

    /** 发送协同房间实时聊天消息。 */
    fun sendChat(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val self = _selfPeer.value ?: return
        val msg = CollabChatMessage(
            id = UUID.randomUUID().toString(),
            senderId = self.peerId,
            senderName = self.nickname,
            text = trimmed,
            timestampMs = System.currentTimeMillis(),
            isSystem = false,
        )
        _chatMessages.update { (it + msg).takeLast(MAX_CHAT_HISTORY) }
        sendEnvelopeAsync {
            JSONObject()
                .put("type", "chat")
                .put("room", _roomCode.value.orEmpty())
                .put("id", msg.id)
                .put("senderId", msg.senderId)
                .put("senderName", msg.senderName)
                .put("text", msg.text)
                .put("timestampMs", msg.timestampMs)
        }
    }

    private fun connectInternal(
        session: ProjectSession,
        target: CollabTarget,
        nickname: String,
        isCreatingRoom: Boolean,
        projectName: String,
    ) {
        leaveRoom()
        val localPeerId = UUID.randomUUID().toString().substring(0, 8)
        val initialRole = if (isCreatingRoom) CollabRole.HOST else CollabRole.EDITOR
        val self = CollabPeer(
            peerId = localPeerId,
            nickname = nickname,
            role = initialRole,
            isSelf = true,
            isHost = isCreatingRoom,
        )

        boundSession = session
        shadowScript = session.script.value
        _selfPeer.value = self
        _peers.value = listOf(self)
        _roomCode.value = target.roomCode.ifEmpty { null }
        _lastError.value = null
        _connectionState.value = ConnectionState.CONNECTING

        readerJob = scope.launch {
            val client = Rfc6455WebSocketClient(target.wsUrl)
            try {
                client.connect()
                wsClient = client
                _connectionState.value = ConnectionState.CONNECTED

                val hello = JSONObject().apply {
                    put("type", if (isCreatingRoom) "create_room" else "join_room")
                    put("peerId", self.peerId)
                    put("nickname", self.nickname)
                    put("role", self.role.name)
                    if (target.roomCode.isNotEmpty()) put("room", target.roomCode)
                    if (target.hostSecret.isNotEmpty()) put("hostSecret", target.hostSecret)
                    if (target.inviteCode.isNotEmpty()) put("inviteCode", target.inviteCode)
                    if (projectName.isNotEmpty()) put("projectName", projectName)
                    if (isCreatingRoom) {
                        session.script.value?.let { cur ->
                            put("snapshotAss", AssFormat.write(cur))
                        }
                    }
                }
                client.sendText(hello.toString())
                startObservingLocalSession(session)

                while (isActive) {
                    val frameText = client.readNextTextMessage() ?: break
                    handleIncomingJson(frameText)
                }
                if (_connectionState.value == ConnectionState.CONNECTED) {
                    _connectionState.value = ConnectionState.DISCONNECTED
                }
            } catch (e: Exception) {
                if (isActive) {
                    _lastError.value = e.message ?: "WebSocket connection error"
                    _connectionState.value = ConnectionState.ERROR
                }
            } finally {
                runCatching { client.close() }
            }
        }
    }

    private fun startObservingLocalSession(session: ProjectSession) {
        sessionCollectJob?.cancel()
        sessionCollectJob = scope.launch {
            session.script.collect { currentScript ->
                if (currentScript == null) return@collect
                if (applyingRemote.get()) return@collect

                val opsToSend = syncMutex.withLock {
                    if (applyingRemote.get()) return@withLock emptyList()
                    val baseline = shadowScript
                    if (baseline == null) {
                        shadowScript = currentScript
                        return@withLock emptyList()
                    }
                    if (baseline == currentScript) return@withLock emptyList()

                    val self = _selfPeer.value
                    val locks = _lineLocks.value
                    val rawOps = diffScripts(baseline, currentScript)
                    val permittedOps = filterPermittedLocalOps(rawOps, self, locks)
                    shadowScript = currentScript
                    permittedOps
                }

                if (opsToSend.isNotEmpty() && _connectionState.value == ConnectionState.CONNECTED) {
                    val selfId = _selfPeer.value?.peerId.orEmpty()
                    val envelope = JSONObject()
                        .put("type", "ops")
                        .put("room", _roomCode.value.orEmpty())
                        .put("peerId", selfId)
                        .put("baseRev", _revision.value)
                        .put("ops", CollabJsonCodec.serializeOps(opsToSend))
                    runCatching { wsClient?.sendText(envelope.toString()) }
                }
            }
        }
    }

    private fun filterPermittedLocalOps(
        ops: List<CollabOp>,
        self: CollabPeer?,
        locks: Map<Long, LineLock>,
    ): List<CollabOp> {
        val role = self?.role ?: return emptyList()
        if (role == CollabRole.VIEWER) return emptyList()
        val selfId = self.peerId
        return ops.mapNotNull { op ->
            when (op) {
                is CollabOp.InfoReplace, is CollabOp.StylesReplace ->
                    if (role.canEditStylesAndInfo) op else null
                is CollabOp.LineInsert ->
                    if (role.canInsertOrDeleteLines) op else null
                is CollabOp.LineDelete -> {
                    val lock = locks[op.eventId]
                    val lockedByOther = lock != null && lock.ownerPeerId != selfId && role != CollabRole.HOST
                    if (role.canInsertOrDeleteLines && !lockedByOther) op else null
                }
                is CollabOp.LinePatch -> {
                    val lock = locks[op.eventId]
                    val lockedByOther = lock != null && lock.ownerPeerId != selfId && role != CollabRole.HOST
                    if (lockedByOther) return@mapNotNull null
                    var allowedMask = op.fieldMask
                    if (!role.canEditTiming) allowedMask = allowedMask and CollabFieldMask.TIMING_FIELDS.inv()
                    if (!role.canEditText) allowedMask = allowedMask and CollabFieldMask.TEXT_AND_META_FIELDS.inv()
                    if (allowedMask == CollabFieldMask.NONE) null else op.copy(fieldMask = allowedMask)
                }
            }
        }
    }

    internal suspend fun handleIncomingJson(rawText: String) {
        val obj = runCatching { JSONObject(rawText) }.getOrNull() ?: return
        val type = obj.optString("type", "")
        val selfId = _selfPeer.value?.peerId

        when (type) {
            "welcome", "room_joined", "room_created" -> {
                val room = obj.optString("room", "")
                if (room.isNotEmpty()) _roomCode.value = room
                val assignedId = obj.optString("selfPeerId", "")
                val assignedRole = obj.optString("role", "")
                    .let { r -> runCatching { CollabRole.valueOf(r.uppercase(Locale.ROOT)) }.getOrNull() }
                if (assignedId.isNotEmpty() || assignedRole != null) {
                    _selfPeer.update { cur ->
                        cur?.copy(
                            peerId = assignedId.ifEmpty { cur.peerId },
                            role = assignedRole ?: cur.role,
                            isHost = (assignedRole ?: cur.role) == CollabRole.HOST,
                        )
                    }
                }
                if (obj.has("rev")) _revision.value = obj.optLong("rev", _revision.value)
                obj.optJSONArray("peers")?.let { arr -> _peers.value = CollabJsonCodec.deserializePeers(arr, _selfPeer.value?.peerId) }
                obj.optJSONArray("locks")?.let { arr -> _lineLocks.value = CollabJsonCodec.deserializeLocks(arr) }
                val snapAss = obj.optString("snapshotAss", "")
                if (snapAss.isNotBlank()) applyRemoteSnapshotAss(snapAss)
            }

            "snapshot" -> {
                if (obj.has("rev")) _revision.value = obj.optLong("rev", _revision.value)
                val snapAss = obj.optString("snapshotAss", "")
                if (snapAss.isNotBlank()) applyRemoteSnapshotAss(snapAss)
            }

            "ops" -> {
                val sender = obj.optString("peerId", "")
                if (sender.isNotEmpty() && sender == selfId) {
                    if (obj.has("rev")) _revision.value = obj.optLong("rev", _revision.value)
                    return
                }
                if (obj.has("rev")) _revision.value = obj.optLong("rev", _revision.value + 1L)
                val opsArr = obj.optJSONArray("ops") ?: return
                val incomingOps = CollabJsonCodec.deserializeOps(opsArr)
                if (incomingOps.isNotEmpty()) {
                    applyRemoteOpsToSession(incomingOps)
                }
            }

            "peers" -> {
                obj.optJSONArray("peers")?.let { arr ->
                    _peers.value = CollabJsonCodec.deserializePeers(arr, selfId)
                }
            }

            "peer_joined" -> {
                val p = obj.optJSONObject("peer")?.let { CollabJsonCodec.deserializePeer(it, selfId) } ?: return
                _peers.update { list -> list.filterNot { it.peerId == p.peerId } + p }
            }

            "peer_left" -> {
                val leftId = obj.optString("peerId", "")
                if (leftId.isNotEmpty()) {
                    _peers.update { list -> list.filterNot { it.peerId == leftId } }
                    _lineLocks.update { map -> map.filterValues { it.ownerPeerId != leftId } }
                }
            }

            "presence" -> {
                val pid = obj.optString("peerId", "")
                if (pid.isEmpty() || pid == selfId) return
                val evId = obj.optLong("activeEventId", -1L).takeIf { it >= 0L }
                val row = obj.optInt("activeRow", -1)
                val vidMs = obj.optLong("videoPositionMs", -1L)
                _peers.update { list ->
                    list.map {
                        if (it.peerId == pid) it.copy(activeEventId = evId, activeRow = row, videoPositionMs = vidMs) else it
                    }
                }
            }

            "lock_line", "line_locked" -> {
                val pid = obj.optString("peerId", "")
                val evId = obj.optLong("eventId", -1L)
                if (pid.isNotEmpty() && evId >= 0L) {
                    val lock = LineLock(
                        eventId = evId,
                        ownerPeerId = pid,
                        ownerName = obj.optString("nickname", ""),
                        acquiredAtMs = obj.optLong("timestampMs", System.currentTimeMillis()),
                    )
                    _lineLocks.update { it + (evId to lock) }
                }
            }

            "unlock_line", "line_unlocked" -> {
                val evId = obj.optLong("eventId", -1L)
                if (evId >= 0L) {
                    _lineLocks.update { it - evId }
                }
            }

            "chat" -> {
                val msgId = obj.optString("id", UUID.randomUUID().toString())
                val senderId = obj.optString("senderId", "")
                if (senderId.isNotEmpty() && senderId == selfId) return
                val msg = CollabChatMessage(
                    id = msgId,
                    senderId = senderId,
                    senderName = obj.optString("senderName", "Peer"),
                    text = obj.optString("text", ""),
                    timestampMs = obj.optLong("timestampMs", System.currentTimeMillis()),
                    isSystem = obj.optBoolean("isSystem", false),
                )
                if (msg.text.isNotEmpty()) {
                    _chatMessages.update { (it + msg).takeLast(MAX_CHAT_HISTORY) }
                }
            }

            "error" -> {
                _lastError.value = obj.optString("message", "Collaboration server error")
            }
        }
    }

    private suspend fun applyRemoteSnapshotAss(snapshotAss: String) {
        val session = boundSession ?: return
        val parsed = runCatching { AssFormat.read(snapshotAss) }.getOrNull() ?: return
        val normalized = parsed.withEvents(
            parsed.events.mapIndexed { idx, ev ->
                val id = if (ev.id > 0L || idx == 0) idx.toLong() else ev.id
                ev.copy(id = id, row = idx)
            },
        )
        syncMutex.withLock {
            applyingRemote.set(true)
            try {
                shadowScript = normalized
                session.editScript("collab-sync") { normalized }
            } finally {
                applyingRemote.set(false)
            }
        }
    }

    private suspend fun applyRemoteOpsToSession(incomingOps: List<CollabOp>) {
        val session = boundSession ?: return
        syncMutex.withLock {
            val currentLocal = session.script.value ?: return@withLock
            val base = shadowScript ?: currentLocal
            val remoteAfterBase = applyCollabOps(base, incomingOps)

            val mergedScript = if (currentLocal == base) {
                remoteAfterBase
            } else {
                // 本地存在未广播出去的并发修改：对同 ID 行执行三路字段级无冲突合并
                val baseById = base.events.associateBy { it.id }
                val localById = currentLocal.events.associateBy { it.id }
                val mergedEvents = remoteAfterBase.events.map { remoteEv ->
                    val baseEv = baseById[remoteEv.id]
                    val localEv = localById[remoteEv.id]
                    if (baseEv != null && localEv != null && localEv != baseEv) {
                        merge3WayLine(baseEv, localEv, remoteEv).merged
                    } else {
                        remoteEv
                    }
                }
                remoteAfterBase.withEvents(mergedEvents)
            }

            applyingRemote.set(true)
            try {
                shadowScript = mergedScript
                if (mergedScript != currentLocal) {
                    session.editScript("collab-remote") { mergedScript }
                }
            } finally {
                applyingRemote.set(false)
            }
        }
    }

    private fun sendEnvelopeAsync(builder: () -> JSONObject) {
        val client = wsClient ?: return
        if (_connectionState.value != ConnectionState.CONNECTED) return
        scope.launch {
            runCatching { client.sendText(builder().toString()) }
        }
    }

    private companion object {
        const val MAX_CHAT_HISTORY = 200
    }
}

/** `CollabOp` / `CollabPeer` / `LineLock` JSON 编解码器。 */
internal object CollabJsonCodec {

    fun serializeEvent(e: AssEvent): JSONObject = JSONObject()
        .put("id", e.id)
        .put("comment", e.comment)
        .put("layer", e.layer)
        .put("startMicros", e.start.micros)
        .put("endMicros", e.end.micros)
        .put("style", e.style)
        .put("actor", e.actor)
        .put("marginL", e.margins.left)
        .put("marginR", e.margins.right)
        .put("marginV", e.margins.vertical)
        .put("effect", e.effect)
        .put("text", e.text)

    fun deserializeEvent(obj: JSONObject): AssEvent = AssEvent(
        id = obj.optLong("id", 0L),
        comment = obj.optBoolean("comment", false),
        layer = obj.optInt("layer", 0),
        start = SubTime.ofMicros(obj.optLong("startMicros", obj.optLong("startMs", 0L) * 1_000L)),
        end = SubTime.ofMicros(obj.optLong("endMicros", obj.optLong("endMs", 5_000L) * 1_000L)),
        style = obj.optString("style", "Default"),
        actor = obj.optString("actor", ""),
        margins = Margins(
            left = obj.optInt("marginL", 0),
            right = obj.optInt("marginR", 0),
            vertical = obj.optInt("marginV", 0),
        ),
        effect = obj.optString("effect", ""),
        text = obj.optString("text", ""),
    )

    fun serializeOps(ops: List<CollabOp>): JSONArray = JSONArray().apply {
        for (op in ops) {
            val item = when (op) {
                is CollabOp.LinePatch -> JSONObject()
                    .put("kind", "line_patch")
                    .put("eventId", op.eventId)
                    .put("fieldMask", op.fieldMask)
                    .put("patch", serializeEvent(op.patch))
                is CollabOp.LineInsert -> JSONObject()
                    .put("kind", "line_insert")
                    .put("afterEventId", op.afterEventId ?: -1L)
                    .put("event", serializeEvent(op.event))
                is CollabOp.LineDelete -> JSONObject()
                    .put("kind", "line_delete")
                    .put("eventId", op.eventId)
                is CollabOp.StylesReplace -> JSONObject()
                    .put("kind", "styles_replace")
                    .put("styles", JSONArray().apply { op.styles.forEach { put(it.toStyleLine()) } })
                is CollabOp.InfoReplace -> JSONObject()
                    .put("kind", "info_replace")
                    .put(
                        "info",
                        JSONArray().apply {
                            op.info.forEach { info ->
                                put(
                                    JSONObject()
                                        .put("key", info.key)
                                        .put("value", info.value)
                                        .apply { if (info.raw != null) put("raw", info.raw) },
                                )
                            }
                        },
                    )
            }
            put(item)
        }
    }

    fun deserializeOps(arr: JSONArray): List<CollabOp> {
        val out = ArrayList<CollabOp>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            when (obj.optString("kind", "")) {
                "line_patch" -> {
                    val patchObj = obj.optJSONObject("patch") ?: continue
                    out += CollabOp.LinePatch(
                        eventId = obj.optLong("eventId", 0L),
                        fieldMask = obj.optInt("fieldMask", CollabFieldMask.ALL),
                        patch = deserializeEvent(patchObj),
                    )
                }
                "line_insert" -> {
                    val evObj = obj.optJSONObject("event") ?: continue
                    val after = obj.optLong("afterEventId", -1L).takeIf { it >= 0L }
                    out += CollabOp.LineInsert(afterEventId = after, event = deserializeEvent(evObj))
                }
                "line_delete" -> {
                    out += CollabOp.LineDelete(eventId = obj.optLong("eventId", -1L))
                }
                "styles_replace" -> {
                    val stylesArr = obj.optJSONArray("styles") ?: continue
                    val styles = buildList {
                        for (j in 0 until stylesArr.length()) {
                            val line = stylesArr.optString(j, "")
                            runCatching { AssStyle.parse(line) }.getOrNull()?.let { add(it) }
                        }
                    }
                    out += CollabOp.StylesReplace(styles)
                }
                "info_replace" -> {
                    val infoArr = obj.optJSONArray("info") ?: continue
                    val info = buildList {
                        for (j in 0 until infoArr.length()) {
                            val io = infoArr.optJSONObject(j) ?: continue
                            val raw = if (io.has("raw") && !io.isNull("raw")) io.optString("raw") else null
                            add(AssInfo(io.optString("key", ""), io.optString("value", ""), raw))
                        }
                    }
                    out += CollabOp.InfoReplace(info)
                }
            }
        }
        return out
    }

    fun deserializePeer(obj: JSONObject, selfPeerId: String?): CollabPeer {
        val pid = obj.optString("peerId", "")
        val roleStr = obj.optString("role", "EDITOR").uppercase(Locale.ROOT)
        val role = runCatching { CollabRole.valueOf(roleStr) }.getOrDefault(CollabRole.EDITOR)
        return CollabPeer(
            peerId = pid,
            nickname = obj.optString("nickname", "Peer"),
            role = role,
            colorArgb = obj.optLong("colorArgb", 0xFF4FC3F7L),
            activeEventId = obj.optLong("activeEventId", -1L).takeIf { it >= 0L },
            activeRow = obj.optInt("activeRow", -1),
            videoPositionMs = obj.optLong("videoPositionMs", -1L),
            isSelf = pid.isNotEmpty() && pid == selfPeerId,
            isHost = obj.optBoolean("isHost", role == CollabRole.HOST),
        )
    }

    fun deserializePeers(arr: JSONArray, selfPeerId: String?): List<CollabPeer> = buildList(arr.length()) {
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { add(deserializePeer(it, selfPeerId)) }
        }
    }

    fun deserializeLocks(arr: JSONArray): Map<Long, LineLock> = buildMap(arr.length()) {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val evId = obj.optLong("eventId", -1L)
            val owner = obj.optString("ownerPeerId", obj.optString("peerId", ""))
            if (evId >= 0L && owner.isNotEmpty()) {
                put(
                    evId,
                    LineLock(
                        eventId = evId,
                        ownerPeerId = owner,
                        ownerName = obj.optString("ownerName", obj.optString("nickname", "")),
                        acquiredAtMs = obj.optLong("acquiredAtMs", 0L),
                    ),
                )
            }
        }
    }
}

/**
 * 零外部依赖的轻量 RFC 6455 标准 WebSocket 客户端（纯 `java.net.Socket` / `SSLSocketFactory` 实现）。
 */
internal class Rfc6455WebSocketClient(
    private val wsUrl: String,
    private val connectTimeoutMs: Int = 15_000,
) {
    private val rng = SecureRandom()
    private val writeLock = Any()

    @Volatile
    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private val closed = AtomicBoolean(false)

    fun connect() {
        val uri = URI(wsUrl)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
            ?: throw IllegalArgumentException("Missing URI scheme in $wsUrl")
        val secure = when (scheme) {
            "wss", "https" -> true
            "ws", "http" -> false
            else -> throw IllegalArgumentException("Unsupported WebSocket scheme: $scheme")
        }
        val host = uri.host ?: throw IllegalArgumentException("Missing host in $wsUrl")
        val defaultPort = if (secure) 443 else 80
        val port = if (uri.port > 0) uri.port else defaultPort
        val rawPath = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        val pathAndQuery = if (uri.rawQuery.isNullOrEmpty()) rawPath else "$rawPath?${uri.rawQuery}"
        val hostHeader = if (port == defaultPort) host else "$host:$port"

        val rawSocket = Socket()
        rawSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        rawSocket.tcpNoDelay = true

        val activeSocket = if (secure) {
            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            (sslFactory.createSocket(rawSocket, host, port, true) as SSLSocket).apply {
                startHandshake()
            }
        } else {
            rawSocket
        }

        val ins = BufferedInputStream(activeSocket.getInputStream())
        val outs = BufferedOutputStream(activeSocket.getOutputStream())
        socket = activeSocket
        input = ins
        output = outs

        val nonce = ByteArray(16).also { rng.nextBytes(it) }
        val secKey = Base64.getEncoder().encodeToString(nonce)
        val request = buildString {
            append("GET ").append(pathAndQuery).append(" HTTP/1.1\r\n")
            append("Host: ").append(hostHeader).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(secKey).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            append("\r\n")
        }
        outs.write(request.toByteArray(StandardCharsets.US_ASCII))
        outs.flush()

        val statusLine = readAsciiHeaderLine(ins)
        if (!statusLine.contains(" 101 ") && !statusLine.endsWith(" 101")) {
            close()
            throw IllegalStateException("WebSocket handshake failed: $statusLine")
        }

        val headers = HashMap<String, String>()
        while (true) {
            val line = readAsciiHeaderLine(ins)
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] =
                    line.substring(colon + 1).trim()
            }
        }

        val expectedAccept = computeAcceptKey(secKey)
        val actualAccept = headers["sec-websocket-accept"].orEmpty()
        if (actualAccept != expectedAccept) {
            close()
            throw IllegalStateException("Invalid Sec-WebSocket-Accept header")
        }
    }

    fun sendText(text: String) {
        sendFrame(OPCODE_TEXT, text.toByteArray(StandardCharsets.UTF_8))
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { sendFrame(OPCODE_CLOSE, ByteArray(0)) }
        runCatching { socket?.close() }
        socket = null
    }

    /** 阻塞读取下一条完整的 UTF-8 文本消息（自动响应 Ping 并处理分片帧）；对端关闭时返回 null。 */
    fun readNextTextMessage(): String? {
        val ins = input ?: return null
        var fragmentBuffer: ByteArrayOutputStream? = null
        var fragmentOpcode = 0

        while (!closed.get()) {
            val b0 = ins.read()
            if (b0 < 0) return null
            val b1 = ins.read()
            if (b1 < 0) return null

            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var payloadLen = (b1 and 0x7F).toLong()

            if (payloadLen == 126L) {
                val hi = ins.readByteOrEof()
                val lo = ins.readByteOrEof()
                payloadLen = ((hi shl 8) or lo).toLong()
            } else if (payloadLen == 127L) {
                var len64 = 0L
                repeat(8) {
                    len64 = (len64 shl 8) or ins.readByteOrEof().toLong()
                }
                if (len64 < 0L || len64 > MAX_FRAME_BYTES) {
                    throw IllegalStateException("WebSocket frame exceeds max size: $len64")
                }
                payloadLen = len64
            }

            if (payloadLen > MAX_FRAME_BYTES) {
                throw IllegalStateException("WebSocket frame exceeds max size: $payloadLen")
            }

            val maskKey = if (masked) ByteArray(4).also { readFully(ins, it) } else null
            val payload = ByteArray(payloadLen.toInt())
            readFully(ins, payload)
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                }
            }

            when (opcode) {
                OPCODE_PING -> sendFrame(OPCODE_PONG, payload)
                OPCODE_PONG -> Unit
                OPCODE_CLOSE -> {
                    close()
                    return null
                }
                OPCODE_TEXT, OPCODE_BINARY -> {
                    if (fin) {
                        if (opcode == OPCODE_TEXT) return String(payload, StandardCharsets.UTF_8)
                    } else {
                        fragmentOpcode = opcode
                        fragmentBuffer = ByteArrayOutputStream(payload.size * 2).apply { write(payload) }
                    }
                }
                OPCODE_CONTINUATION -> {
                    val buf = fragmentBuffer ?: continue
                    if (buf.size() + payload.size > MAX_FRAME_BYTES) {
                        throw IllegalStateException("Fragmented WebSocket message exceeds max size")
                    }
                    buf.write(payload)
                    if (fin) {
                        val bytes = buf.toByteArray()
                        val origOpcode = fragmentOpcode
                        fragmentBuffer = null
                        fragmentOpcode = 0
                        if (origOpcode == OPCODE_TEXT) {
                            return String(bytes, StandardCharsets.UTF_8)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun sendFrame(opcode: Int, payload: ByteArray) {
        val outs = output ?: return
        val maskKey = ByteArray(4).also { rng.nextBytes(it) }
        val len = payload.size
        synchronized(writeLock) {
            outs.write(0x80 or (opcode and 0x0F))
            when {
                len < 126 -> outs.write(0x80 or len)
                len <= 65_535 -> {
                    outs.write(0x80 or 126)
                    outs.write((len ushr 8) and 0xFF)
                    outs.write(len and 0xFF)
                }
                else -> {
                    outs.write(0x80 or 127)
                    val lenLong = len.toLong()
                    for (shift in 56 downTo 0 step 8) {
                        outs.write(((lenLong ushr shift) and 0xFFL).toInt())
                    }
                }
            }
            outs.write(maskKey)
            val masked = ByteArray(len)
            for (i in 0 until len) {
                masked[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
            }
            outs.write(masked)
            outs.flush()
        }
    }

    private fun readAsciiHeaderLine(ins: InputStream): String {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val b = ins.read()
            if (b < 0) throw EOFException("Unexpected EOF during WebSocket handshake")
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
            if (buf.size() > 8192) throw IllegalStateException("HTTP header line too long")
        }
        return String(buf.toByteArray(), StandardCharsets.US_ASCII)
    }

    private fun InputStream.readByteOrEof(): Int {
        val v = read()
        if (v < 0) throw EOFException("Unexpected EOF reading WebSocket frame")
        return v
    }

    private fun readFully(ins: InputStream, dst: ByteArray) {
        var off = 0
        while (off < dst.size) {
            val n = ins.read(dst, off, dst.size - off)
            if (n < 0) throw EOFException("Unexpected EOF reading WebSocket payload")
            off += n
        }
    }

    companion object {
        private const val OPCODE_CONTINUATION = 0x0
        private const val OPCODE_TEXT = 0x1
        private const val OPCODE_BINARY = 0x2
        private const val OPCODE_CLOSE = 0x8
        private const val OPCODE_PING = 0x9
        private const val OPCODE_PONG = 0xA
        private const val MAX_FRAME_BYTES = 16L * 1024L * 1024L
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        internal fun computeAcceptKey(secWebSocketKey: String): String {
            val sha1 = MessageDigest.getInstance("SHA-1")
                .digest((secWebSocketKey + WS_GUID).toByteArray(StandardCharsets.US_ASCII))
            return Base64.getEncoder().encodeToString(sha1)
        }
    }
}
