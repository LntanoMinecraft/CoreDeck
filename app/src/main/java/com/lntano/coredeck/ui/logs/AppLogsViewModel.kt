package com.lntano.coredeck.ui.logs

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.lntano.coredeck.core.log.AppLogCounts
import com.lntano.coredeck.core.log.AppLogEntry
import com.lntano.coredeck.core.log.AppLogFilter
import com.lntano.coredeck.core.log.CoreDeckLogger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

@Immutable
data class AppLogsUiState(
    val selectedFilter: AppLogFilter = AppLogFilter.ALL,
    val filteredEntries: List<AppLogEntry> = emptyList(),
    val counts: AppLogCounts = AppLogCounts(),
    val expandedIds: Set<Long> = emptySet()
)

/**
 * 应用日志页面状态管理：
 * - 所有筛选列表与各级别计数在 computeDispatcher（默认 Dispatchers.Default）预计算；
 * - 仅读取内存 StateFlow，零主线程磁盘 I/O。
 */
class AppLogsViewModel(
    private val logger: CoreDeckLogger,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {

    private val _selectedFilter = MutableStateFlow(AppLogFilter.ALL)
    private val _expandedIds = MutableStateFlow<Set<Long>>(emptySet())

    val uiState: StateFlow<AppLogsUiState> = combine(
        logger.entries,
        _selectedFilter,
        _expandedIds
    ) { entries, filter, expanded ->
        AppLogsUiState(
            selectedFilter = filter,
            filteredEntries = CoreDeckLogger.filterEntries(entries, filter),
            counts = CoreDeckLogger.computeCounts(entries),
            expandedIds = expanded
        )
    }
        .flowOn(computeDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = run {
                val snapshot = logger.entries.value
                AppLogsUiState(
                    selectedFilter = AppLogFilter.ALL,
                    filteredEntries = snapshot,
                    counts = CoreDeckLogger.computeCounts(snapshot),
                    expandedIds = emptySet()
                )
            }
        )

    fun selectFilter(filter: AppLogFilter) {
        _selectedFilter.value = filter
    }

    fun toggleExpanded(id: Long) {
        _expandedIds.update { current ->
            if (id in current) current - id else current + id
        }
    }

    fun clearLogs() {
        _expandedIds.value = emptySet()
        logger.clear()
    }

    companion object {
        fun factory(logger: CoreDeckLogger): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(AppLogsViewModel::class.java)) {
                        return AppLogsViewModel(logger = logger) as T
                    }
                    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
    }
}
