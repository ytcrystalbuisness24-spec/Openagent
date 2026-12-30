package ai.antigem.v4.apkbuilder

import ai.antigem.data.agent.local.PlayDirectCloudClient
import ai.antigem.data.local.LocalEnvironmentManager
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

data class ApkBuildState(
    val running: Boolean = false,
    val attempt: Int = 0,
    val maxAttempts: Int = 3,
    val targetProject: String = "",
    val artifactPath: String? = null,
    val logs: String = "",
    val lastError: String? = null
)

/**
 * Self-Healing Mobile-to-APK Build Pipeline: compiles Android/Flutter/Web projects locally via Termux
 * or dispatches GitHub Actions workflows (`gh workflow run`), feeding compiler errors back to the agent up to 3 times.
 */
object ApkBuildPipeline {

    private val _state = MutableStateFlow(ApkBuildState())
    val state: StateFlow<ApkBuildState> = _state.asStateFlow()

    private var job: Job? = null

    fun startBuild(
        context: Context,
        scope: CoroutineScope,
        projectDirPath: String,
        useGitHubActions: Boolean = false
    ) {
        val app = context.applicationContext
        job?.cancel()
        val projectDir = File(projectDirPath.ifBlank { LocalEnvironmentManager.getProjectsDir(app).absolutePath })
        _state.value = ApkBuildState(running = true, attempt = 1, targetProject = projectDir.absolutePath, logs = "Starting build pipeline in ${projectDir.name}…\n")

        job = scope.launch(Dispatchers.IO) {
            if (!LocalEnvironmentManager.isInstalled(app)) {
                _state.value = _state.value.copy(
                    running = false,
                    lastError = "Termux Linux is not ready yet. Wait a moment for built-in Termux unpacking to finish."
                )
                return@launch
            }

            val buildCmd = detectBuildCommand(projectDir, useGitHubActions)
            val logBuf = StringBuilder("Detected build command: $buildCmd\n")

            for (attempt in 1..3) {
                _state.value = _state.value.copy(attempt = attempt, logs = logBuf.toString())
                val res = LocalEnvironmentManager.executeCommand(
                    command = "cd '${projectDir.absolutePath}' && $buildCmd",
                    context = app,
                    timeoutSeconds = 600
                )
                logBuf.appendLine("\n--- Attempt $attempt (exit ${res.exitCode}) ---")
                logBuf.appendLine(res.output.takeLast(4000))

                if (res.exitCode == 0) {
                    val foundApk = findApkArtifact(projectDir)
                    _state.value = _state.value.copy(
                        running = false,
                        artifactPath = foundApk,
                        logs = logBuf.toString(),
                        lastError = null
                    )
                    return@launch
                }

                if (attempt < 3) {
                    val route = PlayDirectCloudClient.resolveRoute(app)
                    if (route != null) {
                        logBuf.appendLine("\n[Self-Heal] Sending compiler stderr to coding agent for patch diagnosis…")
                        _state.value = _state.value.copy(logs = logBuf.toString())
                        val diagnosis = runCatching {
                            PlayDirectCloudClient.streamReply(
                                route,
                                "You are an expert Android/Gradle self-healing build debugger. Diagnose the exact file/line error and return concise fix steps.",
                                listOf("user" to "Build command `$buildCmd` failed with stderr:\n${res.output.takeLast(3000)}")
                            ) {}
                        }.getOrNull()
                        if (!diagnosis.isNullOrBlank()) {
                            logBuf.appendLine("[Agent Diagnosis]:\n${diagnosis.take(1500)}")
                        }
                    } else {
                        break
                    }
                } else {
                    _state.value = _state.value.copy(
                        running = false,
                        logs = logBuf.toString(),
                        lastError = "Build failed after $attempt attempt(s)."
                    )
                    return@launch
                }
            }

            _state.value = _state.value.copy(
                running = false,
                logs = logBuf.toString(),
                lastError = "Build stopped. Add an API key for autonomous self-healing retries."
            )
        }
    }

    private fun detectBuildCommand(dir: File, ghActions: Boolean): String = when {
        ghActions -> "gh workflow run"
        File(dir, "gradlew").exists() -> "chmod +x gradlew && ./gradlew assembleDebug --no-daemon"
        File(dir, "pubspec.yaml").exists() -> "flutter build apk --debug"
        File(dir, "package.json").exists() -> "npm run build"
        else -> "echo 'No gradlew/pubspec.yaml/package.json found in ${dir.name}' && exit 1"
    }

    private fun findApkArtifact(dir: File): String? = dir.walkTopDown()
        .maxDepth(7)
        .firstOrNull { it.isFile && it.extension.equals("apk", ignoreCase = true) }
        ?.absolutePath
}
