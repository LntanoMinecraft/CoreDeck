package com.lntano.coredeck.ui.logs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lntano.coredeck.R
import com.lntano.coredeck.core.log.AppLogEntry
import com.lntano.coredeck.core.log.AppLogFilter
import com.lntano.coredeck.core.log.AppLogLevel
import com.lntano.coredeck.core.log.CoreDeckLogger
import com.lntano.coredeck.ui.components.DeckConfirmDialog
import com.lntano.coredeck.ui.components.ProgressiveBlurScaffold
import com.lntano.coredeck.ui.components.StatusPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 轻量级本地应用日志二级页（纯 MD3E 1.5.0 高性能渲染）：
 * - 筛选列表与各级别计数由 AppLogsViewModel 在后台线程预计算，零主线程 I/O；
 * - 时间戳与耗时在日志写入时预格式化，卡片移除常驻 animateContentSize/animateFloatAsState；
 * - 折叠态不提前组合详情文本，展开箭头旋转下沉至 graphicsLayer。
 */
@Composable
fun AppLogsScreen(
    logger: CoreDeckLogger,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val logsViewModel: AppLogsViewModel = viewModel(
        factory = AppLogsViewModel.factory(logger)
    )
    val uiState by logsViewModel.uiState.collectAsStateWithLifecycle()
    var showClearConfirm by remember { mutableStateOf(false) }

    val filteredEntries = uiState.filteredEntries
    val counts = uiState.counts
    val selectedFilter = uiState.selectedFilter
    val expandedIds = uiState.expandedIds

    val copiedTip = stringResource(R.string.copied_tip)
    val exportedTip = stringResource(R.string.exported_tip)
    val exportFailedTip = stringResource(R.string.export_failed_tip)
    val clearedTip = stringResource(R.string.logs_cleared_tip)
    val shareChooserTitle = stringResource(R.string.logs_share_chooser)
    val shareSubject = stringResource(R.string.logs_share_subject)
    val copyItemLabel = stringResource(R.string.logs_action_copy_item)
    val noDetailLabel = stringResource(R.string.logs_no_detail)
    val filterAllLabel = stringResource(R.string.logs_filter_all)
    val filterShellLabel = stringResource(R.string.logs_filter_shell)
    val filterWarnLabel = stringResource(R.string.logs_filter_warn)
    val filterErrorLabel = stringResource(R.string.logs_filter_error)

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val snapshot = filteredEntries
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val content = CoreDeckLogger.formatExportText(snapshot)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    } ?: false
                }.isSuccess
            }
            Toast.makeText(context, if (ok) exportedTip else exportFailedTip, Toast.LENGTH_SHORT).show()
        }
    }

    val onCopyEntry = remember(context, copiedTip) {
        { entry: AppLogEntry ->
            copyToClipboard(context, "CoreDeck Log", CoreDeckLogger.formatEntryText(entry))
            Toast.makeText(context, copiedTip, Toast.LENGTH_SHORT).show()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        ProgressiveBlurScaffold(
            listState = listState,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.logs_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                val snapshot = filteredEntries
                                scope.launch {
                                    val text = withContext(Dispatchers.Default) {
                                        CoreDeckLogger.formatExportText(snapshot)
                                    }
                                    copyToClipboard(context, "CoreDeck Logs", text)
                                    Toast.makeText(context, copiedTip, Toast.LENGTH_SHORT).show()
                                }
                            },
                            enabled = filteredEntries.isNotEmpty()
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_deck_copy),
                                contentDescription = stringResource(R.string.logs_action_copy_all),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                exportLauncher.launch("coredeck_logs_${System.currentTimeMillis()}.txt")
                            },
                            enabled = filteredEntries.isNotEmpty()
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_deck_export),
                                contentDescription = stringResource(R.string.logs_action_export),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                val snapshot = filteredEntries
                                scope.launch {
                                    val text = withContext(Dispatchers.Default) {
                                        CoreDeckLogger.formatExportText(snapshot)
                                    }
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, shareSubject)
                                        putExtra(Intent.EXTRA_TEXT, text)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, shareChooserTitle))
                                }
                            },
                            enabled = filteredEntries.isNotEmpty()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = stringResource(R.string.logs_action_share),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = { showClearConfirm = true },
                            enabled = counts.all > 0
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.logs_action_clear),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent
                    )
                )
            }
        ) { topContentPadding ->
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = topContentPadding + 8.dp,
                    bottom = 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "logs_filter_row", contentType = "filter_row") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LogFilterPill(
                            label = filterAllLabel,
                            count = counts.all,
                            selected = selectedFilter == AppLogFilter.ALL,
                            onClick = { logsViewModel.selectFilter(AppLogFilter.ALL) }
                        )
                        LogFilterPill(
                            label = filterShellLabel,
                            count = counts.shell,
                            selected = selectedFilter == AppLogFilter.SHELL,
                            onClick = { logsViewModel.selectFilter(AppLogFilter.SHELL) }
                        )
                        LogFilterPill(
                            label = filterWarnLabel,
                            count = counts.warn,
                            selected = selectedFilter == AppLogFilter.WARN,
                            onClick = { logsViewModel.selectFilter(AppLogFilter.WARN) }
                        )
                        LogFilterPill(
                            label = filterErrorLabel,
                            count = counts.error,
                            selected = selectedFilter == AppLogFilter.ERROR,
                            onClick = { logsViewModel.selectFilter(AppLogFilter.ERROR) }
                        )
                    }
                }

                if (filteredEntries.isEmpty()) {
                    item(key = "logs_empty", contentType = "empty_card") {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.logs_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(20.dp)
                            )
                        }
                    }
                } else {
                    items(
                        items = filteredEntries,
                        key = { it.id },
                        contentType = { "log_entry" }
                    ) { entry ->
                        LogEntryCard(
                            entry = entry,
                            expanded = entry.id in expandedIds,
                            copyLabel = copyItemLabel,
                            noDetailLabel = noDetailLabel,
                            onToggle = logsViewModel::toggleExpanded,
                            onCopy = onCopyEntry
                        )
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        DeckConfirmDialog(
            title = stringResource(R.string.logs_clear_confirm_title),
            message = stringResource(R.string.logs_clear_confirm_msg),
            confirmText = stringResource(R.string.action_confirm),
            cancelText = stringResource(R.string.action_cancel),
            isDestructive = true,
            onConfirm = {
                showClearConfirm = false
                logsViewModel.clearLogs()
                Toast.makeText(context, clearedTip, Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showClearConfirm = false }
        )
    }
}

@Composable
private fun LogFilterPill(
    label: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit
) {
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fgColor = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = CircleShape,
        color = bgColor,
        tonalElevation = 0.dp,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Text(
            text = "$label ($count)",
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = fgColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun LogEntryCard(
    entry: AppLogEntry,
    expanded: Boolean,
    copyLabel: String,
    noDetailLabel: String,
    onToggle: (Long) -> Unit,
    onCopy: (AppLogEntry) -> Unit
) {
    val (levelBg, levelFg) = when (entry.level) {
        AppLogLevel.ERROR -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        AppLogLevel.WARN -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        AppLogLevel.SHELL -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        AppLogLevel.INFO -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable { onToggle(entry.id) }
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(
                    text = entry.level.name,
                    containerColor = levelBg,
                    contentColor = levelFg
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = entry.tag,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = entry.formattedTime,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = if (expanded) 180f else 0f }
                )
            }

            if (entry.metaText.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = entry.metaText,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = entry.summary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis
            )

            // 折叠态不组合、不测量大段详情文本
            if (expanded) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = entry.detail.ifBlank { noDetailLabel },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { onCopy(entry) }) {
                        Text(
                            text = copyLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
