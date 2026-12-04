package com.socialdl.src.feature.settings.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.navigation.navigation
import com.socialdl.src.core.cookies.ui.COOKIE_CAPTURE_RESULT_KEY
import com.socialdl.src.core.model.Platform
import com.socialdl.src.core.model.PythonLibraryId
import com.socialdl.src.feature.settings.ui.CookiesSettingsScreen
import com.socialdl.src.feature.settings.ui.DownloadsSettingsScreen
import com.socialdl.src.feature.settings.ui.FoldersSettingsScreen
import com.socialdl.src.feature.settings.ui.SettingsHomeScreen
import com.socialdl.src.feature.settings.ui.updates.AppUpdateScreen
import com.socialdl.src.feature.settings.ui.updates.LibraryUpdateScreen
import com.socialdl.src.feature.settings.ui.updates.UpdatingHubScreen

const val SETTINGS_ROUTE = "settings_route"

private const val SETTINGS_HOME_ROUTE = "settings_home"
private const val SETTINGS_FOLDERS_ROUTE = "settings_folders"
private const val SETTINGS_DOWNLOADS_ROUTE = "settings_downloads"
private const val SETTINGS_COOKIES_ROUTE = "settings_cookies"
private const val SETTINGS_UPDATING_ROUTE = "settings_updating"
private const val SETTINGS_UPDATE_APP_ROUTE = "settings_update_app"
private const val SETTINGS_UPDATE_LIBRARY_ARG = "libraryId"
private const val SETTINGS_UPDATE_LIBRARY_ROUTE = "settings_update_library/{$SETTINGS_UPDATE_LIBRARY_ARG}"

fun NavController.navigateToSettings(navOptions: NavOptions? = null) {
    navigate(SETTINGS_ROUTE, navOptions)
}

fun NavController.navigateToAppUpdateSettings() {
    navigate(SETTINGS_UPDATE_APP_ROUTE)
}

fun NavGraphBuilder.settingsScreen(
    navController: NavController,
    onNavigateBack: () -> Unit,
    onSignIn: (Platform) -> Unit,
    packageName: String = "",
    appVersion: String = "",
) {
    navigation(
        startDestination = SETTINGS_HOME_ROUTE,
        route = SETTINGS_ROUTE
    ) {
        composable(route = SETTINGS_HOME_ROUTE) { backStackEntry ->
            SettingsHomeScreen(
                onNavigateBack = onNavigateBack,
                onOpenFolders = { navController.navigate(SETTINGS_FOLDERS_ROUTE) },
                onOpenDownloads = { navController.navigate(SETTINGS_DOWNLOADS_ROUTE) },
                onOpenCookies = { navController.navigate(SETTINGS_COOKIES_ROUTE) },
                onOpenUpdating = { navController.navigate(SETTINGS_UPDATING_ROUTE) },
                packageName = packageName,
                appVersion = appVersion,
                viewModel = settingsGraphViewModel(navController, backStackEntry),
            )
        }

        composable(route = SETTINGS_FOLDERS_ROUTE) { backStackEntry ->
            FoldersSettingsScreen(
                onNavigateBack = { navController.popBackStack() },
                viewModel = settingsGraphViewModel(navController, backStackEntry),
            )
        }

        composable(route = SETTINGS_DOWNLOADS_ROUTE) { backStackEntry ->
            DownloadsSettingsScreen(
                onNavigateBack = { navController.popBackStack() },
                viewModel = settingsGraphViewModel(navController, backStackEntry),
            )
        }

        composable(route = SETTINGS_COOKIES_ROUTE) { backStackEntry ->
            // The capture screen writes its result here on the pop-back. Read and
            // clear it so a stale key cannot replay a refresh on the next visit;
            // CookiesSettingsScreen's ON_RESUME observer performs the actual refresh.
            val captureResult by backStackEntry.savedStateHandle
                .getStateFlow<Boolean?>(COOKIE_CAPTURE_RESULT_KEY, null)
                .collectAsStateWithLifecycle()
            LaunchedEffect(captureResult) {
                if (captureResult != null) {
                    backStackEntry.savedStateHandle.remove<Boolean>(COOKIE_CAPTURE_RESULT_KEY)
                }
            }
            CookiesSettingsScreen(
                onNavigateBack = { navController.popBackStack() },
                onSignIn = onSignIn,
                viewModel = settingsGraphViewModel(navController, backStackEntry),
            )
        }

        composable(route = SETTINGS_UPDATING_ROUTE) { backStackEntry ->
            UpdatingHubScreen(
                onNavigateBack = { navController.popBackStack() },
                onOpenLibrary = { library ->
                    navController.navigate("settings_update_library/${library.id}")
                },
                onOpenAppUpdate = { navController.navigate(SETTINGS_UPDATE_APP_ROUTE) },
                viewModel = settingsGraphViewModel(navController, backStackEntry),
            )
        }

        composable(route = SETTINGS_UPDATE_APP_ROUTE) { backStackEntry ->
            AppUpdateScreen(
                onNavigateBack = { navController.popBackStack() },
                viewModel = settingsGraphViewModel(navController, backStackEntry),
            )
        }

        composable(
            route = SETTINGS_UPDATE_LIBRARY_ROUTE,
            arguments = listOf(navArgument(SETTINGS_UPDATE_LIBRARY_ARG) { type = NavType.StringType }),
        ) { backStackEntry ->
            val library = backStackEntry.arguments
                ?.getString(SETTINGS_UPDATE_LIBRARY_ARG)
                ?.let(PythonLibraryId::fromId) ?: PythonLibraryId.YT_DLP
            LibraryUpdateScreen(
                library = library,
                onNavigateBack = { navController.popBackStack() },
                viewModel = settingsGraphViewModel(navController, backStackEntry),
            )
        }
    }
}

@Composable
private inline fun <reified VM : ViewModel> settingsGraphViewModel(
    navController: NavController,
    backStackEntry: NavBackStackEntry,
): VM {
    val graphEntry = remember(backStackEntry) {
        navController.getBackStackEntry(SETTINGS_ROUTE)
    }
    return hiltViewModel(graphEntry)
}
