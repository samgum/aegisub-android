package io.github.samgum.aegisub.navigation

import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.os.LocaleListCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.samgum.aegisub.R
import io.github.samgum.aegisub.feature.editor.navigation.styleEditorScreen
import io.github.samgum.aegisub.feature.editor.navigation.stylesRoute
import io.github.samgum.aegisub.ui.about.AboutScreen
import io.github.samgum.aegisub.ui.home.HomeScreen
import io.github.samgum.aegisub.ui.home.HomeViewModel
import io.github.samgum.aegisub.ui.home.readSubtitleFile
import io.github.samgum.aegisub.ui.settings.SettingsScreen
import io.github.samgum.aegisub.ui.settings.SettingsViewModel
import io.github.samgum.aegisub.ui.theme.AegisubTheme
import io.github.samgum.aegisub.ui.workspace.WorkspaceScreen

private const val HOME_ROUTE = "home"
private const val SETTINGS_ROUTE = "settings"
private const val ABOUT_ROUTE = "about"
private const val WORKSPACE_ROUTE_PATTERN = "workspace/{projectId}"
private fun workspaceRoute(projectId: Long) = "workspace/$projectId"

/**
 * 统一自适应工作台导航图：
 * - `home`（Studio 工程仪表盘）
 * - `workspace/{projectId}`（全功能自适应字幕工作台：手机/平板/折叠屏一键直达，彻底取代旧版割裂双屏）
 * - `styles/{projectId}`（双栏全局样式库 + 当前脚本样式管理器）
 * - `settings`（全局偏好与热键绑定）
 * - `about`（关于 Aegisub SGMY Android）
 *
 * @author 伤感咩吖
 */
@Composable
fun AppNavigation(
    externalSubtitleUri: Uri? = null,
    onExternalUriConsumed: () -> Unit = {},
) {
    val settings: SettingsViewModel = hiltViewModel()
    val homeViewModel: HomeViewModel = hiltViewModel()
    val themeMode by settings.themeMode.collectAsStateWithLifecycle()
    val langCode by settings.langCode.collectAsStateWithLifecycle()

    LaunchedEffect(langCode) {
        val code = langCode ?: return@LaunchedEffect
        val target = when (code) {
            "zh" -> LocaleListCompat.forLanguageTags("zh")
            "en" -> LocaleListCompat.forLanguageTags("en")
            else -> LocaleListCompat.getEmptyLocaleList()
        }
        if (AppCompatDelegate.getApplicationLocales() != target) {
            AppCompatDelegate.setApplicationLocales(target)
        }
    }

    AegisubTheme(themeMode) {
        val nav = rememberNavController()
        val context = LocalContext.current
        val importFallbackName = stringResource(R.string.home_import_fallback_name)

        LaunchedEffect(externalSubtitleUri) {
            val uri = externalSubtitleUri ?: return@LaunchedEffect
            try {
                val (name, content) = readSubtitleFile(context, uri)
                onExternalUriConsumed()
                if (content.isNotBlank()) {
                    homeViewModel.importSubtitle(name, content, importFallbackName) { id ->
                        nav.navigate(workspaceRoute(id))
                    }
                } else {
                    Toast.makeText(
                        context,
                        context.getString(R.string.ws_load_failed, name),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (err: Throwable) {
                onExternalUriConsumed()
                Toast.makeText(
                    context,
                    err.message ?: err.javaClass.simpleName,
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }

        NavHost(navController = nav, startDestination = HOME_ROUTE) {
            composable(HOME_ROUTE) {
                HomeScreen(
                    onOpenProject = { id -> nav.navigate(workspaceRoute(id)) },
                    onOpenSettings = { nav.navigate(SETTINGS_ROUTE) },
                )
            }

            composable(
                route = WORKSPACE_ROUTE_PATTERN,
                arguments = listOf(navArgument("projectId") { type = NavType.LongType }),
            ) {
                WorkspaceScreen(
                    onBack = { nav.popBackStack() },
                    onOpenStyles = { id -> nav.navigate(stylesRoute(id)) },
                    onOpenSettings = { nav.navigate(SETTINGS_ROUTE) },
                    onOpenAbout = { nav.navigate(ABOUT_ROUTE) },
                )
            }

            styleEditorScreen(onBack = { nav.popBackStack() })

            composable(SETTINGS_ROUTE) {
                SettingsScreen(
                    onBack = { nav.popBackStack() },
                    onOpenAbout = { nav.navigate(ABOUT_ROUTE) },
                )
            }

            composable(ABOUT_ROUTE) {
                AboutScreen(onBack = { nav.popBackStack() })
            }
        }
    }
}
