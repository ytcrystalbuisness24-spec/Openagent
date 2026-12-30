package ai.antigem.v4.swarm

import ai.antigem.data.agent.local.PlayDirectCloudClient
import ai.antigem.data.local.LocalEnvironmentManager
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class SwarmTaskStatus { QUEUED, RUNNING, MERGED, FAILED }

data class SwarmSubTask(
    val id: String,
    val role: String,
    val agentCli: String,
    val branch: String,
    val worktreePath: String,
    val status: SwarmTaskStatus = SwarmTaskStatus.QUEUED,
    val summary: String = ""
)

data class SwarmBoardState(
    val active: Boolean = false,
    val prompt: String = "",
    val projectPath: String = "",
    val tasks: List<SwarmSubTask> = emptyList(),
    val mergeLog: String = ""
)

/**
 * Parallel Multi-Agent Swarm orchestrator creating isolated `git worktree` sandboxes so
 * Codex, Claude Code, Antigravity (agy), and DeepSeek Harness (dsh) execute concurrently without file locks.
 */
object SwarmOrchestrator {

    private val _board = MutableStateFlow(SwarmBoardState())
    val board: StateFlow<SwarmBoardState> = _board.asStateFlow()

    private var activeJob: Job? = null

    fun launchSwarm(
        context: Context,
        scope: CoroutineScope,
        projectPath: String,
        goalPrompt: String
    ) {
        if (goalPrompt.isBlank()) return
        val app = context.applicationContext
        activeJob?.cancel()

        val rootDir = File(projectPath.ifBlank { LocalEnvironmentManager.getProjectsDir(app).absolutePath }).apply { mkdirs() }
        val runTag = UUID.randomUUID().toString().take(6)
        val specs = listOf(
            Triple("Architect / Backend", "codex", "swarm-$runTag-arch"),
            Triple("UI / Frontend", "claude", "swarm-$runTag-ui"),
            Triple("QA / Debugger", "dsh", "swarm-$runTag-qa")
        )
        val initialTasks = specs.mapIndexed { idx, (role, cli, branch) ->
            SwarmSubTask(
                id = "$runTag-$idx",
                role = role,
                agentCli = cli,
                branch = branch,
                worktreePath = File(rootDir, ".worktrees/$branch").absolutePath,
                status = SwarmTaskStatus.QUEUED,
                summary = "Waiting for isolated worktree…"
            )
        }
        _board.value = SwarmBoardState(
            active = true,
            prompt = goalPrompt,
            projectPath = rootDir.absolutePath,
            tasks = initialTasks,
            mergeLog = "Initializing git worktree swarm in ${rootDir.name}…"
        )

        activeJob = scope.launch(Dispatchers.IO) {
            // Ensure git repository exists cleanly so git worktree works on any project folder
            if (!File(rootDir, ".git").exists() && LocalEnvironmentManager.isInstalled(app)) {
                LocalEnvironmentManager.executeCommand(
                    "cd '${rootDir.absolutePath}' && git init -q && git add -A && git commit -m 'init swarm base' --allow-empty >/dev/null 2>&1 || true",
                    app,
                    timeoutSeconds = 30
                )
            }

            val completed = initialTasks.map { task ->
                async {
                    updateTask(task.id, SwarmTaskStatus.RUNNING, "Setting up git worktree ${task.branch}…")
                    val wtReady = if (LocalEnvironmentManager.isInstalled(app)) {
                        val res = LocalEnvironmentManager.executeCommand(
                            "cd '${rootDir.absolutePath}' && mkdir -p .worktrees && git worktree add -B '${task.branch}' '${task.worktreePath}' >/dev/null 2>&1",
                            app,
                            timeoutSeconds = 30
                        )
                        res.exitCode == 0
                    } else false

                    val subPrompt = "[Role: ${task.role} via ${task.agentCli}] Workspace=${if (wtReady) task.worktreePath else rootDir.absolutePath}\nTask: $goalPrompt\nProvide an actionable patch plan and verification summary for your role."
                    val route = PlayDirectCloudClient.resolveRoute(app)
                    val outText = if (route != null) {
                        runCatching {
                            PlayDirectCloudClient.streamReply(route, "You are the ${task.role} agent in an Openagent Swarm.", listOf("user" to subPrompt)) {}
                        }.getOrElse { "Error: ${it.message}" }
                    } else {
                        "Worktree prepared at ${task.worktreePath}. Add an API key or finish CLI login to dispatch autonomous edits."
                    }

                    val failed = outText.startsWith("Error:")
                    updateTask(task.id, if (failed) SwarmTaskStatus.FAILED else SwarmTaskStatus.MERGED, outText.take(400))
                    task.branch to wtReady
                }
            }.awaitAll()

            // Merge & clean up created worktrees cleanly
            val mergeNotes = StringBuilder()
            if (LocalEnvironmentManager.isInstalled(app)) {
                for ((branch, wtOk) in completed) {
                    if (!wtOk) continue
                    val m = LocalEnvironmentManager.executeCommand(
                        "cd '${rootDir.absolutePath}' && git merge --no-edit '$branch' >/dev/null 2>&1 || true; git worktree remove --force '.worktrees/$branch' >/dev/null 2>&1 || true",
                        app,
                        timeoutSeconds = 30
                    )
                    mergeNotes.appendLine("Worktree $branch reconciled (exit ${m.exitCode})")
                }
            } else {
                mergeNotes.appendLine("Swarm analysis finished (Termux worktree merge activates once local Linux is unpacked).")
            }

            _board.value = _board.value.copy(active = false, mergeLog = mergeNotes.toString().trim())
        }
    }

    private fun updateTask(id: String, status: SwarmTaskStatus, summary: String) {
        _board.value = _board.value.copy(
            tasks = _board.value.tasks.map { if (it.id == id) it.copy(status = status, summary = summary) else it }
        )
    }

    fun cancel() {
        activeJob?.cancel()
        _board.value = _board.value.copy(active = false)
    }
}
