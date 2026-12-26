package com.lntano.coredeck

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.lntano.coredeck.ui.components.CoreDeckBottomBar
import com.lntano.coredeck.ui.components.DeckNavigationRail
import com.lntano.coredeck.ui.components.DeckTab
import com.lntano.coredeck.ui.components.PredictiveBackContainer
import com.lntano.coredeck.ui.components.TerminalSheet
import com.lntano.coredeck.ui.components.rememberDeckBackController
import com.lntano.coredeck.ui.glass.CoreDeckBackdropHost
import com.lntano.coredeck.ui.glass.LocalGravityLightState
import com.lntano.coredeck.ui.glass.rememberGravityLightState
import com.lntano.coredeck.ui.overview.OverviewScreen
import com.lntano.coredeck.ui.settings.AboutScreen
import com.lntano.coredeck.ui.settings.SettingsScreen
import com.lntano.coredeck.ui.theme.CoreDeckTheme
import com.lntano.coredeck.ui.theme.LocalCoreDeckAppearance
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
                accentPaletteIndex = settings.accentPaletteIndex,
                designStyle = settings.designStyle,
                glassMode = settings.glassMode,
                gravityHighlight = settings.gravityHighlight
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
    val appearance = LocalCoreDeckAppearance.current

    val navController = rememberDeckBackController<DeckRoute>(DeckRoute.Main)
    var activeTab by remember { mutableStateOf(DeckTab.OVERVIEW) }
    val tabStateHolder = rememberSaveableStateHolder()

    var env by remember { mutableStateOf(EnvSnapshot()) }
    var envLoading by remember { mutableStateOf(true) }
    val terminalState by app.terminalController.state.collectAsStateWithLifecycle()

    val gravityLightState = rememberGravityLightState(
        enabled = appearance.isGlassActive && appearance.gravityHighlightEnabled
    )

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

    CompositionLocalProvider(LocalGravityLightState provides gravityLightState) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground
        ) {
            PredictiveBackContainer(
                controller = navController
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

                            // 主内容层与悬浮底栏保持同级兄弟关系；采样源由 ProgressiveBlurScaffold 仅挂载到滚动内容层
                            CoreDeckBackdropHost(
                                modifier = Modifier.weight(1f).fillMaxSize()
                            ) { _ ->
                                Box(modifier = Modifier.fillMaxSize()) {
                                    tabStateHolder.SaveableStateProvider(activeTab.route) {
                                        when (activeTab) {
                                            DeckTab.OVERVIEW -> OverviewScreen(
                                                env = env,
                                                isLoading = envLoading,
                                                overviewRepo = app.overviewRepo,
                                                onRefresh = ::refreshEnv,
                                                onOpenSettings = {
                                                    navController.push(DeckRoute.Settings)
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

                                if (!isWideScreen) {
                                    Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                                        CoreDeckBottomBar(
                                            currentTab = activeTab,
                                            onSelect = { activeTab = it }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    DeckRoute.Settings -> {
                        // 二级页使用独立背景宿主，绝不跨路由共享主页面 LayerBackdrop
                        CoreDeckBackdropHost { _ ->
                            SettingsScreen(
                                settings = settings,
                                preferences = app.preferences,
                                onBack = { navController.pop() },
                                onOpenAbout = {
                                    navController.push(DeckRoute.About)
                                }
                            )
                        }
                    }

                    DeckRoute.About -> {
                        CoreDeckBackdropHost { _ ->
                            AboutScreen(
                                onBack = { navController.pop() }
                            )
                        }
                    }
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
