package io.github.samgum.aegisub.ui.workspace

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import io.github.samgum.aegisub.domain.automation.lua.LuaAutomation
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.domain.format.mkv.MatroskaDemuxer
import io.github.samgum.aegisub.domain.format.mkv.MkvSubtitleImport
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.samgum.aegisub.data.ai.AiAnalysisService
import io.github.samgum.aegisub.data.ai.PlatformChineseTransliterator
import io.github.samgum.aegisub.data.collab.CollabSessionController
import io.github.samgum.aegisub.data.repository.Bookmark
import io.github.samgum.aegisub.data.repository.BookmarkRepository
import io.github.samgum.aegisub.data.repository.ProjectRepository
import io.github.samgum.aegisub.data.repository.Snapshot
import io.github.samgum.aegisub.data.repository.SnapshotRepository
import io.github.samgum.aegisub.data.session.ProjectSession
import io.github.samgum.aegisub.data.session.ProjectSessionManager
import io.github.samgum.aegisub.data.settings.LayoutMode
import io.github.samgum.aegisub.data.settings.SettingsRepository
import io.github.samgum.aegisub.data.settings.TagDisplayMode
import io.github.samgum.aegisub.data.settings.UserSettings
import io.github.samgum.aegisub.domain.audio.SpectrogramData
import io.github.samgum.aegisub.domain.audio.Waveform
import io.github.samgum.aegisub.domain.automation.AutomationEngine
import io.github.samgum.aegisub.domain.collab.CollabRole
import io.github.samgum.aegisub.domain.collab.normalizeRoomCode
import io.github.samgum.aegisub.domain.edit.DeleteEmpty
import io.github.samgum.aegisub.domain.edit.ExportPipeline
import io.github.samgum.aegisub.domain.edit.FindReplaceStepper
import io.github.samgum.aegisub.domain.edit.FontsCollectorAnalyzer
import io.github.samgum.aegisub.domain.edit.FramerateConverter
import io.github.samgum.aegisub.domain.edit.FullTimingProcessor
import io.github.samgum.aegisub.domain.edit.KanjiTimer
import io.github.samgum.aegisub.domain.edit.KaraokeGenerator
import io.github.samgum.aegisub.domain.edit.KaraokeMode
import io.github.samgum.aegisub.domain.edit.KeyframesIo
import io.github.samgum.aegisub.domain.edit.LineOps
import io.github.samgum.aegisub.domain.edit.PasteOver
import io.github.samgum.aegisub.domain.edit.PasteOverFields
import io.github.samgum.aegisub.domain.edit.ResolutionResampler
import io.github.samgum.aegisub.domain.edit.ScriptInfoOps
import io.github.samgum.aegisub.domain.edit.SelectLines
import io.github.samgum.aegisub.domain.edit.SelectionOps
import io.github.samgum.aegisub.domain.edit.ShiftTarget
import io.github.samgum.aegisub.domain.edit.SortKey
import io.github.samgum.aegisub.domain.edit.SortLines
import io.github.samgum.aegisub.domain.edit.SortOrder
import io.github.samgum.aegisub.domain.edit.SortSelectedLines
import io.github.samgum.aegisub.domain.edit.StyleReplace
import io.github.samgum.aegisub.domain.edit.TextImportProcessor
import io.github.samgum.aegisub.domain.edit.TimePostProcess
import io.github.samgum.aegisub.domain.edit.TimeShift
import io.github.samgum.aegisub.domain.edit.TimecodesIo
import io.github.samgum.aegisub.domain.edit.VisualTags
import io.github.samgum.aegisub.domain.format.AssFormat
import io.github.samgum.aegisub.domain.format.SubtitleFormat
import io.github.samgum.aegisub.domain.format.WriteOptions
import io.github.samgum.aegisub.domain.model.AssAttachment
import io.github.samgum.aegisub.domain.model.AssColor
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AttachmentGroup
import io.github.samgum.aegisub.domain.model.DialogueBlock
import io.github.samgum.aegisub.domain.model.Margins
import io.github.samgum.aegisub.domain.preview.ActiveSubtitleResolver
import io.github.samgum.aegisub.domain.preview.SubtitleRenderInfo
import io.github.samgum.aegisub.domain.preview.TimingConstraints
import io.github.samgum.aegisub.domain.sgmy.ChineseConverter
import io.github.samgum.aegisub.domain.sgmy.FixCommonErrors
import io.github.samgum.aegisub.domain.sgmy.FuriganaAnnotator
import io.github.samgum.aegisub.domain.sgmy.LyricScrollGenerator
import io.github.samgum.aegisub.domain.sgmy.PairedPunctuationChecker
import io.github.samgum.aegisub.domain.sgmy.StitchTimings
import io.github.samgum.aegisub.domain.sgmy.StyleOverlapChecker
import io.github.samgum.aegisub.domain.sgmy.SubtitleOverflowDetector
import io.github.samgum.aegisub.domain.sgmy.SubtitleTextCleaner
import io.github.samgum.aegisub.domain.text.FindReplace
import io.github.samgum.aegisub.domain.time.SubTime
import io.github.samgum.aegisub.feature.preview.PlaybackState
import io.github.samgum.aegisub.feature.preview.VideoPlayer
import io.github.samgum.aegisub.feature.preview.audio.WaveformExtractor
import io.github.samgum.aegisub.feature.preview.components.VisualToolMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import javax.inject.Inject
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * 桌面 Aegisub 视图区域显示预设（对齐 `View -> Subs Only / Video+Subs / Audio+Subs / Full`）。
 */
enum class WorkspaceDisplayPreset {
    FULL,
    VIDEO_SUBS,
    AUDIO_SUBS,
    SUBS_ONLY,
}

sealed interface WorkspaceUiState {
    data object Loading : WorkspaceUiState
    data class Error(val message: String) : WorkspaceUiState
    data class Ready(
        val projectName: String,
        /** 顶栏显示用工程名（未命名/缺失工程时为资源回退），需在 Composable 中解析为字符串。 */
        val projectTitle: UiText,
        val script: AssScript,
        val hasMedia: Boolean,
        val playback: PlaybackState,
        val activeEventId: Long?,
        val currentVisibleEventId: Long?,
        val selectedIds: Set<Long>,
        val settings: UserSettings,
        val overflowMap: Map<Long, SubtitleOverflowDetector.OverflowResult>,
    ) : WorkspaceUiState
}

/** ViewModel 中面向用户的文案：资源字符串（带格式参数）或纯程序化字符串（文件名、数字等）。 */
sealed interface UiText {
    data class Resource(@androidx.annotation.StringRes val res: Int, val args: List<Any>) : UiText
    data class Raw(val value: String) : UiText
}

/**
 * 统一字幕工程工作台 ViewModel（彻底合并旧版割裂的 EditorViewModel + PreviewViewModel）：
 * 单一状态树同时驱动视频预览、8 模式可视化打字、可缩放音频打轴、语法高亮 ASS 编辑框、多列字幕网格，
 * 以及 `samgum/Aegisub` (SGMY) 全部独家工具与桌面端专业工具集。
 *
 * @author 伤感咩吖
 */
@HiltViewModel
@OptIn(FlowPreview::class)
class WorkspaceViewModel @Inject constructor(
    manager: ProjectSessionManager,
    private val projectRepo: ProjectRepository,
    private val settingsRepo: SettingsRepository,
    private val snapshotRepo: SnapshotRepository,
    private val bookmarkRepo: BookmarkRepository,
    private val player: VideoPlayer,
    private val extractor: WaveformExtractor,
    val aiService: AiAnalysisService,
    @ApplicationContext private val appContext: Context,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val rawProjectId: Long? = runCatching { savedStateHandle.get<Long>("projectId") }.getOrNull()
        ?: savedStateHandle.get<String>("projectId")?.toLongOrNull()
    val projectId: Long = rawProjectId?.takeIf { it > 0L } ?: -1L
    private val hasValidProjectId: Boolean = projectId > 0L
    private val sessionManager = manager
    private val session: ProjectSession = if (hasValidProjectId) {
        manager.open(projectId)
    } else {
        InvalidProjectSession("Invalid or missing projectId")
    }

    val videoPlayer: VideoPlayer get() = player

    val canUndo: StateFlow<Boolean> = session.canUndo
    val canRedo: StateFlow<Boolean> = session.canRedo

    val snapshots: StateFlow<List<Snapshot>> = snapshotRepo.observeSnapshots(projectId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val bookmarks: StateFlow<List<Bookmark>> = bookmarkRepo.observeBookmarks(projectId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _hasMedia = MutableStateFlow(false)
    private val _activeEventId = MutableStateFlow<Long?>(null)
    private val _selectedIds = MutableStateFlow<Set<Long>>(emptySet())

    private val _waveform = MutableStateFlow<Waveform?>(null)
    val waveform: StateFlow<Waveform?> = _waveform.asStateFlow()

    private val _spectrogram = MutableStateFlow<SpectrogramData?>(null)
    val spectrogram: StateFlow<SpectrogramData?> = _spectrogram.asStateFlow()

    private val _keyframesMs = MutableStateFlow<List<Long>>(emptyList())
    val keyframesMs: StateFlow<List<Long>> = _keyframesMs.asStateFlow()

    private val _timecodesMs = MutableStateFlow<List<Long>>(emptyList())
    val timecodesMs: StateFlow<List<Long>> = _timecodesMs.asStateFlow()

    private val _visualToolMode = MutableStateFlow(VisualToolMode.POSITION)
    val visualToolMode: StateFlow<VisualToolMode> = _visualToolMode.asStateFlow()

    private val _displayPreset = MutableStateFlow(WorkspaceDisplayPreset.FULL)
    val displayPreset: StateFlow<WorkspaceDisplayPreset> = _displayPreset.asStateFlow()

    private val _statusBanner = MutableStateFlow<UiText?>(null)
    val statusBanner: StateFlow<UiText?> = _statusBanner.asStateFlow()

    /** 工程名：[title] 用于顶栏显示，[fileName] 用于导出文件名（保持原有中文回退不变）。 */
    private data class ProjectName(val fileName: String, val title: UiText) {
        constructor(name: String) : this(name, UiText.Raw(name))
    }

    private val projectNameFlow = projectRepo.observeProject(projectId)
        .map { project ->
            project?.name?.let { ProjectName(it) }
                // 文件名用 ASCII：导出文件名不应随界面语言出现无法保存的字符；显示标题走资源
            ?: ProjectName("Subtitles #$projectId", UiText.Resource(R.string.vm_project_fallback_name, listOf(projectId)))
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ProjectName("Subtitles", UiText.Resource(R.string.vm_project_default_name, emptyList())))

    private val settingsFlow = settingsRepo.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    /** 按脚本与设置预计算 SGMY 溢出检测表（仅脚本或溢出开关变化时重算，解耦 25ms 播放 tick！）。 */
    private val overflowMapFlow = combine(session.script, settingsFlow) { script, settings ->
        if (script == null || !settings.highlightOverflow) {
            emptyMap()
        } else {
            buildMap(script.events.size) {
                for (ev in script.events) {
                    val res = SubtitleOverflowDetector.evaluate(ev, script, settings.cpsWarningThreshold)
                    if (res.isOverflowing || res.isHighCps) put(ev.id, res)
                }
            }
        }
    }.debounce(OVERFLOW_DEBOUNCE_MS)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** 事件 id 集合只在脚本变化时重建，避免 25ms 播放 tick 每次对全部事件做 O(n) 映射。 */
    private val eventIdSet: StateFlow<Set<Long>> = session.script
        .map { script -> script?.events?.mapTo(HashSet(script.events.size)) { it.id } ?: emptySet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** 脚本 [Fonts] 附件解包后的字体：键为小写字体族名（文件名去掉 SSA "_0" 标记与扩展名）。 */
    private val _embeddedFonts = MutableStateFlow<Map<String, FontFamily>>(emptyMap())
    val embeddedFonts: StateFlow<Map<String, FontFamily>> = _embeddedFonts.asStateFlow()
    private var embeddedFontsKey: String? = null
    private var embeddedFontsJob: Job? = null
    /** 内嵌字体解包后的文件（按小写字体族名索引，保留原始族名大小写与文件），供字体选择器与 Lua `text_extents` 使用。 */
    @Volatile
    private var embeddedFontFiles: Map<String, Pair<String, File>> = emptyMap()

    /** 音频提取任务：重新挂载/关闭媒体时取消，避免旧结果覆盖新结果。 */
    private var extractionJobs: List<Job> = emptyList()
    private var extractionGeneration = 0
    private var mkvProbeJob: Job? = null

    private val _autoPromptMkvDialog = MutableStateFlow(false)
    val autoPromptMkvDialog: StateFlow<Boolean> = _autoPromptMkvDialog.asStateFlow()

    fun consumeAutoPromptMkv() {
        _autoPromptMkvDialog.value = false
    }

    @Volatile
    private var collabInitialized = false
    val collabController: CollabSessionController by lazy {
        collabInitialized = true
        CollabSessionController()
    }

    /** 实时叠加字幕列表（支持 \move / \fad / \t / \kf 逐帧动态求值）。 */
    /** 视频区当前是否用 libass 精确预览（由 VideoStagePane 回写）；为 true 时不再逐帧跑内置解析器。 */
    private val _exactPreviewActive = MutableStateFlow(false)
    fun setExactPreviewActive(active: Boolean) { _exactPreviewActive.value = active }

    val activeSubtitles: StateFlow<List<SubtitleRenderInfo>> = combine(session.script, player.state, _exactPreviewActive) { script, pb, exact ->
        if (script == null || exact) emptyList()
        else ActiveSubtitleResolver.renderInfosInDrawOrder(script, pb.positionMs)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private data class CoreScriptBundle(
        val name: String,
        val title: UiText,
        val script: AssScript?,
        val error: String?,
        val hasMedia: Boolean,
        val settings: UserSettings,
    )

    private val coreBundle = combine(
        projectNameFlow,
        session.script,
        session.errorMessage,
        _hasMedia,
        settingsFlow,
    ) { name, script, error, hasMedia, settings ->
        CoreScriptBundle(name.fileName, name.title, script, error, hasMedia, settings)
    }

    val uiState: StateFlow<WorkspaceUiState> = combine(
        coreBundle,
        player.state,
        _activeEventId,
        _selectedIds,
        overflowMapFlow,
        eventIdSet,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val bundle = values[0] as CoreScriptBundle
        val pb = values[1] as PlaybackState
        val activeId = values[2] as Long?
        val selected = values[3] as Set<Long>
        val overflows = values[4] as Map<Long, SubtitleOverflowDetector.OverflowResult>
        val eventIds = values[5] as Set<Long>
        when {
            bundle.error != null -> WorkspaceUiState.Error(bundle.error)
            bundle.script == null -> WorkspaceUiState.Loading
            else -> {
                val events = bundle.script.events
                val resolvedActive = activeId?.takeIf { id -> id in eventIds }
                    ?: events.firstOrNull()?.id
                WorkspaceUiState.Ready(
                    projectName = bundle.name,
                    projectTitle = bundle.title,
                    script = bundle.script,
                    hasMedia = bundle.hasMedia,
                    playback = pb,
                    activeEventId = resolvedActive,
                    currentVisibleEventId = ActiveSubtitleResolver.activeEvent(bundle.script, pb.positionMs)?.id,
                    selectedIds = selected.intersect(eventIds),
                    settings = bundle.settings,
                    overflowMap = overflows,
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, WorkspaceUiState.Loading)

    init {
        if (hasValidProjectId) {
            viewModelScope.launch {
                projectRepo.touchLastOpened(projectId, System.currentTimeMillis())
                val uri = projectRepo.getMediaUri(projectId)
                if (uri != null) {
                    player.setMedia(uri)
                    _hasMedia.value = true
                    extractAudioAndKeyframes(uri)
                }
            }
        }
        viewModelScope.launch {
            settingsRepo.settings
                .map { it.hdrPreviewOptimize }
                .distinctUntilChanged()
                .collect { player.setHdrPreviewOptimize(it) }
        }
        // [Fonts] 内嵌字体：解包到缓存目录后交给预览渲染层，保证预览字体与压制结果一致
        viewModelScope.launch {
            session.script.collect { script -> loadEmbeddedFonts(script) }
        }
    }

    private fun loadEmbeddedFonts(script: AssScript?) {
        val fonts = script?.attachments.orEmpty().filter { it.group == AttachmentGroup.FONT }
        val key = fonts.joinToString("|") { "${it.fileName}:${attHash(it)}" }
        if (key == embeddedFontsKey) return
        embeddedFontsKey = key
        embeddedFontsJob?.cancel()
        if (fonts.isEmpty()) {
            _embeddedFonts.value = emptyMap()
            embeddedFontFiles = emptyMap()
            return
        }
        embeddedFontsJob = viewModelScope.launch(Dispatchers.IO) {
            val dir = File(appContext.cacheDir, "embedded-fonts").apply { mkdirs() }
            val map = HashMap<String, FontFamily>()
            val files = HashMap<String, Pair<String, File>>()
            val keep = HashSet<String>()
            for (att in fonts) {
                runCatching {
                    val file = File(dir, "${attHash(att)}-${att.displayFileName}")
                    keep += file.name
                    if (!file.exists() || file.length() == 0L) file.writeBytes(att.decodeBytes())
                    // 先用系统字体引擎校验文件确实是可解析的字体，再交给 Compose
                    android.graphics.Typeface.createFromFile(file)
                    val family = att.displayFileName.substringBeforeLast('.')
                    val keyLower = family.lowercase()
                    map[keyLower] = FontFamily(Font(file))
                    files[keyLower] = family to file
                }
            }
            // 清理不再属于当前脚本的旧字体文件，避免缓存目录无限增长
            dir.listFiles()?.forEach { if (it.name !in keep) runCatching { it.delete() } }
            // 同一脚本在解包期间被替换时丢弃本次结果
            if (key == embeddedFontsKey) { _embeddedFonts.value = map; embeddedFontFiles = files }
        }
    }

    private fun attHash(att: io.github.samgum.aegisub.domain.model.AssAttachment): Int =
        att.fileName.hashCode() * 31 + att.encodedData.hashCode()

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun postBanner(msg: String) {
        _statusBanner.value = UiText.Raw(msg)
    }

    fun postBanner(@StringRes res: Int, vararg args: Any) {
        _statusBanner.value = UiText.Resource(res, args.toList())
    }

    fun setVisualToolMode(mode: VisualToolMode) {
        _visualToolMode.value = mode
    }

    fun setDisplayPreset(preset: WorkspaceDisplayPreset) {
        _displayPreset.value = preset
    }

    fun cycleTagDisplayMode() {
        viewModelScope.launch {
            val cur = settingsFlow.value.tagDisplayMode
            val next = when (cur) {
                TagDisplayMode.SHOW_TAGS -> TagDisplayMode.SIMPLIFY_TAGS
                TagDisplayMode.SIMPLIFY_TAGS -> TagDisplayMode.HIDE_TAGS
                TagDisplayMode.HIDE_TAGS -> TagDisplayMode.SHOW_TAGS
            }
            settingsRepo.setTagDisplayMode(next)
            val label = when (next) {
                TagDisplayMode.SHOW_TAGS -> R.string.vm_tag_mode_show
                TagDisplayMode.SIMPLIFY_TAGS -> R.string.vm_tag_mode_simplify
                TagDisplayMode.HIDE_TAGS -> R.string.vm_tag_mode_hide
            }
            postBanner(label)
        }
    }

    fun setLayoutMode(mode: LayoutMode) {
        viewModelScope.launch { settingsRepo.setLayoutMode(mode) }
    }

    fun setAudioAutoScroll(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAudioAutoScroll(enabled) }
    }

    fun setAutoCommitTiming(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateTimingPrefs(autoCommit = enabled) }
    }

    fun setAutoNextOnCommit(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateTimingPrefs(autoNext = enabled) }
    }

    fun setAudioAmplitudeScale(scale: Float) {
        viewModelScope.launch { settingsRepo.setAudioAmplitudeScale(scale) }
    }

    // ---------------- 媒体与播放控制 ----------------

    fun attachMedia(uri: String) {
        viewModelScope.launch {
            projectRepo.setMediaUri(projectId, uri)
            player.setMedia(uri)
            _hasMedia.value = true
            extractAudioAndKeyframes(uri)
            probeMkvContainerOnAttach(uri)
        }
    }

    private fun probeMkvContainerOnAttach(uri: String) {
        mkvProbeJob?.cancel()
        val generation = extractionGeneration
        mkvProbeJob = viewModelScope.launch {
            val probed = withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = contentResolverFileName(uri)
                    val stream = appContext.contentResolver.openInputStream(Uri.parse(uri))
                        ?: return@runCatching null
                    val info = java.io.BufferedInputStream(stream).use { MatroskaDemuxer.readInfo(it) }
                    fileName to info
                }.getOrNull()
            }
            if (generation != extractionGeneration || probed == null) return@launch
            val (fileName, info) = probed
            if (info.subtitleTracks.isNotEmpty() || info.attachments.any { it.isFontAttachment() }) {
                _mkvImport.value = MkvImportState(
                    loading = false,
                    uri = uri,
                    fileName = fileName,
                    info = info,
                    error = null,
                )
                _autoPromptMkvDialog.value = true
            }
        }
    }

    fun closeMedia() {
        mkvProbeJob?.cancel()
        mkvProbeJob = null
        _autoPromptMkvDialog.value = false
        extractionJobs.forEach { it.cancel() }
        extractionJobs = emptyList()
        extractionGeneration++
        player.openDummyVideo()
        _hasMedia.value = false
        _waveform.value = null
        _spectrogram.value = null
        _keyframesMs.value = emptyList()
        _timecodesMs.value = emptyList()
        viewModelScope.launch { projectRepo.clearMediaUri(projectId) }
    }

    fun openDummyVideo(
        width: Int,
        height: Int,
        fps: Float,
        durationMs: Long,
        colorArgb: Int = 0xFF181E29.toInt(),
        checkerboard: Boolean = true,
    ) {
        // 与关闭媒体一致：取消上一段媒体的提取，避免迟到的波形/关键帧落到虚拟画布上
        mkvProbeJob?.cancel()
        mkvProbeJob = null
        _autoPromptMkvDialog.value = false
        extractionJobs.forEach { it.cancel() }
        extractionJobs = emptyList()
        extractionGeneration++
        _hasMedia.value = false
        _waveform.value = null
        _spectrogram.value = null
        _keyframesMs.value = emptyList()
        _timecodesMs.value = emptyList()
        player.openDummyVideo(width, height, fps, durationMs, colorArgb, checkerboard)
        postBanner(R.string.vm_dummy_video_enabled, width, height, fps.toString())
    }

    fun importTimecodesText(content: String) {
        val parsed = TimecodesIo.parseTimecodesMs(content)
        if (parsed.isNotEmpty()) {
            _timecodesMs.value = parsed
            postBanner(R.string.vm_timecodes_loaded, parsed.size)
        }
    }

    fun exportTimecodesText(): String {
        val existing = _timecodesMs.value
        if (existing.isNotEmpty()) return TimecodesIo.writeTimecodesV2(existing)
        val fps = player.state.value.fps.let { if (it > 0f) it.toDouble() else 23.976 }
        val dur = player.state.value.durationMs.coerceAtLeast(60_000L)
        val totalFrames = ((dur / 1000.0) * fps).toInt().coerceIn(1, 100_000)
        val generated = List(totalFrames) { f -> ((f * 1000.0) / fps).toLong() }
        return TimecodesIo.writeTimecodesV2(generated)
    }

    private fun extractAudioAndKeyframes(uri: String) {
        // 取消上一次的提取，并用代数令牌丢弃已启动但尚未完成的旧结果
        extractionJobs.forEach { it.cancel() }
        val generation = ++extractionGeneration
        _waveform.value = null
        _spectrogram.value = null
        _keyframesMs.value = emptyList()
        extractionJobs = listOf(
            viewModelScope.launch {
                val kfs = extractor.extractKeyframesMs(uri)
                if (kfs.isNotEmpty() && generation == extractionGeneration) _keyframesMs.value = kfs
            },
            viewModelScope.launch {
                val analysis = extractor.extractFull(uri, bucketCount = 4096, frameCount = 512, bins = 64)
                if (generation == extractionGeneration) {
                    _waveform.value = analysis?.waveform
                    _spectrogram.value = analysis?.spectrogram
                }
            },
        )
    }

    fun importKeyframesText(content: String) {
        val fps = player.state.value.fps.let { if (it > 0f) it.toDouble() else 23.976 }
        val parsed = KeyframesIo.parseKeyframesMs(content, fps)
        _keyframesMs.value = parsed
        postBanner(R.string.vm_keyframes_loaded, parsed.size)
    }

    fun exportKeyframesText(): String {
        val fps = player.state.value.fps.let { if (it > 0f) it.toDouble() else 23.976 }
        return KeyframesIo.writeKeyframesV1(_keyframesMs.value, fps)
    }

    fun playPause() {
        if (player.state.value.isPlaying) player.pause() else player.play()
    }

    fun seekTo(ms: Long) = player.seekTo(ms)

    fun seekRelative(deltaMs: Long) {
        val cur = player.state.value.positionMs
        val maxMs = player.state.value.durationMs.let { if (it > 0L) it else 36_000_000L }
        player.seekTo((cur + deltaMs).coerceIn(0L, maxMs))
    }

    fun frameStepForward() = player.seekNextFrame()
    fun frameStepBack() = player.seekPreviousFrame()

    fun setSpeed(rate: Float) = player.setSpeed(rate.coerceIn(0.25f, 4.0f))

    fun adjustSpeed(delta: Float) {
        val next = ((player.state.value.speed + delta) * 100f).toInt() / 100f
        setSpeed(next.coerceIn(0.25f, 4.0f))
    }

    /** 仿桌面 Aegisub `Play current line [R]`。 */
    fun playActiveLine() {
        val ev = activeEvent() ?: return
        player.playRange(ev.start.millis, ev.end.millis)
    }

    /** 播放当前行起始前 500ms（检查切入点）。 */
    fun playBeforeActiveLine() {
        val ev = activeEvent() ?: return
        player.playRange((ev.start.millis - 500L).coerceAtLeast(0L), ev.start.millis)
    }

    /** 播放当前行结束后 500ms（检查切出点）。 */
    fun playAfterActiveLine() {
        val ev = activeEvent() ?: return
        player.playRange(ev.end.millis, ev.end.millis + 500L)
    }

    /** 播放当前行首 500ms。 */
    fun playFirst500ms() {
        val ev = activeEvent() ?: return
        player.playRange(ev.start.millis, minOf(ev.end.millis, ev.start.millis + 500L))
    }

    /** 播放当前行末 500ms。 */
    fun playLast500ms() {
        val ev = activeEvent() ?: return
        player.playRange(maxOf(ev.start.millis, ev.end.millis - 500L), ev.end.millis)
    }

    fun stopMediaPlayback() {
        player.pause()
    }

    fun playToEndOfMedia() {
        val dur = player.state.value.durationMs
        val cur = activeEvent()?.start?.millis ?: player.state.value.positionMs
        if (dur > cur) player.playRange(cur, dur)
    }

    // ---------------- 选择与行导航 ----------------

    private fun activeEvent(): AssEvent? {
        val s = session.script.value ?: return null
        val id = _activeEventId.value
        return s.events.firstOrNull { it.id == id } ?: s.events.firstOrNull()
    }

    fun selectEvent(eventId: Long, seekMedia: Boolean = true) {
        _activeEventId.value = eventId
        val events = session.script.value?.events
        val idx = events?.indexOfFirst { it.id == eventId } ?: -1
        if (seekMedia && _hasMedia.value && idx >= 0) {
            events?.getOrNull(idx)?.let { ev ->
                player.seekTo(ev.start.millis)
            }
        }
        if (collabInitialized && collabController.connectionState.value == CollabSessionController.ConnectionState.CONNECTED) {
            collabController.updatePresence(eventId, idx, player.state.value.positionMs)
        }
    }

    fun stepPrevEvent(seekMedia: Boolean) {
        val events = session.script.value?.events ?: return
        if (events.isEmpty()) return
        val idx = events.indexOfFirst { it.id == _activeEventId.value }
        val target = if (idx > 0) events[idx - 1] else events.first()
        selectEvent(target.id, seekMedia = seekMedia)
    }

    fun stepNextEvent(seekMedia: Boolean) {
        val events = session.script.value?.events ?: return
        if (events.isEmpty()) return
        val idx = events.indexOfFirst { it.id == _activeEventId.value }
        val target = if (idx in 0 until events.lastIndex) events[idx + 1] else events.last()
        selectEvent(target.id, seekMedia = seekMedia)
    }

    fun selectPrevEvent() = stepPrevEvent(seekMedia = true)

    fun selectNextEvent() = stepNextEvent(seekMedia = true)

    /** 仿桌面 Aegisub `Commit & Next [G / Enter]`：确认当前行并前进到下一行（若在末行则自动后插新行）。 */
    fun commitAndAdvance() {
        val events = session.script.value?.events ?: return
        if (events.isEmpty()) return
        val idx = events.indexOfFirst { it.id == _activeEventId.value }.let { if (it < 0) 0 else it }
        if (idx < events.lastIndex) {
            val next = events[idx + 1]
            _activeEventId.value = next.id
            if (_hasMedia.value && next.start.millis > 0L) player.seekTo(next.start.millis)
        } else {
            val prevEnd = events.last().end.millis
            session.editEvents { list ->
                LineOps.insertAfterAtVideoTime(list, list.lastIndex, prevEnd, 2_500L)
            }
            session.script.value?.events?.lastOrNull()?.let { _activeEventId.value = it.id }
        }
    }

    fun toggleSelection(eventId: Long) {
        val cur = _selectedIds.value
        _selectedIds.value = if (eventId in cur) cur - eventId else cur + eventId
        if (_activeEventId.value == null) _activeEventId.value = eventId
    }

    fun selectRangeTo(targetEventId: Long) {
        val events = session.script.value?.events ?: return
        val anchorId = _activeEventId.value ?: targetEventId
        val aIdx = events.indexOfFirst { it.id == anchorId }.takeIf { it >= 0 } ?: return
        val bIdx = events.indexOfFirst { it.id == targetEventId }.takeIf { it >= 0 } ?: return
        val range = minOf(aIdx, bIdx)..maxOf(aIdx, bIdx)
        _selectedIds.value = _selectedIds.value + range.map { events[it].id }
        _activeEventId.value = targetEventId
    }

    fun selectAll() {
        _selectedIds.value = session.script.value?.events?.map { it.id }?.toSet().orEmpty()
    }

    fun clearSelection() {
        _selectedIds.value = emptySet()
    }

    fun applySelectLinesCriteria(criteria: SelectLines.Criteria): Int {
        val events = session.script.value?.events ?: return 0
        val res = SelectLines.evaluate(events, _selectedIds.value, criteria)
        _selectedIds.value = res
        res.firstOrNull()?.let { _activeEventId.value = it }
        postBanner(R.string.vm_select_lines_matched, res.size)
        return res.size
    }

    // ---------------- 单行全字段编辑（Edit Box） ----------------

    fun updateActiveEvent(transform: (AssEvent) -> AssEvent) {
        val id = activeEvent()?.id ?: return
        session.editEvent(id, transform)
    }

    fun updateEventText(eventId: Long, text: String) {
        session.editEvent(eventId) { it.copy(text = text) }
    }

    fun updateEventsTextBatch(updates: Map<Long, String>) {
        if (updates.isEmpty()) return
        session.editEvents { list ->
            list.map { ev ->
                val updated = updates[ev.id]
                if (updated != null && updated != ev.text) ev.copy(text = updated) else ev
            }
        }
    }

    fun updateEventTimes(eventId: Long, startMs: Long, endMs: Long) {
        val durLimit = player.state.value.durationMs
        val (s, e) = TimingConstraints.constrain(SubTime.ofMillis(startMs), SubTime.ofMillis(endMs), durLimit)
        session.editEvent(eventId) { it.copy(start = s, end = e) }
    }

    fun updateEventStyle(eventId: Long, style: String) = session.editEvent(eventId) { it.copy(style = style) }
    fun updateEventActor(eventId: Long, actor: String) = session.editEvent(eventId) { it.copy(actor = actor) }
    fun updateEventEffect(eventId: Long, effect: String) = session.editEvent(eventId) { it.copy(effect = effect) }
    fun updateEventLayer(eventId: Long, layer: Int) = session.editEvent(eventId) { it.copy(layer = layer.coerceAtLeast(0)) }
    fun updateEventComment(eventId: Long, comment: Boolean) = session.editEvent(eventId) { it.copy(comment = comment) }
    fun updateEventMargins(eventId: Long, margins: Margins) = session.editEvent(eventId) { it.copy(margins = margins) }

    // ---------------- 打轴快捷操作 ----------------

    fun setStartToVideo() {
        val ev = activeEvent() ?: return
        val rawPos = player.state.value.positionMs
        val pos = if (settingsFlow.value.snapToKeyframes) {
            KeyframesIo.snapToNearest(rawPos, _keyframesMs.value, 140L)
        } else rawPos
        val newEnd = maxOf(ev.end.millis, pos + 200L)
        updateEventTimes(ev.id, pos, newEnd)
    }

    fun setEndToVideo(advanceAfter: Boolean = settingsFlow.value.autoNextOnCommit) {
        val ev = activeEvent() ?: return
        val rawPos = player.state.value.positionMs
        val pos = if (settingsFlow.value.snapToKeyframes) {
            KeyframesIo.snapToNearest(rawPos, _keyframesMs.value, 140L)
        } else rawPos
        val newStart = minOf(ev.start.millis, pos)
        updateEventTimes(ev.id, newStart, pos.coerceAtLeast(newStart + 50L))
        if (advanceAfter) selectNextEvent()
    }

    fun addLeadIn() {
        val ev = activeEvent() ?: return
        val leadIn = settingsFlow.value.defaultLeadInMs.toLong()
        updateEventTimes(ev.id, (ev.start.millis - leadIn).coerceAtLeast(0L), ev.end.millis)
    }

    fun addLeadOut() {
        val ev = activeEvent() ?: return
        val leadOut = settingsFlow.value.defaultLeadOutMs.toLong()
        updateEventTimes(ev.id, ev.start.millis, ev.end.millis + leadOut)
    }

    fun nudgeStart(deltaMs: Long) {
        val ev = activeEvent() ?: return
        updateEventTimes(ev.id, (ev.start.millis + deltaMs).coerceAtLeast(0L), ev.end.millis)
    }

    fun nudgeEnd(deltaMs: Long) {
        val ev = activeEvent() ?: return
        updateEventTimes(ev.id, ev.start.millis, (ev.end.millis + deltaMs).coerceAtLeast(ev.start.millis + 20L))
    }

    // ---------------- 可视化打字（8 模式全接入） ----------------

    fun setEventPos(x: Int, y: Int) = updateActiveEvent { it.copy(text = VisualTags.setPos(it.text, x, y)) }
    fun clearEventPos() = updateActiveEvent { it.copy(text = VisualTags.removePos(it.text)) }
    fun setEventMove(x1: Int, y1: Int, x2: Int, y2: Int, t1: Int = 0, t2: Int = 0) =
        updateActiveEvent {
            val nextText = if (t1 == 0 && t2 == 0) {
                VisualTags.setMovePreservingTimes(it.text, x1, y1, x2, y2)
            } else {
                VisualTags.setMove(it.text, x1, y1, x2, y2, t1, t2)
            }
            it.copy(text = nextText)
        }
    fun setEventMoveWithTimes(x1: Int, y1: Int, x2: Int, y2: Int, t1: Int, t2: Int) =
        updateActiveEvent { it.copy(text = VisualTags.setMove(it.text, x1, y1, x2, y2, t1, t2)) }
    fun clearEventMove() = updateActiveEvent { it.copy(text = VisualTags.removeMove(it.text)) }
    fun setEventRotationZ(deg: Int) = updateActiveEvent { it.copy(text = VisualTags.setRotation(it.text, deg)) }
    fun setEventRotation3d(frx: Int, fry: Int) = updateActiveEvent { it.copy(text = VisualTags.setRotation3d(it.text, frx, fry)) }
    fun setEventOrigin(x: Int, y: Int) = updateActiveEvent { it.copy(text = VisualTags.setOrigin(it.text, x, y)) }
    fun setEventScale(sx: Int, sy: Int) = updateActiveEvent { it.copy(text = VisualTags.setScale(it.text, sx, sy)) }
    fun setEventFade(fadeIn: Int, fadeOut: Int) = updateActiveEvent { it.copy(text = VisualTags.setFade(it.text, fadeIn, fadeOut)) }
    fun setEventClipRect(x1: Int, y1: Int, x2: Int, y2: Int, inverse: Boolean) =
        updateActiveEvent { it.copy(text = VisualTags.setClip(it.text, x1, y1, x2, y2, inverse)) }
    fun setEventVectorClip(clip: VisualTags.VectorClip) =
        updateActiveEvent { it.copy(text = VisualTags.setVectorClip(it.text, clip)) }
    fun clearEventClips() = updateActiveEvent {
        it.copy(text = VisualTags.removeVectorClip(VisualTags.removeClip(it.text)))
    }
    fun setInlineColor(slot: Int, color: AssColor) =
        updateActiveEvent { it.copy(text = VisualTags.setColorOverride(it.text, slot, color)) }

    // ---------------- 行级与多选操作（桌面右键菜单全齐） ----------------

    private fun targetIndices(): List<Int> {
        val events = session.script.value?.events ?: return emptyList()
        val sel = _selectedIds.value
        if (sel.isNotEmpty()) {
            return events.indices.filter { events[it].id in sel }
        }
        val actId = activeEvent()?.id ?: return emptyList()
        val idx = events.indexOfFirst { it.id == actId }
        return if (idx >= 0) listOf(idx) else emptyList()
    }

    fun insertLineBefore(atVideoTime: Boolean = false) {
        val posMs = player.state.value.positionMs
        session.editEvents { list ->
            val idx = list.indexOfFirst { it.id == _activeEventId.value }.let { if (it < 0) 0 else it }
            if (atVideoTime) LineOps.insertBeforeAtVideoTime(list, idx, posMs) else LineOps.insertBefore(list, idx)
        }
    }

    fun insertLineAfter(atVideoTime: Boolean = false) {
        val posMs = player.state.value.positionMs
        session.editEvents { list ->
            val idx = list.indexOfFirst { it.id == _activeEventId.value }.let { if (it < 0) list.lastIndex else it }
            if (atVideoTime) LineOps.insertAfterAtVideoTime(list, idx, posMs) else LineOps.insertAfter(list, idx)
        }
    }

    fun duplicateTargetLines() {
        val sel = _selectedIds.value
        if (sel.size >= 2) {
            session.editEvents { SelectionOps.duplicateByIds(it, sel) }
        } else {
            val id = activeEvent()?.id ?: return
            session.editEvents { list ->
                val idx = list.indexOfFirst { it.id == id }
                if (idx >= 0) LineOps.duplicate(list, idx) else list
            }
        }
    }

    fun deleteTargetLines() {
        val sel = _selectedIds.value
        val events = session.script.value?.events.orEmpty()
        if (sel.isNotEmpty()) {
            // 删除后把活动行移到最高被删行之后的第一个幸存行（否则最低被删行之前的最后一个），避免网格跳回第 1 行
            val firstDeletedIdx = events.indexOfFirst { it.id in sel }.coerceAtLeast(0)
            val lastDeletedIdx = events.indexOfLast { it.id in sel }.coerceAtLeast(0)
            val survivor = events.drop(lastDeletedIdx + 1).firstOrNull { it.id !in sel }
                ?: events.take(firstDeletedIdx).lastOrNull { it.id !in sel }
            session.editEvents { SelectionOps.deleteByIds(it, sel) }
            _selectedIds.value = emptySet()
            survivor?.let { _activeEventId.value = it.id }
        } else {
            val id = activeEvent()?.id ?: return
            val idx = events.indexOfFirst { it.id == id }
            if (idx < 0) return
            val neighbour = events.getOrNull(idx + 1) ?: events.getOrNull(idx - 1)
            session.editEvents { list ->
                val i = list.indexOfFirst { it.id == id }
                if (i >= 0) LineOps.delete(list, i) else list
            }
            neighbour?.let { _activeEventId.value = it.id }
        }
    }

    fun moveTargetLinesUp() {
        val sel = _selectedIds.value
        if (sel.isNotEmpty()) session.editEvents { SelectionOps.moveUpByIds(it, sel) }
        else {
            val id = activeEvent()?.id ?: return
            session.editEvents { list ->
                val idx = list.indexOfFirst { it.id == id }
                if (idx >= 0) LineOps.moveUp(list, idx) else list
            }
        }
    }

    fun moveTargetLinesDown() {
        val sel = _selectedIds.value
        if (sel.isNotEmpty()) session.editEvents { SelectionOps.moveDownByIds(it, sel) }
        else {
            val id = activeEvent()?.id ?: return
            session.editEvents { list ->
                val idx = list.indexOfFirst { it.id == id }
                if (idx >= 0) LineOps.moveDown(list, idx) else list
            }
        }
    }

    fun splitActiveLine(atVideoTime: Boolean = false) {
        val id = activeEvent()?.id ?: return
        val vMs = player.state.value.positionMs
        session.editEvents { list ->
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) list
            else if (atVideoTime) LineOps.splitAtVideoTime(list, idx, vMs)
            else LineOps.splitAtMidpoint(list, idx)
        }
    }

    fun splitActiveByKaraoke() {
        val id = activeEvent()?.id ?: return
        session.editEvents { list ->
            val idx = list.indexOfFirst { it.id == id }
            if (idx >= 0) LineOps.splitByKaraoke(list, idx) else list
        }
    }

    fun joinTargetLines(mode: JoinMode) {
        session.editEvents { list ->
            val idxs = targetIndices().let {
                if (it.size >= 2) it
                else {
                    val first = it.firstOrNull() ?: return@editEvents list
                    if (first + 1 < list.size) listOf(first, first + 1) else return@editEvents list
                }
            }
            when (mode) {
                JoinMode.CONCAT -> LineOps.joinConcatenate(list, idxs)
                JoinMode.KEEP_FIRST -> LineOps.joinKeepFirst(list, idxs)
                JoinMode.AS_KARAOKE -> LineOps.joinAsKaraoke(list, idxs)
                JoinMode.RECOMBINE -> LineOps.recombineLines(list, idxs)
            }
        }
        _selectedIds.value = emptySet()
    }

    enum class JoinMode { CONCAT, KEEP_FIRST, AS_KARAOKE, RECOMBINE }

    fun swapSelectedTwoLines() {
        val idxs = targetIndices()
        if (idxs.size == 2) {
            session.editEvents { LineOps.swapLines(it, idxs[0], idxs[1]) }
        }
    }

    fun makeTimesContinuous(changeEnd: Boolean) {
        val scopeIds = _selectedIds.value
        session.editEvents { LineOps.makeTimesContinuous(it, scopeIds, changeEnd) }
        postBanner(R.string.vm_times_continuous)
    }

    fun copySelectedLinesAsAss(): String {
        val events = session.script.value?.events ?: return ""
        val idxs = targetIndices()
        return idxs.mapNotNull { events.getOrNull(it)?.toLine() }.joinToString("\n")
    }

    fun cutSelectedLinesAsAss(): String {
        val copied = copySelectedLinesAsAss()
        if (copied.isNotEmpty()) deleteTargetLines()
        return copied
    }

    fun pasteAssOrTextLines(clipboardText: String) {
        if (clipboardText.isBlank()) return
        session.editEvents { list ->
            var nextId = (list.maxOfOrNull { it.id } ?: -1L) + 1L
            val parsed = clipboardText.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { raw ->
                    runCatching { AssEvent.parse(raw).copy(id = nextId++) }
                        .getOrElse { AssEvent(id = nextId++, text = raw) }
                }.toList()
            if (parsed.isEmpty()) return@editEvents list
            val insertAfterIdx = list.indexOfFirst { it.id == _activeEventId.value }.let { if (it < 0) list.lastIndex else it }
            list.toMutableList().apply { addAll((insertAfterIdx + 1).coerceIn(0, size), parsed) }
        }
    }

    fun sortLines(key: SortKey, order: SortOrder, selectedOnly: Boolean = false) {
        val sel = _selectedIds.value
        if (selectedOnly && sel.size >= 2) {
            session.editEvents { SortSelectedLines.apply(it, sel, key, order) }
            postBanner(R.string.vm_sorted_selected, sel.size)
        } else {
            session.editEvents { SortLines.apply(it, key, order) }
        }
    }

    private fun currentEffectiveFps(): Double =
        player.state.value.fps.takeIf { it > 0f }?.toDouble() ?: 23.976

    private fun msToFrameIndex(ms: Long, fps: Double, tcs: List<Long>): Int {
        val safeMs = ms.coerceAtLeast(0L)
        if (tcs.size >= 2) {
            if (safeMs <= tcs.first()) return 0
            if (safeMs >= tcs.last()) {
                val avgStep = (tcs.last() - tcs.first()).coerceAtLeast(1L).toDouble() / (tcs.size - 1)
                val extra = ((safeMs - tcs.last()) / avgStep).roundToLong().toInt()
                return (tcs.lastIndex + extra).coerceAtLeast(0)
            }
            var lo = 0
            var hi = tcs.lastIndex
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (tcs[mid] <= safeMs) lo = mid else hi = mid - 1
            }
            return lo
        }
        val safeFps = if (fps > 0.0) fps else 23.976
        return floor(((safeMs + 0.5) * safeFps) / 1_000.0).toInt().coerceAtLeast(0)
    }

    private fun currentKeyframesAsFrames(): List<Int> {
        val kfsMs = _keyframesMs.value
        if (kfsMs.isEmpty()) return emptyList()
        val fps = currentEffectiveFps()
        val tcs = _timecodesMs.value
        return kfsMs.map { ms -> msToFrameIndex(ms, fps, tcs) }.distinct().sorted()
    }

    /** 仿桌面 `Timing -> Shift Selection to Current Frame`（支持 CFR `fps` 与 VFR `timecodesMs`）。 */
    fun shiftSelectedToCurrentFrame() {
        val targetIds = _selectedIds.value.ifEmpty { setOfNotNull(activeEvent()?.id) }
        if (targetIds.isEmpty()) return
        val fps = currentEffectiveFps()
        val tcs = _timecodesMs.value
        val curMs = player.state.value.positionMs
        session.editEvents("shift-to-frame") { list ->
            io.github.samgum.aegisub.domain.edit.shiftToCurrentFrame(
                events = list,
                selectedIds = targetIds,
                currentMs = curMs,
                alignStart = true,
                fps = fps,
                timecodesMs = tcs,
            )
        }
        postBanner(R.string.vm_shift_to_video_done)
    }

    /** 仿桌面 `Timing -> Snap Selection to Scene`（对齐包围当前帧的前后两个关键帧边界）。 */
    fun snapSelectedToScene() {
        val kfFrames = currentKeyframesAsFrames()
        if (kfFrames.isEmpty()) {
            postBanner(R.string.vm_no_keyframes)
            return
        }
        val targetIds = _selectedIds.value.ifEmpty { setOfNotNull(activeEvent()?.id) }
        if (targetIds.isEmpty()) return
        val fps = currentEffectiveFps()
        val tcs = _timecodesMs.value
        val curMs = player.state.value.positionMs
        session.editEvents("snap-scene") { list ->
            io.github.samgum.aegisub.domain.edit.snapToScene(
                events = list,
                selectedIds = targetIds,
                currentMs = curMs,
                keyframesFrames = kfFrames,
                fps = fps,
                timecodesMs = tcs,
            )
        }
        postBanner(R.string.vm_snapped_scene)
    }

    /** 兼容旧调用入口：委托到帧级精确的 [shiftSelectedToCurrentFrame]。 */
    fun shiftSelectionToVideoTime() = shiftSelectedToCurrentFrame()

    /** 兼容旧调用入口：委托到支持多选与 VFR 的 [snapSelectedToScene]。 */
    fun snapActiveToScene() = snapSelectedToScene()

    // ---------------- Automation 4 自动化与 ASS 内嵌附件 ----------------

    fun runAutomationMacro(macro: AutomationEngine.BuiltinMacro) {
        val s = session.script.value ?: return
        val sel = _selectedIds.value
        when (macro) {
            AutomationEngine.BuiltinMacro.KARAOKE_TEMPLATER -> {
                val res = AutomationEngine.applyKaraokeTemplater(s)
                if (res.templateCount == 0) {
                    postBanner(R.string.vm_kara_templater_none)
                } else {
                    session.editScript { res.script }
                    postBanner(R.string.vm_kara_templater_done, res.templateCount, res.generatedLines)
                }
            }
            AutomationEngine.BuiltinMacro.CLEAN_TAGS -> {
                val (updated, count) = AutomationEngine.cleanTags(s.events, sel)
                if (count > 0) session.editEvents { updated }
                postBanner(R.string.vm_clean_tags_done, count)
            }
            AutomationEngine.BuiltinMacro.STRIP_TAGS -> {
                val (updated, count) = AutomationEngine.stripTags(s.events, sel)
                if (count > 0) session.editEvents { updated }
                postBanner(R.string.vm_strip_tags_done, count)
            }
            AutomationEngine.BuiltinMacro.ADD_EDGE_BLUR -> {
                val (updated, count) = AutomationEngine.addEdgeBlur(s.events, sel)
                if (count > 0) session.editEvents { updated }
                postBanner(R.string.vm_add_edge_blur_done, count)
            }
            AutomationEngine.BuiltinMacro.MAKE_FULLWIDTH -> {
                val (updated, count) = AutomationEngine.makeFullwidth(s.events, sel)
                if (count > 0) session.editEvents { updated }
                postBanner(R.string.vm_make_fullwidth_done, count)
            }
            AutomationEngine.BuiltinMacro.KARAOKE_AUTO_LEADIN -> {
                val (updated, count) = AutomationEngine.autoKaraokeLeadIn(s.events, sel)
                if (count > 0) session.editEvents { updated }
                postBanner(R.string.vm_kara_auto_leadin_done, count)
            }
            AutomationEngine.BuiltinMacro.SELECT_OVERLAPS -> {
                val overlaps = AutomationEngine.selectOverlaps(s.events, sel)
                _selectedIds.value = overlaps
                overlaps.firstOrNull()?.let { selectEvent(it, seekMedia = false) }
                if (overlaps.isEmpty()) postBanner(R.string.vm_no_overlaps)
                else postBanner(R.string.vm_overlaps_selected, overlaps.size)
            }
        }
    }

    fun insertKaraokeTemplateStarter() {
        val cur = activeEvent()
        val styleName = cur?.style ?: session.script.value?.styles?.firstOrNull()?.name ?: "Default"
        session.editEvents { list ->
            val nextId = (list.maxOfOrNull { it.id } ?: -1L) + 1L
            val tpl = AssEvent(
                id = nextId,
                comment = true,
                style = styleName,
                effect = "template syl",
                text = "{\\pos(\$x,\$y)\\fad(80,120)\\t(\$start,\$end,\\fscx120\\fscy120)\\t(\$end,!\$end+100!,\\fscx100\\fscy100)}",
            )
            val idx = list.indexOfFirst { it.id == _activeEventId.value }.coerceAtLeast(0)
            list.toMutableList().apply { add(idx.coerceAtMost(size), tpl) }
        }
        postBanner(R.string.vm_kara_template_inserted)
    }

    fun addAttachment(fileName: String, group: AttachmentGroup, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        viewModelScope.launch {
            // 多 MB 字体的 UUEncode 在后台线程完成，避免卡住主线程
            val att = withContext(Dispatchers.Default) { AssAttachment.fromBytes(fileName, group, bytes) }
            session.editAttachments("embed-attachment") { cur ->
                val filtered = cur.filterNot { it.fileName.equals(att.fileName, ignoreCase = true) }
                filtered + att
            }
            loadEmbeddedFonts(session.script.value)
            postBanner(R.string.vm_attachment_embedded, att.displayFileName)
        }
    }

    fun removeAttachment(fileName: String) {
        session.editAttachments("remove-attachment") { cur ->
            cur.filterNot { it.fileName == fileName }
        }
        loadEmbeddedFonts(session.script.value)
        postBanner(R.string.vm_attachment_removed)
    }

    fun embedAttachmentsBatch(group: AttachmentGroup, files: List<Pair<String, ByteArray>>) {
        val nonEmpty = files.filter { it.second.isNotEmpty() }
        if (nonEmpty.isEmpty()) return
        viewModelScope.launch {
            val encoded = withContext(Dispatchers.Default) {
                nonEmpty.map { (name, bytes) -> AssAttachment.fromBytes(name, group, bytes) }
            }
            val incomingDisplayLower = encoded.mapTo(HashSet()) { it.displayFileName.lowercase(Locale.ROOT) }
            val incomingRawLower = encoded.mapTo(HashSet()) { it.fileName.lowercase(Locale.ROOT) }
            session.editAttachments("embed-attachments") { current ->
                val retained = current.filterNot { att ->
                    att.group == group && (
                        att.displayFileName.lowercase(Locale.ROOT) in incomingDisplayLower ||
                            att.fileName.lowercase(Locale.ROOT) in incomingRawLower
                        )
                }
                retained + encoded
            }
            loadEmbeddedFonts(session.script.value)
            postBanner(R.string.wsp_p_vm_attachments_embedded_batch, encoded.size)
        }
    }

    fun deleteAttachmentsBatch(indices: Set<Int>) {
        if (indices.isEmpty()) return
        session.editAttachments("delete-attachments") { current ->
            current.filterIndexed { idx, _ -> idx !in indices }
        }
        loadEmbeddedFonts(session.script.value)
        postBanner(R.string.wsp_p_vm_attachments_deleted_batch, indices.size)
    }

    fun embedCollectedFonts(files: List<Pair<String, ByteArray>>) {
        val nonEmpty = files.filter { it.second.isNotEmpty() }
        if (nonEmpty.isEmpty()) return
        viewModelScope.launch {
            val curScript = session.script.value ?: return@launch
            val updatedScript = withContext(Dispatchers.Default) {
                FontsCollectorAnalyzer.embedFonts(curScript, nonEmpty)
            }
            session.editAttachments("embed-collected-fonts") { updatedScript.attachments }
            loadEmbeddedFonts(session.script.value)
            postBanner(R.string.wsp_p_vm_attachments_embedded_batch, nonEmpty.size)
        }
    }

    // ---------------- SGMY 特色工具全接入 ----------------

    fun applyFixCommonErrors(config: FixCommonErrors.Config): FixCommonErrors.Result {
        val current = session.script.value?.events.orEmpty()
        val scopedConfig = config
        val result = FixCommonErrors.apply(current, scopedConfig)
        // 严格复刻桌面 samgum/Aegisub：时间、文本、删空行分别作为独立撤销步提交
        if (result.timingChanged) session.editEvents { result.afterTimingEvents }
        if (result.textChanged) session.editEvents { result.afterTextEvents }
        if (result.rowsRemoved) {
            session.editEvents { result.finalEvents }
            val surviving = result.finalEvents.map { it.id }.toSet()
            _selectedIds.value = _selectedIds.value.intersect(surviving)
            if (_activeEventId.value !in surviving) {
                _activeEventId.value = result.finalEvents.firstOrNull()?.id
            }
        }
        if (result.totalFixed > 0) postBanner(R.string.vm_fix_common_errors_done, result.totalFixed)
        else postBanner(R.string.vm_fix_common_errors_none)
        return result
    }

    fun applyStitchTimings(config: StitchTimings.Config): Int {
        val current = session.script.value?.events.orEmpty()
        val fps = player.state.value.fps.toDouble()
        val res = StitchTimings.apply(current, config.copy(fps = fps))
        if (res.changedCount > 0) session.editEvents { res.events }
        if (res.changedCount > 0) postBanner(R.string.vm_stitch_done, res.changedCount)
        else postBanner(R.string.vm_stitch_none)
        return res.changedCount
    }

    fun analyzeStyleOverlaps(): StyleOverlapChecker.Report =
        StyleOverlapChecker.analyze(session.script.value?.events.orEmpty())

    fun applyTextCleanup(config: SubtitleTextCleaner.Config): SubtitleTextCleaner.Stats {
        val current = session.script.value?.events.orEmpty()
        val res = SubtitleTextCleaner.apply(current, config)
        if (res.stats.changedLines > 0) session.editEvents { res.events }
        postBanner(R.string.vm_text_cleanup_done, res.stats.checkedLines, res.stats.changedLines)
        return res.stats
    }

    fun applyChineseConversion(config: ChineseConverter.Config): ChineseConverter.Result {
        val current = session.script.value?.events.orEmpty()
        val res = ChineseConverter.apply(current, config, PlatformChineseTransliterator::convert)
        if (res.changedLines > 0) session.editEvents { res.events }
        postBanner(R.string.vm_chinese_convert_done, res.checkedLines, res.changedLines)
        return res
    }

    fun applyChineseVariant(variant: ChineseConverter.Variant, styleFilter: String?) {
        val current = session.script.value?.events.orEmpty()
        if (current.isEmpty()) return
        val sel = _selectedIds.value
        val selectionOnly = sel.isNotEmpty()
        var checked = 0
        var changed = 0
        val updated = current.map { event ->
            if (event.comment) return@map event
            if (selectionOnly && event.id !in sel) return@map event
            if (!styleFilter.isNullOrBlank() && event.style != styleFilter) return@map event
            checked++
            val blocks = DialogueBlock.parse(event.text).toMutableList()
            var lineChanged = false
            for (i in blocks.indices) {
                val b = blocks[i]
                if (b is DialogueBlock.Plain && b.text.isNotEmpty()) {
                    val converted = PlatformChineseTransliterator.convertVariant(b.text, variant)
                    if (converted != b.text) {
                        blocks[i] = DialogueBlock.Plain(converted)
                        lineChanged = true
                    }
                }
            }
            if (lineChanged) {
                changed++
                event.copy(text = DialogueBlock.toText(blocks))
            } else {
                event
            }
        }
        if (changed > 0) {
            session.editEvents("chinese-variant") { updated }
        }
        postBanner(R.string.vm_chinese_convert_done, checked, changed)
    }

    fun applyEventsReplaced(events: List<AssEvent>, description: String = "edit") {
        session.editEvents(description) { events }
        val surviving = events.mapTo(HashSet(events.size)) { it.id }
        _selectedIds.value = _selectedIds.value.intersect(surviving)
        if (_activeEventId.value !in surviving) {
            _activeEventId.value = events.firstOrNull()?.id
        }
    }

    fun checkPairedPunctuation(selectedOnly: Boolean, styleFilter: String?): PairedPunctuationChecker.Report {
        val ids = if (selectedOnly) _selectedIds.value else emptySet()
        return PairedPunctuationChecker.check(session.script.value?.events.orEmpty(), ids, styleFilter)
    }

    fun applyFurigana(readingsText: String, config: FuriganaAnnotator.Config): FuriganaAnnotator.Result {
        val s = session.script.value ?: return FuriganaAnnotator.Result(emptyList(), 0, 0, 0, 0)
        val res = FuriganaAnnotator.apply(s, readingsText, config)
        if (res.changedLines > 0) session.editEvents { res.events }
        postBanner(R.string.vm_furigana_done, res.annotatedLines)
        return res
    }

    fun generateLyricScroll(settings: LyricScrollGenerator.Settings): LyricScrollGenerator.Result {
        val s = session.script.value ?: return LyricScrollGenerator.Result(AssScript.default(), 0, 0)
        val res = LyricScrollGenerator.generate(s, settings, _selectedIds.value)
        if (res.generatedCount > 0) {
            session.editScript { res.script }
            postBanner(R.string.vm_lyric_scroll_done, res.sourceRowCount, res.generatedCount)
        } else {
            postBanner(R.string.vm_lyric_scroll_none)
        }
        return res
    }

    // ---------------- 桌面经典批量与工程工具 ----------------

    fun findNextMatch(
        query: String,
        field: FindReplaceStepper.TargetField,
        useRegex: Boolean,
        ignoreCase: Boolean,
    ): Boolean {
        val events = session.script.value?.events ?: return false
        val hitId = FindReplaceStepper.findNextEventId(events, _activeEventId.value, query, field, useRegex, ignoreCase)
        return if (hitId != null) {
            selectEvent(hitId)
            true
        } else {
            postBanner(R.string.vm_find_no_match)
            false
        }
    }

    fun replaceCurrentAndFindNext(
        query: String,
        replacement: String,
        field: FindReplaceStepper.TargetField,
        useRegex: Boolean,
        ignoreCase: Boolean,
    ) {
        val cur = activeEvent() ?: return
        val replaced = FindReplaceStepper.replaceInEvent(cur, query, replacement, field, useRegex, ignoreCase)
        if (replaced != cur) {
            session.editEvent(cur.id) { replaced }
        }
        findNextMatch(query, field, useRegex, ignoreCase)
    }

    fun replaceAll(
        query: String,
        replacement: String,
        useRegex: Boolean,
        ignoreCase: Boolean,
        selectedOnly: Boolean = false,
        field: FindReplaceStepper.TargetField = FindReplaceStepper.TargetField.TEXT,
    ) {
        val sel = _selectedIds.value
        session.editAllEvents { e ->
            if (selectedOnly && sel.isNotEmpty() && e.id !in sel) e
            else FindReplaceStepper.replaceInEvent(e, query, replacement, field, useRegex, ignoreCase)
        }
        postBanner(R.string.vm_replace_all_done)
    }

    fun shiftTimes(deltaMs: Long, target: ShiftTarget, onlyAfterActive: Boolean, selectedOnly: Boolean) {
        val fromStart = if (onlyAfterActive) activeEvent()?.start else null
        val sel = if (selectedOnly) _selectedIds.value else emptySet()
        session.editEvents { events ->
            if (sel.isEmpty()) TimeShift.apply(events, deltaMs, target, fromStart)
            else events.map { e ->
                if (e.id !in sel) e
                else if (fromStart != null && e.start < fromStart) e
                else TimeShift.apply(listOf(e), deltaMs, target, fromStart).first()
            }
        }
    }

    fun shiftTimesAdvanced(
        amount: Long,
        byFrames: Boolean,
        target: ShiftTarget,
        scope: TimeShift.Scope,
        shiftInlineTags: Boolean,
    ) {
        if (amount == 0L) return
        val fps = currentEffectiveFps()
        val tcs = _timecodesMs.value
        val effectiveSel = _selectedIds.value.ifEmpty { setOfNotNull(activeEvent()?.id) }
        session.editEvents("shift-times") { events ->
            if (byFrames) {
                TimeShift.shiftByFrames(
                    events = events,
                    deltaFrames = amount.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(),
                    fps = fps,
                    timecodesMs = tcs,
                    target = target,
                    scope = scope,
                    selectedIds = effectiveSel,
                    shiftInlineTags = shiftInlineTags,
                )
            } else {
                TimeShift.apply(
                    events = events,
                    deltaMs = amount,
                    target = target,
                    fromStart = null,
                    scope = scope,
                    selectedIds = effectiveSel,
                    shiftInlineTags = shiftInlineTags,
                )
            }
        }
        val entry = TimeShift.ShiftHistoryEntry(
            amount = amount,
            byFrames = byFrames,
            fps = fps,
            target = target,
            scope = scope,
            shiftInlineTags = shiftInlineTags,
            timestampEpochMs = System.currentTimeMillis(),
        )
        val nextJson = TimeShift.appendHistory(settingsFlow.value.shiftHistoryJson, entry)
        viewModelScope.launch { settingsRepo.setShiftHistoryJson(nextJson) }
        postBanner(R.string.wsp_p_vm_shift_applied)
    }

    fun clearShiftHistory() {
        viewModelScope.launch { settingsRepo.setShiftHistoryJson("") }
    }

    fun applyTimingPostProcess(leadInMs: Long, leadOutMs: Long, minGapMs: Long) {
        session.editEvents { list ->
            TimePostProcess.apply(list, leadInMs, leadOutMs, minGapMs)
        }
        postBanner(R.string.vm_timing_postprocess_done)
    }

    fun applyFullTimingProcessor(config: FullTimingProcessor.Config) {
        val kfs = _keyframesMs.value
        session.editEvents { list ->
            FullTimingProcessor.process(list, config.copy(keyframesMs = kfs))
        }
        postBanner(R.string.vm_full_timing_done)
    }

    fun resampleResolution(toW: Int, toH: Int, scalePos: Boolean, scaleBorders: Boolean) {
        val s = session.script.value ?: return
        val fromW = s.getScriptInfo("PlayResX")?.toIntOrNull()?.takeIf { it > 0 } ?: 384
        val fromH = s.getScriptInfo("PlayResY")?.toIntOrNull()?.takeIf { it > 0 } ?: 288
        resampleResolutionAdvanced(
            fromW = fromW,
            fromH = fromH,
            toW = toW,
            toH = toH,
            scalePositions = scalePos,
            scaleBorders = scaleBorders,
        )
    }

    fun resampleResolutionAdvanced(
        fromW: Int,
        fromH: Int,
        toW: Int,
        toH: Int,
        scalePositions: Boolean = true,
        scaleBorders: Boolean = true,
        aspectMode: ResolutionResampler.AspectMode = ResolutionResampler.AspectMode.STRETCH,
        margins: ResolutionResampler.MarginOffsets = ResolutionResampler.MarginOffsets(),
        sourceMatrix: ResolutionResampler.YCbCrMatrix = ResolutionResampler.YCbCrMatrix.NONE,
        destMatrix: ResolutionResampler.YCbCrMatrix = ResolutionResampler.YCbCrMatrix.NONE,
    ) {
        if (fromW <= 0 || fromH <= 0 || toW <= 0 || toH <= 0) return
        session.editScript("resample") { script ->
            ResolutionResampler.rescale(
                script = script,
                fromW = fromW,
                fromH = fromH,
                toW = toW,
                toH = toH,
                options = ResolutionResampler.Options(
                    scalePositions = scalePositions,
                    scaleBorders = scaleBorders,
                    aspectMode = aspectMode,
                    margins = margins,
                    sourceMatrix = sourceMatrix,
                    destMatrix = destMatrix,
                ),
            )
        }
        postBanner(R.string.vm_resample_done, fromW, fromH, toW, toH)
    }

    fun convertFramerate(fromFps: Double, toFps: Double) {
        session.editEvents { FramerateConverter.rescale(it, fromFps, toFps) }
        postBanner(R.string.vm_framerate_done)
    }

    fun applyScriptInfo(changes: Map<String, String>) {
        if (changes.isEmpty()) return
        val removableWhenBlank = setOf(
            "LayoutResX",
            "LayoutResY",
            "Original Editing",
            "Original Timing",
            "Synch Point",
            "Script Updated By",
            "Update Details",
        )
        session.editInfo("properties") { info ->
            var res = info
            for ((k, v) in changes) {
                res = if (v.isBlank() && k in removableWhenBlank) {
                    ScriptInfoOps.remove(res, k)
                } else {
                    ScriptInfoOps.set(res, k, v)
                }
            }
            res
        }
    }

    fun makeKaraokeOnActive(mode: KaraokeMode, useKf: Boolean) {
        val ev = activeEvent() ?: return
        session.editEvent(ev.id) { e -> e.copy(text = KaraokeGenerator.generateFromEvent(e, mode, useKf)) }
    }

    fun applyKanjiTimer(sourceStyle: String, targetStyle: String): Int {
        val current = session.script.value?.events.orEmpty()
        val (updated, count) = KanjiTimer.applyByStyles(current, sourceStyle, targetStyle)
        if (count > 0) session.editEvents { updated }
        postBanner(R.string.vm_kanji_timer_done, count)
        return count
    }

    fun analyzeFonts(): List<FontsCollectorAnalyzer.FontUsage> =
        session.script.value?.let { FontsCollectorAnalyzer.analyze(it) }.orEmpty()

    fun deleteEmptyLines() = session.editEvents { DeleteEmpty.apply(it) }

    fun replaceStyles(from: String, to: String, selectedOnly: Boolean) {
        val sel = if (selectedOnly) _selectedIds.value else emptySet()
        session.editEvents { list ->
            if (sel.isEmpty()) StyleReplace.apply(list, from, to)
            else list.map { if (it.id in sel && it.style == from) it.copy(style = to) else it }
        }
    }

    fun pasteOver(text: String, selectedFields: Set<PasteOverFields.Field> = PasteOverFields.PRESET_TEXT_ONLY) {
        val events = session.script.value?.events ?: return
        val ids = if (_selectedIds.value.isNotEmpty()) {
            events.filter { it.id in _selectedIds.value }.map { it.id }
        } else {
            val actIdx = events.indexOfFirst { it.id == _activeEventId.value }.coerceAtLeast(0)
            events.drop(actIdx).map { it.id }
        }
        val lines = text.replace("\r\n", "\n").split("\n").filter { it.isNotEmpty() }
        if (selectedFields == PasteOverFields.PRESET_TEXT_ONLY && lines.none { it.startsWith("Dialogue:", true) || it.startsWith("Comment:", true) }) {
            session.editEvents { PasteOver.apply(it, ids, lines) }
        } else {
            session.editEvents { PasteOverFields.apply(it, ids, lines, selectedFields) }
        }
        postBanner(R.string.vm_paste_over_done)
    }

    fun applyTextImportActorParse(options: TextImportProcessor.Options) {
        val raw = session.script.value?.events?.joinToString("\n") {
            if (it.comment) "${options.commentStarter} ${it.text}" else it.text
        }.orEmpty()
        if (raw.isBlank()) return
        val reparsed = TextImportProcessor.parsePlainScript(raw, options)
        if (reparsed.isNotEmpty()) {
            session.editEvents { reparsed }
            postBanner(R.string.vm_text_import_parsed, reparsed.size)
        }
    }

    fun setTranslation(eventId: Long, original: String, translation: String) {
        session.editEvent(eventId, "translate") { it.copy(actor = original, text = translation) }
    }

    fun setEventTextDirect(eventId: Long, newText: String) {
        session.editEvent(eventId, "translate") { it.copy(text = newText) }
    }

    // ---------------- SGMY 实时多人协同编辑 ----------------

    fun createCollabRoom(
        url: String,
        roomId: String = "",
        nickname: String = "Host",
        role: CollabRole = CollabRole.HOST,
    ) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) return
        val normalizedRoom = normalizeRoomCode(roomId)
        val effectiveWsUrl = if (normalizedRoom.isNotEmpty() && !trimmedUrl.contains("room=")) {
            val sep = if (trimmedUrl.contains('?')) '&' else '?'
            "$trimmedUrl${sep}room=$normalizedRoom"
        } else {
            trimmedUrl
        }
        val cleanNick = nickname.trim().ifEmpty { if (role == CollabRole.HOST) "Host" else "Editor" }
        collabController.createRoom(
            session = session,
            wsUrl = effectiveWsUrl,
            nickname = cleanNick,
            projectName = projectNameFlow.value.fileName,
        )
    }

    fun joinCollabRoom(
        target: String,
        nickname: String = "Collaborator",
        role: CollabRole = CollabRole.EDITOR,
    ) {
        val trimmedTarget = target.trim()
        if (trimmedTarget.isEmpty()) return
        val cleanNick = nickname.trim().ifEmpty { if (role == CollabRole.VIEWER) "Viewer" else "Collaborator" }
        collabController.joinRoom(
            session = session,
            rawTarget = trimmedTarget,
            nickname = cleanNick,
        )
    }

    fun leaveCollabRoom() {
        if (collabInitialized) {
            collabController.leaveRoom("user_left")
        }
    }

    fun toggleLockActiveLine() {
        val evId = activeEvent()?.id ?: return
        val locks = collabController.lineLocks.value
        val self = collabController.selfPeer.value
        val existing = locks[evId]
        if (existing != null && (existing.ownerPeerId == self?.peerId || self?.role == CollabRole.HOST)) {
            collabController.unlockLine(evId)
        } else if (existing == null) {
            collabController.lockLine(evId)
        }
    }

    fun sendCollabChat(text: String) {
        collabController.sendChat(text)
    }

    // ---------------- 快照、书签、导出与撤销 ----------------

    fun takeSnapshot(label: String) {
        val s = session.script.value ?: return
        viewModelScope.launch {
            val content = AssFormat.write(s, WriteOptions(timePrecision = settingsFlow.value.exportPrecision))
            snapshotRepo.saveSnapshot(projectId, content, label, System.currentTimeMillis())
            postBanner(R.string.vm_snapshot_saved, label)
        }
    }

    fun restoreSnapshot(snapshotId: Long) {
        viewModelScope.launch {
            val content = snapshotRepo.getSnapshotContent(snapshotId) ?: return@launch
            session.restoreFromContent(content)
            // 恢复后行 id 按位置重排，旧的多选集合不再对应原来的行
            _selectedIds.value = emptySet()
            postBanner(R.string.vm_snapshot_restored)
        }
    }

    fun deleteSnapshot(snapshotId: Long) {
        viewModelScope.launch { snapshotRepo.deleteSnapshot(snapshotId) }
    }

    fun addBookmark(label: String) {
        val pos = player.state.value.positionMs
        viewModelScope.launch { bookmarkRepo.addBookmark(projectId, pos, label, System.currentTimeMillis()) }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch { bookmarkRepo.deleteBookmark(id) }
    }

    suspend fun exportAs(format: SubtitleFormat): String {
        val s = session.script.value ?: return ""
        val precision = settingsRepo.settings.first().exportPrecision
        return format.write(s, WriteOptions(timePrecision = precision))
    }

    suspend fun exportBytesWithPipeline(
        format: SubtitleFormat,
        filters: ExportPipeline.FilterOptions,
        charset: ExportPipeline.ExportCharset,
    ): ByteArray {
        val s = session.script.value ?: return ByteArray(0)
        val precision = settingsRepo.settings.first().exportPrecision
        return ExportPipeline.runExport(s, format, WriteOptions(timePrecision = precision), filters, charset)
    }

    fun saveAiSettings(
        enabled: Boolean,
        providerIndex: Int,
        baseUrl: String,
        model: String,
        apiKey: String,
        targetLang: String,
        temperature: Float,
        maxTokens: Int,
        thinking: Boolean,
        cacheSession: Boolean,
    ) {
        aiService.sessionApiKey = apiKey.trim()
        viewModelScope.launch {
            settingsRepo.updateAiConfig(
                enabled = enabled,
                providerIndex = providerIndex,
                baseUrl = baseUrl,
                model = model,
                targetLang = targetLang,
                temperature = temperature,
                maxTokens = maxTokens,
                thinking = thinking,
                cacheSession = cacheSession,
            )
        }
    }

    fun flushSession() = session.flush()

    fun undo() = session.undo()

    // ---------------- MKV 字幕轨 / 附件导入 ----------------

    data class MkvImportState(
        val loading: Boolean = false,
        val uri: String? = null,
        val fileName: String? = null,
        val info: MatroskaDemuxer.Info? = null,
        val error: String? = null,
    )

    private val _mkvImport = MutableStateFlow(MkvImportState())
    val mkvImport: StateFlow<MkvImportState> = _mkvImport.asStateFlow()

    private fun contentResolverFileName(uri: String): String =
        runCatching {
            appContext.contentResolver.query(Uri.parse(uri), arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) (c.getString(0) ?: "") else null }
        }.getOrNull() ?: uri.substringAfterLast('/')

    /** 读取 MKV 的轨道 / 附件信息（不解码音视频）。 */
    fun loadMkvInfo(uri: String) {
        viewModelScope.launch {
            _mkvImport.value = MkvImportState(loading = true, uri = uri)
            val fileName = withContext(Dispatchers.IO) { contentResolverFileName(uri) }
            _mkvImport.update { it.copy(fileName = fileName) }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    java.io.BufferedInputStream(appContext.contentResolver.openInputStream(Uri.parse(uri))!!).use { MatroskaDemuxer.readInfo(it) }
                }
            }
            _mkvImport.value = MkvImportState(
                uri = uri,
                fileName = fileName,
                info = result.getOrNull(),
                error = result.exceptionOrNull()?.let { it.message ?: it.toString() },
            )
            result.getOrNull()?.let { info ->
                postBanner(R.string.vm_mkv_info, info.subtitleTracks.size, info.attachments.size)
            }
        }
    }

    /**
     * 把 MKV 的某条字幕轨导入当前工程：用该轨的事件替换当前全部字幕行，缺少的样式自动补齐；
     * `[Script Info]` 与附件保持不变。一次撤销点。
     */
    fun importMkvTrack(trackNumber: Int) {
        val uri = _mkvImport.value.uri ?: return
        val track = _mkvImport.value.info?.subtitleTracks?.firstOrNull { it.trackNumber == trackNumber } ?: return
        if (_mkvImport.value.loading) return
        viewModelScope.launch {
            _mkvImport.update { it.copy(loading = true) }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    java.io.BufferedInputStream(appContext.contentResolver.openInputStream(Uri.parse(uri))!!).use { input ->
                        MkvSubtitleImport.toScript(track, MatroskaDemuxer.extractTrack(input, trackNumber))
                    }
                }
            }
            _mkvImport.update { it.copy(loading = false) }
            result.getOrNull()?.let { r ->
                val warning = r.warning
                if (warning != null) { postBanner(R.string.vm_mkv_track_failed, warning); return@launch }
                session.editScript { cur ->
                    // MKV 不携带样式定义：保留用户现有的全部样式（包括自定义过的 Default），只补齐缺少的
                    cur.copy(
                        styles = (cur.styles + r.addedStyles.map { AssStyle(name = it) }).toPersistentList(),
                        events = r.script.events,
                    )
                }
                _selectedIds.value = emptySet()
                _activeEventId.value = r.script.events.firstOrNull()?.id
                val trackLabel = track.name.ifBlank { track.language }
                if (r.addedStyles.isNotEmpty()) {
                    postBanner(R.string.vm_mkv_track_imported_styles, trackLabel, r.importedLines, r.addedStyles.joinToString())
                } else {
                    postBanner(R.string.vm_mkv_track_imported, trackLabel, r.importedLines)
                }
            } ?: postBanner(R.string.vm_mkv_track_read_failed, result.exceptionOrNull()?.message ?: "null")
        }
    }

    private fun MatroskaDemuxer.Attachment.isFontAttachment(): Boolean {
        val lower = fileName.lowercase(Locale.ROOT)
        return mimeType.contains("font", ignoreCase = true) ||
            lower.endsWith(".ttf") ||
            lower.endsWith(".otf") ||
            lower.endsWith(".ttc") ||
            lower.endsWith(".woff") ||
            lower.endsWith(".woff2") ||
            lower.endsWith(".pfb") ||
            lower.endsWith(".fon")
    }

    /** 把 MKV 里的字体 / 图片附件内嵌进当前工程（单次撤销点批量写入）。 */
    fun importMkvAttachments() {
        val attachments = _mkvImport.value.info?.attachments ?: return
        if (_mkvImport.value.loading) return
        viewModelScope.launch {
            _mkvImport.update { it.copy(loading = true) }
            var fonts = 0
            var images = 0
            val encodedList = withContext(Dispatchers.Default) {
                attachments.map { att ->
                    val isFont = att.isFontAttachment()
                    val group = if (isFont) AttachmentGroup.FONT else AttachmentGroup.GRAPHIC
                    if (isFont) fonts++ else images++
                    AssAttachment.fromBytes(att.fileName, group, att.data)
                }
            }
            if (encodedList.isNotEmpty()) {
                val addedNames = encodedList.mapTo(HashSet()) { it.fileName.lowercase(Locale.ROOT) }
                val addedDisplay = encodedList.mapTo(HashSet()) { it.displayFileName.lowercase(Locale.ROOT) }
                session.editAttachments("mkv-attachments") { cur ->
                    val filtered = cur.filterNot {
                        it.fileName.lowercase(Locale.ROOT) in addedNames ||
                            it.displayFileName.lowercase(Locale.ROOT) in addedDisplay
                    }
                    filtered + encodedList
                }
                loadEmbeddedFonts(session.script.value)
            }
            postBanner(R.string.vm_mkv_attachments_embedded, fonts, images)
            _mkvImport.update { it.copy(loading = false) }
        }
    }

    /** 仅将 MKV 容器中识别到的字体附件导入脚本 `[Fonts]` 段（单步撤销 + 立即刷新内嵌字体缓存）。 */
    fun importMkvFontsOnly() {
        val fontAttachments = _mkvImport.value.info?.attachments?.filter { it.isFontAttachment() } ?: return
        if (fontAttachments.isEmpty() || _mkvImport.value.loading) return
        viewModelScope.launch {
            _mkvImport.update { it.copy(loading = true) }
            val encodedFonts = withContext(Dispatchers.Default) {
                fontAttachments.map { att ->
                    AssAttachment.fromBytes(att.fileName, AttachmentGroup.FONT, att.data)
                }
            }
            if (encodedFonts.isNotEmpty()) {
                val addedNames = encodedFonts.mapTo(HashSet()) { it.fileName.lowercase(Locale.ROOT) }
                val addedDisplay = encodedFonts.mapTo(HashSet()) { it.displayFileName.lowercase(Locale.ROOT) }
                session.editAttachments("mkv-fonts") { cur ->
                    val filtered = cur.filterNot {
                        it.group == AttachmentGroup.FONT && (
                            it.fileName.lowercase(Locale.ROOT) in addedNames ||
                                it.displayFileName.lowercase(Locale.ROOT) in addedDisplay
                            )
                    }
                    filtered + encodedFonts
                }
                loadEmbeddedFonts(session.script.value)
            }
            postBanner(R.string.wsp_p_vm_mkv_fonts_imported, encodedFonts.size)
            _mkvImport.update { it.copy(loading = false) }
        }
    }

    // ---------------- Lua 自动化（Automation 4） ----------------

    data class LuaState(
        val loading: Boolean = false,
        val scriptName: String? = null,
        val macros: List<LuaAutomation.Macro> = emptyList(),
        val error: String? = null,
        val log: List<String> = emptyList(),
        val running: Boolean = false,
        val progressPercent: Int = -1,
        val progressTask: String? = null,
    )

    /** `aegisub.dialog.display` 的待处理请求；UI 显示对话框后调用 [respond] 回传按钮序号（取消为 null）。 */
    class LuaDialogRequest(val controls: List<LuaAutomation.LuaDialogControl>, val buttons: List<String>) {
        private val deferred = CompletableDeferred<Int?>()
        internal suspend fun await(): Int? = withTimeoutOrNull(LUA_DIALOG_TIMEOUT_MS) { deferred.await() }
        fun respond(button: Int?) { deferred.complete(button) }
    }

    private val _lua = MutableStateFlow(LuaState())
    val lua: StateFlow<LuaState> = _lua.asStateFlow()
    private val _luaDialogRequest = MutableStateFlow<LuaDialogRequest?>(null)
    val luaDialogRequest: StateFlow<LuaDialogRequest?> = _luaDialogRequest.asStateFlow()
    private var luaLoaded: LuaAutomation.Result? = null

    private val luaHost = object : LuaAutomation.Host {
        override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? {
            val request = LuaDialogRequest(controls, buttons)
            _luaDialogRequest.value = request
            // 在 Lua 所在的后台线程阻塞等待用户操作
            return runBlocking { request.await() }
        }

        override fun isCancelled(): Boolean = luaCancelRequested.get()

        override fun onProgress(percent: Int, task: String?) {
            _lua.update { s ->
                s.copy(
                    progressPercent = if (percent >= 0) percent.coerceIn(0, 100) else s.progressPercent,
                    progressTask = if (task != null) task.ifBlank { null } else s.progressTask,
                )
            }
        }

        override fun fps(): Double = currentEffectiveFps()

        override fun videoFps(): Double? {
            val pb = player.state.value
            return if (_hasMedia.value || pb.isDummyVideo) currentEffectiveFps() else null
        }

        override fun timecodesMs(): List<Long> = _timecodesMs.value

        override fun keyframes(): List<Int> = currentKeyframesAsFrames()

        override fun videoSize(): LuaAutomation.VideoSize? {
            val pb = player.state.value
            if (pb.videoWidth > 0 && pb.videoHeight > 0) {
                return LuaAutomation.VideoSize(pb.videoWidth, pb.videoHeight)
            }
            val s = session.script.value ?: return null
            val w = s.getScriptInfo("PlayResX")?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val h = s.getScriptInfo("PlayResY")?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            return LuaAutomation.VideoSize(w, h)
        }

        override fun fileName(): String = projectNameFlow.value.fileName

        override fun setStatusText(text: String) {
            if (text.isNotBlank()) {
                _lua.update { it.copy(progressTask = text) }
            }
        }

        override fun currentVideoMs(): Long? {
            val pb = player.state.value
            return if (_hasMedia.value || pb.isDummyVideo) pb.positionMs.takeIf { it >= 0 } else null
        }

        /** 用系统字体引擎测量（内嵌字体优先），供 `aegisub.text_extents` 使用；返回 [宽, 高, 下伸, 上伸]（像素）。 */
        @android.annotation.SuppressLint("WrongConstant") // style 为 BOLD/ITALIC 位组合，Typeface.create 接受
        override fun measureText(font: String, fontSize: Double, bold: Boolean, italic: Boolean, spacing: Double, text: String): DoubleArray? = runCatching {
            val style = (if (bold) android.graphics.Typeface.BOLD else 0) or (if (italic) android.graphics.Typeface.ITALIC else 0)
            val file = embeddedFontFiles[font.lowercase()]?.second
            val tf: android.graphics.Typeface = if (file != null) {
                val fromFile = android.graphics.Typeface.createFromFile(file)
                if (fromFile.style != style) android.graphics.Typeface.create(fromFile, style) else fromFile
            } else {
                android.graphics.Typeface.create(font, style)
            }
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tf
                textSize = fontSize.toFloat()
                if (fontSize > 0) letterSpacing = (spacing / fontSize).toFloat()
            }
            val metrics = paint.fontMetrics
            doubleArrayOf(paint.measureText(text).toDouble(), (-metrics.top + metrics.bottom).toDouble(), metrics.bottom.toDouble(), (-metrics.ascent - metrics.descent + metrics.bottom).toDouble())
        }.getOrNull()

        override fun getClipboard(): String = runCatching {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString()
        }.getOrNull() ?: ""

        override fun setClipboard(text: String) {
            runCatching {
                val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("aegisub", text))
            }
        }
    }

    /** 载入用户选择的 .lua 脚本并执行顶层代码，收集 `register_macro` 注册的宏。 */
    fun loadLuaScript(uri: String) {
        viewModelScope.launch {
            _lua.value = LuaState(loading = true)
            val name = withContext(Dispatchers.IO) { contentResolverFileName(uri) }
            _lua.value = LuaState(loading = true, scriptName = name)
            val source = runCatching {
                withContext(Dispatchers.IO) { appContext.contentResolver.openInputStream(Uri.parse(uri))!!.bufferedReader().readText().removePrefix("\uFEFF") }
            }
            source.getOrNull()?.let { src ->
                val result = withContext(Dispatchers.Default) { LuaAutomation.load(src, name) }
                luaLoaded = result
                _lua.value = LuaState(scriptName = name, macros = result.macros, error = result.error, log = result.log)
                if (result.ok) postBanner(R.string.vm_lua_loaded, result.macros.size)
            } ?: run {
                _lua.value = LuaState(scriptName = name, error = source.exceptionOrNull()?.message ?: "Cannot read script")
            }
        }
    }

    /** 运行一个已注册的宏；脚本修改作为一次撤销点写回，错误只提示不崩溃。 */
    fun runLuaMacro(index: Int) {
        val loaded = luaLoaded ?: return
        val script = session.script.value ?: return
        if (_lua.value.running) return
        luaCancelRequested.set(false)
        viewModelScope.launch {
            _lua.value = _lua.value.copy(running = true, error = null, log = emptyList(), progressPercent = -1, progressTask = null)
            val result = try {
                withContext(Dispatchers.IO) { loaded.run(index, script, _selectedIds.value, _activeEventId.value, luaHost) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                loaded.cancel()
                throw e
            }
            _luaDialogRequest.value = null
            if (result.error == null) {
                session.editScript("lua-macro") { result.script }
                val validIds = result.script.events.mapTo(HashSet(result.script.events.size)) { it.id }
                if (result.selectedIds != null) {
                    _selectedIds.value = result.selectedIds!!.intersect(validIds)
                } else {
                    _selectedIds.value = _selectedIds.value.intersect(validIds)
                }
                if (result.activeId != null && result.activeId in validIds) {
                    selectEvent(result.activeId!!, seekMedia = false)
                } else if (_activeEventId.value !in validIds) {
                    _activeEventId.value = _selectedIds.value.firstOrNull()
                        ?: result.script.events.firstOrNull()?.id
                }
                postBanner(R.string.vm_lua_macro_done, loaded.macros.firstOrNull { it.index == index }?.name ?: "")
            } else {
                if (result.cancelled) postBanner(R.string.vm_lua_macro_cancelled)
                else postBanner(R.string.vm_lua_error, result.error ?: "")
            }
            _lua.value = _lua.value.copy(running = false, error = result.error, log = result.log, progressPercent = -1, progressTask = null)
        }
    }

    private val luaCancelRequested = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 请求取消正在运行的 Lua 宏：在下一次 progress / debug / dialog 回调处中断，或由超时看门狗强制停止。 */
    fun cancelLuaMacro() {
        luaCancelRequested.set(true)
        luaLoaded?.cancel()
        _luaDialogRequest.value?.respond(null)
    }

    fun respondLuaDialog(request: LuaDialogRequest, button: Int?) {
        _luaDialogRequest.compareAndSet(request, null)
        request.respond(button)
    }

    fun clearLuaDialogRequest() { _luaDialogRequest.value?.respond(null); _luaDialogRequest.value = null }

    /** 字体选择对话框可列出的脚本内嵌字体（保留原始大小写族名并带解包后的文件，可按字体预览）。 */
    val embeddedFontsForPicker: List<io.github.samgum.aegisub.feature.editor.styles.PickerFont>
        get() = embeddedFontFiles.values.map { (name, file) -> io.github.samgum.aegisub.feature.editor.styles.PickerFont(name, file, embedded = true) }

    /** 当前行（无多选时）或首个选中行里的 `\fn` 字体名；没有则为空串。 */
    fun activeEventFont(): String {
        val id = activeEvent()?.id ?: return ""
        val event = session.script.value?.events?.firstOrNull { it.id == id } ?: return ""
        return Regex("""\\fn([^\\}]*)""", RegexOption.IGNORE_CASE).find(event.text)?.groupValues?.get(1)?.trim().orEmpty()
    }

    /** 行内覆盖块里的 `\fn` 标签（不区分大小写，可能和其它标签同块）。 */
    private val fnTag = Regex("""\\fn[^\\}]*""", RegexOption.IGNORE_CASE)
    private val emptyBlock = Regex("""\{\s*\}""")

    /**
     * 为选中的行（无多选时为当前行）加上 `{\fn字体}`；[font] 为空时移除行内已有的 `\fn`。
     * 只替换 `\fn` 标签本身，同一块里的其它标签保留；新标签前置，确保它是最后一个生效的 `\fn`。
     * 作为一步撤销写回。
     */
    fun setLineFont(font: String?) {
        val sel = _selectedIds.value.ifEmpty { setOfNotNull(activeEvent()?.id) }
        if (sel.isEmpty()) return
        val name = font?.trim().orEmpty()
        var count = 0
        session.editEvents { events ->
            events.map { e ->
                if (e.id !in sel) e else {
                    val cleaned = e.text.replace(fnTag, "").replace(emptyBlock, "")
                    val text = if (name.isEmpty()) cleaned else "{\\fn$name}$cleaned"
                    if (text != e.text) count++
                    e.copy(text = text)
                }
            }
        }
        if (name.isEmpty()) {
            postBanner(R.string.vm_set_font_cleared, count)
        } else {
            postBanner(R.string.vm_set_font_done, count, name)
        }
    }

    fun redo() = session.redo()

    override fun onCleared() {
        if (collabInitialized) {
            runCatching { collabController.leaveRoom("workspace_closed") }
        }
        // 防抖自动保存可能还差几百毫秒：离开页面前同步写盘并释放会话（撤销栈不再常驻内存，重开工程会新建会话）
        if (hasValidProjectId) {
            runCatching { session.closeAndFlush() }
            sessionManager.close(projectId)
        }
        mkvProbeJob?.cancel()
        embeddedFontsJob?.cancel()
        extractionJobs.forEach { it.cancel() }
        luaCancelRequested.set(true)
        luaLoaded?.cancel()
        clearLuaDialogRequest()
        player.release()
        super.onCleared()
    }

    private class InvalidProjectSession(message: String) : ProjectSession {
        override val projectId: Long = -1L
        override val script: StateFlow<AssScript?> = MutableStateFlow(null)
        override val errorMessage: StateFlow<String?> = MutableStateFlow(message)
        override val canUndo: StateFlow<Boolean> = MutableStateFlow(false)
        override val canRedo: StateFlow<Boolean> = MutableStateFlow(false)
        override fun editEvent(eventId: Long, transform: (AssEvent) -> AssEvent) = Unit
        override fun editAllEvents(transform: (AssEvent) -> AssEvent) = Unit
        override fun editEvents(transform: (List<AssEvent>) -> List<AssEvent>) = Unit
        override fun editStyles(transform: (List<AssStyle>) -> List<AssStyle>) = Unit
        override fun editInfo(transform: (List<AssInfo>) -> List<AssInfo>) = Unit
        override fun editScript(transform: (AssScript) -> AssScript) = Unit
        override fun restoreFromContent(content: String) = Unit
        override fun undo() = Unit
        override fun redo() = Unit
    }

    private companion object {
        const val OVERFLOW_DEBOUNCE_MS = 300L
        const val LUA_DIALOG_TIMEOUT_MS = 15 * 60 * 1000L
    }
}

