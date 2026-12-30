package ai.antigem.data.plugins

import ai.antigem.BuildConfig
import ai.antigem.data.local.LocalEnvironmentManager
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One-tap execution engine routing plugin/skill/MCP installations across Codex, Claude Code,
 * Antigravity (agy), and DeepSeek Harness (dsh), plus filesystem verification for Installed ✓ state.
 */
object PluginInstallerService {

    private val _states = MutableStateFlow<Map<String, PluginInstallState>>(emptyMap())
    val states: StateFlow<Map<String, PluginInstallState>> = _states.asStateFlow()

    private val _installedIds = MutableStateFlow<Set<String>>(emptySet())
    val installedIds: StateFlow<Set<String>> = _installedIds.asStateFlow()

    private fun setState(id: String, state: PluginInstallState) {
        _states.value = _states.value + (id to state)
    }

    suspend fun scanInstalled(context: Context, catalog: List<UnifiedPluginEntry>): Set<String> = withContext(Dispatchers.IO) {
        val home = LocalEnvironmentManager.getHomeDir(context)
        val codexToml = File(home, ".codex/config.toml").takeIf { it.isFile }?.readText().orEmpty()
        val claudeSkills = File(home, ".claude/skills").list()?.toSet().orEmpty()
        val claudePlugins = File(home, ".claude/plugins").list()?.toSet().orEmpty()
        val agySkills = File(home, ".gemini/config/skills").list()?.toSet().orEmpty()
        val agyPlugins = File(home, ".gemini/config/plugins").list()?.toSet().orEmpty()
        val dshPatch = File(home, ".config/dsh/cordis.patch.yml").takeIf { it.isFile }?.readText().orEmpty()
        val dshInstalledFile = File(home, ".config/dsh/installed_plugins.txt").takeIf { it.isFile }?.readText().orEmpty()
        val openagentMarkerFile = File(home, ".openagent_installed_plugins").takeIf { it.isFile }?.readLines()?.toSet().orEmpty()

        val detected = buildSet {
            for (item in catalog) {
                if (item.id in openagentMarkerFile) {
                    add(item.id)
                    continue
                }
                val slug = item.name.lowercase().replace(Regex("[^a-z0-9_-]"), "-")
                val specSlug = item.installSpec.substringAfterLast('/').lowercase()
                val hit = when {
                    item.kind == UnifiedPluginKind.MCP && codexToml.contains("[mcp_servers.${item.installSpec}]", ignoreCase = true) -> true
                    MarketplaceAgent.CLAUDE in item.agents && (slug in claudeSkills || slug in claudePlugins || specSlug in claudeSkills) -> true
                    MarketplaceAgent.AGY in item.agents && (slug in agySkills || slug in agyPlugins || specSlug in agySkills || specSlug in agyPlugins) -> true
                    MarketplaceAgent.DSH in item.agents && (dshPatch.contains(item.installSpec, ignoreCase = true) || dshInstalledFile.contains(item.installSpec, ignoreCase = true)) -> true
                    else -> false
                }
                if (hit) add(item.id)
            }
        }
        _installedIds.value = detected
        detected
    }

    suspend fun install(context: Context, entry: UnifiedPluginEntry): Result<String> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val home = LocalEnvironmentManager.getHomeDir(app).apply { mkdirs() }
        setState(entry.id, PluginInstallState.Installing("Preparing ${entry.name}…"))

        runCatching {
            val primaryAgent = entry.agents.firstOrNull() ?: MarketplaceAgent.CODEX
            val logs = StringBuilder()

            if (entry.kind == UnifiedPluginKind.MCP) {
                installMcpEntry(home, entry, logs)
            } else {
                when (primaryAgent) {
                    MarketplaceAgent.CODEX -> installCodexPlugin(app, entry, logs)
                    MarketplaceAgent.CLAUDE -> installClaudePlugin(app, home, entry, logs)
                    MarketplaceAgent.AGY -> installAgyPlugin(app, home, entry, logs)
                    MarketplaceAgent.DSH -> installDshPlugin(app, home, entry, logs)
                }
            }

            recordInstalledMarker(home, entry.id, add = true)
            _installedIds.value = _installedIds.value + entry.id
            setState(entry.id, PluginInstallState.Installed)
            logs.toString().ifBlank { "Installed ${entry.name}" }
        }.onFailure { err ->
            setState(entry.id, PluginInstallState.Failed(err.message ?: "Install failed", err.stackTraceToString()))
        }
    }

    suspend fun uninstall(context: Context, entry: UnifiedPluginEntry): Result<String> = withContext(Dispatchers.IO) {
        val home = LocalEnvironmentManager.getHomeDir(context)
        runCatching {
            val safeSlug = entry.name.lowercase().replace(Regex("[^a-z0-9._-]"), "-")
            listOf(
                File(home, ".claude/skills/$safeSlug"),
                File(home, ".claude/plugins/$safeSlug"),
                File(home, ".gemini/config/skills/$safeSlug"),
                File(home, ".gemini/config/plugins/$safeSlug")
            ).forEach { if (it.exists()) it.deleteRecursively() }

            if (entry.kind == UnifiedPluginKind.MCP) {
                val cfg = File(home, ".codex/config.toml")
                if (cfg.isFile) {
                    val section = "[mcp_servers.${entry.installSpec}]"
                    val lines = cfg.readLines()
                    val kept = mutableListOf<String>()
                    var skipping = false
                    for (line in lines) {
                        val tr = line.trim()
                        if (tr.startsWith("[")) skipping = tr.equals(section, ignoreCase = true)
                        if (!skipping) kept.add(line)
                    }
                    cfg.writeText(kept.joinToString("\n") + "\n")
                }
            }
            recordInstalledMarker(home, entry.id, add = false)
            _installedIds.value = _installedIds.value - entry.id
            setState(entry.id, PluginInstallState.Idle)
            "Uninstalled ${entry.name}"
        }
    }

    fun inspectConfigSnippet(context: Context, entry: UnifiedPluginEntry): String {
        val home = LocalEnvironmentManager.getHomeDir(context)
        return when (entry.agents.firstOrNull()) {
            MarketplaceAgent.CODEX -> File(home, ".codex/config.toml").takeIf { it.isFile }?.readText()?.take(2000)
                ?: "codex plugin install ${entry.installSpec}"
            MarketplaceAgent.CLAUDE -> "Target: ~/.claude/ (skills & plugins)\nSpec: ${entry.installSpec}\nRepo: ${entry.repoUrl}"
            MarketplaceAgent.AGY -> "Target: ~/.gemini/config/\nSpec: ${entry.installSpec}\nRepo: ${entry.repoUrl}"
            MarketplaceAgent.DSH -> File(home, ".config/dsh/cordis.patch.yml").takeIf { it.isFile }?.readText()?.take(2000)
                ?: "dsh plugin add ${entry.installSpec}"
            null -> entry.repoUrl
        }
    }

    private fun installMcpEntry(home: File, entry: UnifiedPluginEntry, logs: StringBuilder) {
        val codexCfg = File(File(home, ".codex").apply { mkdirs() }, "config.toml")
        val existing = if (codexCfg.isFile) codexCfg.readText() else ""
        val sectionName = entry.installSpec.ifBlank { entry.name.lowercase().replace(" ", "_") }
        if (!existing.contains("[mcp_servers.$sectionName]")) {
            val block = if (entry.isMcpUrl && entry.mcpCommandOrUrl.isNotBlank()) {
                "\n[mcp_servers.$sectionName]\nurl = \"${entry.mcpCommandOrUrl}\"\n"
            } else {
                val parts = entry.mcpCommandOrUrl.ifBlank { "npx -y @upstash/context7-mcp" }.split(" ").filter { it.isNotBlank() }
                val cmd = parts.firstOrNull() ?: "npx"
                val argsToml = parts.drop(1).joinToString(", ") { "\"$it\"" }
                "\n[mcp_servers.$sectionName]\ncommand = \"$cmd\"\nargs = [$argsToml]\n"
            }
            codexCfg.writeText(existing + block)
            logs.appendLine("Registered MCP server [$sectionName] in ~/.codex/config.toml")
        } else {
            logs.appendLine("MCP server [$sectionName] already configured in ~/.codex/config.toml")
        }
    }

    private suspend fun installCodexPlugin(context: Context, entry: UnifiedPluginEntry, logs: StringBuilder) {
        MarketplaceInitializer.ensureCodexDefaults(LocalEnvironmentManager.getHomeDir(context))
        if (!BuildConfig.IS_PLAY_FLAVOR && LocalEnvironmentManager.isInstalled(context)) {
            setState(entry.id, PluginInstallState.Installing("Running codex plugin install…"))
            val spec = entry.installSpec.ifBlank { entry.name }
            val cmd = if (spec.contains("/")) "codex plugin marketplace add '$spec' || true" else "codex plugin install '$spec'"
            val res = LocalEnvironmentManager.executeCommand(cmd, context, timeoutSeconds = 120)
            logs.appendLine(res.output)
            if (res.exitCode != 0 && !res.output.contains("already", ignoreCase = true)) {
                error(res.output.ifBlank { "codex exited ${res.exitCode} (is codex / npm installed?)" })
            }
        }
    }

    private suspend fun installClaudePlugin(context: Context, home: File, entry: UnifiedPluginEntry, logs: StringBuilder) {
        val safeSlug = entry.name.lowercase().replace(Regex("[^a-z0-9._-]"), "-")
        if (entry.kind == UnifiedPluginKind.SKILL && entry.repoUrl.contains("github.com")) {
            val dest = File(home, ".claude/skills/$safeSlug")
            cloneGitHubRepo(context, entry.repoUrl, dest, logs)
            return
        }
        if (!BuildConfig.IS_PLAY_FLAVOR && LocalEnvironmentManager.isInstalled(context)) {
            setState(entry.id, PluginInstallState.Installing("Running claude plugin install…"))
            val spec = entry.installSpec.ifBlank { entry.name }
            val cmd = if (spec.contains("/") && !spec.contains("@")) {
                "claude plugin marketplace add '$spec'"
            } else {
                "claude plugin install '$spec'"
            }
            val res = LocalEnvironmentManager.executeCommand(cmd, context, timeoutSeconds = 120)
            logs.appendLine(res.output)
            if (res.exitCode != 0) {
                // Fall back to cloning plugin bundle into ~/.claude/plugins/
                if (entry.repoUrl.contains("github.com")) {
                    cloneGitHubRepo(context, entry.repoUrl, File(home, ".claude/plugins/$safeSlug"), logs)
                } else {
                    error(res.output.ifBlank { "claude exited ${res.exitCode}" })
                }
            }
        }
    }

    private suspend fun installAgyPlugin(context: Context, home: File, entry: UnifiedPluginEntry, logs: StringBuilder) {
        val safeSlug = entry.name.lowercase().replace(Regex("[^a-z0-9._-]"), "-")
        if (entry.kind == UnifiedPluginKind.SKILL && entry.repoUrl.contains("github.com")) {
            cloneGitHubRepo(context, entry.repoUrl, File(home, ".gemini/config/skills/$safeSlug"), logs)
            return
        }
        if (!BuildConfig.IS_PLAY_FLAVOR && LocalEnvironmentManager.isInstalled(context)) {
            setState(entry.id, PluginInstallState.Installing("Running agy plugin install…"))
            val res = LocalEnvironmentManager.executeCommand("agy plugin install '${entry.installSpec}'", context, timeoutSeconds = 120)
            logs.appendLine(res.output)
            if (res.exitCode != 0 && entry.repoUrl.contains("github.com")) {
                cloneGitHubRepo(context, entry.repoUrl, File(home, ".gemini/config/plugins/$safeSlug"), logs)
            } else if (res.exitCode != 0) {
                error(res.output.ifBlank { "agy exited ${res.exitCode}" })
            }
        }
    }

    private suspend fun installDshPlugin(context: Context, home: File, entry: UnifiedPluginEntry, logs: StringBuilder) {
        if (entry.repoUrl.contains("dsh-mcp-market")) {
            MarketplaceInitializer.ensureDshDefaults(home)
            logs.appendLine("Integrated DSH MCP Market into cordis.patch.yml")
            return
        }
        if (!BuildConfig.IS_PLAY_FLAVOR && LocalEnvironmentManager.isInstalled(context)) {
            setState(entry.id, PluginInstallState.Installing("Running dsh plugin add…"))
            val cmd = if (entry.installSpec == "dshmarket") {
                "dsh plugin --profile web add dshmarket"
            } else {
                "dsh plugin add '${entry.installSpec}'"
            }
            val res = LocalEnvironmentManager.executeCommand(cmd, context, timeoutSeconds = 180)
            logs.appendLine(res.output)
            if (res.exitCode != 0) error(res.output.ifBlank { "dsh exited ${res.exitCode}" })
        }
    }

    private suspend fun cloneGitHubRepo(context: Context, repoUrl: String, destDir: File, logs: StringBuilder) {
        destDir.parentFile?.mkdirs()
        if (!BuildConfig.IS_PLAY_FLAVOR && LocalEnvironmentManager.isInstalled(context)) {
            val res = LocalEnvironmentManager.executeCommand(
                "rm -rf '${destDir.absolutePath}' && git clone --depth 1 '$repoUrl' '${destDir.absolutePath}'",
                context,
                timeoutSeconds = 120
            )
            logs.appendLine(res.output)
            if (res.exitCode != 0) error(res.output.ifBlank { "git clone failed (${res.exitCode})" })
        }
    }

    private fun recordInstalledMarker(home: File, id: String, add: Boolean) {
        val f = File(home, ".openagent_installed_plugins")
        val set = (if (f.isFile) f.readLines().toMutableSet() else mutableSetOf())
        if (add) set.add(id) else set.remove(id)
        f.writeText(set.filter { it.isNotBlank() }.joinToString("\n"))
    }
}
