package com.lntano.coredeck.ui.tools

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.lntano.coredeck.core.exec.ExecEvent
import com.lntano.coredeck.core.log.CoreDeckLogger
import com.lntano.coredeck.data.SocialCleanerEngine
import com.lntano.coredeck.domain.model.SocialAppTarget
import com.lntano.coredeck.domain.model.SocialCleanCategory
import com.lntano.coredeck.domain.model.SocialCleanSummary
import com.lntano.coredeck.domain.model.SocialScanOutcome
import com.lntano.coredeck.domain.model.SocialScanReport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class SocialCleanerUiState(
    val isScanning: Boolean = false,
    val isCleaning: Boolean = false,
    val scanReport: SocialScanReport? = null,
    val selectedCategories: Set<SocialCleanCategory> = SocialCleanCategory.defaultSelection,
    val lastSummary: SocialCleanSummary? = null,
    val scanFailed: Boolean = false,
    val scanErrorReason: String? = null,
    val mountIsolatedWarning: Boolean = false
) {
    val effectiveSelected: Set<SocialCleanCategory>
        get() {
            val report = scanReport ?: return emptySet()
            return selectedCategories.filter { report.isInstalled(it.app) }.toSet()
        }

    val hasEffectiveSelection: Boolean
        get() = effectiveSelected.isNotEmpty()

    val selectedEstimatedBytes: Long
        get() = scanReport?.selectedBytes(effectiveSelected) ?: 0L

    val selectedAppsToStop: List<SocialAppTarget>
        get() = SocialAppTarget.entries.filter { app ->
            effectiveSelected.any { it.app == app }
        }

    val hasCautionSelection: Boolean
        get() = effectiveSelected.any { it.requiresCaution }
}

/**
 * 社交应用深度清理 MVVM 状态管理（StateFlow）。
 */
class SocialCleanerViewModel(
    private val engine: SocialCleanerEngine,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val logger: CoreDeckLogger? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(SocialCleanerUiState())
    val uiState: StateFlow<SocialCleanerUiState> = _uiState.asStateFlow()

    fun scan() {
        if (_uiState.value.isScanning || _uiState.value.isCleaning) return
        _uiState.update {
            it.copy(
                isScanning = true,
                scanFailed = false,
                scanErrorReason = null,
                mountIsolatedWarning = false
            )
        }
        viewModelScope.launch {
            val result = runCatching {
                withContext(ioDispatcher) { engine.scan() }
            }
            result.fold(
                onSuccess = { outcome ->
                    when (outcome) {
                        is SocialScanOutcome.Success -> {
                            _uiState.update {
                                it.copy(
                                    isScanning = false,
                                    scanReport = outcome.report,
                                    scanFailed = false,
                                    scanErrorReason = null,
                                    mountIsolatedWarning = outcome.mountIsolated
                                )
                            }
                        }

                        is SocialScanOutcome.Error -> {
                            _uiState.update {
                                it.copy(
                                    isScanning = false,
                                    scanFailed = true,
                                    scanErrorReason = outcome.reason,
                                    mountIsolatedWarning = false
                                )
                            }
                        }
                    }
                },
                onFailure = { error ->
                    logger?.error(
                        CoreDeckLogger.TAG_SOCIAL,
                        "Scan threw unexpected exception: ${error.message ?: error::class.java.simpleName}",
                        error.stackTraceToString()
                    )
                    _uiState.update {
                        it.copy(
                            isScanning = false,
                            scanFailed = true,
                            scanErrorReason = error.message ?: error::class.java.simpleName,
                            mountIsolatedWarning = false
                        )
                    }
                }
            )
        }
    }

    fun toggleCategory(category: SocialCleanCategory) {
        val report = _uiState.value.scanReport
        if (report != null && !report.isInstalled(category.app)) return
        _uiState.update { current ->
            val next = if (category in current.selectedCategories) {
                current.selectedCategories - category
            } else {
                current.selectedCategories + category
            }
            current.copy(selectedCategories = next)
        }
    }

    /** 构造过滤结构化汇总哨兵行后的清理日志流 */
    fun buildCleanFlow(): Flow<ExecEvent> {
        val targets = _uiState.value.effectiveSelected
        return engine.streamCleanup(targets)
            .onStart {
                _uiState.update { it.copy(isCleaning = true) }
            }
            .onEach { event ->
                if (event is ExecEvent.Stdout && event.line.startsWith(SocialCleanerEngine.SOCIAL_SUMMARY_PREFIX)) {
                    SocialCleanerEngine.parseCleanSummary(event.line)?.let { summary ->
                        _uiState.update { it.copy(lastSummary = summary) }
                    }
                }
            }
            .onCompletion {
                _uiState.update { it.copy(isCleaning = false) }
            }
            .filterNot { event ->
                event is ExecEvent.Stdout && event.line.startsWith(SocialCleanerEngine.SOCIAL_SUMMARY_PREFIX)
            }
    }

    /** 清理结束后先释放清理态，再自动刷新体积统计 */
    fun onCleanFinished() {
        _uiState.update { it.copy(isCleaning = false) }
        scan()
    }

    companion object {
        fun factory(
            engine: SocialCleanerEngine,
            logger: CoreDeckLogger? = null
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(SocialCleanerViewModel::class.java)) {
                        return SocialCleanerViewModel(engine = engine, logger = logger) as T
                    }
                    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
    }
}
