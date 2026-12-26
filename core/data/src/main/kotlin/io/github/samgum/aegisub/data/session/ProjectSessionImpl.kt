package io.github.samgum.aegisub.data.session

import io.github.samgum.aegisub.data.repository.ProjectRepository
import io.github.samgum.aegisub.domain.format.AssFormat
import io.github.samgum.aegisub.domain.format.FormatRegistry
import io.github.samgum.aegisub.domain.model.AssAttachment
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.undo.SnapshotUndoStack
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [ProjectSession] 默认实现：复刻自原 EditorViewModel 的编辑/撤销/防抖回写语义。
 *
 * - [start] 异步从 repo 读 content → 解析 → 分配稳定 event.id 与规范化 row → 挂 SnapshotUndoStack
 * - [editEvent]/[editEvents]/[editAttachments]/[undo]/[redo] 操作 stack、同步撤销描述并推 [script]，触发防抖回写
 * - 防抖 [AUTOSAVE_DEBOUNCE_MS] 回写 Room，跳过加载首版本
 *
 * @author 伤感咩吖
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal class ProjectSessionImpl(
    override val projectId: Long,
    private val repo: ProjectRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val onClose: (() -> Unit)? = null,
) : ProjectSession {

    /**
     * 独立 scope（Main.immediate）：防抖收集长期运行，不挂调用方的 runTest scope，
     * 避免测试结束时「collect 永久挂起」被判为未完成协程。测试通过 Dispatchers.setMain 注入 TestDispatcher 推进虚拟时间。
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var stack: SnapshotUndoStack<AssScript>? = null

    private val _script = MutableStateFlow<AssScript?>(null)
    override val script: StateFlow<AssScript?> = _script.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    override val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    override val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    override val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private val _undoDescription = MutableStateFlow<String?>(null)
    override val undoDescription: StateFlow<String?> = _undoDescription.asStateFlow()
    private val _redoDescription = MutableStateFlow<String?>(null)
    override val redoDescription: StateFlow<String?> = _redoDescription.asStateFlow()

    /** 自上次回写以来是否有改动；[flush] 据此决定是否需要立即保存。 */
    @Volatile
    private var dirty = false
    /** 单调递增的编辑版本号；只有写盘完成时版本号未变才清零 [dirty]，避免保存期间新编辑丢失。 */
    @Volatile
    private var editRevision = 0L
    private val _revision = MutableStateFlow(0L)
    private val saveMutex = Mutex()
    private var lastSavedRevision = 0L
    @Volatile
    private var closed = false
    /** 最近一次"仅改正文"的编辑（事件 id, 时间），用于合并连续输入。 */
    private var lastTextEdit: Pair<Long, Long>? = null

    init {
        // 防抖回写：编辑版本号变化后（跳过初始版本 0）回写 Room，避免 distinctUntilChanged 在 S1->S2(flushed)->S1(undo) 时丢弃回写
        scope.launch {
            _revision
                .drop(1)
                .debounce(AUTOSAVE_DEBOUNCE_MS)
                .collect {
                    val current = stack?.current ?: _script.value ?: return@collect
                    // flush() 已经写过盘时不再重复保存
                    if (dirty) save(current, editRevision)
                }
        }
    }

    /** 仅对 `row != index` 的事件执行轻量 copy，已对齐的实例零拷贝直通（保留 lazy 缓存）。 */
    private fun normalizeEventRows(events: List<AssEvent>): List<AssEvent> {
        var hasMismatch = false
        for (i in events.indices) {
            if (events[i].row != i) {
                hasMismatch = true
                break
            }
        }
        if (!hasMismatch) return events
        return events.mapIndexed { idx, e -> if (e.row == idx) e else e.copy(row = idx) }
    }

    private fun normalizeScriptRows(script: AssScript): AssScript {
        val normalized = normalizeEventRows(script.events)
        return if (normalized === script.events) script else script.withEvents(normalized)
    }

    private suspend fun save(script: AssScript, revision: Long) {
        if (closed) return
        runCatching {
            withContext(computeDispatcher) {
                val serialized = AssFormat.write(script)
                saveMutex.withLock {
                    if (closed || revision < lastSavedRevision) return@withLock
                    repo.updateContent(projectId, serialized, System.currentTimeMillis())
                    lastSavedRevision = revision
                    if (editRevision == revision) dirty = false
                }
            }
        }
    }

    /** 立即回写未保存的改动（在离开页面 / 进程即将被回收时调用，避免丢掉防抖窗口内的编辑）。 */
    override fun flush() {
        val s = stack ?: return
        if (!dirty) return
        val snapshot = s.current
        val revision = editRevision
        scope.launch { save(snapshot, revision) }
    }

    /** 立即写盘再关闭：flush() 是异步的，紧接着 close() 会取消那次保存，所以这里同步等待 Room 写完。 */
    override fun closeAndFlush() {
        if (closed) return
        val snapshot = stack?.current
        val revision = editRevision
        if (dirty && snapshot != null) kotlinx.coroutines.runBlocking { save(snapshot, revision) }
        close()
    }

    /** 关闭会话：取消自动保存并释放撤销栈。 */
    override fun close() {
        if (closed) return
        closed = true
        onClose?.invoke()
        scope.cancel()
        stack = null
    }

    /** 触发异步加载。由 [ProjectSessionManager.open] 调用；幂等（重复调用仅加载一次）。 */
    fun start() {
        if (stack != null || _errorMessage.value != null) return
        scope.launch {
            try {
                val content = repo.getContent(projectId)
                val parsed = FormatRegistry.detect(content)?.read(content) ?: AssScript.default()
                val script = parsed.withEvents(
                    parsed.events.mapIndexed { i, e -> e.copy(id = i.toLong(), row = i) },
                )
                stack = SnapshotUndoStack(script)
                _script.value = script
                syncFlags()
            } catch (e: Exception) {
                _errorMessage.value = e.message ?: "Failed to load project"
            }
        }
    }

    override fun editEvent(eventId: Long, transform: (AssEvent) -> AssEvent) {
        editEvent(eventId, "edit", transform)
    }

    override fun editEvent(eventId: Long, description: String, transform: (AssEvent) -> AssEvent) {
        val s = stack ?: return
        val current = s.current
        var textOnly = true
        val newEvents = current.events
            .map {
                if (it.id != eventId) it
                else transform(it).also { n -> if (n.copy(text = it.text) != it) textOnly = false }
            }
            .toPersistentList()
        val newScript = current.withEvents(newEvents)
        // 与桌面 Aegisub 一致：连续输入正文是一个撤销点（桌面在回车/失焦时才提交）。
        // 同一事件、仅改正文、且距上次输入不超过 [COALESCE_WINDOW_MS] 时合并到上一步。
        val now = clock()
        val last = lastTextEdit
        // 只有上一步确实可撤销时才合并，否则（例如撤销后立刻继续输入）会把原文本永久丢掉
        if (textOnly && s.canUndo && last != null && last.first == eventId && now - last.second <= COALESCE_WINDOW_MS) {
            if (newScript != s.current) {
                s.amend(newScript)
                markDirty(s.current)
            }
        } else {
            commit(newScript, description)
        }
        lastTextEdit = if (textOnly) eventId to now else null
    }

    override fun editAllEvents(transform: (AssEvent) -> AssEvent) {
        editEvents("edit") { events -> events.map(transform) }
    }

    override fun editAllEvents(description: String, transform: (AssEvent) -> AssEvent) {
        editEvents(description) { events -> events.map(transform) }
    }

    override fun editEvents(transform: (List<AssEvent>) -> List<AssEvent>) {
        editEvents("edit", transform)
    }

    override fun editEvents(description: String, transform: (List<AssEvent>) -> List<AssEvent>) {
        lastTextEdit = null
        val s = stack ?: return
        val current = s.current
        val normalized = normalizeEventRows(transform(current.events)).toPersistentList()
        commit(current.withEvents(normalized), description)
    }

    override fun editStyles(transform: (List<AssStyle>) -> List<AssStyle>) {
        editStyles("styles", transform)
    }

    override fun editStyles(description: String, transform: (List<AssStyle>) -> List<AssStyle>) {
        lastTextEdit = null
        val s = stack ?: return
        val current = s.current
        val newStyles = transform(current.styles).toPersistentList()
        commit(current.withStyles(newStyles), description)
    }

    override fun editInfo(transform: (List<AssInfo>) -> List<AssInfo>) {
        editInfo("info", transform)
    }

    override fun editInfo(description: String, transform: (List<AssInfo>) -> List<AssInfo>) {
        lastTextEdit = null
        val s = stack ?: return
        val current = s.current
        val newInfo = transform(current.info).toPersistentList()
        commit(current.withInfo(newInfo), description)
    }

    override fun editAttachments(
        description: String,
        transform: (List<AssAttachment>) -> List<AssAttachment>,
    ) {
        lastTextEdit = null
        val s = stack ?: return
        val current = s.current
        val newAttachments = transform(current.attachments).toPersistentList()
        commit(current.withAttachments(newAttachments), description)
    }

    override fun editScript(transform: (AssScript) -> AssScript) {
        editScript("edit", transform)
    }

    override fun editScript(description: String, transform: (AssScript) -> AssScript) {
        lastTextEdit = null
        val s = stack ?: return
        commit(normalizeScriptRows(transform(s.current)), description)
    }

    override fun restoreFromContent(content: String) {
        lastTextEdit = null
        val s = stack ?: return
        try {
            val parsed = FormatRegistry.detect(content)?.read(content) ?: AssScript.default()
            val withIds = parsed.withEvents(
                parsed.events.mapIndexed { i, e -> e.copy(id = i.toLong(), row = i) },
            )
            // 作为新撤销点提交（复用 commit 路径，触发防抖回写）
            commit(withIds, "restore")
        } catch (e: Exception) {
            // 解析失败：忽略，保持当前脚本不变
        }
    }

    private fun commit(newScript: AssScript, description: String = "edit") {
        val s = stack ?: return
        // 内容未变化：不产生撤销点、不触发自动保存
        if (newScript == s.current) return
        s.commit(newScript, description)
        markDirty(s.current)
    }

    override fun undo() {
        lastTextEdit = null
        val s = stack ?: return
        s.undo()?.let { markDirty(it) }
    }

    override fun redo() {
        lastTextEdit = null
        val s = stack ?: return
        s.redo()?.let { markDirty(it) }
    }

    private fun markDirty(nextScript: AssScript) {
        val rev = ++editRevision
        dirty = true
        _script.value = nextScript
        _revision.value = rev
        syncFlags()
    }

    private fun syncFlags() {
        val s = stack
        _canUndo.value = s?.canUndo ?: false
        _canRedo.value = s?.canRedo ?: false
        _undoDescription.value = s?.undoDescription
        _redoDescription.value = s?.redoDescription
    }

    private companion object {
        const val AUTOSAVE_DEBOUNCE_MS = 800L
        const val COALESCE_WINDOW_MS = 1_500L
    }
}
