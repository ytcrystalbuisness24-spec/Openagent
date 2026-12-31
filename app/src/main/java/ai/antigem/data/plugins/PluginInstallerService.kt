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
 * Smart multi-agent one-tap execution engine routing SKILL.md, Plugin, Workflow, and MCP installations
 * cleanly across Codex CLI, Claude Code, Antigravity (agy), OpenCode, and DeepSeek Harness (dsh).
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
        val codexSkills = File(home, ".codex/skills").list()?.toSet().orEmpty()
        val claudeSkills = File(home, ".claude/skills").list()?.toSet().orEmpty()
        val claudePlugins = File(home, ".claude/plugins").list()?.toSet().orEmpty()
        val agySkills = File(home, ".gemini/config/skills").list()?.toSet().orEmpty()
        val agyPlugins = File(home, ".gemini/config/plugins").list()?.toSet().orEmpty()
        val openCodeSkills = File(home, ".config/opencode/skills").list()?.toSet().orEmpty()
        val openCodeCfg = File(home, ".config/opencode/opencode.json").takeIf { it.isFile }?.readText().orEmpty()
        val dshPatch = File(home, ".config/dsh/cordis.patch.yml").takeIf { it.isFile }?.readText().orEmpty()
        val dshInstalledFile = File(home, ".config/dsh/installed_plugins.txt").takeIf { it.isFile }?.readText().orEmpty()
        val cursorSkills = File(home, ".cursor/skills").list()?.toSet().orEmpty()
        val openagentMarkerFile = File(home, ".openagent_installed_plugins").takeIf { it.isFile }?.readLines()?.toSet().orEmpty()

        val detected = buildSet {
            addAll(openagentMarkerFile.filter { it.isNotBlank() })
            for (item in catalog) {
                val slug = item.name.lowercase().replace(Regex("[^a-z0-9._-]"), "-")
                val specSlug = item.installSpec.substringAfterLast('/').lowercase()
                val hit = when {
                    item.kind == UnifiedPluginKind.MCP && codexToml.contains("[mcp_servers.${item.installSpec}]", ignoreCase = true) -> true
                    MarketplaceAgent.CODEX in item.agents && (slug in codexSkills || specSlug in codexSkills) -> true
                    MarketplaceAgent.CLAUDE in item.agents && (slug in claudeSkills || slug in claudePlugins || specSlug in claudeSkills) -> true
                    MarketplaceAgent.AGY in item.agents && (slug in agySkills || slug in agyPlugins || specSlug in agySkills || specSlug in agyPlugins) -> true
                    MarketplaceAgent.OPENCODE in item.agents && (slug in openCodeSkills || openCodeCfg.contains(item.name, ignoreCase = true)) -> true
                    MarketplaceAgent.DSH in item.agents && (dshPatch.contains(item.installSpec, ignoreCase = true) || dshInstalledFile.contains(item.installSpec, ignoreCase = true)) -> true
                    MarketplaceAgent.CURSOR in item.agents && (slug in cursorSkills || specSlug in cursorSkills) -> true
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
        setState(entry.id, PluginInstallState.Installing("Installing ${entry.name}…"))

        runCatching {
            val primaryAgent = entry.agents.firstOrNull() ?: MarketplaceAgent.CODEX
            val logs = StringBuilder()

            if (entry.kind == UnifiedPluginKind.MCP) {
                installMcpEntry(app, home, entry, logs)
            } else {
                when (primaryAgent) {
                    MarketplaceAgent.CODEX -> installCodexPlugin(app, home, entry, logs)
                    MarketplaceAgent.CLAUDE -> installClaudePlugin(app, home, entry, logs)
                    MarketplaceAgent.AGY -> installAgyPlugin(app, home, entry, logs)
                    MarketplaceAgent.OPENCODE -> installOpenCodePlugin(app, home, entry, logs)
                    MarketplaceAgent.DSH -> installDshPlugin(app, home, entry, logs)
                    MarketplaceAgent.CURSOR -> installCursorSkill(app, home, entry, logs)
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
                File(home, ".codex/skills/$safeSlug"),
                File(home, ".claude/skills/$safeSlug"),
                File(home, ".claude/plugins/$safeSlug"),
                File(home, ".gemini/config/skills/$safeSlug"),
                File(home, ".gemini/config/plugins/$safeSlug"),
                File(home, ".config/opencode/skills/$safeSlug")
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
            MarketplaceAgent.CODEX -> buildString {
                appendLine("Codex Targets: ~/.codex/config.toml & ~/.codex/skills/")
                appendLine("Install Cmd: ${entry.installCommand.ifBlank { "codex plugin install ${entry.installSpec}" }}")
                File(home, ".codex/config.toml").takeIf { it.isFile }?.readText()?.take(1200)?.let {
                    appendLine("\n~/.codex/config.toml:")
                    appendLine(it)
                }
            }
            MarketplaceAgent.CLAUDE -> "Claude Code Targets: ~/.claude/skills/ & ~/.claude/plugins/\nCmd: ${entry.installCommand.ifBlank { "/plugin install ${entry.installSpec}" }}\nRepo: ${entry.repoUrl}"
            MarketplaceAgent.AGY -> "Antigravity Targets: ~/.gemini/config/skills/ & plugins/\nSpec: ${entry.installSpec}\nRepo: ${entry.repoUrl}"
            MarketplaceAgent.OPENCODE -> File(home, ".config/opencode/opencode.json").takeIf { it.isFile }?.readText()?.take(1500)
                ?: "Target: ~/.config/opencode/skills/ & opencode.json\nRepo: ${entry.repoUrl}"
            MarketplaceAgent.DSH -> File(home, ".config/dsh/cordis.patch.yml").takeIf { it.isFile }?.readText()?.take(1500)
                ?: "dsh plugin add ${entry.installSpec}"
            MarketplaceAgent.CURSOR -> "Cursor Targets: ~/.cursor/skills/ & ~/.cursor/mcp.json\nRepo: ${entry.repoUrl}"
            null -> entry.repoUrl
        }
    }

    private suspend fun installMcpEntry(context: Context, home: File, entry: UnifiedPluginEntry, logs: StringBuilder) {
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
        }
        if (!BuildConfig.IS_PLAY_FLAVOR && LocalEnvironmentManager.isInstalled(context) && !entry.isMcpUrl) {
            val mcpCmd = entry.mcpCommandOrUrl.ifBlank { "npx -y @upstash/context7-mcp" }
            val cliCmd = "if command -v codex >/dev/null 2>&1; then codex mcp add '$sectionName' -- $mcpCmd >/dev/null 2>&1 || true; fi"
            val res = LocalEnvironmentManager.executeCommand(cliCmd, context, timeoutSeconds = 60)
            if (res.output.isNotBlank()) logs.appendLine(res.output)
        }
    }

    private suspend fun installCodexPlugin(context: Context, home: File, entry: UnifiedPluginEntry, logs: StringBuilder) {
        MarketplaceInitializer.ensureCodexDefaults(home)
        val safeSlug = entry.name.lowercase().replace(Regex("[^a-z0-9._-]"), "-")
        if (entry.kind == UnifiedPluginKind.SKILL) {
            val dest = File(home, ".codex/skills/$safeSlug")
            if (entry.repoUrl.contains("github.com")) {
                cloneGitHubRepo(context, entry.repoUrl, dest, logs)
            } else {
                dest.mkdirs()
                File(dest, "SKILL.md").writeText("---\nname: ${entry.name}\ndescription: ${entry.description}\n---\n\n# ${entry.name}\nSource: ${entry.repoUrl}\n")
                logs.appendLine("Created SKILL.md in ${dest.absolutePath}")
            }
            return
        }
        if (!BuildConfig.IS_PLAY_FLAVOR && LocalEnvironmentManager.isInstalled(context)) {
            setState(entry.id, PluginInstallState.Installing("Running codex plugin install…"))
            val spec = entry.installSpec.ifBlank { entry.name }
            val cmd = if (spec.contains("/")) "codex plugin marketplace add '$spec' || true" else "codex plugin install '$spec'"
            val res = LocalEnvironmentManager.executeCommand(cmd, context, timeoutSeconds = 120)
            logs.appendLine(res.output)
            if (res.exitCode != 0 && !res.output.contains("already", ignoreCase = true)) {
                error(res.output.ifBlank { "codex exited ${res.exitCode} (ensure codex CLI is installed)" })
            }
        }
    }

    private suspend fun installClaudePlugin(context: Context, home: File, entry: UnifiedPluginEntry, logs: StringBuilder) {
        MarketplaceInitializer.ensureClaudeDefaults(home)
        val safeSlug = entry.name.lowercase().replace(Regex("[^a-z0-9._-]"), "-")
        if (entry.kind == UnifiedPluginKind.SKILL) {
            val dest = File(home, ".claude/skills/$safeSlug")
            if (entry.repoUrl.contains("github.com")) {
                cloneGitHubRepo(context, entry.repoUrl, dest, logs)
            } else {
                dest.mkdirs()
                File(dest, "SKILL.md").writeText("---\nname: ${entry.name}\ndescription: ${entry.description}\n---\n\n# ${entry.name}\n")
                logs.appendLine("Saved skill to ${dest.absolutePath}")
            }
            return
        }
        if (!BuildConfig.IS_PLAY_FLAVOR && LocalEnvironmentManager.isInstalled(context)) {
            setState(entry.id, PluginInstallState.Installing("Running claude plugin install…"))
            val market = entry.marketplace
            val marketAdd = if (market.contains("/")) "claude plugin marketplace add '$market' >/dev/null 2>&1 || true; " else ""
            val spec = entry.installSpec.ifBlank { entry.name }
            val cmd = if (spec.contains("/") && !spec.contains("@")) {
                "claude plugin marketplace add '$spec'"
            } else {
                "${marketAdd}claude plugin install '$spec'"
            }
            val res = LocalEnvironmentManager.executeCommand(cmd, context, timeoutSeconds = 120)
            logs.appendLine(res.output)
            if (res.exitCode != 0) {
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

    private suspend fun installCursorSkill(context: Context, home: File, entry: UnifiedPluginEntry, logs: StringBuilder) {
        val safeSlug = entry.name.lowercase().replace(Regex("[^a-z0-9._-]"), "-")
        val skillDir = File(home, ".cursor/skills/$safeSlug")
        if (entry.repoUrl.contains("github.com")) {
            cloneGitHubRepo(context, entry.repoUrl, skillDir, logs)
        } else {
            skillDir.mkdirs()
            File(skillDir, "SKILL.md").writeText("---\nname: ${entry.name}\ndescription: ${entry.description}\n---\n\n# ${entry.name}\n")
            logs.appendLine("Registered Cursor skill in ${skillDir.absolutePath}")
        }
    }

    private suspend fun installOpenCodePlugin(context: Context, home: File, entry: UnifiedPluginEntry, logs: StringBuilder) {
        MarketplaceInitializer.ensureOpenCodeDefaults(home)
        val safeSlug = entry.name.lowercase().replace(Regex("[^a-z0-9._-]"), "-")
        val skillDir = File(home, ".config/opencode/skills/$safeSlug")
        if (entry.repoUrl.contains("github.com")) {
            cloneGitHubRepo(context, entry.repoUrl, skillDir, logs)
        } else {
            skillDir.mkdirs()
            File(skillDir, "SKILL.md").writeText("---\nname: ${entry.name}\ndescription: ${entry.description}\n---\n\n# ${entry.name}\n")
            logs.appendLine("Registered OpenCode skill/plugin in ${skillDir.absolutePath}")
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
        val gitUrl = repoUrl.substringBefore("/tree/").substringBefore("/blob/")
        if (!BuildConfig.IS_PLAY_FLAVOR && LocalEnvironmentManager.isInstalled(context)) {
            val res = LocalEnvironmentManager.executeCommand(
                "rm -rf '${destDir.absolutePath}' && git clone --depth 1 '$gitUrl' '${destDir.absolutePath}'",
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
