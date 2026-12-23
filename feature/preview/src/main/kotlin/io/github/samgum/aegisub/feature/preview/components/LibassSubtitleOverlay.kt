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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import io.github.peerless2012.ass.Ass
import io.github.peerless2012.ass.AssRender
import io.github.peerless2012.ass.AssTex
import io.github.peerless2012.ass.AssTexType
import io.github.peerless2012.ass.AssTrack
import io.github.samgum.aegisub.domain.format.AssFormat
import io.github.samgum.aegisub.domain.model.AssScript
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * libass 是否可用（原生库能加载）。失败时退回内置的近似渲染器。
 * 进程内只初始化一次：libass 的 `ASS_Library` 是全局的，重复创建只会浪费内存。
 */
object LibassAvailability {
    private var instance: Ass? = null
    private var failed = false

    val available: Boolean
        get() {
            if (failed) return false
            if (instance != null) return true
            val created = runCatching { Ass() }.getOrNull()
            if (created == null) { failed = true; return false }
            instance = created
            return true
        }

    fun library(): Ass? = if (available) instance else null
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
        enabled = value
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
    }
}

/**
 * 一个渲染会话：[AssTrack] 装载当前脚本（含 `[Fonts]` 内嵌字体，libass 自己解析），
 * [AssRender] 按画布尺寸输出 RGBA 位图，再由 Compose 画到视频画布上。
 * 只能在主线程使用；libass 内部有锁。
 */
class LibassSession {
    private val ass = LibassAvailability.library()
    private val render: AssRender? = ass?.createRender()
    private val track: AssTrack? = ass?.createTrack()
    private var frameW = -1
    private var frameH = -1
    /** Compose 状态：脚本装载完成后触发重绘（装载在后台线程完成，画布不会自己重画）。 */
    var hasEvents by mutableStateOf(false)
        private set

    val available: Boolean get() = ass != null && render != null && track != null

    /** 整段脚本写进 libass（在后台线程调用）。 */
    suspend fun setScript(script: AssScript?) = withContext(Dispatchers.Default) {
        val t = track ?: return@withContext
        hasEvents = !script?.events.isNullOrEmpty()
        t.clearEvent()
        if (script != null && hasEvents) t.readBuffer(AssFormat.write(script).toByteArray(Charsets.UTF_8))
    }

    /** 渲染一帧；画布尺寸变化时自动更新。 */
    fun render(timeMs: Long, width: Int, height: Int): List<AssTex> {
        val r = render ?: return emptyList()
        val t = track ?: return emptyList()
        if (width <= 0 || height <= 0 || !hasEvents) return emptyList()
        if (width != frameW || height != frameH) {
            r.setFrameSize(width, height)
            frameW = width
            frameH = height
        }
        r.setTrack(t)
        if (LibassDebug.VERBOSE) android.util.Log.d("LibassPreview", "render t=$timeMs ${width}x$height trackEvents=${t.getEvents()?.size}")
        return runCatching { r.renderFrame(timeMs, AssTexType.BITMAP_RGBA)?.images?.filterNotNull().orEmpty() }
            .getOrDefault(emptyList())
    }

    fun dispose() {
        runCatching { track?.release() }
        runCatching { render?.release() }
    }
}

@Composable
fun rememberLibassSession(): LibassSession {
    val context = LocalContext.current
    LibassPrefs.load(context.applicationContext)
    val session = remember { LibassSession() }
    DisposableEffect(session) { onDispose { session.dispose() } }
    return session
}

/**
 * 用 libass 渲染当前时刻的全部字幕（像素级与播放器一致）。脚本变化时整段重新装载。
 * 不可用时（原生库加载失败）什么都不画，调用方应退回内置渲染器。
 */
@Composable
fun LibassSubtitleOverlay(
    session: LibassSession,
    script: AssScript?,
    timeMs: Long,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(session, script) { session.setScript(script) }
    if (!session.available) return
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    Canvas(modifier) {
        val images = session.render(timeMs, size.width.toInt(), size.height.toInt())
        drawIntoCanvas { canvas ->
            for (img in images) {
                val bmp: Bitmap = img.bitmap ?: continue
                if (img.w <= 0 || img.h <= 0) continue
                canvas.nativeCanvas.drawBitmap(
                    bmp,
                    null,
                    RectF(img.x.toFloat(), img.y.toFloat(), (img.x + img.w).toFloat(), (img.y + img.h).toFloat()),
                    paint,
                )
            }
        }
    }
}


/** 调试日志开关（排查渲染问题时打开）。 */
object LibassDebug {
    const val VERBOSE = false
}
