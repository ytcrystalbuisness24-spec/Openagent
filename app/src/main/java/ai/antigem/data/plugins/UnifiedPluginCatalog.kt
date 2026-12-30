package ai.antigem.data.plugins

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Lazy on-demand catalog indexer with a 24-hour disk cache (`cacheDir/unified_plugins_index.json`).
 * Zero APK bloat: only fetches lightweight manifests and GitHub topic search results when opened or synced.
 */
object UnifiedPluginCatalog {

    private const val TAG = "UnifiedPluginCatalog"
    private const val CACHE_FILE = "unified_plugins_index.json"
    private const val CACHE_TTL_MS = 24 * 60 * 60 * 1000L

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val githubTopics = listOf(
        "codex-plugin" to MarketplaceAgent.CODEX,
        "codex-marketplace" to MarketplaceAgent.CODEX,
        "claude-code-plugins" to MarketplaceAgent.CLAUDE,
        "claude-code-marketplace" to MarketplaceAgent.CLAUDE,
        "antigravity-plugin" to MarketplaceAgent.AGY,
        "antigravity-skills" to MarketplaceAgent.AGY,
        "deepseek-harness-plugins" to MarketplaceAgent.DSH
    )

    suspend fun loadCatalog(context: Context, forceRefresh: Boolean = false): List<UnifiedPluginEntry> = withContext(Dispatchers.IO) {
        val cacheFile = File(context.cacheDir, CACHE_FILE)
        val cached = if (cacheFile.isFile) {
            runCatching { json.decodeFromString<UnifiedPluginIndexCache>(cacheFile.readText()) }.getOrNull()
        } else null

        if (!forceRefresh && cached != null &&
            System.currentTimeMillis() - cached.updatedAtMs < CACHE_TTL_MS &&
            cached.items.isNotEmpty()
        ) {
            return@withContext cached.items
        }

        val merged = linkedMapOf<String, UnifiedPluginEntry>()
        curatedBaseline().forEach { merged[it.id] = it }

        val live = runCatching { fetchLiveCatalog() }.getOrDefault(emptyList())
        live.forEach { entry ->
            merged[entry.id] = entry
        }

        val result = merged.values.sortedWith(
            compareByDescending<UnifiedPluginEntry> { it.stars }.thenBy { it.name.lowercase() }
        )
        runCatching {
            cacheFile.writeText(json.encodeToString(UnifiedPluginIndexCache(System.currentTimeMillis(), result)))
        }
        result
    }

    fun readCachedSnapshot(context: Context): List<UnifiedPluginEntry> {
        val cacheFile = File(context.cacheDir, CACHE_FILE)
        val cached = if (cacheFile.isFile) {
            runCatching { json.decodeFromString<UnifiedPluginIndexCache>(cacheFile.readText()) }.getOrNull()
        } else null
        return cached?.items?.takeIf { it.isNotEmpty() } ?: curatedBaseline()
    }

    private suspend fun fetchLiveCatalog(): List<UnifiedPluginEntry> = coroutineScope {
        val codexManifests = async { fetchCodexManifests() }
        val claudeManifests = async { fetchClaudeManifests() }
        val agyBundles = async { fetchAgyRegistries() }
        val dshIndex = async { fetchDshIndex() }
        val topicJobs = githubTopics.map { (topic, agent) ->
            async { fetchGitHubTopic(topic, agent) }
        }
        buildList {
            addAll(codexManifests.await())
            addAll(claudeManifests.await())
            addAll(agyBundles.await())
            addAll(dshIndex.await())
            addAll(topicJobs.awaitAll().flatten())
        }
    }

    private fun getUrl(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Openagent-PluginHub/1.1.0")
            .header("Accept", "application/json")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }.onFailure {
        Log.d(TAG, "Fetch skipped ($url): ${it.message}")
    }.getOrNull()

    private fun fetchRawManifest(repo: String, paths: List<String>): Pair<String, String>? {
        for (branch in listOf("main", "master")) {
            for (path in paths) {
                val raw = getUrl("https://raw.githubusercontent.com/$repo/$branch/$path")
                if (!raw.isNullOrBlank()) return raw to branch
            }
        }
        return null
    }

    private fun fetchCodexManifests(): List<UnifiedPluginEntry> {
        val out = mutableListOf<UnifiedPluginEntry>()
        for (repo in MarketplaceInitializer.CODEX_MARKETPLACES) {
            val (raw, _) = fetchRawManifest(repo, listOf(".agents/plugins/marketplace.json", "marketplace.json")) ?: continue
            parseManifestArray(raw, repo, MarketplaceAgent.CODEX, UnifiedPluginKind.PLUGIN, out)
        }
        return out
    }

    private fun fetchClaudeManifests(): List<UnifiedPluginEntry> {
        val out = mutableListOf<UnifiedPluginEntry>()
        for (repo in MarketplaceInitializer.CLAUDE_MARKETPLACES) {
            val (raw, _) = fetchRawManifest(repo, listOf(".claude-plugin/marketplace.json", ".claude-plugin/plugin.json", "marketplace.json")) ?: continue
            parseManifestArray(raw, repo, MarketplaceAgent.CLAUDE, UnifiedPluginKind.PLUGIN, out)
        }
        return out
    }

    private fun fetchAgyRegistries(): List<UnifiedPluginEntry> {
        val out = mutableListOf<UnifiedPluginEntry>()
        for ((repo, kindName) in MarketplaceInitializer.AGY_COMMUNITY_REPOS) {
            val kind = if (kindName == "skills") UnifiedPluginKind.SKILL else UnifiedPluginKind.PLUGIN
            val (raw, _) = fetchRawManifest(repo, listOf("marketplace.json", "plugins.json", "skills.json", "index.json")) ?: continue
            parseManifestArray(raw, repo, MarketplaceAgent.AGY, kind, out)
        }
        return out
    }

    private fun fetchDshIndex(): List<UnifiedPluginEntry> {
        val out = mutableListOf<UnifiedPluginEntry>()
        for (repo in MarketplaceInitializer.DSH_MARKETPLACES) {
            val (raw, _) = fetchRawManifest(repo, listOf("index.json", "plugins.json", "marketplace.json")) ?: continue
            val kind = if (repo.contains("mcp", ignoreCase = true)) UnifiedPluginKind.MCP else UnifiedPluginKind.PLUGIN
            parseManifestArray(raw, repo, MarketplaceAgent.DSH, kind, out)
        }
        return out
    }

    private fun parseManifestArray(
        raw: String,
        marketplace: String,
        agent: MarketplaceAgent,
        defaultKind: UnifiedPluginKind,
        dest: MutableList<UnifiedPluginEntry>
    ) {
        runCatching {
            val trimmed = raw.trim()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val obj = JSONObject(trimmed)
                    obj.optJSONArray("plugins")
                        ?: obj.optJSONArray("items")
                        ?: obj.optJSONArray("skills")
                        ?: obj.optJSONArray("servers")
                        ?: JSONArray().put(obj)
                }
                else -> JSONArray()
            }
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name").ifBlank { o.optString("id") }.trim()
                if (name.isBlank()) continue
                val author = o.optString("author").ifBlank { marketplace.substringBefore('/') }
                val desc = o.optString("description").trim()
                val version = o.optString("version", "latest").ifBlank { "latest" }
                val repo = o.optString("repository").ifBlank { o.optString("url") }.ifBlank { "https://github.com/$marketplace" }
                val spec = o.optString("install").ifBlank {
                    if (agent == MarketplaceAgent.CLAUDE && !marketplace.contains("/")) "$name@$marketplace"
                    else if (agent == MarketplaceAgent.CLAUDE) "$name@${marketplace.substringAfter('/')}"
                    else name
                }
                val id = "${agent.cliKey}:${marketplace.lowercase()}:${name.lowercase()}"
                dest.add(
                    UnifiedPluginEntry(
                        id = id,
                        name = name,
                        author = author,
                        version = version,
                        description = desc.ifBlank { "Plugin from $marketplace for ${agent.label}" },
                        agents = listOf(agent),
                        kind = if (desc.contains("mcp", ignoreCase = true) || name.contains("mcp", ignoreCase = true)) UnifiedPluginKind.MCP else defaultKind,
                        marketplace = marketplace,
                        repoUrl = repo,
                        installSpec = spec,
                        stars = o.optInt("stars", 0),
                        tags = listOf(agent.cliKey, marketplace)
                    )
                )
            }
        }
    }

    private fun fetchGitHubTopic(topic: String, agent: MarketplaceAgent): List<UnifiedPluginEntry> {
        val body = getUrl("https://api.github.com/search/repositories?q=topic:$topic&sort=stars&order=desc&per_page=30")
            ?: return emptyList()
        val out = mutableListOf<UnifiedPluginEntry>()
        runCatching {
            val items = JSONObject(body).optJSONArray("items") ?: return emptyList()
            for (i in 0 until items.length()) {
                val repo = items.optJSONObject(i) ?: continue
                val fullName = repo.optString("full_name")
                if (fullName.isBlank()) continue
                val name = repo.optString("name", fullName)
                val owner = repo.optJSONObject("owner")?.optString("login").orEmpty()
                val desc = repo.optString("description", "").take(200)
                val htmlUrl = repo.optString("html_url", "https://github.com/$fullName")
                val stars = repo.optInt("stargazers_count", 0)
                val kind = when {
                    topic.contains("skill") -> UnifiedPluginKind.SKILL
                    desc.contains("mcp", ignoreCase = true) || name.contains("mcp", ignoreCase = true) -> UnifiedPluginKind.MCP
                    else -> UnifiedPluginKind.PLUGIN
                }
                out.add(
                    UnifiedPluginEntry(
                        id = "${agent.cliKey}:gh:${fullName.lowercase()}",
                        name = name,
                        author = owner,
                        version = "main",
                        description = desc.ifBlank { "GitHub repository tagged #$topic" },
                        agents = listOf(agent),
                        kind = kind,
                        marketplace = "github:$topic",
                        repoUrl = htmlUrl,
                        installSpec = fullName,
                        stars = stars,
                        tags = listOf(topic, agent.cliKey)
                    )
                )
            }
        }
        return out
    }

    /** Lightweight baseline entries so the hub renders curated marketplaces & MCPs immediately even offline. */
    private fun curatedBaseline(): List<UnifiedPluginEntry> = listOf(
        // Codex Official & Community Marketplaces + Core MCPs
        UnifiedPluginEntry("codex:mcp:openaiDeveloperDocs", "openaiDeveloperDocs MCP", "OpenAI", "mcp", "Official OpenAI Developer Documentation MCP server pre-configured in ~/.codex/config.toml.", listOf(MarketplaceAgent.CODEX), UnifiedPluginKind.MCP, "openai/plugins", "https://developers.openai.com/mcp", "openaiDeveloperDocs", 5400, listOf("mcp", "docs", "codex"), "https://developers.openai.com/mcp", isMcpUrl = true),
        UnifiedPluginEntry("codex:mcp:github", "GitHub Copilot MCP", "GitHub", "mcp", "Official GitHub MCP server for PRs, issues, code search, and actions.", listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE), UnifiedPluginKind.MCP, "openai/plugins", "https://api.githubcopilot.com/mcp/", "github", 8900, listOf("mcp", "github", "git"), "https://api.githubcopilot.com/mcp/", isMcpUrl = true),
        UnifiedPluginEntry("codex:mcp:context7", "Context7 Upstash MCP", "Upstash", "latest", "Up-to-date library documentation & API snippets injected directly into prompts.", listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.AGY), UnifiedPluginKind.MCP, "openai/community-plugins", "https://github.com/upstash/context7", "context7", 12400, listOf("mcp", "context7", "docs"), "npx -y @upstash/context7-mcp", isMcpUrl = false),
        UnifiedPluginEntry("codex:mcp:playwright", "Playwright Browser MCP", "Microsoft", "latest", "Headless Chromium browser automation & UI inspection MCP server.", listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.AGY), UnifiedPluginKind.MCP, "openai/plugins", "https://github.com/microsoft/playwright-mcp", "playwright", 11200, listOf("mcp", "browser", "testing"), "npx -y @playwright/mcp@latest", isMcpUrl = false),
        UnifiedPluginEntry("codex:market:openai/plugins", "OpenAI Official Codex Plugins", "OpenAI", "official", "Official curated plugin marketplace for OpenAI Codex CLI.", listOf(MarketplaceAgent.CODEX), UnifiedPluginKind.PLUGIN, "openai/plugins", "https://github.com/openai/plugins", "openai/plugins", 9500, listOf("codex-marketplace", "official")),
        UnifiedPluginEntry("codex:market:openai/community-plugins", "OpenAI Community Codex Plugins", "OpenAI Community", "community", "Community-contributed extensions, workflows & formatters for Codex CLI.", listOf(MarketplaceAgent.CODEX), UnifiedPluginKind.PLUGIN, "openai/community-plugins", "https://github.com/openai/community-plugins", "openai/community-plugins", 4200, listOf("codex-plugin", "community")),
        UnifiedPluginEntry("codex:market:xiaolai/codex-marketplace", "Xiaolai Codex Marketplace", "xiaolai", "main", "Expanded developer toolkit and multi-language plugins for Codex.", listOf(MarketplaceAgent.CODEX), UnifiedPluginKind.PLUGIN, "xiaolai/codex-marketplace", "https://github.com/xiaolai/codex-marketplace", "xiaolai/codex-marketplace", 2100, listOf("codex-marketplace")),

        // Claude Code Official & Community Marketplaces
        UnifiedPluginEntry("claude:market:anthropics/claude-plugins-official", "Anthropic Official Plugins", "Anthropic", "official", "Official directory of verified Claude Code plugins, skills & workflows.", listOf(MarketplaceAgent.CLAUDE), UnifiedPluginKind.PLUGIN, "anthropics/claude-plugins-official", "https://github.com/anthropics/claude-plugins-official", "anthropics/claude-plugins-official", 14800, listOf("claude-code-plugins", "official")),
        UnifiedPluginEntry("claude:market:ananddtyagi/cc-marketplace", "CC Marketplace", "ananddtyagi", "main", "Popular community plugin catalog for Claude Code hooks, subagents & commands.", listOf(MarketplaceAgent.CLAUDE), UnifiedPluginKind.PLUGIN, "ananddtyagi/cc-marketplace", "https://github.com/ananddtyagi/cc-marketplace", "ananddtyagi/cc-marketplace", 3600, listOf("claude-code-marketplace")),
        UnifiedPluginEntry("claude:market:jeremylongshore/tons-of-skills-marketplace", "Tons of Skills Marketplace", "jeremylongshore", "main", "Hundreds of curated Claude Code SKILL.md bundles for backend, frontend, mobile & DevOps.", listOf(MarketplaceAgent.CLAUDE), UnifiedPluginKind.SKILL, "jeremylongshore/tons-of-skills-marketplace", "https://github.com/jeremylongshore/tons-of-skills-marketplace", "jeremylongshore/tons-of-skills-marketplace", 4100, listOf("claude-code-plugins", "skills")),
        UnifiedPluginEntry("claude:market:lufox-digital/claude-code-marketplace", "Lufox Claude Code Marketplace", "lufox-digital", "main", "Production plugins & automation recipes for Claude Code.", listOf(MarketplaceAgent.CLAUDE), UnifiedPluginKind.PLUGIN, "lufox-digital/claude-code-marketplace", "https://github.com/lufox-digital/claude-code-marketplace", "lufox-digital/claude-code-marketplace", 1850, listOf("claude-code-marketplace")),

        // Google Antigravity CLI Official, Partner & Skill Bundles
        UnifiedPluginEntry("agy:market:@antigravity-plugins-official", "Antigravity Official Plugins", "Google", "official", "First-party Antigravity (agy) extensions, Android & cloud workflows.", listOf(MarketplaceAgent.AGY), UnifiedPluginKind.PLUGIN, "@antigravity-plugins-official", "https://antigravity.google", "@antigravity-plugins-official", 9800, listOf("antigravity-plugin", "official")),
        UnifiedPluginEntry("agy:market:@antigravity-plugins-partners", "Antigravity Partner Catalog", "Partners", "partner", "Verified partner plugins & database/cloud MCP integrations for agy.", listOf(MarketplaceAgent.AGY), UnifiedPluginKind.PLUGIN, "@antigravity-plugins-partners", "https://antigravity.google", "@antigravity-plugins-partners", 5100, listOf("antigravity-plugin", "partners")),
        UnifiedPluginEntry("agy:skill:rmyndharis/antigravity-skills", "Antigravity Skills Collection", "rmyndharis", "main", "Curated SKILL.md packs pre-linked into ~/.gemini/config/skills/.", listOf(MarketplaceAgent.AGY), UnifiedPluginKind.SKILL, "rmyndharis/antigravity-skills", "https://github.com/rmyndharis/antigravity-skills", "rmyndharis/antigravity-skills", 2900, listOf("antigravity-skills")),
        UnifiedPluginEntry("agy:skill:sickn33/agentic-awesome-skills", "Agentic Awesome Skills (4,000+)", "sickn33", "main", "4,000+ cross-agent coding, DevOps, security & framework SKILL.md bundles.", listOf(MarketplaceAgent.AGY, MarketplaceAgent.CLAUDE, MarketplaceAgent.CODEX), UnifiedPluginKind.SKILL, "sickn33/agentic-awesome-skills", "https://github.com/sickn33/agentic-awesome-skills", "sickn33/agentic-awesome-skills", 7400, listOf("antigravity-skills", "skills")),
        UnifiedPluginEntry("agy:plugin:smartworldarafath/Google_Antigravity_Plugins", "Google Antigravity Plugins", "smartworldarafath", "main", "Community Antigravity plugins ready to clone into ~/.gemini/config/plugins/.", listOf(MarketplaceAgent.AGY), UnifiedPluginKind.PLUGIN, "smartworldarafath/Google_Antigravity_Plugins", "https://github.com/smartworldarafath/Google_Antigravity_Plugins", "smartworldarafath/Google_Antigravity_Plugins", 1600, listOf("antigravity-plugin")),

        // DeepSeek Harness Market & MCP Catalog
        UnifiedPluginEntry("dsh:market:dsh-market/dsh-market", "DSH Market (4,000+ Plugins)", "DSH Community", "web", "Core DeepSeek Harness plugin ecosystem via dsh plugin --profile web add dshmarket.", listOf(MarketplaceAgent.DSH), UnifiedPluginKind.PLUGIN, "dsh-market/dsh-market", "https://github.com/dsh-market/dsh-market", "dshmarket", 6200, listOf("deepseek-harness-plugins", "dshmarket")),
        UnifiedPluginEntry("dsh:mcp:LKMeng2001/dsh-mcp-market", "DSH MCP Market", "LKMeng2001", "main", "One-click MCP server presets registered cleanly into cordis.patch.yml.", listOf(MarketplaceAgent.DSH), UnifiedPluginKind.MCP, "LKMeng2001/dsh-mcp-market", "https://github.com/LKMeng2001/dsh-mcp-market", "dsh-mcp-market", 2400, listOf("deepseek-harness-plugins", "mcp")),
        UnifiedPluginEntry("dsh:index:polang233/dsh-plugin-index", "DSH Plugin Index", "polang233", "main", "Community searchable directory of DeepSeek Harness npm & git plugins.", listOf(MarketplaceAgent.DSH), UnifiedPluginKind.PLUGIN, "polang233/dsh-plugin-index", "https://github.com/polang233/dsh-plugin-index", "polang233/dsh-plugin-index", 1400, listOf("deepseek-harness-plugins"))
    )
}
