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
fun UnifiedPluginHubScreen(
    modifier: Modifier = Modifier,
    initialAgent: MarketplaceAgent? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var items by remember { mutableStateOf<List<UnifiedPluginEntry>>(emptyList()) }
    var totalMatched by remember { mutableIntStateOf(0) }
    var totalCatalog by remember { mutableIntStateOf(0) }
    var currentOffset by remember { mutableIntStateOf(0) }
    var loadingPage by remember { mutableStateOf(false) }

    var searchInput by remember { mutableStateOf("") }
    var selectedAgent by remember(initialAgent) { mutableStateOf(initialAgent) }
    var selectedKind by remember { mutableStateOf<UnifiedPluginKind?>(null) }
    var officialOnly by remember { mutableStateOf(false) }
    var mostInstalledOnly by remember { mutableStateOf(false) }
    var x86Only by remember { mutableStateOf(false) }
    var installedOnly by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }

    val installStates by PluginInstallerService.states.collectAsState()
    val installedIds by PluginInstallerService.installedIds.collectAsState()

    var inspectTarget by remember { mutableStateOf<UnifiedPluginEntry?>(null) }
    var logDialogTitle by remember { mutableStateOf<String?>(null) }
    var logDialogText by remember { mutableStateOf("") }

    suspend fun loadPage(reset: Boolean) {
        if (loadingPage) return
        loadingPage = true
        val offset = if (reset) 0 else items.size
        val page = UnifiedPluginCatalog.queryPage(
            context = context,
            search = searchInput,
            agent = selectedAgent,
            kind = selectedKind,
            officialOnly = officialOnly,
            mostInstalledOnly = mostInstalledOnly,
            x86Only = x86Only,
            installedIds = installedIds,
            installedOnly = installedOnly,
            limit = PAGE_BATCH_SIZE,
            offset = offset
        )
        totalMatched = page.totalMatched
        totalCatalog = page.totalCatalog
        items = if (reset) page.items else (items + page.items).distinctBy { it.id }
        currentOffset = items.size
        loadingPage = false
    }

    LaunchedEffect(Unit) {
        MarketplaceInitializer.initializeAllSilently(context)
        UnifiedPluginCatalog.seedOfflineIfEmpty(context)
        loadPage(reset = true)
        PluginInstallerService.scanInstalled(context, items)
        syncing = true
        UnifiedPluginCatalog.syncIfNeeded(context, forceRefresh = false)
        syncing = false
        loadPage(reset = true)
        PluginInstallerService.scanInstalled(context, items)
    }

    LaunchedEffect(
        searchInput,
        selectedAgent,
        selectedKind,
        officialOnly,
        mostInstalledOnly,
        x86Only,
        installedOnly
    ) {
        if (searchInput.isNotBlank()) delay(120)
        loadPage(reset = true)
    }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = if (selectedAgent != null) "${selectedAgent!!.label} Plugins & Skills" else "Multi-Agent Plugin Hub",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            val countBadge = if (totalCatalog >= 25_000) "25,000+ Plugins & Skills"
                            else "$totalMatched matched · $totalCatalog indexed (FTS4)"
                            Text(
                                text = countBadge + if (syncing) " · Syncing feeds…" else "",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedButton(
                        enabled = !syncing,
                        onClick = {
                            scope.launch {
                                syncing = true
                                val count = UnifiedPluginCatalog.syncIfNeeded(context, forceRefresh = true)
                                syncing = false
                                loadPage(reset = true)
                                PluginInstallerService.scanInstalled(context, items)
                                AppToastHelper.showToast("Synced $count plugins, skills & MCPs", ChatToastType.SUCCESS)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        if (syncing) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "Sync Now", modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text("Sync Now", fontSize = 12.sp)
                    }
                }

                OutlinedTextField(
                    value = searchInput,
                    onValueChange = { searchInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchInput.isNotEmpty()) {
                            IconButton(onClick = { searchInput = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    placeholder = { Text("Search Codex, Claude, Antigravity, OpenCode, SKILL.md, MCP…") }
                )

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedAgent == null && selectedKind == null && !officialOnly && !mostInstalledOnly && !x86Only && !installedOnly,
                        onClick = {
                            selectedAgent = null
                            selectedKind = null
                            officialOnly = false
                            mostInstalledOnly = false
                            x86Only = false
                            installedOnly = false
                        },
                        label = { Text("All (${totalCatalog})") }
                    )
                    MarketplaceAgent.entries.forEach { agent ->
                        FilterChip(
                            selected = selectedAgent == agent,
                            onClick = { selectedAgent = if (selectedAgent == agent) null else agent },
                            label = { Text(agent.label) }
                        )
                    }
                    FilterChip(
                        selected = officialOnly,
                        onClick = { officialOnly = !officialOnly },
                        label = { Text("Official") }
                    )
                    FilterChip(
                        selected = mostInstalledOnly,
                        onClick = { mostInstalledOnly = !mostInstalledOnly },
                        label = { Text("Most Installed") }
                    )
                    FilterChip(
                        selected = selectedKind == UnifiedPluginKind.MCP,
                        onClick = {
                            selectedKind = if (selectedKind == UnifiedPluginKind.MCP) null else UnifiedPluginKind.MCP
                        },
                        label = { Text("MCP Servers") }
                    )
                    FilterChip(
                        selected = selectedKind == UnifiedPluginKind.WORKFLOW,
                        onClick = {
                            selectedKind = if (selectedKind == UnifiedPluginKind.WORKFLOW) null else UnifiedPluginKind.WORKFLOW
                        },
                        label = { Text("Workflows") }
                    )
                    FilterChip(
                        selected = x86Only,
                        onClick = { x86Only = !x86Only },
                        label = { Text("x86_64") }
                    )
                    FilterChip(
                        selected = installedOnly,
                        onClick = { installedOnly = !installedOnly },
                        label = { Text("Installed (${installedIds.size})") }
                    )
                }
            }
        }

        if (items.isEmpty() && !loadingPage) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No matching plugins or skills found.", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Try clearing filters or tapping Sync Now to fetch live feeds.",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(items, key = { _, item -> item.id }) { index, entry ->
                    if (index >= items.size - 8 && items.size < totalMatched && !loadingPage) {
                        LaunchedEffect(items.size, totalMatched) {
                            loadPage(reset = false)
                        }
                    }

                    val rawState = installStates[entry.id]
                    val isInstalled = entry.id in installedIds || rawState is PluginInstallState.Installed

                    UnifiedPluginCard(
                        entry = entry,
                        state = if (isInstalled && rawState !is PluginInstallState.Installing) {
                            PluginInstallState.Installed
                        } else {
                            rawState ?: PluginInstallState.Idle
                        },
                        onInstall = {
                            scope.launch {
                                val res = PluginInstallerService.install(context, entry)
                                res.onSuccess {
                                    AppToastHelper.showToast("Installed ${entry.name}", ChatToastType.SUCCESS)
                                }.onFailure { err ->
                                    val failState = PluginInstallerService.states.value[entry.id] as? PluginInstallState.Failed
                                    logDialogTitle = "${entry.name} Install Log"
                                    logDialogText = failState?.logs ?: err.message.orEmpty()
                                    AppToastHelper.showToast("Install failed: ${err.message}", ChatToastType.ERROR)
                                }
                            }
                        },
                        onInstalledClick = { inspectTarget = entry },
                        onShowLogs = { logs ->
                            logDialogTitle = "${entry.name} Logs"
                            logDialogText = logs
                        }
                    )
                }
                if (items.size < totalMatched) {
                    item("load_more_footer") {
                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                            OutlinedButton(onClick = { scope.launch { loadPage(reset = false) } }) {
                                Text("Load more (${items.size} / $totalMatched)")
                            }
                        }
                    }
                }
            }
        }
    }

    inspectTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { inspectTarget = null },
            title = { Text(target.name, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (target.installCommand.isNotBlank()) {
                        Text("Command: ${target.installCommand}", fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
                    }
                    Text(
                        text = PluginInstallerService.inspectConfigSnippet(context, target),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toRemove = target
                        inspectTarget = null
                        scope.launch {
                            PluginInstallerService.uninstall(context, toRemove)
                            loadPage(reset = true)
                            AppToastHelper.showToast("Removed ${toRemove.name}", ChatToastType.INFO)
                        }
                    }
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Uninstall")
                }
            },
            dismissButton = {
                TextButton(onClick = { inspectTarget = null }) { Text("Close") }
            }
        )
    }

    logDialogTitle?.let { title ->
        AlertDialog(
            onDismissRequest = { logDialogTitle = null },
            title = { Text(title, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = logDialogText.ifBlank { "No output" },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = { logDialogTitle = null }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun UnifiedPluginCard(
    entry: UnifiedPluginEntry,
    state: PluginInstallState,
    onInstall: () -> Unit,
    onInstalledClick: () -> Unit,
    onShowLogs: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = entry.name,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (entry.isOfficial) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "Official",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = entry.kind.label,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                Text(
                    text = entry.description,
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    entry.agents.forEach { agent ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = agent.label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (entry.archSupport.contains("x86_64")) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "x86_64",
                                fontSize = 10.sp,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    val pop = entry.formattedPopularity()
                    if (pop.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(2.dp))
                            Text(pop, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (entry.marketplace.isNotBlank()) {
                        Text(
                            text = entry.marketplace,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when (state) {
                    is PluginInstallState.Installing -> {
                        OutlinedButton(onClick = {}, enabled = false, contentPadding = PaddingValues(horizontal = 10.dp)) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("Installing…", fontSize = 11.5.sp)
                        }
                    }
                    is PluginInstallState.Installed -> {
                        OutlinedButton(onClick = onInstalledClick, contentPadding = PaddingValues(horizontal = 10.dp)) {
                            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Installed ✓", fontSize = 11.5.sp)
                        }
                    }
                    is PluginInstallState.Failed -> {
                        Button(onClick = onInstall, contentPadding = PaddingValues(horizontal = 12.dp)) {
                            Text("Retry", fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = { onShowLogs(state.logs) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Text("View Logs", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    PluginInstallState.Idle -> {
                        Button(onClick = onInstall, contentPadding = PaddingValues(horizontal = 14.dp)) {
                            Text("Install", fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = onInstalledClick,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Details", fontSize = 10.5.sp)
                        }
                    }
                }
            }
        }
    }
}
