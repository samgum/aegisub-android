package io.github.samgum.aegisub.data.session

import io.github.samgum.aegisub.data.repository.ProjectRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 按 projectId 缓存 [ProjectSession]：编辑器屏与预览屏 [open] 同一 projectId 拿到同一实例，
 * 从而共享 script 数据源与撤销栈。@Singleton 进程级缓存。
 *
 * 每个会话持有最多 100 个版本的撤销栈与一条自动保存协程，因此工程被删除时必须调用 [close] 回收，
 * 否则反复打开/删除会让内存与协程持续累积。
 *
 * @author 伤感咩吖
 */
@Singleton
class ProjectSessionManager @Inject constructor(
    private val repo: ProjectRepository,
) {
    private val sessions = mutableMapOf<Long, ProjectSession>()

    /** 返回（或创建并启动）projectId 对应的共享会话。线程安全。 */
    fun open(projectId: Long): ProjectSession = synchronized(sessions) {
        sessions.getOrPut(projectId) {
            lateinit var session: ProjectSessionImpl
            session = ProjectSessionImpl(
                projectId = projectId,
                repo = repo,
                onClose = {
                    synchronized(sessions) {
                        if (sessions[projectId] === session) sessions.remove(projectId)
                    }
                },
            )
            session.start()
            session
        }
    }

    /** 关闭并移除会话（工程删除后调用）。不存在时无操作。 */
    fun close(projectId: Long) = synchronized(sessions) {
        sessions.remove(projectId)?.close()
        Unit
    }

    /** 当前缓存的会话数（用于测试/调试）。 */
    fun sessionCount(): Int = synchronized(sessions) { sessions.size }
}
