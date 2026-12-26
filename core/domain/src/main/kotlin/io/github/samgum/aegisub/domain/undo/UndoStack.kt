package io.github.samgum.aegisub.domain.undo

/**
 * 撤销/重做栈接口。T 须为不可变类型（结构共享由不可变集合保证）。
 *
 * @author 伤感咩吖
 */
interface UndoStack<T> {
    val current: T
    val canUndo: Boolean
    val canRedo: Boolean
    val undoDescription: String? get() = null
    val redoDescription: String? get() = null
    fun commit(next: T, description: String): Int
    /** 用 [next] 替换当前版本但不新增撤销点（用于把连续输入合并为一步）。 */
    fun amend(next: T)
    fun undo(): T?
    fun redo(): T?
}

/**
 * 基于快照的 CoW 实现：保存不可变版本引用及每步操作描述，有界环形缓冲。
 * 替代 Aegisub 原版整文件快照（10 万行会 OOM），结构共享使每次提交仅 O(差分)。
 */
class SnapshotUndoStack<T>(
    initial: T,
    private val limit: Int = 100,
) : UndoStack<T> {
    private data class Entry<T>(val state: T, val description: String?)

    private val past = ArrayDeque<Entry<T>>()
    private val future = ArrayDeque<Entry<T>>()
    private var currentDescription: String? = null

    override var current: T = initial
        private set

    override val canUndo: Boolean get() = past.isNotEmpty()
    override val canRedo: Boolean get() = future.isNotEmpty()
    override val undoDescription: String? get() = if (past.isEmpty()) null else currentDescription
    override val redoDescription: String? get() = future.lastOrNull()?.description

    override fun commit(next: T, description: String): Int {
        // 内容未变化时不产生撤销点，避免"切换了但没有效果"的操作污染撤销栈
        if (next == current) return past.size
        past.addLast(Entry(current, currentDescription))
        // limit = 最大可撤销深度：past 最多保留 limit 条历史版本
        while (past.size > limit) past.removeFirst()
        future.clear()
        current = next
        currentDescription = description
        return past.size
    }

    override fun amend(next: T) {
        if (next == current) return
        future.clear()
        current = next
    }

    override fun undo(): T? {
        if (past.isEmpty()) return null
        future.addLast(Entry(current, currentDescription))
        val prev = past.removeLast()
        current = prev.state
        currentDescription = prev.description
        return current
    }

    override fun redo(): T? {
        if (future.isEmpty()) return null
        past.addLast(Entry(current, currentDescription))
        val next = future.removeLast()
        current = next.state
        currentDescription = next.description
        return current
    }
}
