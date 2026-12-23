package com.lntano.coredeck

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.lntano.coredeck.core.prefs.DeckSettings
import com.lntano.coredeck.domain.model.EnvSnapshot
import com.lntano.coredeck.domain.model.RebootTarget
import com.lntano.coredeck.ui.access.AccessScreen
import com.lntano.coredeck.ui.addons.AddonsScreen
import com.lntano.coredeck.ui.components.DeckNavigationRail
import com.lntano.coredeck.ui.components.DeckTab
import com.lntano.coredeck.ui.components.FloatingPillNavBar
import com.lntano.coredeck.ui.components.TerminalSheet
import com.lntano.coredeck.ui.overview.OverviewScreen
import com.lntano.coredeck.ui.settings.AboutScreen
import com.lntano.coredeck.ui.settings.SettingsScreen
import com.lntano.coredeck.ui.theme.CoreDeckTheme
import com.lntano.coredeck.ui.tools.ToolsScreen
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val app: CoreDeckApp get() = application as CoreDeckApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val settings by app.preferences.settings.collectAsStateWithLifecycle(
                initialValue = DeckSettings()
            )
            CoreDeckTheme(
                themeMode = settings.themeMode,
                dynamicColor = settings.dynamicColor,
                accentPaletteIndex = settings.accentPaletteIndex
            ) {
                CoreDeckRoot(app = app, settings = settings)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // 退入后台时即时释放常驻特权会话，避免后台残留进程
        app.shellEngine.closeIdleSession()
    }
}

private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_ABOUT = "about"

@Composable
private fun CoreDeckRoot(
    app: CoreDeckApp,
    settings: DeckSettings
) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val config = LocalConfiguration.current
    val isWideScreen = config.screenWidthDp >= 600

    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: DeckTab.OVERVIEW.route
    val activeTab = DeckTab.entries.find { it.route == currentRoute }
    val showChrome = activeTab != null

    var env by remember { mutableStateOf(EnvSnapshot()) }
    var envLoading by remember { mutableStateOf(true) }
    val terminalState by app.terminalController.state.collectAsStateWithLifecycle()

    fun refreshEnv() {
        scope.launch {
            envLoading = true
            env = app.overviewRepo.loadEnvironment()
            envLoading = false
        }
    }

    LaunchedEffect(Unit) {
        refreshEnv()
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (isWideScreen && showChrome) {
            DeckNavigationRail(
                currentTab = activeTab,
                onSelect = { tab ->
                    navController.navigate(tab.route) {
                        popUpTo(DeckTab.OVERVIEW.route) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = DeckTab.OVERVIEW.route,
                enterTransition = { fadeIn() },
                exitTransition = { fadeOut() },
                popEnterTransition = { fadeIn() },
                popExitTransition = { fadeOut() }
            ) {
                composable(DeckTab.OVERVIEW.route) {
                    OverviewScreen(
                        env = env,
                        isLoading = envLoading,
                        overviewRepo = app.overviewRepo,
                        onRefresh = ::refreshEnv,
                        onOpenSettings = { navController.navigate(ROUTE_SETTINGS) }
                    )
                }
                composable(DeckTab.ADDONS.route) {
                    AddonsScreen(
                        env = env,
                        addonRepo = app.addonRepo,
                        terminal = app.terminalController
                    )
                }
                composable(DeckTab.ACCESS.route) {
                    AccessScreen(
                        env = env,
                        accessRepo = app.accessRepo,
                        appMetaCache = app.appMetaCache
                    )
                }
                composable(DeckTab.TOOLS.route) {
                    ToolsScreen(
                        env = env,
                        settings = settings,
                        preferences = app.preferences,
                        slotRepo = app.slotRepo,
                        addonRepo = app.addonRepo,
                        cleanerRepo = app.cleanerRepo,
                        terminal = app.terminalController
                    )
                }
                composable(ROUTE_SETTINGS) {
                    SettingsScreen(
                        settings = settings,
                        preferences = app.preferences,
                        onBack = { navController.popBackStack() },
                        onOpenAbout = { navController.navigate(ROUTE_ABOUT) }
                    )
                }
                composable(ROUTE_ABOUT) {
                    AboutScreen(
                        onBack = { navController.popBackStack() }
                    )
                }
            }

            // 手机竖屏底部悬浮胶囊导航栏（二级设置/关于页自动隐藏）
            androidx.compose.animation.AnimatedVisibility(
                visible = !isWideScreen && showChrome,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                FloatingPillNavBar(
                    currentTab = activeTab ?: DeckTab.OVERVIEW,
                    onSelect = { tab ->
                        navController.navigate(tab.route) {
                            popUpTo(DeckTab.OVERVIEW.route) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }
        }
    }

    TerminalSheet(
        state = terminalState,
        fontSizeSp = settings.terminalFontSp,
        controller = app.terminalController,
        onRebootRequest = {
            scope.launch { app.overviewRepo.reboot(RebootTarget.SYSTEM) }
        }
    )
}
