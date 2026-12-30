package ai.antigem.ui.plugins

import ai.antigem.data.plugins.MarketplaceAgent
import ai.antigem.data.plugins.MarketplaceInitializer
import ai.antigem.data.plugins.PluginInstallState
import ai.antigem.data.plugins.PluginInstallerService
import ai.antigem.data.plugins.UnifiedPluginCatalog
import ai.antigem.data.plugins.UnifiedPluginEntry
import ai.antigem.data.plugins.UnifiedPluginKind
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PAGE_BATCH_SIZE = 50

@Composable
fun UnifiedPluginHubScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var rawCatalog by remember { mutableStateOf(UnifiedPluginCatalog.readCachedSnapshot(context)) }
    var filteredCatalog by remember { mutableStateOf(rawCatalog) }
    var visibleLimit by remember { mutableIntStateOf(PAGE_BATCH_SIZE) }

    var searchInput by remember { mutableStateOf("") }
    var selectedAgent by remember { mutableStateOf<MarketplaceAgent?>(null) }
    var installedOnly by remember { mutableStateOf(false) }
    var mcpOnly by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }

    val installStates by PluginInstallerService.states.collectAsState()
    val installedIds by PluginInstallerService.installedIds.collectAsState()

    var inspectTarget by remember { mutableStateOf<UnifiedPluginEntry?>(null) }
    var logDialogTitle by remember { mutableStateOf<String?>(null) }
    var logDialogText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        MarketplaceInitializer.initializeAllSilently(context)
        val loaded = UnifiedPluginCatalog.loadCatalog(context, forceRefresh = false)
        rawCatalog = loaded
        PluginInstallerService.scanInstalled(context, loaded)
    }

    // 300ms debounced background search/filter over 25k+ entries
    LaunchedEffect(rawCatalog, searchInput, selectedAgent, installedOnly, mcpOnly, installedIds) {
        if (searchInput.isNotEmpty()) delay(300)
        val query = searchInput.trim().lowercase()
        val next = withContext(Dispatchers.Default) {
            rawCatalog.asSequence().filter { item ->
                if (selectedAgent != null && selectedAgent !in item.agents) return@filter false
                if (installedOnly && item.id !in installedIds) return@filter false
                if (mcpOnly && item.kind != UnifiedPluginKind.MCP) return@filter false
                if (query.isEmpty()) return@filter true
                item.name.lowercase().contains(query) ||
                    item.description.lowercase().contains(query) ||
                    item.author.lowercase().contains(query) ||
                    item.marketplace.lowercase().contains(query) ||
                    item.tags.any { it.lowercase().contains(query) }
            }.toList()
        }
        filteredCatalog = next
        visibleLimit = PAGE_BATCH_SIZE
    }

    val visibleItems = remember(filteredCatalog, visibleLimit) {
        filteredCatalog.take(visibleLimit)
    }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        // Header + Refresh
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Extension, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Unified Plugin Hub", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Showing ${filteredCatalog.size} indexed (${installedIds.size} installed)",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = {
                    if (!syncing) {
                        syncing = true
                        scope.launch {
                            MarketplaceInitializer.initializeAllSilently(context, force = true)
                            val updated = UnifiedPluginCatalog.loadCatalog(context, forceRefresh = true)
                            rawCatalog = updated
                            PluginInstallerService.scanInstalled(context, updated)
                            syncing = false
                            AppToastHelper.showToast("Synced ${updated.size} marketplace entries", ChatToastType.SUCCESS)
                        }
                    }
                },
                enabled = !syncing
            ) {
                if (syncing) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text(if (syncing) "Syncing…" else "Sync")
            }
        }

        Spacer(Modifier.height(10.dp))

        // Instant Search Bar
        OutlinedTextField(
            value = searchInput,
            onValueChange = { searchInput = it },
            placeholder = { Text("Search plugins, skills, MCP servers…") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                if (searchInput.isNotEmpty()) {
                    IconButton(onClick = { searchInput = "" }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))

        // Agent Filter Chips + Quick Toggles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedAgent == null,
                onClick = { selectedAgent = null },
                label = { Text("All Agents") }
            )
            MarketplaceAgent.entries.forEach { agent ->
                FilterChip(
                    selected = selectedAgent == agent,
                    onClick = { selectedAgent = if (selectedAgent == agent) null else agent },
                    label = { Text(agent.label) }
                )
            }
            FilterChip(
                selected = installedOnly,
                onClick = { installedOnly = !installedOnly },
                label = { Text("Installed Only") }
            )
            FilterChip(
                selected = mcpOnly,
                onClick = { mcpOnly = !mcpOnly },
                label = { Text("MCP Servers") }
            )
        }

        Spacer(Modifier.height(8.dp))

        if (visibleItems.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (syncing) "Loading marketplace catalog…" else "No matching plugins found.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                itemsIndexed(visibleItems, key = { _, item -> item.id }) { idx, entry ->
                    if (idx >= visibleItems.lastIndex - 5 && visibleItems.size < filteredCatalog.size) {
                        LaunchedEffect(visibleLimit) {
                            visibleLimit += PAGE_BATCH_SIZE
                        }
                    }
                    val state = installStates[entry.id] ?: if (entry.id in installedIds) PluginInstallState.Installed else PluginInstallState.Idle
                    PluginHubCard(
                        entry = entry,
                        state = state,
                        onInstall = {
                            scope.launch {
                                PluginInstallerService.install(context, entry)
                                    .onSuccess {
                                        AppToastHelper.showToast("Installed ${entry.name}", ChatToastType.SUCCESS)
                                    }
                                    .onFailure { err ->
                                        logDialogTitle = "${entry.name} Install Log"
                                        logDialogText = err.message ?: "Failed"
                                        AppToastHelper.showToast("Install issue: tap View Logs", ChatToastType.ERROR)
                                    }
                            }
                        },
                        onManageInstalled = { inspectTarget = entry },
                        onViewErrorLogs = {
                            val failed = state as? PluginInstallState.Failed
                            logDialogTitle = "${entry.name} Error Logs"
                            logDialogText = listOfNotNull(failed?.error, failed?.logs).joinToString("\n\n")
                        }
                    )
                }
            }
        }
    }

    inspectTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { inspectTarget = null },
            title = { Text(entry.name, fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Source: ${entry.marketplace}", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            PluginInstallerService.inspectConfigSnippet(context, entry),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectTarget = null }) { Text("Close") }
            },
            dismissButton = {
                TextButton(onClick = {
                    val target = entry
                    inspectTarget = null
                    scope.launch {
                        PluginInstallerService.uninstall(context, target)
                        AppToastHelper.showToast("Removed ${target.name}", ChatToastType.INFO)
                    }
                }) {
                    Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Uninstall")
                }
            }
        )
    }

    logDialogTitle?.let { title ->
        AlertDialog(
            onDismissRequest = { logDialogTitle = null },
            title = { Text(title) },
            text = {
                Text(
                    logDialogText.ifBlank { "No logs recorded." },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = { logDialogTitle = null }) { Text("OK") }
            }
        )
    }
}

@Composable
private fun PluginHubCard(
    entry: UnifiedPluginEntry,
    state: PluginInstallState,
    onInstall: () -> Unit,
    onManageInstalled: () -> Unit,
    onViewErrorLogs: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        entry.name,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = colors.primary.copy(alpha = 0.14f)
                    ) {
                        Text(
                            "${entry.author.ifBlank { entry.kind.label }} · ${entry.version}",
                            fontSize = 10.5.sp,
                            color = colors.primary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    entry.description,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    entry.agents.forEach { agent ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = colors.secondaryContainer.copy(alpha = 0.65f)
                        ) {
                            Text(
                                "[${agent.label}]",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (entry.stars > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Star, null, tint = colors.tertiary, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("${entry.stars}", fontSize = 11.sp, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            when (state) {
                is PluginInstallState.Installing -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.4.dp)
                        Spacer(Modifier.height(4.dp))
                        Text("Installing…", fontSize = 10.5.sp, color = colors.primary)
                    }
                }
                is PluginInstallState.Installed -> {
                    OutlinedButton(onClick = onManageInstalled, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                        Icon(Icons.Default.Check, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Installed", fontSize = 12.sp)
                    }
                }
                is PluginInstallState.Failed -> {
                    Column(horizontalAlignment = Alignment.End) {
                        Button(onClick = onInstall, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                            Text("Retry", fontSize = 12.sp)
                        }
                        TextButton(onClick = onViewErrorLogs, contentPadding = PaddingValues(0.dp)) {
                            Icon(Icons.Outlined.Settings, null, Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Logs", fontSize = 11.sp)
                        }
                    }
                }
                PluginInstallState.Idle -> {
                    Button(onClick = onInstall, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                        Text("Install", fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}
