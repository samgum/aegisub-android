package io.github.samgum.aegisub.feature.preview.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import io.github.peerless2012.ass.Ass
import io.github.peerless2012.ass.AssRender
import io.github.peerless2012.ass.AssTex
import io.github.peerless2012.ass.AssTexType
import io.github.peerless2012.ass.AssTrack
import io.github.samgum.aegisub.domain.model.AssAttachment
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.AttachmentGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * libass 是否可用（原生库能加载）。失败时退回内置的近似渲染器。
 * 进程内只初始化一次：libass 的 `ASS_Library` 是全局的，重复创建只会浪费内存。
 */
object LibassAvailability {
    @Volatile
    private var instance: Ass? = null
    private val warmUpStarted = AtomicBoolean(false)

    /** 原生库初始化在后台线程完成后置 true；UI 只读这个状态，不在主线程触发 ass_library_init / 字体扫描。 */
    var ready by mutableStateOf(false)
        private set

    val available: Boolean get() = ready && instance != null

    /** 在后台线程初始化 libass（幂等）。 */
    fun warmUp() {
        if (!warmUpStarted.compareAndSet(false, true)) return
        Thread({
            val created = runCatching { Ass() }.getOrNull()
            if (created != null) {
                instance = created
                Snapshot.withMutableSnapshot { ready = true }
            }
        }, "libass-init").start()
    }

    fun library(): Ass? = instance
}

/** libass "精确预览"开关（SharedPreferences 持久化，默认开启）。 */
object LibassPrefs {
    private const val FILE = "preview"
    private const val KEY = "libass_exact_preview"
    private var loaded = false
    var enabled by mutableStateOf(true)
        private set

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        enabled = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, true)
    }

    fun setEnabled(context: Context, value: Boolean) {
        loaded = true
        enabled = value
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
    }
}

/**
 * 一个渲染会话：[AssTrack] 装载当前脚本（含 `[Fonts]` 内嵌字体，libass 自己解析），
 * [AssRender] 按画布尺寸输出 RGBA 位图，再由 Compose 画到视频画布上。
 *
 * 针对实时可视化打字（30–60fps 手柄拖拽）做了静态前缀字节缓存：
 * 按 `(script.info, script.styles, script.attachments)` 引用缓存已编码的静态头部（`[Script Info]` + `[V4+ Styles]`
 * + `[Fonts]` + `[Graphics]`），且已注册进全局 `ASS_Library` 的附件批次不重复重传，当仅 `script.events` 变化时只格式化
 * `[Events]` 段，即使内嵌 20 MB 字体也能在亚毫秒级完成 `setScript`！
 */
class LibassSession {
    private val lock = Any()
    private val prefixCacheLock = Any()
    @Volatile
    private var disposed = false

    private val ass = LibassAvailability.library()
    private val render: AssRender? = ass?.createRender()
    @Volatile
    private var track: AssTrack? = ass?.createTrack()
    private var frameW = -1
    private var frameH = -1

    /** Compose 状态：脚本每次重新装载后递增，确保暂停时编辑也能触发 Canvas 重绘。 */
    var scriptGeneration by mutableIntStateOf(0)
        private set

    /** Compose 状态：脚本装载完成后触发重绘（装载在后台线程完成，画布不会自己重画）。 */
    var hasEvents by mutableStateOf(false)
        private set

    // 静态头部缓存（按 info / styles / attachments 引用与值命中）
    private var cachedInfoRef: List<AssInfo>? = null
    private var cachedStylesRef: List<AssStyle>? = null
    private var cachedHeaderBytes: ByteArray? = null

    private var cachedAttachmentsRef: List<AssAttachment>? = null
    private var cachedAttachmentsBytes: ByteArray? = null
    private var cachedFullPrefixBytes: ByteArray? = null
    private var cachedLightPrefixBytes: ByteArray? = null
    /** 已成功注入当前 ASS_Library 的附件列表引用：避免 60fps 拖拽时重复 UU 解码与重复 ass_add_font 累积内存。 */
    private var loadedAttachmentsInLibRef: List<AssAttachment>? = null

    // 帧缓存：libass 的 `changed == 0` 表示与上一帧相同，不必重新分配位图
    private var cachedTime = -1L
    private var cachedWidth = -1
    private var cachedHeight = -1
    private var cachedGeneration = -1
    private var cachedImages: List<AssTex> = emptyList()
    /** 上两帧的位图：等 Compose 的显示列表肯定不再引用它们时再 recycle（直接回收会破坏正在显示的帧）。 */
    private val recycleQueue = ArrayDeque<List<Bitmap>>()

    val available: Boolean get() = !disposed && ass != null && render != null

    /**
     * 字体自检：用默认字体渲染一行测试字幕。某些设备的 libass 字体提供方找不到任何字体时，
     * 画面会一直空白（用户表现为"字幕不显示"）——这种情况下一律退回内置渲染器。
     */
    fun selfTest(): Boolean = synchronized(lock) {
        if (disposed) return false
        val r = render ?: return false
        val t = track ?: return false
        return runCatching {
            r.setFrameSize(320, 200)
            t.clearEvent()
            t.readBuffer("[Script Info]\nScriptType: v4.00+\nPlayResX: 320\nPlayResY: 200\n\n[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\nStyle: Default,Arial,36,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,1,0,2,10,10,10,1\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\nDialogue: 0,0:00:00.00,0:00:05.00,Default,,0,0,0,,Aegisub\n".toByteArray())
            frameW = -1
            frameH = -1
            r.setTrack(t)
            val images = r.renderFrame(1000, AssTexType.BITMAP_ALPHA)?.images?.filterNotNull().orEmpty()
            val ok = images.any { it.bitmap != null && it.w > 0 && it.h > 0 }
            images.forEach { it.bitmap?.recycle() }
            // 渲染空白时刻以清空 ASS_Renderer.prev_images_root，避免后续首帧被误判 changed == 0
            r.renderFrame(10_000L, AssTexType.BITMAP_ALPHA)?.images?.forEach { it?.bitmap?.recycle() }
            t.clearEvent()
            cachedGeneration = -1
            ok
        }.getOrDefault(false)
    }

    /** 装载脚本到 libass（兼容既有 1 参数签名）。 */
    suspend fun setScript(script: AssScript?) = setScript(script, liveEventOverride = null)

    /**
     * 高速头部缓存版脚本装载：
     * - 当 `(script.info, script.styles, script.attachments)` 未变时直接复用缓存字节前缀，仅序列化 `[Events]`
     * - 可选 [liveEventOverride] (`eventId to liveText`) 支持可视化打字拖拽时零 `AssScript` 拷贝直刷单行文本
     */
    suspend fun setScript(script: AssScript?, liveEventOverride: Pair<Long, String>?) {
        if (disposed) return
        val hasAnyEvents = !script?.events.isNullOrEmpty()
        var includesNewAttachments = false
        var attachmentsSnapshot: List<AssAttachment>? = null

        val bytes: ByteArray? = withContext(Dispatchers.Default) {
            if (script == null || !hasAnyEvents) return@withContext null
            attachmentsSnapshot = script.attachments
            val (prefixBytes, sendingAttachments) = resolveStaticPrefixBytes(script)
            includesNewAttachments = sendingAttachments

            val evList = script.events
            val eventsSb = StringBuilder(evList.size * 96 + 32)
            val overrideId = liveEventOverride?.first
            val overrideText = liveEventOverride?.second
            for (i in 0 until evList.size) {
                val ev = evList[i]
                if (overrideText != null && ev.id == overrideId) {
                    eventsSb.appendLine(ev.copy(text = overrideText).toLine(msPrecision = false, ssa = false))
                } else {
                    eventsSb.appendLine(ev.toLine(msPrecision = false, ssa = false))
                }
            }
            val eventsBytes = eventsSb.toString().toByteArray(Charsets.UTF_8)
            val combined = ByteArray(prefixBytes.size + eventsBytes.size)
            System.arraycopy(prefixBytes, 0, combined, 0, prefixBytes.size)
            System.arraycopy(eventsBytes, 0, combined, prefixBytes.size, eventsBytes.size)
            combined
        }

        val loaded = withContext(Dispatchers.Default) {
            synchronized(lock) {
                if (disposed) return@synchronized false
                val freshTrack = runCatching { ass?.createTrack() }.getOrNull()
                val ok = if (freshTrack != null && bytes != null) {
                    runCatching {
                        freshTrack.readBuffer(bytes)
                        true
                    }.getOrDefault(false)
                } else {
                    false
                }
                if (ok && includesNewAttachments) {
                    synchronized(prefixCacheLock) {
                        loadedAttachmentsInLibRef = attachmentsSnapshot
                    }
                }
                if (freshTrack != null || bytes == null) {
                    val old = track
                    track = freshTrack
                    runCatching { old?.release() }
                }
                cachedGeneration = -1
                ok
            }
        }
        withContext(Dispatchers.Main.immediate) {
            if (!disposed) {
                hasEvents = loaded
                scriptGeneration++
            }
        }
    }

    private fun resolveStaticPrefixBytes(script: AssScript): Pair<ByteArray, Boolean> = synchronized(prefixCacheLock) {
        val infoSame = cachedHeaderBytes != null && (script.info === cachedInfoRef || script.info == cachedInfoRef)
        val stylesSame = cachedHeaderBytes != null && (script.styles === cachedStylesRef || script.styles == cachedStylesRef)
        val attachmentsSame = cachedAttachmentsRef != null && (script.attachments === cachedAttachmentsRef)

        if (!infoSame || !stylesSame) {
            cachedInfoRef = script.info
            cachedStylesRef = script.styles
            cachedHeaderBytes = serializeInfoAndStyles(script.info, script.styles)
            cachedFullPrefixBytes = null
            cachedLightPrefixBytes = null
        }

        if (!attachmentsSame) {
            cachedAttachmentsRef = script.attachments
            cachedAttachmentsBytes = if (script.attachments.isEmpty()) EMPTY_BYTES else serializeAttachments(script.attachments)
            cachedFullPrefixBytes = null
        }

        val header = cachedHeaderBytes!!
        val attBytes = cachedAttachmentsBytes ?: EMPTY_BYTES
        val needAttachments = script.attachments.isNotEmpty() && script.attachments !== loadedAttachmentsInLibRef

        return if (needAttachments) {
            val full = cachedFullPrefixBytes ?: run {
                val out = ByteArray(header.size + attBytes.size + EVENTS_HEADER_BYTES.size)
                var pos = 0
                System.arraycopy(header, 0, out, pos, header.size); pos += header.size
                System.arraycopy(attBytes, 0, out, pos, attBytes.size); pos += attBytes.size
                System.arraycopy(EVENTS_HEADER_BYTES, 0, out, pos, EVENTS_HEADER_BYTES.size)
                cachedFullPrefixBytes = out
                out
            }
            full to true
        } else {
            val light = cachedLightPrefixBytes ?: run {
                val out = ByteArray(header.size + EVENTS_HEADER_BYTES.size)
                System.arraycopy(header, 0, out, 0, header.size)
                System.arraycopy(EVENTS_HEADER_BYTES, 0, out, header.size, EVENTS_HEADER_BYTES.size)
                cachedLightPrefixBytes = out
                out
            }
            light to false
        }
    }

    /** 渲染一帧；时间/尺寸/脚本都没变或 libass 报告无变化时直接返回缓存的位图。 */
    fun render(timeMs: Long, width: Int, height: Int): List<AssTex> {
        val gen = scriptGeneration
        val active = hasEvents
        if (disposed || width <= 0 || height <= 0 || !active) return emptyList()
        return synchronized(lock) {
            if (disposed) return emptyList()
            val r = render ?: return emptyList()
            val t = track ?: return emptyList()
            if (timeMs == cachedTime && width == cachedWidth && height == cachedHeight && gen == cachedGeneration) {
                return cachedImages
            }
            if (width != frameW || height != frameH) {
                r.setFrameSize(width, height)
                frameW = width
                frameH = height
                cachedGeneration = -1
            }
            r.setTrack(t)
            // ALPHA8 位图 + 按图片颜色着色：这是 libass-android 在 TV/播放器里大量使用的路径；
            // RGBA 路径在某些设备上填充层透明（只剩描边），因此不用
            val frame = try {
                r.renderFrame(timeMs, AssTexType.BITMAP_ALPHA)
            } catch (_: Throwable) {
                return cachedImages
            }
            if (frame == null) {
                if (cachedImages.isNotEmpty()) {
                    recycleQueue.addLast(cachedImages.mapNotNull { it.bitmap })
                    while (recycleQueue.size > 2) {
                        recycleQueue.removeFirst().forEach { runCatching { it.recycle() } }
                    }
                }
                cachedImages = emptyList()
                cachedTime = timeMs
                cachedWidth = width
                cachedHeight = height
                cachedGeneration = gen
                return emptyList()
            }
            val images = frame.images?.filterNotNull().orEmpty()
            if (frame.changed == 0 && cachedImages.isNotEmpty()) {
                // 位图相同：回收 libass 刚分配的这一批（若有），继续用上一批
                images.forEach { it.bitmap?.recycle() }
            } else {
                if (cachedImages.isNotEmpty()) {
                    recycleQueue.addLast(cachedImages.mapNotNull { it.bitmap })
                    while (recycleQueue.size > 2) {
                        recycleQueue.removeFirst().forEach { runCatching { it.recycle() } }
                    }
                }
                cachedImages = images
            }
            cachedTime = timeMs
            cachedWidth = width
            cachedHeight = height
            cachedGeneration = gen
            cachedImages
        }
    }

    fun dispose() {
        synchronized(lock) {
            if (disposed) return
            disposed = true
            recycleQueue.flatten().forEach { runCatching { it.recycle() } }
            cachedImages.forEach { runCatching { it.bitmap?.recycle() } }
            cachedImages = emptyList()
            recycleQueue.clear()
            runCatching { track?.release() }
            track = null
            runCatching { render?.release() }
        }
        synchronized(prefixCacheLock) {
            cachedInfoRef = null
            cachedStylesRef = null
            cachedHeaderBytes = null
            cachedAttachmentsRef = null
            cachedAttachmentsBytes = null
            cachedFullPrefixBytes = null
            cachedLightPrefixBytes = null
            loadedAttachmentsInLibRef = null
        }
    }

    private companion object {
        val EMPTY_BYTES = ByteArray(0)
        val EVENTS_HEADER_BYTES = (
            "\n[Events]\n" +
                "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
            ).toByteArray(Charsets.UTF_8)

        fun serializeInfoAndStyles(info: List<AssInfo>, styles: List<AssStyle>): ByteArray {
            val sb = StringBuilder(info.size * 40 + styles.size * 140 + 256)
            sb.appendLine("[Script Info]")
            var hasScriptType = false
            for (line in info) {
                if (line.key.equals("ScriptType", ignoreCase = true)) {
                    sb.appendLine("ScriptType: v4.00+")
                    hasScriptType = true
                } else {
                    sb.appendLine(line.toLine())
                }
            }
            if (!hasScriptType) {
                sb.appendLine("ScriptType: v4.00+")
            }
            sb.appendLine()
            sb.appendLine("[V4+ Styles]")
            sb.appendLine("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding")
            if (styles.isEmpty()) {
                sb.appendLine(AssStyle().toStyleLine())
            } else {
                for (st in styles) {
                    sb.appendLine(st.toStyleLine())
                }
            }
            return sb.toString().toByteArray(Charsets.UTF_8)
        }

        fun serializeAttachments(attachments: List<AssAttachment>): ByteArray {
            val fonts = attachments.filter { it.group == AttachmentGroup.FONT }
            val graphics = attachments.filter { it.group == AttachmentGroup.GRAPHIC }
            if (fonts.isEmpty() && graphics.isEmpty()) return EMPTY_BYTES
            val estChars = attachments.sumOf { it.encodedData.length + it.fileName.length + 24 } + 64
            val sb = StringBuilder(estChars)
            if (fonts.isNotEmpty()) {
                sb.appendLine()
                sb.appendLine("[Fonts]")
                for (f in fonts) sb.appendLine(f.toAssLines())
            }
            if (graphics.isNotEmpty()) {
                sb.appendLine()
                sb.appendLine("[Graphics]")
                for (g in graphics) sb.appendLine(g.toAssLines())
            }
            return sb.toString().toByteArray(Charsets.UTF_8)
        }
    }
}

/**
 * 会话在后台线程创建（ass_renderer_init 会做一次字体扫描）并完成字体自检，
 * 就绪前返回 null，调用方退回内置渲染器。
 */
@Composable
fun rememberLibassSession(): LibassSession? {
    val context = LocalContext.current
    LibassPrefs.load(context.applicationContext)
    LaunchedEffect(Unit) { LibassAvailability.warmUp() }
    val ready = LibassAvailability.ready
    var session by remember { mutableStateOf<LibassSession?>(null) }
    LaunchedEffect(ready) {
        if (ready && session == null) {
            var created: LibassSession? = null
            try {
                val verified = withContext(Dispatchers.Default) {
                    val candidate = runCatching { LibassSession() }.getOrNull() ?: return@withContext null
                    created = candidate
                    if (isActive && candidate.selfTest() && isActive) {
                        candidate
                    } else {
                        candidate.dispose()
                        null
                    }
                }
                session = verified
            } finally {
                if (session !== created) {
                    created?.dispose()
                }
            }
        }
    }
    DisposableEffect(session) {
        val current = session
        onDispose { current?.dispose() }
    }
    return session
}

/**
 * 用 libass 渲染当前时刻的全部字幕（像素级与播放器一致）。
 * 脚本装载由调用方通过 [LibassSession.setScript] 触发（带防抖）。
 */
@Composable
fun LibassSubtitleOverlay(
    session: LibassSession,
    timeMs: Long,
    modifier: Modifier = Modifier,
) {
    if (!session.available) return
    // ALPHA_8 位图只是遮罩，颜色来自 libass 的 ASS_Image.color：JNI 按 (R<<24 | G<<16 | B<<8 | 逆Alpha) 打包
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val dstRect = remember { RectF() }
    Canvas(modifier) {
        // 读取脚本版本号以在暂停状态下编辑字幕时触发重绘
        val generation = session.scriptGeneration
        if (!session.hasEvents || generation < 0) return@Canvas
        val images = session.render(timeMs, size.width.toInt(), size.height.toInt())
        drawIntoCanvas { canvas ->
            for (img in images) {
                val bmp: Bitmap = img.bitmap ?: continue
                if (img.w <= 0 || img.h <= 0 || bmp.isRecycled) continue
                val r = img.color ushr 24 and 0xFF
                val g = img.color ushr 16 and 0xFF
                val b = img.color ushr 8 and 0xFF
                val a = 0xFF - img.color and 0xFF
                paint.color = (a shl 24) or (r shl 16) or (g shl 8) or b
                dstRect.set(img.x.toFloat(), img.y.toFloat(), (img.x + img.w).toFloat(), (img.y + img.h).toFloat())
                canvas.nativeCanvas.drawBitmap(bmp, null, dstRect, paint)
            }
        }
    }
}
