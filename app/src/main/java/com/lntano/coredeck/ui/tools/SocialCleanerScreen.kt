package com.lntano.coredeck.ui.tools

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lntano.coredeck.R
import com.lntano.coredeck.core.log.CoreDeckLogger
import com.lntano.coredeck.core.terminal.TerminalController
import com.lntano.coredeck.data.SocialCleanerEngine
import com.lntano.coredeck.domain.model.EnvSnapshot
import com.lntano.coredeck.domain.model.SocialAppScanState
import com.lntano.coredeck.domain.model.SocialAppTarget
import com.lntano.coredeck.domain.model.SocialCleanCategory
import com.lntano.coredeck.domain.model.SocialSizeFormatter
import com.lntano.coredeck.ui.components.DeckConfirmDialog
import com.lntano.coredeck.ui.components.ProgressiveBlurScaffold
import com.lntano.coredeck.ui.components.StatusPill

private data class CategoryCopy(
    val titleRes: Int,
    val descRes: Int,
    val tagRes: Int,
    val isCautionTag: Boolean
)

/**
 * 微信 / QQ 社交应用深度清理二级页（纯 MD3E 1.5.0 无边框色调层级）。
 */
@Composable
fun SocialCleanerScreen(
    env: EnvSnapshot,
    socialCleanerEngine: SocialCleanerEngine,
    logger: CoreDeckLogger,
    terminal: TerminalController,
    onBack: () -> Unit,
    onOpenAppLogs: () -> Unit
) {
    val viewModel: SocialCleanerViewModel = viewModel(
        factory = SocialCleanerViewModel.factory(socialCleanerEngine, logger)
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var showConfirm by remember { mutableStateOf(false) }

    val terminalTitle = stringResource(R.string.social_clean_terminal_title)
    val wechatLabel = stringResource(R.string.social_app_wechat)
    val qqLabel = stringResource(R.string.social_app_qq)

    LaunchedEffect(env.privilegeGranted) {
        if (env.privilegeGranted && uiState.scanReport == null) {
            viewModel.scan()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ProgressiveBlurScaffold(
                listState = listState,
                modifier = Modifier.weight(1f),
                topBar = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        TopAppBar(
                            title = {
                                Text(
                                    text = stringResource(R.string.social_clean_title),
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
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = Color.Transparent,
                                scrolledContainerColor = Color.Transparent
                            )
                        )
                        if (uiState.isScanning) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp)
                                    .clip(CircleShape)
                            )
                        }
                    }
                }
            ) { topContentPadding ->
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = topContentPadding + 8.dp,
                        bottom = 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (!env.privilegeGranted) {
                        item(key = "social_priv_denied", contentType = "notice_card") {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(R.string.overview_priv_guide),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(18.dp)
                                )
                            }
                        }
                    }

                    // 顶部预计可释放汇总卡
                    item(key = "social_summary", contentType = "summary_card") {
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(20.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = stringResource(R.string.social_clean_summary_title),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    StatusPill(
                                        text = stringResource(
                                            R.string.social_clean_selected_fmt,
                                            uiState.effectiveSelected.size
                                        ),
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = when {
                                        uiState.isScanning -> stringResource(R.string.social_clean_scanning)
                                        uiState.scanFailed -> stringResource(R.string.social_clean_scan_failed)
                                        uiState.scanReport == null -> stringResource(R.string.social_clean_not_scanned)
                                        else -> SocialSizeFormatter.formatBytes(uiState.selectedEstimatedBytes)
                                    },
                                    style = MaterialTheme.typography.headlineMedium.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (uiState.scanFailed) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                uiState.lastSummary?.let { last ->
                                    Spacer(modifier = Modifier.height(10.dp))
                                    StatusPill(
                                        text = stringResource(
                                            R.string.social_clean_last_freed_fmt,
                                            SocialSizeFormatter.formatBytes(last.freedBytes)
                                        ),
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    // 扫描失败显式错误卡（附查看日志与重试入口，绝不伪装成未安装 + 0 B）
                    if (uiState.scanFailed) {
                        item(key = "social_scan_error", contentType = "error_card") {
                            SocialDiagnosticCard(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                title = stringResource(R.string.social_clean_error_title),
                                detail = uiState.scanErrorReason.orEmpty(),
                                hint = stringResource(R.string.social_clean_error_hint),
                                logsLabel = stringResource(R.string.social_clean_action_view_logs),
                                retryLabel = stringResource(R.string.action_retry),
                                retryEnabled = env.privilegeGranted && !uiState.isScanning,
                                onViewLogs = onOpenAppLogs,
                                onRetry = { viewModel.scan() }
                            )
                        }
                    } else if (uiState.mountIsolatedWarning) {
                        item(key = "social_mount_isolated", contentType = "warn_card") {
                            SocialDiagnosticCard(
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                title = stringResource(R.string.social_clean_isolated_title),
                                detail = stringResource(R.string.social_clean_isolated_desc),
                                hint = "",
                                logsLabel = stringResource(R.string.social_clean_action_view_logs),
                                retryLabel = stringResource(R.string.action_retry),
                                retryEnabled = env.privilegeGranted && !uiState.isScanning,
                                onViewLogs = onOpenAppLogs,
                                onRetry = { viewModel.scan() }
                            )
                        }
                    }

                    // 微信卡片
                    item(key = "social_app_wechat", contentType = "app_card") {
                        SocialAppCard(
                            app = SocialAppTarget.WECHAT,
                            title = wechatLabel,
                            appState = uiState.scanReport?.wechat,
                            scanned = uiState.scanReport != null,
                            selected = uiState.selectedCategories,
                            isScanning = uiState.isScanning,
                            onToggleCategory = viewModel::toggleCategory
                        )
                    }

                    // QQ 卡片
                    item(key = "social_app_qq", contentType = "app_card") {
                        SocialAppCard(
                            app = SocialAppTarget.QQ,
                            title = qqLabel,
                            appState = uiState.scanReport?.qq,
                            scanned = uiState.scanReport != null,
                            selected = uiState.selectedCategories,
                            isScanning = uiState.isScanning,
                            onToggleCategory = viewModel::toggleCategory
                        )
                    }
                }
            }

            // 底部固定双主操作栏（无边框阶梯表面）
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 0.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.scan() },
                        enabled = env.privilegeGranted && !uiState.isScanning && !uiState.isCleaning,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(R.string.social_clean_btn_scan),
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Button(
                        onClick = { showConfirm = true },
                        enabled = env.privilegeGranted && !uiState.isScanning && !uiState.isCleaning && uiState.hasEffectiveSelection,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(R.string.social_clean_btn_clean),
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }

    if (showConfirm) {
        val stopNames = uiState.selectedAppsToStop.joinToString(" / ") { app ->
            if (app == SocialAppTarget.WECHAT) wechatLabel else qqLabel
        }
        val baseMsg = stringResource(
            R.string.social_clean_confirm_msg,
            stopNames,
            uiState.effectiveSelected.size,
            SocialSizeFormatter.formatBytes(uiState.selectedEstimatedBytes)
        )
        val cautionMsg = if (uiState.hasCautionSelection) {
            "\n\n" + stringResource(R.string.social_clean_confirm_caution)
        } else {
            ""
        }
        DeckConfirmDialog(
            title = stringResource(R.string.social_clean_confirm_title),
            message = baseMsg + cautionMsg,
            confirmText = stringResource(R.string.action_confirm),
            cancelText = stringResource(R.string.action_cancel),
            isDestructive = uiState.hasCautionSelection,
            onConfirm = {
                showConfirm = false
                terminal.runStream(
                    title = terminalTitle,
                    flow = viewModel.buildCleanFlow(),
                    offerRebootOnSuccess = false,
                    onFinished = { viewModel.onCleanFinished() }
                )
            },
            onDismiss = { showConfirm = false }
        )
    }
}

@Composable
private fun SocialAppCard(
    app: SocialAppTarget,
    title: String,
    appState: SocialAppScanState?,
    scanned: Boolean,
    selected: Set<SocialCleanCategory>,
    isScanning: Boolean,
    onToggleCategory: (SocialCleanCategory) -> Unit
) {
    val installed = !scanned || appState?.installed == true
    val interactive = scanned && appState?.installed == true && !isScanning
    val categories = remember(app) { SocialCleanCategory.categoriesFor(app) }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (installed) 1f else 0.56f)
    ) {
        Column(modifier = Modifier.padding(vertical = 14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                val badgeText = when {
                    !scanned -> stringResource(R.string.social_clean_not_scanned)
                    appState?.installed != true -> stringResource(R.string.social_clean_not_installed)
                    app == SocialAppTarget.WECHAT && (appState.accountCount) > 0 ->
                        stringResource(R.string.social_clean_accounts_fmt, appState.accountCount)
                    else -> stringResource(R.string.social_clean_installed)
                }
                val (badgeBg, badgeFg) = if (installed && scanned) {
                    MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
                }
                StatusPill(
                    text = badgeText,
                    containerColor = badgeBg,
                    contentColor = badgeFg
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Column(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                categories.forEach { category ->
                    val copy = categoryCopy(category)
                    val checked = category in selected
                    val sizeText = when {
                        !scanned || appState?.installed != true -> "--"
                        else -> SocialSizeFormatter.formatBytes(appState.bytesFor(category))
                    }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(enabled = interactive) { onToggleCategory(category) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 6.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { onToggleCategory(category) },
                                enabled = interactive
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = stringResource(copy.titleRes),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    val (tagBg, tagFg) = if (copy.isCautionTag) {
                                        MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                                    }
                                    StatusPill(
                                        text = stringResource(copy.tagRes),
                                        containerColor = tagBg,
                                        contentColor = tagFg
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stringResource(copy.descRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = sizeText,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFeatureSettings = "tnum"
                                ),
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun categoryCopy(category: SocialCleanCategory): CategoryCopy = when (category) {
    SocialCleanCategory.WECHAT_BASIC -> CategoryCopy(
        titleRes = R.string.social_cat_mm_basic_title,
        descRes = R.string.social_cat_mm_basic_desc,
        tagRes = R.string.social_tag_safe,
        isCautionTag = false
    )
    SocialCleanCategory.WECHAT_ONDEMAND -> CategoryCopy(
        titleRes = R.string.social_cat_mm_ondemand_title,
        descRes = R.string.social_cat_mm_ondemand_desc,
        tagRes = R.string.social_tag_ondemand,
        isCautionTag = false
    )
    SocialCleanCategory.WECHAT_REBUILDABLE -> CategoryCopy(
        titleRes = R.string.social_cat_mm_rebuild_title,
        descRes = R.string.social_cat_mm_rebuild_desc,
        tagRes = R.string.social_tag_rebuild,
        isCautionTag = true
    )
    SocialCleanCategory.QQ_BASIC -> CategoryCopy(
        titleRes = R.string.social_cat_qq_basic_title,
        descRes = R.string.social_cat_qq_basic_desc,
        tagRes = R.string.social_tag_safe,
        isCautionTag = false
    )
    SocialCleanCategory.QQ_MEDIA -> CategoryCopy(
        titleRes = R.string.social_cat_qq_media_title,
        descRes = R.string.social_cat_qq_media_desc,
        tagRes = R.string.social_tag_expire,
        isCautionTag = true
    )
    SocialCleanCategory.QQ_EMOJI -> CategoryCopy(
        titleRes = R.string.social_cat_qq_emoji_title,
        descRes = R.string.social_cat_qq_emoji_desc,
        tagRes = R.string.social_tag_keep,
        isCautionTag = true
    )
}

@Composable
private fun SocialDiagnosticCard(
    containerColor: Color,
    contentColor: Color,
    title: String,
    detail: String,
    hint: String,
    logsLabel: String,
    retryLabel: String,
    retryEnabled: Boolean,
    onViewLogs: () -> Unit,
    onRetry: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = contentColor
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentColor
                )
            }
            if (detail.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor
                )
            }
            if (hint.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.85f)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onViewLogs,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = logsLabel,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Button(
                    onClick = onRetry,
                    enabled = retryEnabled,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = retryLabel,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
