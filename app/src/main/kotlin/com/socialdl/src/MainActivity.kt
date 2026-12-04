package com.socialdl.src

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.common.util.UiMessageBus
import com.socialdl.src.core.model.AppReleaseInfo
import com.socialdl.src.core.model.LibraryUpdateOutcome
import com.socialdl.src.core.python.updater.AppUpdateManager
import com.socialdl.src.core.python.updater.PythonLibraryUpdateManager
import com.socialdl.src.core.ui.component.SocialDLToastHost
import com.socialdl.src.core.ui.component.rememberToastState
import com.socialdl.src.core.ui.theme.SocialDLActivePill
import com.socialdl.src.core.ui.theme.SocialDLBg
import com.socialdl.src.core.ui.theme.SocialDLOnSurface
import com.socialdl.src.core.ui.theme.SocialDLOnSurfaceVariant
import com.socialdl.src.core.ui.theme.SocialDLTheme
import com.socialdl.src.feature.home.RequestStartupPermissions
import com.socialdl.src.feature.home.navigation.HOME_ROUTE
import com.socialdl.src.feature.settings.navigation.navigateToAppUpdateSettings
import com.socialdl.src.navigation.SocialDLNavHost
import com.socialdl.src.navigation.TopLevelDestination
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var libraryUpdateManager: PythonLibraryUpdateManager

    @Inject
    lateinit var appUpdateManager: AppUpdateManager

    private val _pendingSharedUrl = MutableStateFlow<String?>(null)
    private val pendingSharedUrl = _pendingSharedUrl.asStateFlow()

    private val _announcedAppUpdate = MutableStateFlow<AppReleaseInfo?>(null)
    private val announcedAppUpdate = _announcedAppUpdate.asStateFlow()

    private val updateMessageBus = UiMessageBus()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleShareIntent(intent)
            triggerLaunchAutoUpdates()
        }
        // The app forces a dark theme, so light bar icons/transparent bars must be
        // explicit. The default auto style follows the system light/dark setting
        // and would draw dark icons on our dark background.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            SocialDLTheme {
                // One-shot: asks for notifications (API 33+) / storage (API <= 28)
                // the first time the app is launched, then never again.
                RequestStartupPermissions()

                val navController = rememberNavController()
                val navBackStackEntry by navController.currentBackStackEntryAsState()
                val currentDestination = navBackStackEntry?.destination

                // When a link is shared into SocialDL from another app while the user
                // is on another screen, return to Home so it can consume and load it.
                val incomingSharedUrl by pendingSharedUrl.collectAsStateWithLifecycle()
                LaunchedEffect(incomingSharedUrl) {
                    if (incomingSharedUrl != null && navController.currentDestination?.route != HOME_ROUTE) {
                        navController.navigate(HOME_ROUTE) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                }

                // Hide bottom nav when on Settings screen (pushed on top per spec §1 / mock)
                val showBottomBar = TopLevelDestination.entries.any { destination ->
                    currentDestination?.hierarchy?.any { it.route == destination.route } == true
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = SocialDLBg,
                    bottomBar = {
                        AnimatedVisibility(
                            visible = showBottomBar,
                            enter = slideInVertically(
                                animationSpec = tween(180, easing = FastOutSlowInEasing),
                                initialOffsetY = { it }
                            ) + fadeIn(animationSpec = tween(150, easing = FastOutSlowInEasing)),
                            exit = slideOutVertically(
                                animationSpec = tween(160, easing = FastOutSlowInEasing),
                                targetOffsetY = { it }
                            ) + fadeOut(animationSpec = tween(120, easing = FastOutSlowInEasing))
                        ) {
                            SocialDLBottomBar(
                                destinations = TopLevelDestination.entries,
                                onNavigateToDestination = { destination ->
                                    navController.navigate(destination.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                currentDestinationRoute = currentDestination?.route
                            )
                        }
                    }
                ) { innerPadding ->
                    var updateToast by rememberToastState(updateMessageBus.events)
                    Box(modifier = Modifier.fillMaxSize()) {
                        SocialDLNavHost(
                            navController = navController,
                            modifier = Modifier.padding(innerPadding),
                            pendingSharedUrl = pendingSharedUrl,
                            onSharedUrlConsumed = { _pendingSharedUrl.value = null },
                        )
                        SocialDLToastHost(
                            toast = updateToast,
                            onDismiss = { updateToast = null },
                        )
                    }
                }

                val pendingAppUpdate by announcedAppUpdate.collectAsStateWithLifecycle()
                pendingAppUpdate?.let { release ->
                    AlertDialog(
                        onDismissRequest = { _announcedAppUpdate.value = null },
                        title = { Text("Update available") },
                        text = {
                            Text("SocialDL v${release.version} is available on GitHub.")
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    _announcedAppUpdate.value = null
                                    navController.navigateToAppUpdateSettings()
                                }
                            ) {
                                Text("View update")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { _announcedAppUpdate.value = null }) {
                                Text("Later")
                            }
                        },
                    )
                }
            }
        }
    }

    private fun triggerLaunchAutoUpdates() {
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val outcomes = libraryUpdateManager.runAutoUpdates(
                    enforceCooldown = true,
                    skipIfDownloadsActive = true,
                )
                val updated = outcomes.filterIsInstance<LibraryUpdateOutcome.Updated>()
                if (updated.isNotEmpty()) {
                    val summary = if (updated.size == 1) {
                        val u = updated.first()
                        "Updated ${u.library.displayName} to ${u.toVersion}"
                    } else {
                        "Updated ${updated.joinToString { it.library.displayName }}"
                    }
                    updateMessageBus.post(summary)
                }
            }.onFailure { error ->
                Logger.w("MainActivity", "Launch library auto-update failed: ${error.message}")
            }

            runCatching {
                val available = appUpdateManager.checkOnLaunchIfEligible()
                if (available != null) {
                    _announcedAppUpdate.value = available
                }
            }.onFailure { error ->
                Logger.w("MainActivity", "Launch app update check failed: ${error.message}")
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        val sharedUrl = ShareIntentParser.extractSharedUrl(intent, this) ?: return
        _pendingSharedUrl.value = sharedUrl
    }
}

@Composable
private fun SocialDLBottomBar(
    destinations: List<TopLevelDestination>,
    onNavigateToDestination: (TopLevelDestination) -> Unit,
    currentDestinationRoute: String?,
    modifier: Modifier = Modifier
) {
    NavigationBar(
        modifier = modifier,
        containerColor = SocialDLBg,
        contentColor = SocialDLOnSurface
    ) {
        destinations.forEach { destination ->
            val selected = currentDestinationRoute == destination.route
            NavigationBarItem(
                selected = selected,
                onClick = { onNavigateToDestination(destination) },
                icon = {
                    Icon(
                        imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
                        contentDescription = destination.label
                    )
                },
                label = { Text(text = destination.label) },
                colors = NavigationBarItemDefaults.colors(
                    indicatorColor = SocialDLActivePill,
                    selectedIconColor = SocialDLOnSurface,
                    unselectedIconColor = SocialDLOnSurfaceVariant,
                    selectedTextColor = SocialDLOnSurface,
                    unselectedTextColor = SocialDLOnSurfaceVariant
                )
            )
        }
    }
}
