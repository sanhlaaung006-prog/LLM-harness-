package com.jarves.mh.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R

/**
 * Dev Console: one-tap REA-style dev tools for the active project
 * (build, test, lint, git, search, tree, format, run, deps, APK, logs,
 * server, profile). Read tools run immediately; write tools ask for
 * approval. Output streams into the console and is seeded into the next
 * prompt as context.
 */
private data class DevToolUi(
    val id: String,
    val labelRes: Int,
    val hintRes: Int,
    val write: Boolean,
    val needsArgument: Boolean = false,
)

/** Mirrors OnDeviceDevTools' registry so the console never drifts from what can run. */
private val devToolList = listOf(
    DevToolUi("dev_build", R.string.dev_tools_build, R.string.dev_tools_build_hint, false),
    DevToolUi("dev_test", R.string.dev_tools_test, R.string.dev_tools_test_hint, false),
    DevToolUi("dev_lint", R.string.dev_tools_lint, R.string.dev_tools_lint_hint, false),
    DevToolUi("dev_git", R.string.dev_tools_git, R.string.dev_tools_git_hint, false),
    DevToolUi("dev_search", R.string.dev_tools_search, R.string.dev_tools_search_hint, false, needsArgument = true),
    DevToolUi("dev_tree", R.string.dev_tools_tree, R.string.dev_tools_tree_hint, false),
    DevToolUi("dev_deps", R.string.dev_tools_deps, R.string.dev_tools_deps_hint, false),
    DevToolUi("dev_apk", R.string.dev_tools_apk, R.string.dev_tools_apk_hint, false),
    DevToolUi("dev_profile", R.string.dev_tools_profile, R.string.dev_tools_profile_hint, false),
    DevToolUi("dev_logs", R.string.dev_tools_logs, R.string.dev_tools_logs_hint, false),
    DevToolUi("dev_format", R.string.dev_tools_format, R.string.dev_tools_format_hint, true),
    DevToolUi("dev_run", R.string.dev_tools_run, R.string.dev_tools_run_hint, true, needsArgument = true),
    DevToolUi("dev_server", R.string.dev_tools_server, R.string.dev_tools_server_hint, true, needsArgument = true),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevConsoleScreen(
    state: AppUiState,
    onBack: () -> Unit,
    onRunTool: (String, String?) -> Unit,
    onConfirmPending: (Boolean) -> Unit,
    onClearOutput: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var argumentFor by remember { mutableStateOf<DevToolUi?>(null) }
    var argument by remember { mutableStateOf("") }

    state.pendingDevTool?.let { pending ->
        val label = devToolList.firstOrNull { it.id == pending.tool }
        AlertDialog(
            onDismissRequest = { onConfirmPending(false) },
            title = { Text(stringResource(label?.labelRes ?: R.string.dev_tools_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.dev_tools_approval_body,
                        pending.tool,
                        formatDuration(pending.timeoutMs),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = { onConfirmPending(true) }) {
                    Text(stringResource(R.string.dev_tools_approval_run))
                }
            },
            dismissButton = {
                TextButton(onClick = { onConfirmPending(false) }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    argumentFor?.let { tool ->
        AlertDialog(
            onDismissRequest = { argumentFor = null },
            title = { Text(stringResource(tool.labelRes)) },
            text = {
                Column {
                    Text(
                        stringResource(tool.hintRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        BasicTextField(
                            value = argument,
                            onValueChange = { argument = it },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val value = argument.trim()
                    argumentFor = null
                    argument = ""
                    onRunTool(tool.id, value.ifBlank { null })
                }) { Text(stringResource(R.string.dev_tools_run_now)) }
            },
            dismissButton = {
                TextButton(onClick = { argumentFor = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.dev_tools_title), fontWeight = FontWeight.SemiBold)
                        Text(
                            stringResource(R.string.dev_tools_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = null,
                        )
                    }
                },
                actions = {
                    if (state.devToolOutput != null) {
                        TextButton(onClick = onClearOutput) {
                            Text(stringResource(R.string.dev_tools_clear))
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            stringResource(R.string.dev_tools_project_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            state.activeProject?.name ?: stringResource(R.string.dev_tools_no_project_short),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.dev_tools_console_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(devToolList, key = { it.id }) { tool ->
                DevToolRow(
                    tool = tool,
                    running = state.devToolRunning == tool.id,
                    busy = state.devToolRunning != null,
                    lastOk = state.devToolLastResult
                        ?.takeIf { it.tool == tool.id }?.ok,
                    onClick = {
                        if (tool.needsArgument) {
                            argument = ""
                            argumentFor = tool
                        } else {
                            onRunTool(tool.id, null)
                        }
                    },
                )
            }
            state.devToolOutput?.let { output ->
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(R.string.dev_tools_output),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                state.devToolLastResult?.let { record ->
                                    Text(
                                        stringResource(
                                            if (record.ok) R.string.dev_tools_passed else R.string.dev_tools_failed_short,
                                        ) + " · ${formatDuration(record.durationMs)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (record.ok) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 320.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surface),
                            ) {
                                Text(
                                    output,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState())
                                        .padding(10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DevToolRow(
    tool: DevToolUi,
    running: Boolean,
    busy: Boolean,
    lastOk: Boolean?,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = !busy,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (busy) 0.3f else 0.55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (running) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    when (lastOk) {
                        true -> Icons.Default.CheckCircle
                        false -> Icons.Default.ErrorOutline
                        null -> Icons.Default.PlayArrow
                    },
                    contentDescription = null,
                    tint = when (lastOk) {
                        true -> MaterialTheme.colorScheme.primary
                        false -> MaterialTheme.colorScheme.error
                        null -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        stringResource(tool.labelRes),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    if (tool.write) {
                        Text(
                            stringResource(R.string.dev_tools_write_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
                Text(
                    stringResource(tool.hintRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun formatDuration(ms: Long): String = when {
    ms >= 60_000 -> "${ms / 60_000}m ${(ms % 60_000) / 1000}s"
    ms >= 1_000 -> "${ms / 1000}s"
    else -> "${ms}ms"
}
