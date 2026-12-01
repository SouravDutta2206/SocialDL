package com.socialdl.src.navigation

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import com.socialdl.src.BuildConfig
import com.socialdl.src.core.cookies.ui.cookieCaptureScreen
import com.socialdl.src.core.cookies.ui.navigateToCookieCapture
import com.socialdl.src.feature.downloads.navigation.downloadsScreen
import com.socialdl.src.feature.home.navigation.HOME_ROUTE
import com.socialdl.src.feature.home.navigation.homeScreen
import com.socialdl.src.feature.settings.navigation.navigateToSettings
import com.socialdl.src.feature.settings.navigation.settingsScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val EMPTY_SHARED_URL: StateFlow<String?> = MutableStateFlow(null)

private const val TAB_FADE_MS = 120
private const val PUSH_SLIDE_MS = 200
private const val PUSH_FADE_IN_MS = 180
private const val PUSH_FADE_OUT_MS = 150
private const val POP_SLIDE_MS = 180
private const val POP_FADE_IN_MS = 160
private const val POP_FADE_OUT_MS = 140

private val topLevelRoutes = TopLevelDestination.entries.map { it.route }.toSet()

private fun isTopLevelSwitch(fromRoute: String?, toRoute: String?): Boolean =
    fromRoute in topLevelRoutes && toRoute in topLevelRoutes

@Composable
fun SocialDLNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    startDestination: String = HOME_ROUTE,
    pendingSharedUrl: StateFlow<String?> = EMPTY_SHARED_URL,
    onSharedUrlConsumed: () -> Unit = {},
) {
    // §2.6 — one capture destination for every platform; it is launched from both the
    // Home auth-wall card and Settings → cookies, which pass the Platform they need.
    val signIn: (com.socialdl.src.core.model.Platform) -> Unit = { platform ->
        navController.navigateToCookieCapture(platform)
    }

    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier,
        enterTransition = {
            if (isTopLevelSwitch(initialState.destination.route, targetState.destination.route)) {
                fadeIn(animationSpec = tween(TAB_FADE_MS, easing = FastOutSlowInEasing))
            } else {
                slideInHorizontally(
                    animationSpec = tween(PUSH_SLIDE_MS, easing = FastOutSlowInEasing),
                    initialOffsetX = { it / 5 }
                ) + fadeIn(animationSpec = tween(PUSH_FADE_IN_MS, easing = FastOutSlowInEasing))
            }
        },
        exitTransition = {
            if (isTopLevelSwitch(initialState.destination.route, targetState.destination.route)) {
                fadeOut(animationSpec = tween(TAB_FADE_MS, easing = FastOutSlowInEasing))
            } else {
                slideOutHorizontally(
                    animationSpec = tween(PUSH_SLIDE_MS, easing = FastOutSlowInEasing),
                    targetOffsetX = { -it / 10 }
                ) + fadeOut(animationSpec = tween(PUSH_FADE_OUT_MS, easing = FastOutSlowInEasing))
            }
        },
        popEnterTransition = {
            if (isTopLevelSwitch(initialState.destination.route, targetState.destination.route)) {
                fadeIn(animationSpec = tween(TAB_FADE_MS, easing = FastOutSlowInEasing))
            } else {
                slideInHorizontally(
                    animationSpec = tween(POP_SLIDE_MS, easing = FastOutSlowInEasing),
                    initialOffsetX = { -it / 10 }
                ) + fadeIn(animationSpec = tween(POP_FADE_IN_MS, easing = FastOutSlowInEasing))
            }
        },
        popExitTransition = {
            if (isTopLevelSwitch(initialState.destination.route, targetState.destination.route)) {
                fadeOut(animationSpec = tween(TAB_FADE_MS, easing = FastOutSlowInEasing))
            } else {
                slideOutHorizontally(
                    animationSpec = tween(POP_SLIDE_MS, easing = FastOutSlowInEasing),
                    targetOffsetX = { it / 5 }
                ) + fadeOut(animationSpec = tween(POP_FADE_OUT_MS, easing = FastOutSlowInEasing))
            }
        }
    ) {
        homeScreen(
            onNavigateToSettings = { navController.navigateToSettings() },
            onNavigateToSignIn = signIn,
            pendingSharedUrl = pendingSharedUrl,
            onSharedUrlConsumed = onSharedUrlConsumed,
        )

        downloadsScreen(
            onNavigateBack = { navController.popBackStack() }
        )

        settingsScreen(
            navController = navController,
            onNavigateBack = { navController.popBackStack() },
            onSignIn = signIn,
            packageName = BuildConfig.APPLICATION_ID,
            appVersion = BuildConfig.VERSION_NAME
        )

        cookieCaptureScreen(navController)
    }
}
