package io.github.samgum.aegisub.data.session

import io.github.samgum.aegisub.data.repository.Project
import io.github.samgum.aegisub.data.repository.ProjectRepository
import io.github.samgum.aegisub.domain.model.AssStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * ProjectSessionImpl：加载/编辑/撤销重做/防抖回写/错误态。
 *
 * @author 伤感咩吖
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProjectSessionImplTest {

    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private val assSample = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
        Style: Default,Arial,48,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,2,2,10,10,10,1

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Hello
    """.trimIndent()

    private fun session(repo: ProjectRepository): ProjectSessionImpl =
        ProjectSessionImpl(projectId = 42, repo = repo, computeDispatcher = dispatcher).also { it.start() }

    @Test fun loads_script_and_assigns_stable_ids() = runTest(dispatcher) {
        val s = session(FakeRepo(assSample))
        advanceUntilIdle()
        assertNull(s.errorMessage.value)
        assertEquals(1, s.script.value!!.events.size)
        assertEquals(0L, s.script.value!!.events.first().id)
    }

    @Test fun error_state_when_repo_throws() = runTest(dispatcher) {
        val s = session(FakeRepo(throwOnGet = true))
        advanceUntilIdle()
        assertTrue(s.errorMessage.value != null)
        assertEquals(null, s.script.value)
    }

    @Test fun editEvent_changes_event_and_enables_undo() = runTest(dispatcher) {
        val s = session(FakeRepo(assSample))
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        s.editEvent(id) { it.copy(text = "Changed") }
        assertEquals("Changed", s.script.value!!.events.first().text)
        assertTrue(s.canUndo.value)
        assertFalse(s.canRedo.value)
    }

    @Test fun undo_then_redo() = runTest(dispatcher) {
        val s = session(FakeRepo(assSample))
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        s.editEvent(id) { it.copy(text = "Changed") }
        s.undo()
        assertEquals("Hello", s.script.value!!.events.first().text)
        assertTrue(s.canRedo.value)
        s.redo()
        assertEquals("Changed", s.script.value!!.events.first().text)
        assertTrue(s.canUndo.value)
    }

    @Test fun first_version_not_saved() = runTest(dispatcher) {
        val repo = FakeRepo(assSample)
        val s = session(repo)
        advanceUntilIdle()
        assertEquals("加载首版本不应触发保存", 0, repo.saved.size)
    }

    @Test fun edits_debounced_then_saved() = runTest(dispatcher) {
        val repo = FakeRepo(assSample)
        val s = session(repo)
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        s.editEvent(id) { it.copy(text = "Changed") }
        advanceTimeBy(799)
        assertEquals("debounce 未满不应保存", 0, repo.saved.size)
        advanceTimeBy(2)
        advanceUntilIdle()
        assertEquals(1, repo.saved.size)
        assertTrue(repo.saved.first().contains("Changed"))
    }

    @Test fun editEvent_ignored_before_load() = runTest(dispatcher) {
        // 未加载就编辑：不崩，script 仍 null
        val s = ProjectSessionImpl(42, FakeRepo(assSample))
        s.editEvent(0) { it.copy(text = "x") } // start() 未调用
        advanceUntilIdle()
        // script 由 start 加载；此处未 start，保持 null
        assertEquals(null, s.script.value)
    }

    private val multiSample = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
        Style: Default,Arial,48,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,2,2,10,10,10,1

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Hello
        Dialogue: 0,0:00:04.00,0:00:06.00,Default,,0,0,0,,
        Dialogue: 0,0:00:07.00,0:00:09.00,Default,,0,0,0,,World
    """.trimIndent()

    @Test fun editEvents_filters_list_as_single_undo() = runTest(dispatcher) {
        val s = session(FakeRepo(multiSample))
        advanceUntilIdle()
        assertEquals(3, s.script.value!!.events.size)
        // 删除空行：列表级变换
        s.editEvents { events -> events.filter { it.text.isNotBlank() } }
        assertEquals(2, s.script.value!!.events.size)
        assertTrue(s.canUndo.value)
        // 单次撤销恢复全部
        s.undo()
        assertEquals(3, s.script.value!!.events.size)
        assertFalse(s.canUndo.value)
    }

    @Test fun editAllEvents_maps_every_event_single_undo() = runTest(dispatcher) {
        val s = session(FakeRepo(multiSample))
        advanceUntilIdle()
        // 批量改样式：逐条 map
        s.editAllEvents { it.copy(style = "Title") }
        s.script.value!!.events.forEach { assertEquals("Title", it.style) }
        s.undo()
        s.script.value!!.events.forEach { assertEquals("Default", it.style) }
    }

    @Test fun consecutive_text_edits_on_same_line_are_one_undo_step() = runTest(dispatcher) {
        val s = session(FakeRepo(assSample))
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        s.editEvent(id) { it.copy(text = "H") }
        s.editEvent(id) { it.copy(text = "He") }
        s.editEvent(id) { it.copy(text = "Hel") }
        assertEquals("Hel", s.script.value!!.events.first().text)
        s.undo()
        // 一次撤销回到输入前，而不是只退掉最后一个字符
        assertEquals("Hello", s.script.value!!.events.first().text)
        assertFalse(s.canUndo.value)
    }

    @Test fun text_edit_on_another_line_starts_a_new_undo_step() = runTest(dispatcher) {
        val s = session(FakeRepo(multiSample))
        advanceUntilIdle()
        val ids = s.script.value!!.events.map { it.id }
        val originalSecond = s.script.value!!.events[1].text
        s.editEvent(ids[0]) { it.copy(text = "A1") }
        s.editEvent(ids[1]) { it.copy(text = "B1") }
        s.editEvent(ids[0]) { it.copy(text = "A2") }
        s.undo()
        assertEquals("A1", s.script.value!!.events[0].text)
        s.undo()
        assertEquals(originalSecond, s.script.value!!.events[1].text)
    }

    @Test fun non_text_edits_are_not_merged() = runTest(dispatcher) {
        val s = session(FakeRepo(assSample))
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        s.editEvent(id) { it.copy(actor = "X") }
        s.editEvent(id) { it.copy(actor = "Y") }
        s.undo()
        assertEquals("X", s.script.value!!.events.first().actor)
    }

    @Test fun flush_writes_pending_edit_immediately() = runTest(dispatcher) {
        val repo = FakeRepo(assSample)
        val s = session(repo)
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        s.editEvent(id) { it.copy(text = "Saved now") }
        s.flush()
        advanceUntilIdle()
        assertEquals(1, repo.saved.size)
        assertTrue(repo.saved.first().contains("Saved now"))
    }

    @Test fun typing_again_after_undo_keeps_original_reachable() = runTest(dispatcher) {
        val s = session(FakeRepo(assSample))
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        s.editEvent(id) { it.copy(text = "H") }
        s.undo()
        assertEquals("Hello", s.script.value!!.events.first().text)
        s.editEvent(id) { it.copy(text = "He") }
        assertTrue("撤销后继续输入必须仍能回到原文", s.canUndo.value)
        s.undo()
        assertEquals("Hello", s.script.value!!.events.first().text)
    }

    @Test fun text_edit_after_a_list_operation_is_a_separate_step() = runTest(dispatcher) {
        val s = session(FakeRepo(assSample))
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        s.editEvent(id) { it.copy(text = "Changed") }
        s.editEvent(id) { it.copy(actor = "X") }
        s.editEvent(id) { it.copy(text = "Again") }
        s.undo()
        assertEquals("Changed", s.script.value!!.events.first().text)
        assertEquals("X", s.script.value!!.events.first().actor)
        s.undo()
        assertEquals("", s.script.value!!.events.first().actor)
    }

    @Test fun undo_is_persisted() = runTest(dispatcher) {
        val repo = FakeRepo(assSample)
        val s = session(repo)
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        s.editEvent(id) { it.copy(text = "Edited") }
        advanceTimeBy(801)
        advanceUntilIdle()
        assertEquals(1, repo.saved.size)
        s.undo()
        s.flush()
        advanceUntilIdle()
        assertEquals("撤销后必须写盘，否则重开工程会复活已撤销的修改", 2, repo.saved.size)
        assertTrue(repo.saved.last().contains("Hello"))
        assertFalse(repo.saved.last().contains("Edited"))
    }

    @Test fun editStyles_updates_and_single_undo() = runTest(dispatcher) {
        val s = session(FakeRepo(assSample))
        advanceUntilIdle()
        assertEquals(1, s.script.value!!.styles.size)
        assertEquals("Default", s.script.value!!.styles.first().name)
        // 改样式名 + 加新样式：列表级变换
        s.editStyles { it.map { st -> if (st.name == "Default") st.copy(name = "Renamed") else st } + AssStyle(name = "Title") }
        assertEquals(2, s.script.value!!.styles.size)
        assertEquals("Renamed", s.script.value!!.styles[0].name)
        assertEquals("Title", s.script.value!!.styles[1].name)
        assertTrue(s.canUndo.value)
        s.undo()
        assertEquals(1, s.script.value!!.styles.size)
        assertEquals("Default", s.script.value!!.styles.first().name)
    }

    @Test fun edit_during_in_flight_save_keeps_session_dirty() = runTest(dispatcher) {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val repo = object : FakeRepo(assSample) {
            override suspend fun updateContent(id: Long, content: String, now: Long) {
                if (saved.isEmpty()) gate.await()
                super.updateContent(id, content, now)
            }
        }
        val s = session(repo)
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        s.editEvent(id) { it.copy(text = "First") }
        s.flush()
        // 让第一次 save 挂起在 repo.updateContent 上
        advanceTimeBy(1)
        // 保存进行期间再次编辑
        s.editEvent(id) { it.copy(text = "Second") }
        // 放行第一次保存
        gate.complete(Unit)
        advanceUntilIdle()
        // 即使第一次保存成功，由于 editRevision 已递增，dirty 仍为 true，防抖或 flush 会保存第二次修改
        s.flush()
        advanceUntilIdle()
        assertTrue(repo.saved.last().contains("Second"))
    }

    @Test fun undo_back_to_initial_script_after_flushed_edit_is_autosaved() = runTest(dispatcher) {
        val repo = FakeRepo(assSample)
        val s = session(repo)
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        // S1 -> S2 (flushed) -> S1 (undo, relying purely on debounced autosave)
        s.editEvent(id) { it.copy(text = "Edited") }
        s.flush()
        s.undo()
        advanceTimeBy(801)
        advanceUntilIdle()
        assertEquals(2, repo.saved.size)
        assertTrue(repo.saved.last().contains("Hello"))
        assertFalse(repo.saved.last().contains("Edited"))
    }

    @Test fun concurrent_saves_are_serialized_and_never_clobber_newer_edit() = runTest(dispatcher) {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val repo = object : FakeRepo(assSample) {
            override suspend fun updateContent(id: Long, content: String, now: Long) {
                if (content.contains("First")) gate.await()
                super.updateContent(id, content, now)
            }
        }
        val s = session(repo)
        advanceUntilIdle()
        val id = s.script.value!!.events.first().id
        s.editEvent(id) { it.copy(text = "First") }
        s.flush()
        advanceTimeBy(1)
        // 第二次编辑并立即 flush：不能越过仍在写盘的第一次保存导致后完成的旧写盘覆盖新内容
        s.editEvent(id) { it.copy(text = "Second") }
        s.flush()
        advanceTimeBy(1)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, repo.saved.size)
        assertTrue(repo.saved[0].contains("First"))
        assertTrue(repo.saved[1].contains("Second"))
        assertEquals(
            io.github.samgum.aegisub.data.hotkeys.KeyCombo.UNBOUND_COMBO,
            io.github.samgum.aegisub.data.hotkeys.KeyCombo.decode(io.github.samgum.aegisub.data.hotkeys.KeyCombo.UNBOUND),
        )
    }

    private open class FakeRepo(
        private val content: String = "",
        private val throwOnGet: Boolean = false,
    ) : ProjectRepository {
        val saved = mutableListOf<String>()
        override fun observeProjects(): Flow<List<Project>> = flowOf(emptyList())
        override fun observeProject(id: Long): Flow<Project?> = flowOf(null)
        override suspend fun getContent(id: Long): String {
            if (throwOnGet) throw RuntimeException("boom")
            return content
        }
        override suspend fun createProject(name: String, format: String, content: String) = 0L
        override suspend fun updateContent(id: Long, content: String, now: Long) { saved.add(content) }
        override suspend fun delete(id: Long) {}
        override suspend fun touchLastOpened(id: Long, now: Long) {}
        override suspend fun getMediaUri(id: Long): String? = null
        override suspend fun setMediaUri(id: Long, mediaUri: String) {}
    }
}
