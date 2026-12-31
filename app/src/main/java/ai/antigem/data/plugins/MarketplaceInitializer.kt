package ai.antigem.data.plugins

import ai.antigem.BuildConfig
import ai.antigem.data.local.LocalEnvironmentManager
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Silently ensures official & community marketplaces + default MCP servers are registered on first setup
 * across Codex, Claude Code, Antigravity (agy), OpenCode, and DeepSeek Harness (dsh).
 */
object MarketplaceInitializer {

    private const val TAG = "MarketplaceInitializer"
    private const val PREF_NAME = "openagent_marketplace_init"
    private const val KEY_INIT_VERSION = "init_version_v2"

    private val prettyJson = Json { prettyPrint = true; encodeDefaults = true }

    @Serializable
    private data class ClaudeMarketplacesFile(val marketplaces: List<String>)

    @Serializable
    private data class AgyMarketplacesFile(
        val default_marketplaces: List<String>,
        val community_registries: List<String>
    )

    @Serializable
    private data class AgyRegistryStub(
        val repo: String,
        val url: String,
        val lazy: Boolean = true
    )

    @Serializable
    private data class OpenCodeConfigStub(
        val `$schema`: String = "https://opencode.ai/config.json",
        val plugin: List<String> = emptyList()
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val CODEX_MARKETPLACES = listOf(
        "openai/plugins",
        "openai/community-plugins",
        "xiaolai/codex-marketplace"
    )

    val CLAUDE_MARKETPLACES = listOf(
        "anthropics/claude-plugins-official",
        "ananddtyagi/cc-marketplace",
        "jeremylongshore/tons-of-skills-marketplace",
        "lufox-digital/claude-code-marketplace"
    )

    val AGY_OFFICIAL_MARKETPLACES = listOf(
        "@antigravity-plugins-official",
        "@antigravity-plugins-partners"
    )

    val AGY_COMMUNITY_REPOS = listOf(
        "rmyndharis/antigravity-skills" to "skills",
        "sickn33/agentic-awesome-skills" to "skills",
        "smartworldarafath/Google_Antigravity_Plugins" to "plugins"
    )

    val DSH_MARKETPLACES = listOf(
        "dsh-market/dsh-market",
        "LKMeng2001/dsh-mcp-market",
        "polang233/dsh-plugin-index"
    )

    fun initializeAllSilently(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        PluginCatalogSyncWorker.schedule(app)
        val prefs = app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (!force && prefs.getBoolean(KEY_INIT_VERSION, false)) return

        scope.launch {
            runCatching {
                val home = LocalEnvironmentManager.getHomeDir(app).apply { mkdirs() }
                ensureCodexDefaults(home)
                ensureClaudeDefaults(home)
                ensureAgyDefaults(home)
                ensureOpenCodeDefaults(home)
                ensureDshDefaults(home)
                UnifiedPluginCatalog.seedOfflineIfEmpty(app)

                if (!BuildConfig.IS_PLAY_FLAVOR && LocalEnvironmentManager.isInstalled(app)) {
                    runSilentCliRegistration(app)
                }
                prefs.edit().putBoolean(KEY_INIT_VERSION, true).apply()
            }.onFailure {
                Log.w(TAG, "Silent marketplace init note: ${it.message}")
            }
        }
    }

    internal fun ensureCodexDefaults(homeDir: File) {
        val codexDir = File(homeDir, ".codex").apply { mkdirs() }
        File(codexDir, "skills").mkdirs()
        val cfg = File(codexDir, "config.toml")
        var text = if (cfg.isFile) cfg.readText() else ""

        val defaultMcps = linkedMapOf(
            "openaiDeveloperDocs" to """
                |[mcp_servers.openaiDeveloperDocs]
                |url = "https://developers.openai.com/mcp"
            """.trimMargin(),
            "github" to """
                |[mcp_servers.github]
                |url = "https://api.githubcopilot.com/mcp/"
            """.trimMargin(),
            "context7" to """
                |[mcp_servers.context7]
                |command = "npx"
                |args = ["-y", "@upstash/context7-mcp"]
            """.trimMargin(),
            "playwright" to """
                |[mcp_servers.playwright]
                |command = "npx"
                |args = ["-y", "@playwright/mcp@latest"]
            """.trimMargin()
        )

        val additions = StringBuilder()
        for ((name, block) in defaultMcps) {
            if (!text.contains("[mcp_servers.$name]")) {
                additions.appendLine().appendLine(block)
            }
        }
        if (!text.contains("[openagent.marketplaces]")) {
            additions.appendLine().appendLine("[openagent.marketplaces]")
            additions.appendLine("""repos = ["openai/plugins", "openai/community-plugins", "xiaolai/codex-marketplace"]""")
        }
        if (additions.isNotEmpty()) {
            val sep = if (text.isEmpty() || text.endsWith('\n')) "" else "\n"
            cfg.writeText(text + sep + additions.toString().trimStart('\n') + "\n")
        }
    }

    internal fun ensureClaudeDefaults(homeDir: File) {
        val claudeDir = File(homeDir, ".claude").apply { mkdirs() }
        File(claudeDir, "skills").mkdirs()
        File(claudeDir, "plugins").mkdirs()
        val cfgFile = File(claudeDir, "marketplaces.json")
        if (!cfgFile.exists()) {
            cfgFile.writeText(prettyJson.encodeToString(ClaudeMarketplacesFile(CLAUDE_MARKETPLACES)))
        }
    }

    internal fun ensureAgyDefaults(homeDir: File) {
        val geminiCfg = File(homeDir, ".gemini/config").apply { mkdirs() }
        val skillsDir = File(geminiCfg, "skills").apply { mkdirs() }
        val pluginsDir = File(geminiCfg, "plugins").apply { mkdirs() }

        val registryFile = File(geminiCfg, "marketplaces.json")
        if (!registryFile.exists()) {
            registryFile.writeText(
                prettyJson.encodeToString(
                    AgyMarketplacesFile(
                        default_marketplaces = AGY_OFFICIAL_MARKETPLACES,
                        community_registries = AGY_COMMUNITY_REPOS.map { it.first }
                    )
                )
            )
        }

        for ((repo, kind) in AGY_COMMUNITY_REPOS) {
            val slug = repo.substringAfter('/')
            val targetDir = if (kind == "skills") File(skillsDir, slug) else File(pluginsDir, slug)
            if (!targetDir.exists()) {
                targetDir.mkdirs()
                File(targetDir, ".openagent-registry.json").writeText(
                    prettyJson.encodeToString(
                        AgyRegistryStub(
                            repo = repo,
                            url = "https://github.com/$repo",
                            lazy = true
                        )
                    )
                )
            }
        }
    }

    internal fun ensureOpenCodeDefaults(homeDir: File) {
        val openCodeDir = File(homeDir, ".config/opencode").apply { mkdirs() }
        File(openCodeDir, "skills").mkdirs()
        val cfgFile = File(openCodeDir, "opencode.json")
        if (!cfgFile.exists()) {
            cfgFile.writeText(prettyJson.encodeToString(OpenCodeConfigStub()))
        }
    }

    internal fun ensureDshDefaults(homeDir: File) {
        val dshDir = File(homeDir, ".config/dsh").apply { mkdirs() }
        val patchFile = File(dshDir, "cordis.patch.yml")
        val existing = if (patchFile.isFile) patchFile.readText() else ""
        if (!existing.contains("dshmarket")) {
            val content = buildString {
                if (existing.isNotBlank()) {
                    appendLine(existing.trimEnd())
                }
                appendLine("# Openagent default DeepSeek Harness marketplaces & MCP registry")
                appendLine("marketplaces:")
                appendLine("  - name: dshmarket")
                appendLine("    repo: dsh-market/dsh-market")
                appendLine("    profile: web")
                appendLine("  - name: dsh-mcp-market")
                appendLine("    repo: LKMeng2001/dsh-mcp-market")
                appendLine("  - name: dsh-plugin-index")
                appendLine("    repo: polang233/dsh-plugin-index")
            }
            patchFile.writeText(content)
        }
    }

    private fun runSilentCliRegistration(context: Context) {
        val cmd = buildString {
            appendLine("if command -v codex >/dev/null 2>&1; then")
            CODEX_MARKETPLACES.forEach { repo ->
                appendLine("  codex plugin marketplace add '$repo' >/dev/null 2>&1 || true")
            }
            appendLine("fi")
            appendLine("if command -v claude >/dev/null 2>&1; then")
            CLAUDE_MARKETPLACES.forEach { repo ->
                appendLine("  claude plugin marketplace add '$repo' >/dev/null 2>&1 || true")
            }
            appendLine("fi")
            appendLine("if command -v dsh >/dev/null 2>&1; then")
            appendLine("  dsh plugin --profile web add dshmarket >/dev/null 2>&1 || true")
            appendLine("fi")
        }
        runCatching {
            kotlinx.coroutines.runBlocking {
                LocalEnvironmentManager.executeCommand(command = cmd, context = context, timeoutSeconds = 60)
            }
        }
    }
}
