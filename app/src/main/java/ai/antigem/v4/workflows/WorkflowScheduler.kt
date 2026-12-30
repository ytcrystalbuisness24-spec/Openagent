package ai.antigem.v4.workflows

import ai.antigem.data.agent.local.PlayDirectCloudClient
import ai.antigem.data.local.LocalEnvironmentManager
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
enum class WorkflowTrigger(val label: String) {
    SCHEDULE_CRON("Schedule / Cron"),
    GITHUB_WEBHOOK("GitHub Event"),
    CLIPBOARD_CHANGE("Clipboard Change"),
    APP_EVENT("App Event")
}

@Serializable
enum class WorkflowAction(val label: String) {
    NOTIFY("Send Notification"),
    RUN_CLI("Run CLI Script"),
    COMMIT_GITHUB("Commit to GitHub")
}

@Serializable
data class AgentWorkflowNode(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val trigger: WorkflowTrigger = WorkflowTrigger.SCHEDULE_CRON,
    val intervalMinutes: Long = 60L,
    val agentPrompt: String,
    val action: WorkflowAction = WorkflowAction.RUN_CLI,
    val cliCommand: String = "",
    val enabled: Boolean = true,
    val lastRunSummary: String = ""
)

/**
 * Node-Based Workflow & Cron Scheduler persisted locally and backed by WorkManager.
 */
object WorkflowScheduler {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _workflows = MutableStateFlow<List<AgentWorkflowNode>>(emptyList())
    val workflows: StateFlow<List<AgentWorkflowNode>> = _workflows.asStateFlow()

    private fun storeFile(context: Context): File =
        File(context.applicationContext.filesDir, "openagent_workflows.json")

    fun load(context: Context): List<AgentWorkflowNode> {
        val f = storeFile(context)
        val list = if (f.isFile) {
            runCatching { json.decodeFromString<List<AgentWorkflowNode>>(f.readText()) }.getOrDefault(emptyList())
        } else emptyList()
        _workflows.value = list
        return list
    }

    fun saveAndSchedule(context: Context, node: AgentWorkflowNode) {
        val app = context.applicationContext
        val current = load(app).filterNot { it.id == node.id } + node
        storeFile(app).writeText(json.encodeToString(current))
        _workflows.value = current

        val workName = "openagent_wf_${node.id}"
        val wm = WorkManager.getInstance(app)
        if (node.enabled && node.trigger == WorkflowTrigger.SCHEDULE_CRON) {
            val req = PeriodicWorkRequestBuilder<WorkflowWorker>(
                node.intervalMinutes.coerceAtLeast(15L),
                TimeUnit.MINUTES
            )
                .setInputData(workDataOf("workflow_id" to node.id))
                .build()
            wm.enqueueUniquePeriodicWork(workName, ExistingPeriodicWorkPolicy.UPDATE, req)
        } else {
            wm.cancelUniqueWork(workName)
        }
    }

    fun delete(context: Context, id: String) {
        val app = context.applicationContext
        val next = load(app).filterNot { it.id == id }
        storeFile(app).writeText(json.encodeToString(next))
        _workflows.value = next
        WorkManager.getInstance(app).cancelUniqueWork("openagent_wf_$id")
    }

    suspend fun runOnce(context: Context, id: String): String {
        val app = context.applicationContext
        val node = load(app).firstOrNull { it.id == id } ?: return "Workflow not found"
        val out = StringBuilder()
        PlayDirectCloudClient.resolveRoute(app)?.let { route ->
            runCatching {
                PlayDirectCloudClient.streamReply(route, "Execute workflow prompt cleanly.", listOf("user" to node.agentPrompt)) {}
            }.onSuccess { out.appendLine(it.take(500)) }
        }
        if (node.action == WorkflowAction.RUN_CLI && node.cliCommand.isNotBlank() && LocalEnvironmentManager.isInstalled(app)) {
            val res = LocalEnvironmentManager.executeCommand(node.cliCommand, app, timeoutSeconds = 120)
            out.appendLine("CLI exit ${res.exitCode}: ${res.output.take(400)}")
        }
        val summary = out.toString().ifBlank { "Executed workflow '${node.name}'" }
        saveAndSchedule(app, node.copy(lastRunSummary = summary))
        return summary
    }
}

class WorkflowWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString("workflow_id") ?: return Result.failure()
        return runCatching {
            WorkflowScheduler.runOnce(applicationContext, id)
            Result.success()
        }.getOrElse { Result.retry() }
    }
}
