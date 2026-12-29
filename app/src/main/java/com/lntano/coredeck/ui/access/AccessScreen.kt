package com.lntano.coredeck.ui.access

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lntano.coredeck.R
import com.lntano.coredeck.core.apps.AppMetaCache
import com.lntano.coredeck.core.apps.AppVisualMeta
import com.lntano.coredeck.core.exec.ShellParsers
import com.lntano.coredeck.data.AccessRepository
import com.lntano.coredeck.domain.model.BackendKind
import com.lntano.coredeck.domain.model.EnvSnapshot
import com.lntano.coredeck.domain.model.ExclusionGroup
import com.lntano.coredeck.domain.model.InstalledPkg
import com.lntano.coredeck.domain.model.PolicyItem
import com.lntano.coredeck.ui.components.DeckSearchField
import com.lntano.coredeck.ui.components.DeckSegmentedPill
import com.lntano.coredeck.ui.components.ProgressiveBlurScaffold
import com.lntano.coredeck.ui.components.StatusPill
import kotlinx.coroutines.launch

@Composable
fun AccessScreen(
    env: EnvSnapshot,
    accessRepo: AccessRepository,
    appMetaCache: AppMetaCache
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val policyListState = rememberLazyListState()
    val exclusionListState = rememberLazyListState()
    var activeSegment by remember { mutableIntStateOf(0) } // 0 = 授权管理, 1 = 排除列表

    var loading by remember { mutableStateOf(false) }
    var installedPkgs by remember { mutableStateOf<List<InstalledPkg>>(emptyList()) }
    var installTimes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var policyRows by remember { mutableStateOf<List<PolicyItem>>(emptyList()) }
    var exclusionEnabled by remember { mutableStateOf(false) }
    var exclusionGroups by remember { mutableStateOf<List<ExclusionGroup>>(emptyList()) }

    val metaMap = remember { mutableStateMapOf<String, AppVisualMeta>() }

    fun refreshAll(fetchTimes: Boolean = false) {
        if (!env.privilegeGranted || env.backendKind != BackendKind.PRIMARY) return
        scope.launch {
            loading = true
            val pkgs = accessRepo.loadInstalledPackages(env.currentUserId)
            val times = if (fetchTimes || installTimes.isEmpty()) {
                accessRepo.loadInstallTimes().also { installTimes = it }
            } else {
                installTimes
            }
            installedPkgs = pkgs.map { it.copy(lastInstallOrUpdateMs = times[it.packageName] ?: 0L) }
            policyRows = accessRepo.loadPolicies(installedPkgs)
            exclusionEnabled = accessRepo.isExclusionEnabled()
            exclusionGroups = accessRepo.loadExclusions()
            loading = false
        }
    }

    LaunchedEffect(env.privilegeGranted, env.backendKind) {
        if (env.privilegeGranted && env.backendKind == BackendKind.PRIMARY) {
            refreshAll(fetchTimes = true)
        }
    }

    val activeListState = if (activeSegment == 0) policyListState else exclusionListState

    ProgressiveBlurScaffold(
        listState = activeListState,
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.access_title),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = { refreshAll(fetchTimes = true) },
                            enabled = !loading && env.backendKind == BackendKind.PRIMARY
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.action_refresh))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent
                    )
                )

                if (env.privilegeGranted && env.backendKind == BackendKind.PRIMARY) {
                    Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        DeckSegmentedPill(
                            options = listOf(
                                stringResource(R.string.access_tab_policy),
                                stringResource(R.string.access_tab_exclusion)
                            ),
                            selectedIndex = activeSegment,
                            onSelect = { activeSegment = it }
                        )
                    }

                    if (loading) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                                .clip(CircleShape)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }
            }
        }
    ) { topContentPadding ->
        if (!env.privilegeGranted || env.backendKind != BackendKind.PRIMARY) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topContentPadding, start = 24.dp, end = 24.dp, bottom = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = stringResource(R.string.access_unsupported_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(
                                if (!env.privilegeGranted) R.string.overview_priv_guide
                                else R.string.access_unsupported_desc
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            return@ProgressiveBlurScaffold
        }

        if (activeSegment == 0) {
            PolicyPane(
                listState = policyListState,
                installedPkgs = installedPkgs,
                policyRows = policyRows,
                appMetaCache = appMetaCache,
                metaMap = metaMap,
                topContentPadding = topContentPadding,
                onToggle = { uid, pkgName, grant ->
                    scope.launch {
                        val ok = accessRepo.setPolicy(uid, pkgName, grant)
                        val msg = when {
                            !ok -> R.string.access_policy_failed
                            grant -> R.string.access_policy_granted
                            else -> R.string.access_policy_revoked
                        }
                        Toast.makeText(context, context.getString(msg), Toast.LENGTH_SHORT).show()
                        refreshAll(fetchTimes = false)
                    }
                }
            )
        } else {
            ExclusionPane(
                listState = exclusionListState,
                enabled = exclusionEnabled,
                groups = exclusionGroups,
                installedPkgs = installedPkgs,
                appMetaCache = appMetaCache,
                metaMap = metaMap,
                topContentPadding = topContentPadding,
                onToggleMaster = { next ->
                    scope.launch {
                        if (accessRepo.setExclusionEnabled(next)) {
                            exclusionEnabled = next
                        }
                    }
                },
                onRemoveProcess = { pkg, proc ->
                    scope.launch {
                        if (accessRepo.removeExclusion(pkg, proc)) {
                            Toast.makeText(context, context.getString(R.string.access_exclusion_updated), Toast.LENGTH_SHORT).show()
                            exclusionGroups = accessRepo.loadExclusions()
                        }
                    }
                },
                onRemovePackages = { pkgs ->
                    scope.launch {
                        if (accessRepo.removeExclusionPackages(pkgs)) {
                            Toast.makeText(context, context.getString(R.string.access_exclusion_updated), Toast.LENGTH_SHORT).show()
                            exclusionGroups = accessRepo.loadExclusions()
                        }
                    }
                },
                onAddPackages = { pkgs, includeSub ->
                    scope.launch {
                        accessRepo.addExclusions(pkgs, includeSub)
                        Toast.makeText(context, context.getString(R.string.access_exclusion_updated), Toast.LENGTH_SHORT).show()
                        exclusionGroups = accessRepo.loadExclusions()
                    }
                }
            )
        }
    }
}

@Composable
private fun PolicyPane(
    listState: LazyListState,
    installedPkgs: List<InstalledPkg>,
    policyRows: List<PolicyItem>,
    appMetaCache: AppMetaCache,
    metaMap: MutableMap<String, AppVisualMeta>,
    topContentPadding: Dp,
    onToggle: (uid: Int, pkgName: String, grant: Boolean) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filterMode by remember { mutableIntStateOf(0) } // 0 = 已授权, 1 = 第三方, 2 = 全部
    var sortRecent by remember { mutableStateOf(true) }

    val grantedUidSet = remember(policyRows) {
        policyRows.filter { it.isGranted }.map { it.uid }.toSet()
    }

    val displayItems = remember(installedPkgs, policyRows, query, filterMode, sortRecent) {
        val base = when (filterMode) {
            0 -> policyRows
            1 -> installedPkgs.filter { it.isUserApp }.map {
                PolicyItem(
                    uid = it.uid,
                    policy = if (it.uid in grantedUidSet) 2 else 0,
                    packageName = it.packageName,
                    apkPath = it.apkPath,
                    isUserApp = true,
                    lastInstallOrUpdateMs = it.lastInstallOrUpdateMs
                )
            }
            else -> installedPkgs.map {
                PolicyItem(
                    uid = it.uid,
                    policy = if (it.uid in grantedUidSet) 2 else 0,
                    packageName = it.packageName,
                    apkPath = it.apkPath,
                    isUserApp = it.isUserApp,
                    lastInstallOrUpdateMs = it.lastInstallOrUpdateMs
                )
            }
        }
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) base else Snapshot.withoutReadObservation {
            base.filter {
                val label = (metaMap[it.packageName] ?: appMetaCache.peek(it.packageName))?.label.orEmpty().lowercase()
                it.packageName.lowercase().contains(q) || label.contains(q) || it.uid.toString().contains(q)
            }
        }
        if (sortRecent) {
            filtered.sortedWith(
                compareByDescending<PolicyItem> { it.lastInstallOrUpdateMs }
                    .thenBy { it.packageName.lowercase() }
            )
        } else {
            // 仅在切换排序方式、筛选条件或刷新数据时快照读取一次标签，避免异步加载中文名时整表跳动
            Snapshot.withoutReadObservation {
                filtered.sortedBy {
                    ((metaMap[it.packageName] ?: appMetaCache.peek(it.packageName))?.label ?: it.packageName).lowercase()
                }
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topContentPadding + 6.dp,
            bottom = 112.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "policy_filters", contentType = "filter_bar") {
            Column(modifier = Modifier.fillMaxWidth()) {
                DeckSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = stringResource(R.string.search_hint)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 左侧：互斥范围筛选胶囊
                    Row(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(
                            0 to R.string.access_filter_granted,
                            1 to R.string.access_filter_user,
                            2 to R.string.access_filter_all
                        ).forEach { (idx, res) ->
                            val selected = filterMode == idx
                            Surface(
                                shape = CircleShape,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                contentColor = if (selected) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                onClick = { filterMode = idx }
                            ) {
                                Text(
                                    text = stringResource(res),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    // 右侧：独立排序切换胶囊
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.primary,
                        onClick = { sortRecent = !sortRecent }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_deck_swap_vert),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(
                                    if (sortRecent) R.string.access_sort_recent else R.string.access_sort_name
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        if (displayItems.isEmpty()) {
            item(key = "policy_empty", contentType = "empty_state") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.empty_list),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(
                items = displayItems,
                key = { "${it.uid}_${it.packageName}" },
                contentType = { "policy_row" }
            ) { row ->
                LaunchedEffect(row.packageName, row.apkPath) {
                    if (row.apkPath.isNotBlank() && row.packageName !in metaMap) {
                        metaMap[row.packageName] = appMetaCache.load(row.packageName, row.apkPath)
                    }
                }
                val meta = metaMap[row.packageName] ?: appMetaCache.peek(row.packageName)
                val title = when {
                    row.isShell -> stringResource(R.string.access_shell_label)
                    row.isUnknown -> stringResource(R.string.access_unknown_app)
                    else -> meta?.label ?: row.packageName
                }
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIconAvatar(meta = meta, fallbackText = title)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${row.packageName.ifBlank { "-" }} · ${stringResource(R.string.access_uid_fmt, row.uid)}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = row.isGranted,
                            onCheckedChange = { checked ->
                                onToggle(row.uid, row.packageName, checked)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExclusionPane(
    listState: LazyListState,
    enabled: Boolean,
    groups: List<ExclusionGroup>,
    installedPkgs: List<InstalledPkg>,
    appMetaCache: AppMetaCache,
    metaMap: MutableMap<String, AppVisualMeta>,
    topContentPadding: Dp,
    onToggleMaster: (Boolean) -> Unit,
    onRemoveProcess: (pkg: String, proc: String) -> Unit,
    onRemovePackages: (Collection<String>) -> Unit,
    onAddPackages: (Collection<String>, includeSubprocs: Boolean) -> Unit
) {
    val pkgByName = remember(installedPkgs) { installedPkgs.associateBy { it.packageName } }
    val expandedSet = remember { mutableStateMapOf<String, Boolean>() }
    val selectedPkgs = remember { mutableStateMapOf<String, Boolean>() }
    var showAddSheet by remember { mutableStateOf(false) }

    val selectedCount = selectedPkgs.count { it.value }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topContentPadding + 6.dp,
            bottom = 112.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 总开关卡片
        item(key = "exclusion_master", contentType = "exclusion_master") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.access_exclusion_master),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = stringResource(R.string.access_exclusion_master_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = enabled, onCheckedChange = onToggleMaster)
                }
            }
        }

        // 操作栏：添加 / 批量移除
        item(key = "exclusion_actions", contentType = "exclusion_actions") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { showAddSheet = true },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.access_exclusion_add))
                }
                if (selectedCount > 0) {
                    FilledTonalButton(
                        onClick = {
                            val targets = selectedPkgs.filter { it.value }.keys.toList()
                            selectedPkgs.clear()
                            onRemovePackages(targets)
                        },
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.access_exclusion_batch_remove, selectedCount))
                    }
                }
            }
        }

        if (groups.isEmpty()) {
            item(key = "exclusion_empty", contentType = "empty_state") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 42.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.access_exclusion_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(
                items = groups,
                key = { it.packageName },
                contentType = { "exclusion_group" }
            ) { group ->
                val installed = pkgByName[group.packageName]
                LaunchedEffect(group.packageName, installed?.apkPath) {
                    if (installed != null && group.packageName !in metaMap) {
                        metaMap[group.packageName] = appMetaCache.load(group.packageName, installed.apkPath)
                    }
                }
                val meta = metaMap[group.packageName] ?: appMetaCache.peek(group.packageName)
                val title = meta?.label ?: group.packageName
                val expanded = expandedSet[group.packageName] == true
                val checked = selectedPkgs[group.packageName] == true

                val motionScheme = MaterialTheme.motionScheme
                val chevronRotation = animateFloatAsState(
                    targetValue = if (expanded) 180f else 0f,
                    animationSpec = motionScheme.fastSpatialSpec(),
                    label = "exclChevron"
                )
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(animationSpec = motionScheme.defaultSpatialSpec())
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expandedSet[group.packageName] = !expanded }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { selectedPkgs[group.packageName] = it }
                            )
                            AppIconAvatar(meta = meta, fallbackText = title, sizeDp = 36)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = group.packageName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            StatusPill(
                                text = stringResource(R.string.access_exclusion_proc_count, group.count),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(start = 4.dp)
                                    .graphicsLayer { rotationZ = chevronRotation.value }
                            )
                        }

                        AnimatedVisibility(
                            visible = expanded,
                            enter = expandVertically(motionScheme.defaultSpatialSpec()) + fadeIn(motionScheme.fastEffectsSpec()),
                            exit = shrinkVertically(motionScheme.defaultSpatialSpec()) + fadeOut(motionScheme.fastEffectsSpec())
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 12.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                group.processes.forEach { proc ->
                                    val label = if (proc == group.packageName) {
                                        stringResource(R.string.access_exclusion_main_proc)
                                    } else {
                                        ShellParsers.shortProcessName(group.packageName, proc)
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainer)
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        IconButton(
                                            onClick = { onRemoveProcess(group.packageName, proc) },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Delete,
                                                contentDescription = stringResource(R.string.action_remove),
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(onClick = { onRemovePackages(listOf(group.packageName)) }) {
                                        Text(
                                            text = stringResource(R.string.access_exclusion_remove_pkg),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        ExclusionAddSheet(
            installedPkgs = installedPkgs,
            appMetaCache = appMetaCache,
            metaMap = metaMap,
            onConfirm = { chosen, includeSub ->
                showAddSheet = false
                onAddPackages(chosen, includeSub)
            },
            onDismiss = { showAddSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExclusionAddSheet(
    installedPkgs: List<InstalledPkg>,
    appMetaCache: AppMetaCache,
    metaMap: MutableMap<String, AppVisualMeta>,
    onConfirm: (Collection<String>, includeRunningSubprocs: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val config = LocalConfiguration.current
    val sheetHeight = (config.screenHeightDp * 0.86f).dp
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val pickerListState = rememberLazyListState()
    var search by remember { mutableStateOf("") }
    var scopeUserOnly by remember { mutableStateOf(true) }
    var modeWithRunning by remember { mutableStateOf(false) }
    val checked = remember { mutableStateMapOf<String, Boolean>() }

    // 仅在打开弹窗、切换范围或修改搜索词时快照过滤与排序，避免勾选或异步加载中文名导致整表重排跳动
    val filtered = remember(installedPkgs, search, scopeUserOnly) {
        val q = search.trim().lowercase()
        Snapshot.withoutReadObservation {
            installedPkgs
                .filter { !scopeUserOnly || it.isUserApp }
                .filter {
                    val label = (metaMap[it.packageName] ?: appMetaCache.peek(it.packageName))?.label.orEmpty().lowercase()
                    q.isEmpty() || it.packageName.lowercase().contains(q) || label.contains(q)
                }
                .sortedBy {
                    ((metaMap[it.packageName] ?: appMetaCache.peek(it.packageName))?.label ?: it.packageName).lowercase()
                }
        }
    }

    val chosenCount = checked.count { it.value }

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
                .padding(start = 16.dp, end = 16.dp, top = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.access_picker_title),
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
            Spacer(modifier = Modifier.height(6.dp))
            DeckSearchField(
                value = search,
                onValueChange = { search = it },
                placeholder = stringResource(R.string.search_hint)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = scopeUserOnly,
                    onClick = { scopeUserOnly = true },
                    label = { Text(stringResource(R.string.access_picker_scope_user)) },
                    border = null
                )
                FilterChip(
                    selected = !scopeUserOnly,
                    onClick = { scopeUserOnly = false },
                    label = { Text(stringResource(R.string.access_picker_scope_all)) },
                    border = null
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            DeckSegmentedPill(
                options = listOf(
                    stringResource(R.string.access_picker_mode_main),
                    stringResource(R.string.access_picker_mode_running)
                ),
                selectedIndex = if (modeWithRunning) 1 else 0,
                onSelect = { modeWithRunning = it == 1 }
            )
            Spacer(modifier = Modifier.height(6.dp))
            LazyColumn(
                state = pickerListState,
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(
                    items = filtered,
                    key = { it.packageName },
                    contentType = { "picker_pkg_row" }
                ) { pkg ->
                    LaunchedEffect(pkg.packageName, pkg.apkPath) {
                        if (pkg.packageName !in metaMap) {
                            metaMap[pkg.packageName] = appMetaCache.load(pkg.packageName, pkg.apkPath)
                        }
                    }
                    val meta = metaMap[pkg.packageName] ?: appMetaCache.peek(pkg.packageName)
                    val label = meta?.label ?: pkg.packageName
                    val isChecked = checked[pkg.packageName] == true
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .clickable { checked[pkg.packageName] = !isChecked }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIconAvatar(meta = meta, fallbackText = label, sizeDp = 34)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = pkg.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = { checked[pkg.packageName] = it }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = { onConfirm(checked.filter { it.value }.keys.toList(), modeWithRunning) },
                enabled = chosenCount > 0,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
            ) {
                Text(stringResource(R.string.access_picker_confirm, chosenCount))
            }
        }
    }
}

@Composable
internal fun AppIconAvatar(
    meta: AppVisualMeta?,
    fallbackText: String,
    sizeDp: Int = 40
) {
    if (meta?.icon != null) {
        Image(
            bitmap = meta.icon,
            contentDescription = fallbackText,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(12.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = fallbackText.take(1).uppercase(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
