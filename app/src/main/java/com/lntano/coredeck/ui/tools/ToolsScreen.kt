package com.lntano.coredeck.ui.tools

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lntano.coredeck.R
import com.lntano.coredeck.core.exec.ExecEvent
import com.lntano.coredeck.core.exec.ShellParsers
import com.lntano.coredeck.core.prefs.DeckPreferences
import com.lntano.coredeck.core.prefs.DeckSettings
import com.lntano.coredeck.core.terminal.TerminalController
import com.lntano.coredeck.data.AddonRepository
import com.lntano.coredeck.data.CleanerRepository
import com.lntano.coredeck.data.SlotRepository
import com.lntano.coredeck.domain.model.AddonItem
import com.lntano.coredeck.domain.model.BackendKind
import com.lntano.coredeck.domain.model.CleanSummary
import com.lntano.coredeck.domain.model.EnvSnapshot
import com.lntano.coredeck.domain.model.SnapshotPhase
import com.lntano.coredeck.ui.addons.copyUriToCache
import com.lntano.coredeck.ui.components.DeckConfirmDialog
import com.lntano.coredeck.ui.components.DeckSegmentedPill
import com.lntano.coredeck.ui.components.ProgressiveBlurScaffold
import com.lntano.coredeck.ui.components.StatusPill
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.util.Locale

private enum class SlotConfirmKind {
    INACTIVE, CURRENT, RESTORE
}

@Composable
fun ToolsScreen(
    env: EnvSnapshot,
    settings: DeckSettings,
    preferences: DeckPreferences,
    slotRepo: SlotRepository,
    addonRepo: AddonRepository,
    cleanerRepo: CleanerRepository,
    terminal: TerminalController,
    onOpenSocialCleaner: () -> Unit,
    onOpenAppLogs: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var pendingSlotDialog by remember { mutableStateOf<SlotConfirmKind?>(null) }
    var showGuardPicker by remember { mutableStateOf(false) }
    var showMergeRestoreWarn by remember { mutableStateOf(false) }
    var guardAddons by remember { mutableStateOf<List<AddonItem>>(emptyList()) }

    var cleanModeIdx by remember(settings.defaultCleanDryRun) {
        mutableIntStateOf(if (settings.defaultCleanDryRun) 0 else 1)
    }
    var showCleanConfirm by remember { mutableStateOf(false) }
    var lastCleanSummary by remember { mutableStateOf<CleanSummary?>(null) }

    val imgPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val cached = copyUriToCache(context, uri, "input_img_${System.currentTimeMillis()}.img")
            if (cached == null) {
                Toast.makeText(context, context.getString(R.string.addons_copy_cache_failed), Toast.LENGTH_SHORT).show()
                return@launch
            }
            terminal.runStream(
                title = context.getString(R.string.tools_terminal_slot_local),
                flow = slotRepo.streamModifyLocalImage(cached.absolutePath),
                offerRebootOnSuccess = false,
                onFinished = {
                    runCatching { cached.delete() }
                }
            )
        }
    }

    fun executeClean(dryRun: Boolean) {
        val titleRes = if (dryRun) R.string.tools_clean_terminal_preview else R.string.tools_clean_terminal_apply
        val intercepted = cleanerRepo.streamCleanup(dryRun)
            .onEach { event ->
                if (event is ExecEvent.Stdout && event.line.startsWith(ShellParsers.CLEAN_SUMMARY_PREFIX)) {
                    ShellParsers.parseCleanSummary(event.line)?.let { summary ->
                        lastCleanSummary = summary
                    }
                }
            }
            .filterNot { event ->
                event is ExecEvent.Stdout && event.line.startsWith(ShellParsers.CLEAN_SUMMARY_PREFIX)
            }
        terminal.runStream(
            title = context.getString(titleRes),
            flow = intercepted,
            offerRebootOnSuccess = false
        )
    }

    fun restoreGuardModules() {
        scope.launch {
            val ids = settings.otaSuspendedIds
            var count = 0
            for (id in ids) {
                if (addonRepo.setEnabled(id, true)) count++
            }
            preferences.setOtaSuspendedIds(emptySet())
            Toast.makeText(
                context,
                context.getString(R.string.tools_ota_guard_done_restore, count),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    ProgressiveBlurScaffold(
        listState = listState,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.tools_title),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold
                    )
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
                bottom = 112.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 分区 1：槽位与镜像维护
            item(key = "tools_slot_section", contentType = "slot_section") {
                Text(
                    text = stringResource(R.string.tools_section_slot),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))

                if (!env.privilegeGranted || env.backendKind != BackendKind.PRIMARY || !env.imageToolAvailable) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(
                                if (!env.privilegeGranted) R.string.overview_priv_guide
                                else R.string.tools_slot_unavailable
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(18.dp)
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            ToolActionRow(
                                title = stringResource(R.string.tools_slot_inactive),
                                subtitle = stringResource(R.string.tools_slot_inactive_desc),
                                onClick = { pendingSlotDialog = SlotConfirmKind.INACTIVE }
                            )
                            ToolActionRow(
                                title = stringResource(R.string.tools_slot_current),
                                subtitle = stringResource(R.string.tools_slot_current_desc),
                                onClick = { pendingSlotDialog = SlotConfirmKind.CURRENT }
                            )
                            ToolActionRow(
                                title = stringResource(R.string.tools_slot_local_img),
                                subtitle = stringResource(R.string.tools_slot_local_img_desc),
                                onClick = { imgPicker.launch(arrayOf("*/*")) }
                            )
                            ToolActionRow(
                                title = stringResource(R.string.tools_slot_restore),
                                subtitle = stringResource(R.string.tools_slot_restore_desc),
                                accentColor = MaterialTheme.colorScheme.error,
                                onClick = { pendingSlotDialog = SlotConfirmKind.RESTORE }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // OTA 护航清单卡片
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        scope.launch {
                                            guardAddons = addonRepo.listAddons()
                                            showGuardPicker = true
                                        }
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.tools_ota_guard_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = stringResource(R.string.tools_ota_guard_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    text = if (settings.otaSuspendedIds.isNotEmpty()) {
                                        stringResource(R.string.tools_ota_guard_suspended_fmt, settings.otaSuspendedIds.size)
                                    } else {
                                        stringResource(R.string.tools_ota_guard_selected_fmt, settings.otaGuardIds.size)
                                    },
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        scope.launch {
                                            val all = addonRepo.listAddons()
                                            val activeTargets = all
                                                .filter { it.id in settings.otaGuardIds && !it.disabled && !it.pendingRemove }
                                                .map { it.id }
                                            val suspended = mutableSetOf<String>()
                                            suspended.addAll(settings.otaSuspendedIds)
                                            for (id in activeTargets) {
                                                if (addonRepo.setEnabled(id, false)) {
                                                    suspended.add(id)
                                                }
                                            }
                                            preferences.setOtaSuspendedIds(suspended)
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.tools_ota_guard_done_disable, activeTargets.size),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    enabled = settings.otaGuardIds.isNotEmpty(),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.tools_ota_guard_disable))
                                }
                                Button(
                                    onClick = {
                                        val phase = env.snapshotStatus?.phase
                                        if (phase == SnapshotPhase.INITIATED || phase == SnapshotPhase.MERGING) {
                                            showMergeRestoreWarn = true
                                        } else {
                                            restoreGuardModules()
                                        }
                                    },
                                    enabled = settings.otaSuspendedIds.isNotEmpty(),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.tools_ota_guard_restore))
                                }
                            }
                        }
                    }
                }
            }

            // 分区 2：系统缓存安全清理
            item(key = "tools_clean_section", contentType = "clean_section") {
                Text(
                    text = stringResource(R.string.tools_section_clean),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        val isDryRun = cleanModeIdx == 0
                        DeckSegmentedPill(
                            options = listOf(
                                stringResource(R.string.tools_clean_dry_run),
                                stringResource(R.string.tools_clean_apply)
                            ),
                            selectedIndex = cleanModeIdx,
                            onSelect = { cleanModeIdx = it }
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = stringResource(
                                if (isDryRun) R.string.tools_clean_dry_run_desc else R.string.tools_clean_apply_desc
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Button(
                            onClick = {
                                if (isDryRun) {
                                    executeClean(dryRun = true)
                                } else {
                                    showCleanConfirm = true
                                }
                            },
                            enabled = env.privilegeGranted,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(
                                    if (isDryRun) R.string.tools_clean_start_preview
                                    else R.string.tools_clean_start_apply
                                ),
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // 最近一次缓存清理统计卡
            lastCleanSummary?.let { summary ->
                item(key = "tools_clean_summary", contentType = "clean_summary") {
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
                                    text = stringResource(R.string.tools_clean_summary_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                StatusPill(
                                    text = stringResource(
                                        if (summary.dryRun) R.string.tools_clean_dry_run else R.string.tools_clean_apply
                                    ),
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                MetricTile(
                                    label = stringResource(R.string.tools_clean_freed),
                                    value = String.format(Locale.US, "%.1f MB", summary.freedMb),
                                    modifier = Modifier.weight(1f)
                                )
                                MetricTile(
                                    label = stringResource(R.string.tools_clean_dirs),
                                    value = summary.cacheDirs.toString(),
                                    modifier = Modifier.weight(1f)
                                )
                                MetricTile(
                                    label = stringResource(R.string.tools_clean_items),
                                    value = summary.cacheItems.toString(),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                MetricTile(
                                    label = stringResource(R.string.tools_clean_old),
                                    value = summary.oldItems.toString(),
                                    modifier = Modifier.weight(1f)
                                )
                                MetricTile(
                                    label = stringResource(R.string.tools_clean_locked),
                                    value = summary.skippedLocked.toString(),
                                    modifier = Modifier.weight(1f)
                                )
                                MetricTile(
                                    label = stringResource(R.string.tools_clean_failed),
                                    value = summary.failedCount.toString(),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            // 分区 3：社交应用深度清理（独立入口，与系统缓存清理完全解耦）
            item(key = "tools_social_section", contentType = "social_section") {
                Text(
                    text = stringResource(R.string.tools_section_social),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(onClick = onOpenSocialCleaner)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.tools_social_entry_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.tools_social_entry_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 分区 4：诊断与日志（独立入口）
            item(key = "tools_diagnostics_section", contentType = "diagnostics_section") {
                Text(
                    text = stringResource(R.string.tools_section_diagnostics),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(onClick = onOpenAppLogs)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.tools_logs_entry_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.tools_logs_entry_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    pendingSlotDialog?.let { kind ->
        val (titleRes, msgRes, termTitleRes, offerReboot) = when (kind) {
            SlotConfirmKind.INACTIVE -> Quad(
                R.string.tools_slot_inactive_warn_title,
                R.string.tools_slot_inactive_warn_msg,
                R.string.tools_terminal_slot_inactive,
                true
            )
            SlotConfirmKind.CURRENT -> Quad(
                R.string.tools_slot_current_warn_title,
                R.string.tools_slot_current_warn_msg,
                R.string.tools_terminal_slot_current,
                true
            )
            SlotConfirmKind.RESTORE -> Quad(
                R.string.tools_slot_restore_warn_title,
                R.string.tools_slot_restore_warn_msg,
                R.string.tools_terminal_slot_restore,
                false
            )
        }
        DeckConfirmDialog(
            title = stringResource(titleRes),
            message = stringResource(msgRes),
            confirmText = stringResource(R.string.action_continue),
            cancelText = stringResource(R.string.action_cancel),
            isDestructive = kind == SlotConfirmKind.RESTORE,
            onConfirm = {
                pendingSlotDialog = null
                val flow = when (kind) {
                    SlotConfirmKind.INACTIVE -> slotRepo.streamInstallInactiveSlot()
                    SlotConfirmKind.CURRENT -> slotRepo.streamInstallCurrentSlot()
                    SlotConfirmKind.RESTORE -> slotRepo.streamRestoreStock()
                }
                terminal.runStream(
                    title = context.getString(termTitleRes),
                    flow = flow,
                    offerRebootOnSuccess = offerReboot
                )
            },
            onDismiss = { pendingSlotDialog = null }
        )
    }

    if (showCleanConfirm) {
        DeckConfirmDialog(
            title = stringResource(R.string.tools_clean_apply_confirm_title),
            message = stringResource(R.string.tools_clean_apply_confirm_msg),
            confirmText = stringResource(R.string.action_confirm),
            cancelText = stringResource(R.string.action_cancel),
            onConfirm = {
                showCleanConfirm = false
                executeClean(dryRun = false)
            },
            onDismiss = { showCleanConfirm = false }
        )
    }

    if (showMergeRestoreWarn) {
        val phaseText = when (env.snapshotStatus?.phase) {
            SnapshotPhase.MERGING -> stringResource(R.string.overview_snapshot_merging)
            SnapshotPhase.INITIATED -> stringResource(R.string.overview_snapshot_initiated)
            else -> stringResource(R.string.status_unknown)
        }
        DeckConfirmDialog(
            title = stringResource(R.string.tools_ota_guard_merge_warn_title),
            message = stringResource(R.string.tools_ota_guard_merge_warn_msg, phaseText),
            confirmText = stringResource(R.string.action_continue),
            cancelText = stringResource(R.string.action_cancel),
            isDestructive = true,
            onConfirm = {
                showMergeRestoreWarn = false
                restoreGuardModules()
            },
            onDismiss = { showMergeRestoreWarn = false }
        )
    }

    if (showGuardPicker) {
        OtaGuardPickerSheet(
            addons = guardAddons,
            initialSelected = settings.otaGuardIds,
            onConfirm = { selected ->
                showGuardPicker = false
                scope.launch { preferences.setOtaGuardIds(selected) }
            },
            onDismiss = { showGuardPicker = false }
        )
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

@Composable
private fun ToolActionRow(
    title: String,
    subtitle: String,
    accentColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = accentColor
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OtaGuardPickerSheet(
    addons: List<AddonItem>,
    initialSelected: Set<String>,
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val config = LocalConfiguration.current
    val sheetHeight = (config.screenHeightDp * 0.86f).dp
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val pickerListState = rememberLazyListState()
    val checked = remember {
        mutableStateMapOf<String, Boolean>().apply {
            initialSelected.forEach { put(it, true) }
        }
    }

    LaunchedEffect(addons) {
        addons.forEach { if (it.id !in checked) checked[it.id] = it.id in initialSelected }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        dragHandle = null,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(sheetHeight)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.tools_ota_guard_pick_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            if (addons.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.addons_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    state = pickerListState,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(
                        items = addons,
                        key = { it.id },
                        contentType = { "guard_addon_row" }
                    ) { mod ->
                        val isChecked = checked[mod.id] == true
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .clickable { checked[mod.id] = !isChecked }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mod.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = mod.id,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { checked[mod.id] = it }
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = { onConfirm(checked.filter { it.value }.keys.toSet()) },
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                Text(stringResource(R.string.action_confirm))
            }
        }
    }
}
