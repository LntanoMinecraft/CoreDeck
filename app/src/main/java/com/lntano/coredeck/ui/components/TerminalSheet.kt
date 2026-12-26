package com.lntano.coredeck.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lntano.coredeck.R
import com.lntano.coredeck.core.terminal.AnsiParser
import com.lntano.coredeck.core.terminal.TerminalController
import com.lntano.coredeck.core.terminal.TerminalStatus
import com.lntano.coredeck.core.terminal.TerminalUiState
import com.lntano.coredeck.ui.theme.LocalCoreDeckAppearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 通用流式 ANSI 彩色终端底部面板（支持半屏/全屏切换、智能滚底、复制与 SAF 导出）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalSheet(
    state: TerminalUiState,
    fontSizeSp: Int,
    controller: TerminalController,
    onRebootRequest: () -> Unit
) {
    if (!state.visible) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config = LocalConfiguration.current
    val appearance = LocalCoreDeckAppearance.current
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val listState = rememberLazyListState()

    var autoFollow by remember(state.visible) { mutableStateOf(true) }

    val nestedScrollConnection = remember(state.visible) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    autoFollow = false
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
            .collect { (scrolling, canForward) ->
                if (!scrolling && !canForward) {
                    autoFollow = true
                }
            }
    }

    LaunchedEffect(state.lines.isEmpty()) {
        if (state.lines.isEmpty()) {
            autoFollow = true
        }
    }

    val lastLineId = state.lines.lastOrNull()?.id
    LaunchedEffect(lastLineId) {
        if (autoFollow && state.lines.isNotEmpty()) {
            listState.scrollToItem(state.lines.lastIndex, Int.MAX_VALUE)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(controller.plainTextLog().toByteArray(Charsets.UTF_8))
                    } ?: false
                }.isSuccess
            }
            val tipRes = if (ok) R.string.exported_tip else R.string.export_failed_tip
            Toast.makeText(context, context.getString(tipRes), Toast.LENGTH_SHORT).show()
        }
    }

    val targetHeight by animateDpAsState(
        targetValue = if (state.expanded) (config.screenHeightDp * 0.90f).dp else (config.screenHeightDp * 0.56f).dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 360f),
        label = "termHeight"
    )

    ModalBottomSheet(
        onDismissRequest = {
            if (state.status != TerminalStatus.RUNNING) controller.dismiss()
        },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(
            alpha = if (appearance.isGlassActive) 0.94f else 1f
        ),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(targetHeight)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // 顶栏标题与操作按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    TerminalStatusRow(state)
                }

                IconButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("log", controller.plainTextLog()))
                        Toast.makeText(context, context.getString(R.string.copied_tip), Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_deck_copy),
                        contentDescription = stringResource(R.string.action_copy),
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = {
                        exportLauncher.launch("coredeck_log_${System.currentTimeMillis()}.txt")
                    }
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_deck_export),
                        contentDescription = stringResource(R.string.action_export),
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = { controller.toggleExpanded() }) {
                    Icon(
                        painter = painterResource(
                            if (state.expanded) R.drawable.ic_deck_fullscreen_exit else R.drawable.ic_deck_fullscreen
                        ),
                        contentDescription = stringResource(
                            if (state.expanded) R.string.terminal_collapse_half else R.string.terminal_expand_full
                        ),
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = { controller.dismiss() },
                    enabled = state.status != TerminalStatus.RUNNING
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 深色终端画布
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF0E1218))
            ) {
                if (state.lines.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.terminal_waiting),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = Color(0xFF8B95A5)
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .nestedScroll(nestedScrollConnection)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(
                            items = state.lines,
                            key = { it.id },
                            contentType = { "terminal_line" }
                        ) { line ->
                            val annotated = remember(line.raw, line.isStderr) {
                                AnsiParser.parseLine(line.raw, line.isStderr)
                            }
                            Text(
                                text = annotated,
                                fontFamily = FontFamily.Monospace,
                                fontSize = fontSizeSp.sp,
                                lineHeight = (fontSizeSp + 5).sp,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFeatureSettings = "tnum"
                                ),
                                color = Color(0xFFE3E7EE)
                            )
                        }
                    }
                }

                // 手动下滑回看历史后出现回底悬浮按钮
                androidx.compose.animation.AnimatedVisibility(
                    visible = !autoFollow && state.lines.isNotEmpty(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp)
                ) {
                    SmallFloatingActionButton(
                        onClick = {
                            autoFollow = true
                            val lastIdx = state.lines.lastIndex
                            if (lastIdx >= 0) {
                                scope.launch { listState.animateScrollToItem(lastIdx) }
                            }
                        },
                        shape = CircleShape,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.terminal_jump_bottom)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 底部控制按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.status == TerminalStatus.RUNNING) {
                    FilledTonalButton(
                        onClick = { controller.cancelActive() },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    ) {
                        Text(stringResource(R.string.action_stop))
                    }
                } else {
                    if (state.offerReboot) {
                        FilledTonalButton(onClick = onRebootRequest) {
                            Text(stringResource(R.string.action_reboot_now))
                        }
                    }
                    Button(onClick = { controller.dismiss() }) {
                        Text(stringResource(R.string.action_close))
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalStatusRow(state: TerminalUiState) {
    val (label, color) = when (state.status) {
        TerminalStatus.IDLE -> stringResource(R.string.terminal_waiting) to MaterialTheme.colorScheme.onSurfaceVariant
        TerminalStatus.RUNNING -> stringResource(R.string.terminal_running) to MaterialTheme.colorScheme.primary
        TerminalStatus.SUCCEEDED -> stringResource(R.string.terminal_done_ok) to Color(0xFF2E9E55)
        TerminalStatus.FAILED -> stringResource(R.string.terminal_done_err, state.exitCode ?: -1) to MaterialTheme.colorScheme.error
        TerminalStatus.CANCELLED -> stringResource(R.string.terminal_cancelled) to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (state.status == TerminalStatus.RUNNING) {
            CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 2.dp
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = color
        )
    }
}
