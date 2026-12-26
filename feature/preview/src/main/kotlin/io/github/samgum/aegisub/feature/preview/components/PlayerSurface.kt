package io.github.samgum.aegisub.feature.preview.components

import android.view.LayoutInflater
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import io.github.samgum.aegisub.feature.preview.Media3VideoPlayer
import io.github.samgum.aegisub.feature.preview.R
import io.github.samgum.aegisub.feature.preview.VideoPlayer
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * 视频画面：把 ExoPlayer 绑定到使用 TextureView 的 Media3 PlayerView（AndroidView），
 * 确保 Compose graphicsLayer 缩放/平移与 clipToBounds() 不会像 SurfaceView 那样溢出遮挡工具栏。
 * 默认隐藏 `PlayerView.subtitleView`（除非显式开启内嵌字幕预览），防止 MKV/MP4 内封字幕轨双重渲染。
 *
 * @author 伤感咩吖
 */
@Composable
fun PlayerSurface(
    player: VideoPlayer,
    modifier: Modifier = Modifier,
    showEmbeddedSubtitles: Boolean = false,
) {
    val exo = (player as? Media3VideoPlayer)?.exoPlayer
    val playerEmbeddedEnabled by remember(player) {
        player.state.map { it.embeddedSubtitlesEnabled }.distinctUntilChanged()
    }.collectAsState(initial = player.state.value.embeddedSubtitlesEnabled)
    val subtitleVis = if (showEmbeddedSubtitles || playerEmbeddedEnabled) View.VISIBLE else View.GONE

    if (exo != null) {
        AndroidView(
            modifier = modifier,
            factory = { context ->
                @android.annotation.SuppressLint("InflateParams")
                val playerView = LayoutInflater.from(context).inflate(R.layout.player_surface_texture, null, false) as PlayerView
                playerView.apply {
                    this.player = exo
                    useController = false
                    subtitleView?.visibility = subtitleVis
                }
            },
            update = { view ->
                if (view.player !== exo) {
                    view.player = exo
                }
                view.subtitleView?.visibility = subtitleVis
            },
            onRelease = { view ->
                view.player = null
            },
        )
    } else {
        Box(modifier.fillMaxSize().background(Color.Black))
    }
}
