package ai.antigem.v4.ui

import ai.antigem.data.daemon.IdeDaemonManager
import ai.antigem.data.local.LocalEnvironmentManager
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import ai.antigem.v4.apkbuilder.ApkBuildPipeline
import ai.antigem.v4.memory.AgentMemoryDb
import ai.antigem.v4.memory.MemoryRecord
import ai.antigem.v4.router.SmartModelRouter
import ai.antigem.v4.swarm.SwarmOrchestrator
import ai.antigem.v4.vision.JarvisScreenCoPilot
import ai.antigem.v4.workflows.AgentWorkflowNode
import ai.antigem.v4.workflows.WorkflowAction
import ai.antigem.v4.workflows.WorkflowScheduler
import ai.antigem.v4.workflows.WorkflowTrigger
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun V4StudioHubScreen(modifier: Modifier = Modifier) {
    val tabs = listOf("Swarm", "APK Builder", "Memory RAG", "Co-Pilot", "Workflows", "Router")
    var selectedTab by remember { mutableIntStateOf(0) }

    Column(modifier = modifier.fillMaxSize().padding(14.dp)) {
        Text("Openagent v4 Autonomous Studio", fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text(
            "Parallel worktree swarm, self-healing builds, FTS memory, vision co-pilot, workflows & hybrid router",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            tabs.forEachIndexed { idx, title ->
                FilterChip(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    label = { Text(title) }
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            when (selectedTab) {
                0 -> SwarmTab()
                1 -> ApkBuilderTab()
                2 -> MemoryTab()
                3 -> ScreenCoPilotTab()
                4 -> WorkflowsTab()
                5 -> SmartRouterTab()
            }
        }
    }
}

@Composable
private fun SwarmTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val board by SwarmOrchestrator.board.collectAsState()
    val activeProject by IdeDaemonManager.activeProject.collectAsState()
    var prompt by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            label = { Text("Complex goal for Parallel Swarm (git worktrees)") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val path = activeProject?.path?.ifBlank { null } ?: LocalEnvironmentManager.getProjectsDir(context).absolutePath
                    SwarmOrchestrator.launchSwarm(context, scope, path, prompt)
                },
                enabled = !board.active && prompt.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) { Text(if (board.active) "Swarm Running…" else "Launch 3-Agent Swarm") }
            if (board.active) {
                OutlinedButton(onClick = { SwarmOrchestrator.cancel() }) { Text("Stop") }
            }
        }
        if (board.active) LinearProgressIndicator(Modifier.fillMaxWidth())
        board.tasks.forEach { task ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${task.role} (${task.agentCli})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(task.status.name, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    Text("Branch: ${task.branch}", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Text(task.summary, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (board.mergeLog.isNotBlank()) {
            Text(board.mergeLog, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
        }
    }
}

@Composable
private fun ApkBuilderTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by ApkBuildPipeline.state.collectAsState()
    val activeProject by IdeDaemonManager.activeProject.collectAsState()
    var projectPath by remember { mutableStateOf(activeProject?.path?.ifBlank { null } ?: LocalEnvironmentManager.getProjectsDir(context).absolutePath) }
    var useGh by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = projectPath,
            onValueChange = { projectPath = it },
            label = { Text("Project directory (Gradle / Flutter / Web)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Dispatch GitHub Actions (`gh workflow run`)", modifier = Modifier.weight(1f), fontSize = 13.sp)
            Switch(checked = useGh, onCheckedChange = { useGh = it })
        }
        Button(
            onClick = { ApkBuildPipeline.startBuild(context, scope, projectPath, useGh) },
            enabled = !state.running,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (state.running) "Building (Attempt ${state.attempt}/${state.maxAttempts})…" else "Build & Self-Heal (up to 3x)") }

        if (state.running) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.artifactPath?.let { path ->
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(10.dp)) {
                Text("APK Ready: $path", Modifier.padding(10.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        state.lastError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        }
        if (state.logs.isNotBlank()) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = RoundedCornerShape(10.dp)) {
                Text(state.logs.takeLast(2500), fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(10.dp))
            }
        }
    }
}

@Composable
private fun MemoryTab() {
    val context = LocalContext.current
    val db = remember { AgentMemoryDb.get(context) }
    var search by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<MemoryRecord>>(emptyList()) }
    var newTitle by remember { mutableStateOf("") }
    var newBody by remember { mutableStateOf("") }

    fun reload() {
        items = db.search(search)
    }
    LaunchedEffect(search) { reload() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(value = search, onValueChange = { search = it }, label = { Text("Search FTS5 / SQLite memory") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = newTitle, onValueChange = { newTitle = it }, label = { Text("Memory title (preference / pattern)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = newBody, onValueChange = { newBody = it }, label = { Text("Details") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    if (newBody.isNotBlank()) {
                        db.upsert(newTitle, "preference", newBody)
                        newTitle = ""
                        newBody = ""
                        reload()
                        AppToastHelper.showToast("Saved to persistent memory", ChatToastType.SUCCESS)
                    }
                },
                enabled = newBody.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) { Text("Save Memory") }
            OutlinedButton(onClick = {
                db.wipeAll()
                reload()
                AppToastHelper.showToast("All memories cleared", ChatToastType.INFO)
            }) { Text("Wipe All") }
        }
        items.forEach { rec ->
            Surface(shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${rec.title} [${rec.category}]", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(rec.content, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { db.delete(rec.id); reload() }) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
private fun ScreenCoPilotTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by JarvisScreenCoPilot.state.collectAsState()
    var question by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Enable Jarvis Live Screen Co-Pilot", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Switch(checked = state.enabled, onCheckedChange = { JarvisScreenCoPilot.setEnabled(it) })
        }
        Text("Frames analyzed: ${state.framesAnalyzed} · MediaProjection consent: ${if (state.mediaProjectionConsented) "Granted" else "Prompt on capture"}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(value = question, onValueChange = { question = it }, label = { Text("Ask Screen Co-Pilot about current UI / workflow") }, modifier = Modifier.fillMaxWidth())
        Button(
            onClick = {
                scope.launch {
                    JarvisScreenCoPilot.analyzeScreenContext(context, question.ifBlank { "Describe next UI step" }, "Openagent v4 Studio Screen")
                }
            },
            enabled = !state.analyzing,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (state.analyzing) "Analyzing Frame…" else "Analyze Screen Context") }
        if (state.lastGuidance.isNotBlank()) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = RoundedCornerShape(10.dp)) {
                Text(state.lastGuidance, Modifier.padding(10.dp), fontSize = 12.5.sp)
            }
        }
    }
}

@Composable
private fun WorkflowsTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val workflows by WorkflowScheduler.workflows.collectAsState()
    var name by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var cli by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { WorkflowScheduler.load(context) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Workflow name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Agent prompt node") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        OutlinedTextField(value = cli, onValueChange = { cli = it }, label = { Text("Optional Termux CLI action script") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Button(
            onClick = {
                if (name.isNotBlank() && prompt.isNotBlank()) {
                    WorkflowScheduler.saveAndSchedule(
                        context,
                        AgentWorkflowNode(
                            name = name.trim(),
                            trigger = WorkflowTrigger.SCHEDULE_CRON,
                            agentPrompt = prompt.trim(),
                            action = WorkflowAction.RUN_CLI,
                            cliCommand = cli.trim()
                        )
                    )
                    name = ""; prompt = ""; cli = ""
                    AppToastHelper.showToast("Workflow scheduled with WorkManager", ChatToastType.SUCCESS)
                }
            },
            enabled = name.isNotBlank() && prompt.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Save & Schedule Node Workflow") }

        workflows.forEach { wf ->
            Surface(shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${wf.name} (${wf.trigger.label})", fontWeight = FontWeight.SemiBold)
                    Text(wf.agentPrompt, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (wf.lastRunSummary.isNotBlank()) Text(wf.lastRunSummary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { scope.launch { WorkflowScheduler.runOnce(context, wf.id) } }) { Text("Run Now") }
                        TextButton(onClick = { WorkflowScheduler.delete(context, wf.id) }) { Text("Delete") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartRouterTab() {
    val context = LocalContext.current
    val enabled by SmartModelRouter.enabled.collectAsState()
    val last by SmartModelRouter.lastDecision.collectAsState()
    LaunchedEffect(Unit) { SmartModelRouter.init(context) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Hybrid Smart Model Router", fontWeight = FontWeight.SemiBold)
                Text("Routes lightweight search/regex/offline queries locally and multi-file coding to cloud CLI/APIs.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = enabled, onCheckedChange = { SmartModelRouter.setEnabled(context, it) })
        }
        last?.let { d ->
            Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = RoundedCornerShape(10.dp)) {
                Text("Last route: ${d.tier.label}\nReason: ${d.reason}", Modifier.padding(10.dp), fontSize = 12.5.sp)
            }
        }
    }
}
