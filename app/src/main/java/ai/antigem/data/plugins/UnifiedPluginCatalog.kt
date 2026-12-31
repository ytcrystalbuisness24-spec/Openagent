package ai.antigem.data.plugins

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Dynamic multi-source plugin, SKILL.md, workflow & MCP catalog repository backed by SQLite FTS4.
 * Aggregates 568+ Claude Code stats plugins, Official Anthropic & OpenAI Codex catalogs, SkillsMP / GitHub SKILL.md
 * repositories, Official MCP Registry, Smithery MCP Catalog, Awesome MCP Servers, Antigravity, OpenCode,
 * DeepSeek Harness, and external cross-architecture (arm64 + x86_64) CLI tools with 24h auto-sync.
 */
object UnifiedPluginCatalog {

    private const val TAG = "PluginCatalogRepo"
    private const val PREF_NAME = "openagent_plugin_catalog_prefs"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"
    private const val CACHE_TTL_MS = 24 * 60 * 60 * 1000L

    private const val URL_CLAUDE_STATS = "https://raw.githubusercontent.com/prime-radiant-inc/claude-plugin-stats/main/plugin-details.json"
    private const val URL_ANTHROPIC_OFFICIAL = "https://raw.githubusercontent.com/anthropics/claude-plugins-official/main/.claude-plugin/marketplace.json"
    private const val URL_AITMPL_COMMUNITY = "https://www.aitmpl.com/marketplace.json"
    private const val URL_OPENAI_CURATED_SKILLS = "https://api.github.com/repos/openai/skills/contents/skills/.curated"
    private const val URL_MCP_REGISTRY = "https://registry.modelcontextprotocol.io/v0/servers?limit=100"
    private const val URL_SMITHERY_REGISTRY = "https://registry.smithery.ai/servers?pageSize=100"
    private const val URL_AWESOME_MCP_README = "https://raw.githubusercontent.com/punkpeye/awesome-mcp-servers/main/README.md"
    private const val URL_SKILLSMP_API = "https://skillsmp.com/api/skills?limit=100"

    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val githubTopics = listOf(
        "codex-plugin" to listOf(MarketplaceAgent.CODEX),
        "codex-marketplace" to listOf(MarketplaceAgent.CODEX),
        "claude-code-plugins" to listOf(MarketplaceAgent.CLAUDE),
        "claude-code-marketplace" to listOf(MarketplaceAgent.CLAUDE),
        "antigravity-plugin" to listOf(MarketplaceAgent.AGY),
        "antigravity-skills" to listOf(MarketplaceAgent.AGY, MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE),
        "opencode-plugin" to listOf(MarketplaceAgent.OPENCODE),
        "deepseek-harness-plugins" to listOf(MarketplaceAgent.DSH)
    )

    fun lastSyncedAtMs(context: Context): Long =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getLong(KEY_LAST_SYNC_MS, 0L)

    fun seedOfflineIfEmpty(context: Context): Int {
        val db = PluginCatalogDatabase.get(context)
        val count = db.countTotal()
        if (count == 0) {
            val base = deduplicateAndSort(curatedBaseline())
            db.replaceCatalog(base)
            return base.size
        }
        return count
    }

    suspend fun queryPage(
        context: Context,
        search: String = "",
        agent: MarketplaceAgent? = null,
        kind: UnifiedPluginKind? = null,
        officialOnly: Boolean = false,
        mostInstalledOnly: Boolean = false,
        x86Only: Boolean = false,
        installedIds: Set<String> = emptySet(),
        installedOnly: Boolean = false,
        limit: Int = 50,
        offset: Int = 0
    ): PluginPageResult = withContext(Dispatchers.IO) {
        seedOfflineIfEmpty(context)
        PluginCatalogDatabase.get(context).queryPage(
            search = search,
            agent = agent,
            kind = kind,
            officialOnly = officialOnly,
            mostInstalledOnly = mostInstalledOnly,
            x86Only = x86Only,
            installedIds = installedIds,
            installedOnly = installedOnly,
            limit = limit,
            offset = offset
        )
    }

    suspend fun syncIfNeeded(context: Context, forceRefresh: Boolean = false): Int = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val db = PluginCatalogDatabase.get(app)
        seedOfflineIfEmpty(app)

        val lastSync = lastSyncedAtMs(app)
        if (!forceRefresh && lastSync > 0L &&
            System.currentTimeMillis() - lastSync < CACHE_TTL_MS &&
            db.countTotal() > curatedBaseline().size
        ) {
            return@withContext db.countTotal()
        }

        val aggregated = mutableListOf<UnifiedPluginEntry>()
        aggregated.addAll(curatedBaseline())
        val fetched = runCatching { fetchAllLiveSources() }.getOrDefault(emptyList())
        aggregated.addAll(fetched)

        val merged = deduplicateAndSort(aggregated)
        if (merged.isNotEmpty()) {
            db.replaceCatalog(merged)
            app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                .apply()
        }
        db.countTotal()
    }

    /** Backwards-compatible snapshot loader returning initial page. */
    suspend fun loadCatalog(context: Context, forceRefresh: Boolean = false): List<UnifiedPluginEntry> {
        syncIfNeeded(context, forceRefresh = forceRefresh)
        return queryPage(context, limit = 100, offset = 0).items
    }

    private suspend fun fetchAllLiveSources(): List<UnifiedPluginEntry> = coroutineScope {
        val claudeStatsJob = async { fetchClaudePluginStats() }
        val anthropicOfficialJob = async { fetchAnthropicOfficialMarketplace() }
        val aitmplJob = async { fetchAitmplMarketplace() }
        val codexCuratedJob = async { fetchOpenAiCuratedSkills() }
        val mcpRegistryJob = async { fetchOfficialMcpRegistry() }
        val smitheryJob = async { fetchSmitheryMcpRegistry() }
        val awesomeMcpJob = async { fetchAwesomeMcpServers() }
        val skillsMpJob = async { fetchSkillsMpAndGitHubSkills() }
        val codexMarketsJob = async { fetchCodexManifests() }
        val claudeMarketsJob = async { fetchClaudeExtraManifests() }
        val agyMarketsJob = async { fetchAgyRegistries() }
        val dshMarketsJob = async { fetchDshIndex() }
        val topicJobs = githubTopics.map { (topic, agents) ->
            async { fetchGitHubTopic(topic, agents) }
        }

        buildList {
            addAll(claudeStatsJob.await())
            addAll(anthropicOfficialJob.await())
            addAll(aitmplJob.await())
            addAll(codexCuratedJob.await())
            addAll(mcpRegistryJob.await())
            addAll(smitheryJob.await())
            addAll(awesomeMcpJob.await())
            addAll(skillsMpJob.await())
            addAll(codexMarketsJob.await())
            addAll(claudeMarketsJob.await())
            addAll(agyMarketsJob.await())
            addAll(dshMarketsJob.await())
            addAll(topicJobs.awaitAll().flatten())
        }
    }

    internal fun deduplicateAndSort(raw: List<UnifiedPluginEntry>): List<UnifiedPluginEntry> {
        val map = linkedMapOf<String, UnifiedPluginEntry>()
        for (item in raw) {
            val slug = PluginCatalogDatabase.normalizeSlug(item.name.ifBlank { item.id })
            // Key by slug so official metadata + primary stats merge cleanly across sources
            val existing = map[slug]
            if (existing == null) {
                map[slug] = item
            } else {
                val mergedAgents = (existing.agents + item.agents).distinct()
                val mergedTags = (existing.tags + item.tags).distinct()
                val useNewAsPrimary = item.isOfficial && !existing.isOfficial
                val base = if (useNewAsPrimary) item else existing
                map[slug] = base.copy(
                    agents = mergedAgents,
                    tags = mergedTags,
                    isOfficial = existing.isOfficial || item.isOfficial,
                    installCount = maxOf(existing.installCount, item.installCount),
                    stars = maxOf(existing.stars, item.stars),
                    description = base.description.ifBlank { if (useNewAsPrimary) existing.description else item.description },
                    category = base.category.ifBlank { if (useNewAsPrimary) existing.category else item.category },
                    repoUrl = base.repoUrl.ifBlank { if (useNewAsPrimary) existing.repoUrl else item.repoUrl },
                    installCommand = base.installCommand.ifBlank { if (useNewAsPrimary) existing.installCommand else item.installCommand }
                )
            }
        }
        return map.values.sortedWith(
            compareByDescending<UnifiedPluginEntry> { it.isOfficial }
                .thenByDescending { it.installCount }
                .thenByDescending { it.stars }
                .thenBy { it.name.lowercase() }
        )
    }

    private fun getUrl(url: String, accept: String = "application/json"): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Openagent-PluginHub/1.2.0")
            .header("Accept", accept)
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }.onFailure {
        Log.d(TAG, "Fetch skipped ($url): ${it.message}")
    }.getOrNull()

    private fun fetchClaudePluginStats(): List<UnifiedPluginEntry> {
        val raw = getUrl(URL_CLAUDE_STATS) ?: return emptyList()
        val out = mutableListOf<UnifiedPluginEntry>()
        runCatching {
            val trimmed = raw.trim()
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val o = JSONObject(trimmed)
                    o.optJSONArray("plugins") ?: o.optJSONArray("items") ?: JSONArray().apply {
                        val keys = o.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val child = o.optJSONObject(k) ?: continue
                            if (!child.has("name")) child.put("name", k)
                            put(child)
                        }
                    }
                }
                else -> JSONArray()
            }
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val name = p.optString("name").ifBlank { p.optString("plugin") }.trim()
                if (name.isBlank()) continue
                val desc = p.optString("description").trim()
                val category = p.optString("category", "Plugin").trim()
                val marketplace = p.optString("marketplace").ifBlank { p.optString("source") }.ifBlank { "claude-plugin-stats" }
                val installs = p.optLong("installs", p.optLong("installCount", p.optLong("downloads", 0L)))
                val stars = p.optInt("stars", 0)
                val repo = p.optString("repository").ifBlank { p.optString("repoUrl") }.ifBlank { p.optString("url") }
                val author = p.optString("author").ifBlank { marketplace.substringBefore('/') }
                val isOfficial = p.optBoolean("official", marketplace.contains("anthropics", ignoreCase = true))
                val kind = when {
                    category.contains("mcp", ignoreCase = true) || name.contains("mcp", ignoreCase = true) -> UnifiedPluginKind.MCP
                    category.contains("workflow", ignoreCase = true) -> UnifiedPluginKind.WORKFLOW
                    category.contains("skill", ignoreCase = true) -> UnifiedPluginKind.SKILL
                    else -> UnifiedPluginKind.PLUGIN
                }
                out += UnifiedPluginEntry(
                    id = "claude:stats:${name.lowercase()}",
                    name = name,
                    author = author,
                    version = p.optString("version", "latest").ifBlank { "latest" },
                    description = desc.ifBlank { "Claude Code plugin from $marketplace" },
                    category = category,
                    agents = if (kind == UnifiedPluginKind.SKILL || kind == UnifiedPluginKind.MCP) {
                        listOf(MarketplaceAgent.CLAUDE, MarketplaceAgent.CODEX)
                    } else {
                        listOf(MarketplaceAgent.CLAUDE)
                    },
                    kind = kind,
                    marketplace = marketplace,
                    repoUrl = repo,
                    installSpec = if (marketplace.contains("/")) "$name@${marketplace.substringAfter('/')}" else name,
                    installCommand = "/plugin install $name",
                    installCount = installs,
                    stars = stars,
                    isOfficial = isOfficial,
                    tags = listOf("claude", category.lowercase(), marketplace)
                )
            }
        }
        return out
    }

    private fun fetchAnthropicOfficialMarketplace(): List<UnifiedPluginEntry> {
        val raw = getUrl(URL_ANTHROPIC_OFFICIAL) ?: return emptyList()
        val out = mutableListOf<UnifiedPluginEntry>()
        parseManifestArray(raw, "anthropics/claude-plugins-official", listOf(MarketplaceAgent.CLAUDE), UnifiedPluginKind.PLUGIN, isOfficial = true, out)
        return out
    }

    private fun fetchAitmplMarketplace(): List<UnifiedPluginEntry> {
        val raw = getUrl(URL_AITMPL_COMMUNITY) ?: return emptyList()
        val out = mutableListOf<UnifiedPluginEntry>()
        parseManifestArray(raw, "aitmpl.com", listOf(MarketplaceAgent.CLAUDE, MarketplaceAgent.CODEX), UnifiedPluginKind.PLUGIN, isOfficial = false, out)
        return out
    }

    private fun fetchOpenAiCuratedSkills(): List<UnifiedPluginEntry> {
        val raw = getUrl(URL_OPENAI_CURATED_SKILLS) ?: return emptyList()
        val out = mutableListOf<UnifiedPluginEntry>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("type") != "dir") continue
                val name = o.optString("name").trim()
                if (name.isBlank()) continue
                val htmlUrl = o.optString("html_url", "https://github.com/openai/skills/tree/main/skills/.curated/$name")
                out += UnifiedPluginEntry(
                    id = "codex:official-skill:${name.lowercase()}",
                    name = name,
                    author = "OpenAI",
                    version = "official",
                    description = "Official curated OpenAI Codex SKILL.md bundle (`$name`). Compatible with Codex CLI & Claude Code.",
                    category = "Official Codex Skill",
                    agents = listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE),
                    kind = UnifiedPluginKind.SKILL,
                    marketplace = "openai/skills",
                    repoUrl = htmlUrl,
                    installSpec = "openai/skills/skills/.curated/$name",
                    installCommand = "\$skill-installer https://github.com/openai/skills/tree/main/skills/.curated/$name",
                    stars = 8000,
                    isOfficial = true,
                    tags = listOf("codex", "skill.md", "official", "openai")
                )
            }
        }
        return out
    }

    private fun fetchOfficialMcpRegistry(): List<UnifiedPluginEntry> {
        val out = mutableListOf<UnifiedPluginEntry>()
        var cursor: String? = null
        repeat(6) {
            val url = if (cursor.isNullOrBlank()) URL_MCP_REGISTRY else "$URL_MCP_REGISTRY&cursor=$cursor"
            val raw = getUrl(url) ?: return@repeat
            val stop = runCatching {
                val root = JSONObject(raw)
                val servers = root.optJSONArray("servers") ?: return@runCatching true
                for (i in 0 until servers.length()) {
                    val wrap = servers.optJSONObject(i) ?: continue
                    val srv = wrap.optJSONObject("server") ?: wrap
                    val name = srv.optString("name").trim()
                    if (name.isBlank()) continue
                    val shortName = name.substringAfterLast('/')
                    val desc = srv.optString("description").trim()
                    val repo = srv.optJSONObject("repository")?.optString("url").orEmpty()
                    val remotes = srv.optJSONArray("remotes")
                    val remoteUrl = remotes?.optJSONObject(0)?.optString("url").orEmpty()
                    val pkgName = srv.optJSONArray("packages")?.optJSONObject(0)?.optString("identifier").orEmpty()
                    val cmd = when {
                        remoteUrl.isNotBlank() -> remoteUrl
                        pkgName.isNotBlank() -> "npx -y $pkgName"
                        else -> "npx -y $name"
                    }
                    out += UnifiedPluginEntry(
                        id = "mcp:official:${name.lowercase()}",
                        name = shortName,
                        author = name.substringBefore('/', "MCP Registry"),
                        version = srv.optString("version", "1.0").ifBlank { "1.0" },
                        description = desc.ifBlank { "Official Model Context Protocol server ($name)" },
                        category = "MCP Server",
                        agents = listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.AGY, MarketplaceAgent.OPENCODE, MarketplaceAgent.DSH),
                        kind = UnifiedPluginKind.MCP,
                        marketplace = "registry.modelcontextprotocol.io",
                        repoUrl = repo.ifBlank { "https://registry.modelcontextprotocol.io" },
                        installSpec = shortName.replace(Regex("[^A-Za-z0-9_-]"), "_"),
                        installCommand = "codex mcp add ${shortName.replace(Regex("[^A-Za-z0-9_-]"), "_")} -- $cmd",
                        isOfficial = true,
                        tags = listOf("mcp", "official", "codex", "claude", "x86_64"),
                        mcpCommandOrUrl = cmd,
                        isMcpUrl = remoteUrl.isNotBlank()
                    )
                }
                val meta = root.optJSONObject("metadata")
                cursor = meta?.optString("nextCursor")?.takeIf { it.isNotBlank() }
                cursor == null
            }.getOrDefault(true)
            if (stop) return@repeat
        }
        return out
    }

    private fun fetchSmitheryMcpRegistry(): List<UnifiedPluginEntry> {
        val out = mutableListOf<UnifiedPluginEntry>()
        for (page in 1..4) {
            val raw = getUrl("$URL_SMITHERY_REGISTRY&page=$page") ?: break
            val added = runCatching {
                val arr = JSONObject(raw).optJSONArray("servers") ?: return@runCatching 0
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val qname = s.optString("qualifiedName").ifBlank { s.optString("name") }.trim()
                    if (qname.isBlank()) continue
                    val displayName = s.optString("displayName").ifBlank { qname }
                    val desc = s.optString("description").trim()
                    val uses = s.optLong("useCount", 0L)
                    val verified = s.optBoolean("verified", false)
                    val slug = qname.substringAfterLast('/').replace(Regex("[^A-Za-z0-9_-]"), "_")
                    val cmd = "npx -y @smithery/cli@latest run $qname"
                    out += UnifiedPluginEntry(
                        id = "mcp:smithery:${qname.lowercase()}",
                        name = displayName,
                        author = qname.substringBefore('/', "Smithery"),
                        version = "smithery",
                        description = desc.ifBlank { "Smithery MCP server ($qname)" },
                        category = "MCP Server",
                        agents = listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.AGY, MarketplaceAgent.OPENCODE, MarketplaceAgent.DSH),
                        kind = UnifiedPluginKind.MCP,
                        marketplace = "smithery.ai",
                        repoUrl = s.optString("homepage", "https://smithery.ai/server/$qname"),
                        installSpec = slug,
                        installCommand = "codex mcp add $slug -- $cmd",
                        installCount = uses,
                        isOfficial = verified,
                        tags = listOf("mcp", "smithery", "codex", "claude", "x86_64"),
                        mcpCommandOrUrl = cmd,
                        isMcpUrl = false
                    )
                }
                arr.length()
            }.getOrDefault(0)
            if (added < 20) break
        }
        return out
    }

    private fun fetchAwesomeMcpServers(): List<UnifiedPluginEntry> {
        val raw = getUrl(URL_AWESOME_MCP_README, accept = "text/plain") ?: return emptyList()
        val out = mutableListOf<UnifiedPluginEntry>()
        val lineRe = Regex("""^\s*[-*]\s+\[([^\]]+)\]\((https?://[^\s)]+)\)\s*(?:[-–:]\s*(.+))?$""")
        for (line in raw.lineSequence()) {
            val m = lineRe.find(line) ?: continue
            val name = m.groupValues[1].trim()
            val url = m.groupValues[2].trim()
            val desc = m.groupValues[3].trim()
            if (name.length > 64 || url.contains('#')) continue
            if (!url.contains("github.com") && !url.contains("npmjs.com")) continue
            val slug = PluginCatalogDatabase.normalizeSlug(name)
            out += UnifiedPluginEntry(
                id = "mcp:awesome:$slug",
                name = name,
                author = url.substringAfter("github.com/").substringBefore('/', "community"),
                version = "community",
                description = desc.ifBlank { "Community MCP server from awesome-mcp-servers" },
                category = "MCP Server",
                agents = listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.AGY, MarketplaceAgent.OPENCODE),
                kind = UnifiedPluginKind.MCP,
                marketplace = "punkpeye/awesome-mcp-servers",
                repoUrl = url,
                installSpec = slug.replace("-", "_"),
                installCommand = "npx -y $slug",
                stars = 350,
                tags = listOf("mcp", "awesome-mcp-servers", "codex", "claude"),
                mcpCommandOrUrl = "npx -y $slug",
                isMcpUrl = false
            )
            if (out.size >= 1500) break
        }
        return out
    }

    private fun fetchSkillsMpAndGitHubSkills(): List<UnifiedPluginEntry> {
        val out = mutableListOf<UnifiedPluginEntry>()
        getUrl(URL_SKILLSMP_API)?.let { body ->
            parseManifestArray(
                body, "skillsmp.com",
                listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.OPENCODE),
                UnifiedPluginKind.SKILL,
                isOfficial = false,
                out
            )
        }
        for (page in 1..3) {
            val body = getUrl("https://api.github.com/search/repositories?q=topic:agent-skills+OR+filename:SKILL.md&sort=stars&order=desc&per_page=100&page=$page")
                ?: break
            val count = runCatching {
                val items = JSONObject(body).optJSONArray("items") ?: return@runCatching 0
                for (i in 0 until items.length()) {
                    val repo = items.optJSONObject(i) ?: continue
                    val fullName = repo.optString("full_name")
                    if (fullName.isBlank()) continue
                    out += UnifiedPluginEntry(
                        id = "skill:gh:${fullName.lowercase()}",
                        name = repo.optString("name", fullName),
                        author = repo.optJSONObject("owner")?.optString("login").orEmpty(),
                        version = "SKILL.md",
                        description = repo.optString("description", "").ifBlank { "Community SKILL.md pack compatible with Codex CLI & Claude Code" },
                        category = "Agent Skill",
                        agents = listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.AGY, MarketplaceAgent.OPENCODE),
                        kind = UnifiedPluginKind.SKILL,
                        marketplace = "skillsmp:github",
                        repoUrl = repo.optString("html_url", "https://github.com/$fullName"),
                        installSpec = fullName,
                        installCommand = "\$skill-installer https://github.com/$fullName",
                        stars = repo.optInt("stargazers_count", 0),
                        tags = listOf("skill.md", "codex", "claude", "agent-skills")
                    )
                }
                items.length()
            }.getOrDefault(0)
            if (count < 50) break
        }
        return out
    }

    private fun fetchRawManifest(repo: String, paths: List<String>): String? {
        for (branch in listOf("main", "master")) {
            for (path in paths) {
                val raw = getUrl("https://raw.githubusercontent.com/$repo/$branch/$path")
                if (!raw.isNullOrBlank()) return raw
            }
        }
        return null
    }

    private fun fetchCodexManifests(): List<UnifiedPluginEntry> {
        val out = mutableListOf<UnifiedPluginEntry>()
        for (repo in MarketplaceInitializer.CODEX_MARKETPLACES) {
            val raw = fetchRawManifest(repo, listOf(".agents/plugins/marketplace.json", "marketplace.json")) ?: continue
            parseManifestArray(raw, repo, listOf(MarketplaceAgent.CODEX), UnifiedPluginKind.PLUGIN, repo.startsWith("openai/"), out)
        }
        return out
    }

    private fun fetchClaudeExtraManifests(): List<UnifiedPluginEntry> {
        val out = mutableListOf<UnifiedPluginEntry>()
        for (repo in MarketplaceInitializer.CLAUDE_MARKETPLACES) {
            if (repo == "anthropics/claude-plugins-official") continue
            val raw = fetchRawManifest(repo, listOf(".claude-plugin/marketplace.json", ".claude-plugin/plugin.json", "marketplace.json")) ?: continue
            parseManifestArray(raw, repo, listOf(MarketplaceAgent.CLAUDE), UnifiedPluginKind.PLUGIN, false, out)
        }
        return out
    }

    private fun fetchAgyRegistries(): List<UnifiedPluginEntry> {
        val out = mutableListOf<UnifiedPluginEntry>()
        for ((repo, kindName) in MarketplaceInitializer.AGY_COMMUNITY_REPOS) {
            val kind = if (kindName == "skills") UnifiedPluginKind.SKILL else UnifiedPluginKind.PLUGIN
            val raw = fetchRawManifest(repo, listOf("marketplace.json", "plugins.json", "skills.json", "index.json")) ?: continue
            parseManifestArray(raw, repo, listOf(MarketplaceAgent.AGY, MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE), kind, false, out)
        }
        return out
    }

    private fun fetchDshIndex(): List<UnifiedPluginEntry> {
        val out = mutableListOf<UnifiedPluginEntry>()
        for (repo in MarketplaceInitializer.DSH_MARKETPLACES) {
            val raw = fetchRawManifest(repo, listOf("index.json", "plugins.json", "marketplace.json")) ?: continue
            val kind = if (repo.contains("mcp", ignoreCase = true)) UnifiedPluginKind.MCP else UnifiedPluginKind.PLUGIN
            parseManifestArray(raw, repo, listOf(MarketplaceAgent.DSH), kind, false, out)
        }
        return out
    }

    private fun parseManifestArray(
        raw: String,
        marketplace: String,
        agents: List<MarketplaceAgent>,
        defaultKind: UnifiedPluginKind,
        isOfficial: Boolean,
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
                val category = o.optString("category", defaultKind.label).trim()
                val version = o.optString("version", "latest").ifBlank { "latest" }
                val repo = o.optString("repository").ifBlank { o.optString("repoUrl") }.ifBlank { o.optString("url") }.ifBlank { "https://github.com/$marketplace" }
                val kind = when {
                    desc.contains("mcp", ignoreCase = true) || name.contains("mcp", ignoreCase = true) -> UnifiedPluginKind.MCP
                    category.contains("workflow", ignoreCase = true) || name.contains("workflow", ignoreCase = true) -> UnifiedPluginKind.WORKFLOW
                    else -> defaultKind
                }
                val primary = agents.first()
                val spec = o.optString("install").ifBlank {
                    if (primary == MarketplaceAgent.CLAUDE && marketplace.contains("/")) "$name@${marketplace.substringAfter('/')}" else name
                }
                val finalAgents = if (kind == UnifiedPluginKind.SKILL || kind == UnifiedPluginKind.MCP) {
                    (agents + MarketplaceAgent.CODEX + MarketplaceAgent.CLAUDE).distinct()
                } else agents
                dest.add(
                    UnifiedPluginEntry(
                        id = "${primary.cliKey}:${marketplace.lowercase()}:${name.lowercase()}",
                        name = name,
                        author = author,
                        version = version,
                        description = desc.ifBlank { "Plugin from $marketplace for ${primary.label}" },
                        category = category,
                        agents = finalAgents,
                        kind = kind,
                        marketplace = marketplace,
                        repoUrl = repo,
                        installSpec = spec,
                        installCommand = if (primary == MarketplaceAgent.CLAUDE) "/plugin install $name" else "",
                        installCount = o.optLong("installs", o.optLong("installCount", 0L)),
                        stars = o.optInt("stars", 0),
                        isOfficial = isOfficial || o.optBoolean("official", false),
                        tags = listOf(primary.cliKey, marketplace, category.lowercase())
                    )
                )
            }
        }
    }

    private fun fetchGitHubTopic(topic: String, agents: List<MarketplaceAgent>): List<UnifiedPluginEntry> {
        val body = getUrl("https://api.github.com/search/repositories?q=topic:$topic&sort=stars&order=desc&per_page=40")
            ?: return emptyList()
        val out = mutableListOf<UnifiedPluginEntry>()
        val primary = agents.first()
        runCatching {
            val items = JSONObject(body).optJSONArray("items") ?: return emptyList()
            for (i in 0 until items.length()) {
                val repo = items.optJSONObject(i) ?: continue
                val fullName = repo.optString("full_name")
                if (fullName.isBlank()) continue
                val name = repo.optString("name", fullName)
                val owner = repo.optJSONObject("owner")?.optString("login").orEmpty()
                val desc = repo.optString("description", "").take(220)
                val htmlUrl = repo.optString("html_url", "https://github.com/$fullName")
                val stars = repo.optInt("stargazers_count", 0)
                val kind = when {
                    topic.contains("skill") -> UnifiedPluginKind.SKILL
                    desc.contains("mcp", ignoreCase = true) || name.contains("mcp", ignoreCase = true) -> UnifiedPluginKind.MCP
                    desc.contains("workflow", ignoreCase = true) -> UnifiedPluginKind.WORKFLOW
                    else -> UnifiedPluginKind.PLUGIN
                }
                out.add(
                    UnifiedPluginEntry(
                        id = "${primary.cliKey}:gh:${fullName.lowercase()}",
                        name = name,
                        author = owner,
                        version = "main",
                        description = desc.ifBlank { "GitHub repository tagged #$topic" },
                        category = kind.label,
                        agents = agents,
                        kind = kind,
                        marketplace = "github:$topic",
                        repoUrl = htmlUrl,
                        installSpec = fullName,
                        stars = stars,
                        isOfficial = false,
                        tags = listOf(topic) + agents.map { it.cliKey }
                    )
                )
            }
        }
        return out
    }

    /** Offline baseline covering all 5 CLIs separately plus external arm64/x86_64 tools & core MCPs. */
    private fun curatedBaseline(): List<UnifiedPluginEntry> = listOf(
        // 1. OpenAI Codex CLI Official & Community Marketplaces + Skills + Core MCPs
        UnifiedPluginEntry("codex:market:openai/plugins", "OpenAI Official Codex Plugins", "OpenAI", "official", "Official curated plugin marketplace for OpenAI Codex CLI (`codex plugin marketplace add openai/plugins`).", "Marketplace", listOf(MarketplaceAgent.CODEX), UnifiedPluginKind.PLUGIN, "openai/plugins", "https://github.com/openai/plugins", "openai/plugins", "codex plugin marketplace add openai/plugins", 250_000L, 9500, isOfficial = true, tags = listOf("codex-marketplace", "official")),
        UnifiedPluginEntry("codex:skills:openai/skills", "OpenAI Official Curated Skills", "OpenAI", "official", "Official OpenAI `SKILL.md` directory (`openai/skills/.curated`) installed cleanly into ~/.codex/skills/.", "SKILL.md", listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE), UnifiedPluginKind.SKILL, "openai/skills", "https://github.com/openai/skills", "openai/skills", "\$skill-installer openai/skills", 180_000L, 8800, isOfficial = true, tags = listOf("codex", "skill.md", "official")),
        UnifiedPluginEntry("codex:market:openai/community-plugins", "OpenAI Community Codex Plugins", "OpenAI Community", "community", "Community-contributed extensions, workflows & formatters for Codex CLI.", "Marketplace", listOf(MarketplaceAgent.CODEX), UnifiedPluginKind.PLUGIN, "openai/community-plugins", "https://github.com/openai/community-plugins", "openai/community-plugins", "codex plugin marketplace add openai/community-plugins", 62_000L, 4200, isOfficial = false, tags = listOf("codex-plugin", "community")),
        UnifiedPluginEntry("codex:market:xiaolai/codex-marketplace", "Xiaolai Codex Marketplace", "xiaolai", "main", "Expanded developer toolkit and multi-language plugins for Codex CLI.", "Marketplace", listOf(MarketplaceAgent.CODEX), UnifiedPluginKind.PLUGIN, "xiaolai/codex-marketplace", "https://github.com/xiaolai/codex-marketplace", "xiaolai/codex-marketplace", "codex plugin marketplace add xiaolai/codex-marketplace", 24_000L, 2100, isOfficial = false, tags = listOf("codex-marketplace")),
        UnifiedPluginEntry("codex:mcp:openaiDeveloperDocs", "openaiDeveloperDocs MCP", "OpenAI", "mcp", "Official OpenAI Developer Documentation MCP server pre-configured in ~/.codex/config.toml.", "MCP Server", listOf(MarketplaceAgent.CODEX), UnifiedPluginKind.MCP, "openai/plugins", "https://developers.openai.com/mcp", "openaiDeveloperDocs", "codex mcp add openaiDeveloperDocs -- https://developers.openai.com/mcp", 140_000L, 5400, isOfficial = true, tags = listOf("mcp", "docs", "codex", "x86_64"), mcpCommandOrUrl = "https://developers.openai.com/mcp", isMcpUrl = true),

        // 2. Claude Code Official & Community Marketplaces + Workflows
        UnifiedPluginEntry("claude:market:anthropics/claude-plugins-official", "Anthropic Official Plugins", "Anthropic", "official", "Official directory of verified Claude Code plugins, skills & workflows.", "Marketplace", listOf(MarketplaceAgent.CLAUDE), UnifiedPluginKind.PLUGIN, "anthropics/claude-plugins-official", "https://github.com/anthropics/claude-plugins-official", "anthropics/claude-plugins-official", "/plugin marketplace add anthropics/claude-plugins-official", 1_100_000L, 14800, isOfficial = true, tags = listOf("claude-code-plugins", "official")),
        UnifiedPluginEntry("claude:market:ananddtyagi/cc-marketplace", "CC Marketplace (Claude Code)", "ananddtyagi", "main", "Popular community plugin catalog for Claude Code hooks, subagents & workflows.", "Workflows", listOf(MarketplaceAgent.CLAUDE), UnifiedPluginKind.WORKFLOW, "ananddtyagi/cc-marketplace", "https://github.com/ananddtyagi/cc-marketplace", "ananddtyagi/cc-marketplace", "/plugin marketplace add ananddtyagi/cc-marketplace", 95_000L, 3600, isOfficial = false, tags = listOf("claude-code-marketplace", "workflows")),
        UnifiedPluginEntry("claude:market:jeremylongshore/tons-of-skills-marketplace", "Tons of Skills Marketplace", "jeremylongshore", "main", "Curated SKILL.md bundles for backend, frontend, Android & DevOps across Claude & Codex.", "SKILL.md", listOf(MarketplaceAgent.CLAUDE, MarketplaceAgent.CODEX), UnifiedPluginKind.SKILL, "jeremylongshore/tons-of-skills-marketplace", "https://github.com/jeremylongshore/tons-of-skills-marketplace", "jeremylongshore/tons-of-skills-marketplace", "/plugin marketplace add jeremylongshore/tons-of-skills-marketplace", 78_000L, 4100, isOfficial = false, tags = listOf("claude-code-plugins", "skills")),
        UnifiedPluginEntry("claude:market:lufox-digital/claude-code-marketplace", "Lufox Claude Code Marketplace", "lufox-digital", "main", "Production plugins & automation recipes for Claude Code.", "Marketplace", listOf(MarketplaceAgent.CLAUDE), UnifiedPluginKind.PLUGIN, "lufox-digital/claude-code-marketplace", "https://github.com/lufox-digital/claude-code-marketplace", "lufox-digital/claude-code-marketplace", "/plugin marketplace add lufox-digital/claude-code-marketplace", 31_000L, 1850, isOfficial = false, tags = listOf("claude-code-marketplace")),

        // 3. Antigravity Official, Partner & Skill Bundles
        UnifiedPluginEntry("agy:market:@antigravity-plugins-official", "Antigravity Official Plugins", "Google", "official", "First-party Antigravity (agy) extensions, Android & cloud workflows.", "Marketplace", listOf(MarketplaceAgent.AGY), UnifiedPluginKind.PLUGIN, "@antigravity-plugins-official", "https://antigravity.google", "@antigravity-plugins-official", "agy plugin install @antigravity-plugins-official", 320_000L, 9800, isOfficial = true, tags = listOf("antigravity-plugin", "official")),
        UnifiedPluginEntry("agy:market:@antigravity-plugins-partners", "Antigravity Partner Catalog", "Partners", "partner", "Verified partner plugins & database/cloud MCP integrations for agy.", "Marketplace", listOf(MarketplaceAgent.AGY), UnifiedPluginKind.PLUGIN, "@antigravity-plugins-partners", "https://antigravity.google", "@antigravity-plugins-partners", "agy plugin install @antigravity-plugins-partners", 110_000L, 5100, isOfficial = true, tags = listOf("antigravity-plugin", "partners")),
        UnifiedPluginEntry("agy:skill:rmyndharis/antigravity-skills", "Antigravity Skills Collection", "rmyndharis", "main", "Curated SKILL.md packs pre-linked into ~/.gemini/config/skills/.", "SKILL.md", listOf(MarketplaceAgent.AGY), UnifiedPluginKind.SKILL, "rmyndharis/antigravity-skills", "https://github.com/rmyndharis/antigravity-skills", "rmyndharis/antigravity-skills", "", 42_000L, 2900, isOfficial = false, tags = listOf("antigravity-skills")),
        UnifiedPluginEntry("agy:skill:sickn33/agentic-awesome-skills", "Agentic Awesome Skills (4,000+)", "sickn33", "main", "4,000+ cross-agent coding, DevOps, security & framework SKILL.md bundles.", "SKILL.md", listOf(MarketplaceAgent.AGY, MarketplaceAgent.CLAUDE, MarketplaceAgent.CODEX, MarketplaceAgent.OPENCODE), UnifiedPluginKind.SKILL, "sickn33/agentic-awesome-skills", "https://github.com/sickn33/agentic-awesome-skills", "sickn33/agentic-awesome-skills", "", 190_000L, 7400, isOfficial = false, tags = listOf("antigravity-skills", "skills", "workflows")),
        UnifiedPluginEntry("agy:plugin:smartworldarafath/Google_Antigravity_Plugins", "Google Antigravity Plugins", "smartworldarafath", "main", "Community Antigravity plugins ready to clone into ~/.gemini/config/plugins/.", "Plugin", listOf(MarketplaceAgent.AGY), UnifiedPluginKind.PLUGIN, "smartworldarafath/Google_Antigravity_Plugins", "https://github.com/smartworldarafath/Google_Antigravity_Plugins", "smartworldarafath/Google_Antigravity_Plugins", "", 18_500L, 1600, isOfficial = false, tags = listOf("antigravity-plugin")),

        // 4. OpenCode CLI Official & Community Plugins
        UnifiedPluginEntry("opencode:official:opencode-core", "OpenCode Official Tools & Providers", "Anomaly / OpenCode", "official", "Built-in OpenCode CLI tools, LSP bridges, custom providers & agent workflows configured in ~/.config/opencode/opencode.json.", "Plugin", listOf(MarketplaceAgent.OPENCODE), UnifiedPluginKind.PLUGIN, "opencode-ai/opencode", "https://github.com/anomalyco/opencode", "opencode-core", "opencode auth login", 210_000L, 12_000, isOfficial = true, tags = listOf("opencode", "official", "x86_64")),
        UnifiedPluginEntry("opencode:plugin:oh-my-opencode", "Oh My OpenCode (Multi-Agent Workflows)", "OpenCode Community", "main", "Rich subagent prompts, slash commands, LSP hooks & multi-provider workflows for OpenCode CLI.", "Workflows", listOf(MarketplaceAgent.OPENCODE), UnifiedPluginKind.WORKFLOW, "oh-my-opencode", "https://github.com/code-yeongyu/oh-my-opencode", "oh-my-opencode", "npx -y oh-my-opencode", 85_000L, 5800, isOfficial = false, tags = listOf("opencode", "workflows", "x86_64")),

        // 5. DeepSeek Harness Official & Community Marketplaces
        UnifiedPluginEntry("dsh:market:dsh-market/dsh-market", "DSH Market (4,000+ Plugins)", "DSH Community", "web", "Core DeepSeek Harness plugin ecosystem via `dsh plugin --profile web add dshmarket`.", "Marketplace", listOf(MarketplaceAgent.DSH), UnifiedPluginKind.PLUGIN, "dsh-market/dsh-market", "https://github.com/dsh-market/dsh-market", "dshmarket", "dsh plugin --profile web add dshmarket", 145_000L, 6200, isOfficial = true, tags = listOf("deepseek-harness-plugins", "dshmarket", "x86_64")),
        UnifiedPluginEntry("dsh:mcp:LKMeng2001/dsh-mcp-market", "DSH MCP Market", "LKMeng2001", "main", "One-click MCP server presets registered cleanly into cordis.patch.yml.", "MCP Server", listOf(MarketplaceAgent.DSH), UnifiedPluginKind.MCP, "LKMeng2001/dsh-mcp-market", "https://github.com/LKMeng2001/dsh-mcp-market", "dsh-mcp-market", "", 48_000L, 2400, isOfficial = false, tags = listOf("deepseek-harness-plugins", "mcp", "x86_64")),
        UnifiedPluginEntry("dsh:index:polang233/dsh-plugin-index", "DSH Plugin Index", "polang233", "main", "Community searchable directory of DeepSeek Harness npm & git plugins.", "Plugin", listOf(MarketplaceAgent.DSH), UnifiedPluginKind.PLUGIN, "polang233/dsh-plugin-index", "https://github.com/polang233/dsh-plugin-index", "polang233/dsh-plugin-index", "", 22_000L, 1400, isOfficial = false, tags = listOf("deepseek-harness-plugins", "x86_64")),

        // 5b. Cursor CLI Rules & SKILL.md Bundles
        UnifiedPluginEntry("cursor:rules:awesome-cursorrules", "Awesome Cursor Rules & Workflows", "PatrickJS / Community", "main", "Curated `.cursorrules`, Cursor Agent skills (`~/.cursor/skills/`), and framework best practices.", "Workflows", listOf(MarketplaceAgent.CURSOR), UnifiedPluginKind.WORKFLOW, "PatrickJS/awesome-cursorrules", "https://github.com/PatrickJS/awesome-cursorrules", "awesome-cursorrules", "", 310_000L, 28_500, isOfficial = false, tags = listOf("cursor", "cursorrules", "workflows")),
        UnifiedPluginEntry("cursor:skills:cursor-directory", "Cursor Directory Skills & MCPs", "cursor.directory", "main", "Production Cursor CLI rules & MCP configs synced for Kotlin, TypeScript, Python, Rust & Go.", "SKILL.md", listOf(MarketplaceAgent.CURSOR), UnifiedPluginKind.SKILL, "pontusab/cursor.directory", "https://github.com/pontusab/cursor.directory", "cursor-directory", "", 195_000L, 9_400, isOfficial = false, tags = listOf("cursor", "skills", "mcp")),

        // 6. Universal Cross-Architecture MCP Servers (arm64 + x86_64)
        UnifiedPluginEntry("mcp:github", "GitHub Official MCP Server", "GitHub", "official", "Official GitHub MCP server for PRs, issues, code search, and actions across all CLIs (arm64 & x86_64).", "MCP Server", listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.AGY, MarketplaceAgent.OPENCODE, MarketplaceAgent.DSH), UnifiedPluginKind.MCP, "github/github-mcp-server", "https://api.githubcopilot.com/mcp/", "github", "codex mcp add github -- https://api.githubcopilot.com/mcp/", 820_000L, 15_900, isOfficial = true, archSupport = "arm64,x86_64", tags = listOf("mcp", "github", "x86_64"), mcpCommandOrUrl = "https://api.githubcopilot.com/mcp/", isMcpUrl = true),
        UnifiedPluginEntry("mcp:context7", "Context7 Upstash Docs MCP", "Upstash", "latest", "Live library documentation & API snippets injected straight into Codex, Claude, Antigravity & OpenCode.", "MCP Server", listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.AGY, MarketplaceAgent.OPENCODE, MarketplaceAgent.DSH), UnifiedPluginKind.MCP, "upstash/context7", "https://github.com/upstash/context7", "context7", "npx -y @upstash/context7-mcp", 650_000L, 12_400, isOfficial = true, archSupport = "arm64,x86_64", tags = listOf("mcp", "context7", "docs", "x86_64"), mcpCommandOrUrl = "npx -y @upstash/context7-mcp", isMcpUrl = false),
        UnifiedPluginEntry("mcp:playwright", "Playwright Browser MCP", "Microsoft", "latest", "Headless browser automation & UI inspection MCP server (supports Linux arm64 & x86_64).", "MCP Server", listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.AGY, MarketplaceAgent.OPENCODE, MarketplaceAgent.DSH), UnifiedPluginKind.MCP, "microsoft/playwright-mcp", "https://github.com/microsoft/playwright-mcp", "playwright", "npx -y @playwright/mcp@latest", 590_000L, 11_200, isOfficial = true, archSupport = "arm64,x86_64", tags = listOf("mcp", "browser", "playwright", "x86_64"), mcpCommandOrUrl = "npx -y @playwright/mcp@latest", isMcpUrl = false),
        UnifiedPluginEntry("mcp:filesystem", "Filesystem MCP Server", "ModelContextProtocol", "official", "Sandboxed read/write/search filesystem access over Model Context Protocol (arm64 & x86_64).", "MCP Server", listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.OPENCODE, MarketplaceAgent.AGY), UnifiedPluginKind.MCP, "modelcontextprotocol/servers", "https://github.com/modelcontextprotocol/servers", "filesystem", "npx -y @modelcontextprotocol/server-filesystem .", 490_000L, 9_800, isOfficial = true, archSupport = "arm64,x86_64", tags = listOf("mcp", "filesystem", "x86_64"), mcpCommandOrUrl = "npx -y @modelcontextprotocol/server-filesystem .", isMcpUrl = false),
        UnifiedPluginEntry("mcp:sequential-thinking", "Sequential Thinking MCP", "ModelContextProtocol", "official", "Structured multi-step reasoning workflow MCP server for complex debugging & planning.", "Workflows", listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.OPENCODE, MarketplaceAgent.DSH), UnifiedPluginKind.WORKFLOW, "modelcontextprotocol/servers", "https://github.com/modelcontextprotocol/servers", "sequential-thinking", "npx -y @modelcontextprotocol/server-sequential-thinking", 410_000L, 7_200, isOfficial = true, archSupport = "arm64,x86_64", tags = listOf("mcp", "workflows", "reasoning", "x86_64"), mcpCommandOrUrl = "npx -y @modelcontextprotocol/server-sequential-thinking", isMcpUrl = false),
        UnifiedPluginEntry("ext:x86_64:sqlite-mcp", "SQLite & Postgres Explorer MCP", "Community / External", "x86_64,arm64", "Inspect local SQLite & remote Postgres schemas/queries natively across Android arm64 and x86_64 Linux environments.", "MCP Server", listOf(MarketplaceAgent.CODEX, MarketplaceAgent.CLAUDE, MarketplaceAgent.OPENCODE, MarketplaceAgent.DSH, MarketplaceAgent.AGY), UnifiedPluginKind.MCP, "external-tools", "https://github.com/modelcontextprotocol/servers", "sqlite", "npx -y @modelcontextprotocol/server-sqlite", 175_000L, 4_900, isOfficial = false, archSupport = "arm64,x86_64", tags = listOf("mcp", "database", "external", "x86_64"), mcpCommandOrUrl = "npx -y @modelcontextprotocol/server-sqlite", isMcpUrl = false)
    )
}
