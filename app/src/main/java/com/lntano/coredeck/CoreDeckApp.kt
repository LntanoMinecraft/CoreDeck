package com.lntano.coredeck

import android.app.Application
import com.lntano.coredeck.core.apps.AppMetaCache
import com.lntano.coredeck.core.exec.ProcessShellEngine
import com.lntano.coredeck.core.exec.ShellEngine
import com.lntano.coredeck.core.log.CoreDeckLogger
import com.lntano.coredeck.core.prefs.DeckPreferences
import com.lntano.coredeck.core.terminal.TerminalController
import com.lntano.coredeck.data.AccessRepository
import com.lntano.coredeck.data.AddonRepository
import com.lntano.coredeck.data.CleanerRepository
import com.lntano.coredeck.data.OverviewRepository
import com.lntano.coredeck.data.SlotRepository
import com.lntano.coredeck.data.SocialCleanerEngine
import java.io.File

/**
 * 轻量手写依赖容器（无反射/无重型 DI 框架）。
 */
class CoreDeckApp : Application() {
    lateinit var appLogger: CoreDeckLogger
        private set
    lateinit var shellEngine: ShellEngine
        private set
    lateinit var preferences: DeckPreferences
        private set
    lateinit var appMetaCache: AppMetaCache
        private set
    lateinit var terminalController: TerminalController
        private set

    lateinit var overviewRepo: OverviewRepository
        private set
    lateinit var addonRepo: AddonRepository
        private set
    lateinit var accessRepo: AccessRepository
        private set
    lateinit var slotRepo: SlotRepository
        private set
    lateinit var cleanerRepo: CleanerRepository
        private set
    lateinit var socialCleanerEngine: SocialCleanerEngine
        private set

    override fun onCreate() {
        super.onCreate()
        appLogger = CoreDeckLogger(logDir = File(filesDir, "logs"))
        shellEngine = ProcessShellEngine(logger = appLogger)
        preferences = DeckPreferences(this)
        appMetaCache = AppMetaCache(this)
        terminalController = TerminalController()

        overviewRepo = OverviewRepository(shellEngine)
        addonRepo = AddonRepository(shellEngine)
        accessRepo = AccessRepository(shellEngine)
        slotRepo = SlotRepository(shellEngine)
        cleanerRepo = CleanerRepository(shellEngine, appLogger)
        socialCleanerEngine = SocialCleanerEngine(shellEngine, appLogger)
    }
}
