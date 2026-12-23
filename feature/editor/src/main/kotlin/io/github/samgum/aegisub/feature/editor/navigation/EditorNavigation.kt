package io.github.samgum.aegisub.feature.editor.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import io.github.samgum.aegisub.feature.editor.styles.StyleEditorScreen

/** 样式编辑器路由基段，以 projectId 为路径参数。 */
const val STYLES_ROUTE_BASE = "styles"
private const val STYLES_ROUTE = "$STYLES_ROUTE_BASE/{projectId}"

/** 拼装某工程的样式编辑器路由。 */
fun stylesRoute(projectId: Long): String = "$STYLES_ROUTE_BASE/$projectId"

/** 注册样式编辑器目的地。 */
fun NavGraphBuilder.styleEditorScreen(onBack: () -> Unit) {
    composable(
        route = STYLES_ROUTE,
        arguments = listOf(navArgument("projectId") { type = NavType.StringType }),
    ) {
        StyleEditorScreen(onBack = onBack)
    }
}
