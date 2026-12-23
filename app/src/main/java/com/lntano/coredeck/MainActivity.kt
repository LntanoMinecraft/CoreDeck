package com.lntano.coredeck

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lntano.coredeck.core.prefs.DeckSettings
import com.lntano.coredeck.core.prefs.ThemeMode
import com.lntano.coredeck.domain.model.EnvSnapshot
import com.lntano.coredeck.domain.model.RebootTarget
import com.lntano.coredeck.ui.access.AccessScreen
import com.lntano.coredeck.ui.addons.AddonsScreen
import com.lntano.coredeck.ui.components.DeckNavigationRail
import com.lntano.coredeck.ui.components.DeckTab
import com.lntano.coredeck.ui.components.FloatingPillNavBar
import com.lntano.coredeck.ui.components.PredictiveBackContainer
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
            val darkTheme = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LaunchedEffect(darkTheme) {
                val barStyle = if (darkTheme) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }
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

private sealed interface DeckRoute {
    data object Main : DeckRoute
    data object Settings : DeckRoute
    data object About : DeckRoute
}

@Composable
private fun CoreDeckRoot(
    app: CoreDeckApp,
    settings: DeckSettings
) {
    val scope = rememberCoroutineScope()
    val config = LocalConfiguration.current
    val isWideScreen = config.screenWidthDp >= 600

    var backStack by remember { mutableStateOf<List<DeckRoute>>(listOf(DeckRoute.Main)) }
    var popSignal by remember { mutableIntStateOf(0) }
    var activeTab by remember { mutableStateOf(DeckTab.OVERVIEW) }
    val tabStateHolder = rememberSaveableStateHolder()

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

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        PredictiveBackContainer(
            backStack = backStack,
            popSignal = popSignal,
            onPopComplete = {
                if (backStack.size > 1) {
                    backStack = backStack.dropLast(1)
                }
            }
        ) { route ->
            when (route) {
                DeckRoute.Main -> {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        if (isWideScreen) {
                            DeckNavigationRail(
                                currentTab = activeTab,
                                onSelect = { activeTab = it }
                            )
                        }

                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            Crossfade(targetState = activeTab, label = "deck_tab") { tab ->
                                tabStateHolder.SaveableStateProvider(tab.route) {
                                    when (tab) {
                                        DeckTab.OVERVIEW -> OverviewScreen(
                                            env = env,
                                            isLoading = envLoading,
                                            overviewRepo = app.overviewRepo,
                                            onRefresh = ::refreshEnv,
                                            onOpenSettings = {
                                                if (backStack.lastOrNull() != DeckRoute.Settings) {
                                                    backStack = backStack + DeckRoute.Settings
                                                }
                                            }
                                        )

                                        DeckTab.ADDONS -> AddonsScreen(
                                            env = env,
                                            addonRepo = app.addonRepo,
                                            terminal = app.terminalController
                                        )

                                        DeckTab.ACCESS -> AccessScreen(
                                            env = env,
                                            accessRepo = app.accessRepo,
                                            appMetaCache = app.appMetaCache
                                        )

                                        DeckTab.TOOLS -> ToolsScreen(
                                            env = env,
                                            settings = settings,
                                            preferences = app.preferences,
                                            slotRepo = app.slotRepo,
                                            addonRepo = app.addonRepo,
                                            cleanerRepo = app.cleanerRepo,
                                            terminal = app.terminalController
                                        )
                                    }
                                }
                            }

                            androidx.compose.animation.AnimatedVisibility(
                                visible = !isWideScreen,
                                enter = slideInVertically { it } + fadeIn(),
                                exit = slideOutVertically { it } + fadeOut(),
                                modifier = Modifier.align(Alignment.BottomCenter)
                            ) {
                                FloatingPillNavBar(
                                    currentTab = activeTab,
                                    onSelect = { activeTab = it }
                                )
                            }
                        }
                    }
                }

                DeckRoute.Settings -> {
                    SettingsScreen(
                        settings = settings,
                        preferences = app.preferences,
                        onBack = { popSignal++ },
                        onOpenAbout = {
                            if (backStack.lastOrNull() != DeckRoute.About) {
                                backStack = backStack + DeckRoute.About
                            }
                        }
                    )
                }

                DeckRoute.About -> {
                    AboutScreen(
                        onBack = { popSignal++ }
                    )
                }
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
