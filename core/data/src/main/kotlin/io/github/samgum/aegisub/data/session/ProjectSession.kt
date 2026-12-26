package io.github.samgum.aegisub.data.session

import io.github.samgum.aegisub.domain.model.AssAttachment
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 一个字幕工程的共享编辑会话：单一 script 数据源 + 撤销栈 + 防抖回写。
 * 编辑器屏与预览屏通过 [ProjectSessionManager.open] 拿到同一实例，
 * 任何一端编辑，两端订阅的 [script] 自动一致。
 *
 * 加载是异步的：构造后 [script] 为 null，加载完成才有值；[errorMessage] 非空表示加载失败。
 *
 * @author 伤感咩吖
 */
interface ProjectSession {
    val projectId: Long

    /** 当前脚本；null 表示尚未加载完成。 */
    val script: StateFlow<AssScript?>

    /** 加载错误信息；null 表示无错误。 */
    val errorMessage: StateFlow<String?>

    val canUndo: StateFlow<Boolean>
    val canRedo: StateFlow<Boolean>

    /** 当前可撤销操作的人类可读描述（无可撤销步骤时为 null）。 */
    val undoDescription: StateFlow<String?>
        get() = MutableStateFlow(null)

    /** 当前可重做操作的人类可读描述（无可重做步骤时为 null）。 */
    val redoDescription: StateFlow<String?>
        get() = MutableStateFlow(null)

    /** 对指定 id 的事件应用变换，产出新不可变脚本并入撤销栈（触发防抖回写）。 */
    fun editEvent(eventId: Long, transform: (AssEvent) -> AssEvent)

    fun editEvent(eventId: Long, description: String, transform: (AssEvent) -> AssEvent) =
        editEvent(eventId, transform)

    /** 对所有事件逐条应用变换，一次提交（一个撤销点，用于查找替换等批量编辑）。 */
    fun editAllEvents(transform: (AssEvent) -> AssEvent)

    fun editAllEvents(description: String, transform: (AssEvent) -> AssEvent) =
        editAllEvents(transform)

    /** 对整个事件列表应用任意变换（可增删、改顺序），一次提交（一个撤销点，用于删除空行/时间偏移等）。 */
    fun editEvents(transform: (List<AssEvent>) -> List<AssEvent>)

    fun editEvents(description: String, transform: (List<AssEvent>) -> List<AssEvent>) =
        editEvents(transform)

    /** 对整个样式列表应用任意变换（增删改），一次提交（一个撤销点，用于样式编辑器）。 */
    fun editStyles(transform: (List<AssStyle>) -> List<AssStyle>)

    fun editStyles(description: String, transform: (List<AssStyle>) -> List<AssStyle>) =
        editStyles(transform)

    /** 对整个 [Script Info] 键值列表应用任意变换（增删改），一次提交（一个撤销点，用于脚本属性编辑）。 */
    fun editInfo(transform: (List<AssInfo>) -> List<AssInfo>)

    fun editInfo(description: String, transform: (List<AssInfo>) -> List<AssInfo>) =
        editInfo(transform)

    /** 对内嵌附件（`[Fonts]` / `[Graphics]`）列表应用变换，一次提交（一个撤销点）。 */
    fun editAttachments(
        description: String = "attachments",
        transform: (List<AssAttachment>) -> List<AssAttachment>,
    ) {}

    /** 对整个脚本应用任意变换（事件+样式+信息），一次提交（一个撤销点，用于分辨率重采样等整脚本操作）。 */
    fun editScript(transform: (AssScript) -> AssScript)

    fun editScript(description: String, transform: (AssScript) -> AssScript) =
        editScript(transform)

    /**
     * 用序列化内容覆盖当前脚本，作为一个新的撤销点入栈（用于「历史版本恢复」）。
     * 解析失败时忽略。不重置撤销历史——恢复后仍可撤销回恢复前状态。
     */
    fun restoreFromContent(content: String)

    fun undo()
    fun redo()

    /** 立即回写未保存的改动（离开页面时调用，避免丢掉防抖窗口内的编辑）。 */
    fun flush() {}

    /** 关闭会话：释放撤销栈与自动保存（工程被删除时调用）。 */
    fun close() {}

    /** 同步写盘后关闭会话（离开工作台时调用，释放撤销栈；重新打开工程会得到新会话）。 */
    fun closeAndFlush() {}
}
