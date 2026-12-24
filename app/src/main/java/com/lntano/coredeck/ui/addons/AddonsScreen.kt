package com.lntano.coredeck.ui.addons

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lntano.coredeck.R
import com.lntano.coredeck.core.terminal.TerminalController
import com.lntano.coredeck.data.AddonRepository
import com.lntano.coredeck.domain.model.AddonItem
import com.lntano.coredeck.domain.model.BackendKind
import com.lntano.coredeck.domain.model.EnvSnapshot
import com.lntano.coredeck.ui.components.ProgressiveBlurScaffold
import com.lntano.coredeck.ui.components.StatusPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddonsScreen(
    env: EnvSnapshot,
    addonRepo: AddonRepository,
    terminal: TerminalController
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var addons by remember { mutableStateOf<List<AddonItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }

    fun refresh() {
        if (!env.privilegeGranted) return
        scope.launch {
            loading = true
            addons = addonRepo.listAddons()
            loading = false
        }
    }

    LaunchedEffect(env.privilegeGranted) {
        if (env.privilegeGranted) refresh()
    }

    val zipPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (env.backendKind != BackendKind.PRIMARY) {
            Toast.makeText(context, context.getString(R.string.addons_install_unsupported), Toast.LENGTH_SHORT).show()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val cached = copyUriToCache(context, uri, "addon_${System.currentTimeMillis()}.zip")
            if (cached == null) {
                Toast.makeText(context, context.getString(R.string.addons_copy_cache_failed), Toast.LENGTH_SHORT).show()
                return@launch
            }
            terminal.runStream(
                title = context.getString(R.string.addons_install_terminal_title),
                flow = addonRepo.streamInstallZip(cached.absolutePath),
                offerRebootOnSuccess = true,
                onFinished = {
                    runCatching { cached.delete() }
                    refresh()
                }
            )
        }
    }

    ProgressiveBlurScaffold(
        listState = listState,
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.addons_title),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (addons.isNotEmpty()) {
                                Spacer(modifier = Modifier.width(8.dp))
                                StatusPill(
                                    text = stringResource(R.string.addons_count_fmt, addons.size),
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = ::refresh, enabled = !loading) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.action_refresh)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent
                    )
                )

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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 顶部安装按钮
            item(key = "addons_install_btn", contentType = "install_button") {
                Button(
                    onClick = {
                        if (env.backendKind != BackendKind.PRIMARY) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.addons_install_unsupported),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            zipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                        }
                    },
                    enabled = env.privilegeGranted,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.addons_install_local), fontWeight = FontWeight.Medium)
                }
            }

            if (!loading && addons.isEmpty()) {
                item(key = "addons_empty", contentType = "empty_state") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (env.privilegeGranted) {
                                stringResource(R.string.addons_empty)
                            } else {
                                stringResource(R.string.overview_priv_guide)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(
                    items = addons,
                    key = { it.id },
                    contentType = { "addon_card" }
                ) { item ->
                    AddonCard(
                        item = item,
                        onToggleEnabled = { enabled ->
                            scope.launch {
                                if (addonRepo.setEnabled(item.id, enabled)) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.addons_reboot_hint),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    refresh()
                                }
                            }
                        },
                        onToggleRemove = { mark ->
                            scope.launch {
                                if (addonRepo.setMarkedRemove(item.id, mark)) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.addons_reboot_hint),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    refresh()
                                }
                            }
                        },
                        onRunAction = {
                            terminal.runStream(
                                title = context.getString(R.string.addons_action_terminal_title, item.name),
                                flow = addonRepo.streamAction(item.id)
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun AddonCard(
    item: AddonItem,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleRemove: (Boolean) -> Unit,
    onRunAction: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = listOfNotNull(
                            item.version.takeIf { it.isNotBlank() },
                            item.author.takeIf { it.isNotBlank() },
                            item.id
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = !item.disabled && !item.pendingRemove,
                    onCheckedChange = onToggleEnabled,
                    enabled = !item.pendingRemove
                )
            }

            if (item.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = item.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val (statusRes, bg, fg) = when {
                    item.pendingRemove -> Triple(
                        R.string.addons_status_remove,
                        MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer
                    )
                    item.pendingUpdate -> Triple(
                        R.string.addons_status_update,
                        MaterialTheme.colorScheme.tertiaryContainer,
                        MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    item.disabled -> Triple(
                        R.string.addons_status_disabled,
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                        MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    else -> Triple(
                        R.string.addons_status_active,
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                StatusPill(
                    text = stringResource(statusRes),
                    containerColor = bg,
                    contentColor = fg
                )

                Spacer(modifier = Modifier.weight(1f))

                if (item.hasAction) {
                    FilledTonalButton(
                        onClick = onRunAction,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.addons_run_action),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                TextButton(
                    onClick = { onToggleRemove(!item.pendingRemove) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (item.pendingRemove) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(
                            if (item.pendingRemove) R.string.addons_undo_remove else R.string.addons_mark_remove
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (item.pendingRemove) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

internal suspend fun copyUriToCache(context: Context, uri: Uri, fileName: String): File? =
    withContext(Dispatchers.IO) {
        val outFile = File(context.cacheDir, fileName)
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext null
            outFile.takeIf { it.length() > 0L }
        }.onFailure {
            runCatching { outFile.delete() }
        }.getOrNull()
    }
