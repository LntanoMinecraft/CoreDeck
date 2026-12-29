package com.lntano.coredeck.ui.overview

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lntano.coredeck.R
import com.lntano.coredeck.data.OverviewRepository
import com.lntano.coredeck.domain.model.EnvSnapshot
import com.lntano.coredeck.domain.model.LinkagePolicy
import com.lntano.coredeck.domain.model.RebootTarget
import com.lntano.coredeck.domain.model.SnapshotPhase
import com.lntano.coredeck.ui.components.DeckConfirmDialog
import com.lntano.coredeck.ui.components.DeckSegmentedPill
import com.lntano.coredeck.ui.components.ProgressiveBlurScaffold
import com.lntano.coredeck.ui.components.StatusPill
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(
    env: EnvSnapshot,
    isLoading: Boolean,
    overviewRepo: OverviewRepository,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var showPowerSheet by remember { mutableStateOf(false) }
    var pendingReboot by remember { mutableStateOf<RebootTarget?>(null) }

    ProgressiveBlurScaffold(
        listState = listState,
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    },
                    actions = {
                        if (env.privilegeGranted) {
                            IconButton(onClick = { showPowerSheet = true }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_deck_power),
                                    contentDescription = stringResource(R.string.overview_power_section),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        IconButton(onClick = onRefresh, enabled = !isLoading) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.action_refresh)
                            )
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = stringResource(R.string.action_settings)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent
                    )
                )
                if (isLoading) {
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
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = topContentPadding + 8.dp,
                bottom = 112.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. 运行环境状态卡（直接展示运行时探测返回信息）
            item(key = "overview_env", contentType = "env_card") {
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
                                text = stringResource(R.string.overview_env_card),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            StatusPill(
                                text = stringResource(
                                    if (env.privilegeGranted) R.string.overview_priv_ok
                                    else R.string.overview_priv_denied
                                ),
                                containerColor = if (env.privilegeGranted) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.errorContainer
                                },
                                contentColor = if (env.privilegeGranted) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                }
                            )
                        }

                        if (!env.privilegeGranted) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = stringResource(R.string.overview_priv_guide),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Spacer(modifier = Modifier.height(14.dp))
                            EnvInfoRow(
                                label = stringResource(R.string.overview_backend),
                                value = env.backendLabel.ifBlank { stringResource(R.string.status_unknown) }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            EnvInfoRow(
                                label = stringResource(R.string.overview_version),
                                value = env.backendVersion.ifBlank { stringResource(R.string.status_unknown) }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            EnvInfoRow(
                                label = stringResource(R.string.overview_slot),
                                value = env.slotSuffix.ifBlank { stringResource(R.string.status_none) }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            EnvInfoRow(
                                label = stringResource(R.string.overview_selinux),
                                value = env.selinuxState.ifBlank { stringResource(R.string.status_unknown) }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            EnvInfoRow(
                                label = stringResource(R.string.overview_user),
                                value = "User ${env.currentUserId}"
                            )
                        }
                    }
                }
            }

            // 2. 条件显隐：策略联动卡
            if (env.privilegeGranted && env.linkageAvailable) {
                item(key = "overview_policy", contentType = "policy_card") {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = stringResource(R.string.overview_policy_card),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.overview_policy_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            val selIndex = if (env.linkagePolicy == LinkagePolicy.WHITELIST) 1 else 0
                            DeckSegmentedPill(
                                options = listOf(
                                    stringResource(R.string.overview_policy_default),
                                    stringResource(R.string.overview_policy_whitelist)
                                ),
                                selectedIndex = selIndex,
                                onSelect = { idx ->
                                    val target = if (idx == 1) LinkagePolicy.WHITELIST else LinkagePolicy.DEFAULT
                                    if (target != env.linkagePolicy) {
                                        scope.launch {
                                            val ok = overviewRepo.setLinkagePolicy(target)
                                            val msg = if (ok) R.string.overview_policy_updated else R.string.overview_policy_failed
                                            Toast.makeText(context, context.getString(msg), Toast.LENGTH_SHORT).show()
                                            onRefresh()
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // 3. 条件显隐：系统更新快照状态卡
            if (env.privilegeGranted && env.snapshotAvailable && env.snapshotStatus != null) {
                item(key = "overview_snapshot", contentType = "snapshot_card") {
                    val snap = env.snapshotStatus
                    val (labelRes, pillBg, pillFg) = when (snap.phase) {
                        SnapshotPhase.COMPLETED -> Triple(
                            R.string.overview_snapshot_completed,
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        SnapshotPhase.MERGING -> Triple(
                            R.string.overview_snapshot_merging,
                            MaterialTheme.colorScheme.secondaryContainer,
                            MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        SnapshotPhase.INITIATED -> Triple(
                            R.string.overview_snapshot_initiated,
                            MaterialTheme.colorScheme.tertiaryContainer,
                            MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        SnapshotPhase.FAILED -> Triple(
                            R.string.overview_snapshot_failed,
                            MaterialTheme.colorScheme.errorContainer,
                            MaterialTheme.colorScheme.onErrorContainer
                        )
                        SnapshotPhase.NEEDS_REBOOT -> Triple(
                            R.string.overview_snapshot_needs_reboot,
                            MaterialTheme.colorScheme.secondaryContainer,
                            MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        SnapshotPhase.UNKNOWN -> Triple(
                            R.string.status_unknown,
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                            MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.overview_snapshot_card),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                StatusPill(
                                    text = buildString {
                                        append(stringResource(labelRes))
                                        if (snap.progressPercent != null) {
                                            append(" ${snap.progressPercent}%")
                                        }
                                    },
                                    containerColor = pillBg,
                                    contentColor = pillFg
                                )
                            }
                            if (snap.phase == SnapshotPhase.MERGING && snap.progressPercent != null) {
                                Spacer(modifier = Modifier.height(10.dp))
                                LinearProgressIndicator(
                                    progress = { snap.progressPercent / 100f },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(CircleShape)
                                )
                            }
                            if (snap.sourceFile.isNotBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "${stringResource(R.string.overview_snapshot_file)}: ${snap.sourceFile}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPowerSheet) {
        val sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        )
        ModalBottomSheet(
            onDismissRequest = { showPowerSheet = false },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.overview_power_section),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        PowerMenuRow(
                            label = stringResource(R.string.overview_reboot_system),
                            onClick = {
                                showPowerSheet = false
                                pendingReboot = RebootTarget.SYSTEM
                            }
                        )
                        PowerMenuRow(
                            label = stringResource(R.string.overview_reboot_to_bootloader),
                            onClick = {
                                showPowerSheet = false
                                pendingReboot = RebootTarget.BOOTLOADER
                            }
                        )
                        PowerMenuRow(
                            label = stringResource(R.string.overview_reboot_to_recovery),
                            onClick = {
                                showPowerSheet = false
                                pendingReboot = RebootTarget.RECOVERY
                            }
                        )
                    }
                }
            }
        }
    }

    pendingReboot?.let { target ->
        val label = when (target) {
            RebootTarget.SYSTEM -> stringResource(R.string.overview_reboot_system)
            RebootTarget.BOOTLOADER -> stringResource(R.string.overview_reboot_to_bootloader)
            RebootTarget.RECOVERY -> stringResource(R.string.overview_reboot_to_recovery)
        }
        DeckConfirmDialog(
            title = stringResource(R.string.overview_reboot_confirm_title),
            message = stringResource(R.string.overview_reboot_confirm_msg, label),
            confirmText = stringResource(R.string.action_confirm),
            cancelText = stringResource(R.string.action_cancel),
            isDestructive = true,
            onConfirm = {
                pendingReboot = null
                scope.launch { overviewRepo.reboot(target) }
            },
            onDismiss = { pendingReboot = null }
        )
    }
}

@Composable
private fun EnvInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PowerMenuRow(
    label: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_deck_power),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
