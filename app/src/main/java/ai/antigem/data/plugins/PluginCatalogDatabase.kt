package ai.antigem.data.plugins

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log

data class PluginPageResult(
    val totalMatched: Int,
    val totalCatalog: Int,
    val items: List<UnifiedPluginEntry>
)

/**
 * Local SQLite + FTS4 engine backing 25,000+ indexed plugins, SKILL.md packs, MCP servers,
 * workflows, and external x86_64/arm64 tools with <50ms full-text search & cursor pagination.
 */
class PluginCatalogDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS plugins (
                row_id INTEGER PRIMARY KEY AUTOINCREMENT,
                id TEXT NOT NULL UNIQUE,
                slug TEXT NOT NULL,
                name TEXT NOT NULL,
                author TEXT NOT NULL,
                version TEXT NOT NULL,
                description TEXT NOT NULL,
                category TEXT NOT NULL,
                agents_csv TEXT NOT NULL,
                kind TEXT NOT NULL,
                marketplace TEXT NOT NULL,
                repo_url TEXT NOT NULL,
                install_spec TEXT NOT NULL,
                install_command TEXT NOT NULL,
                install_count INTEGER NOT NULL DEFAULT 0,
                stars INTEGER NOT NULL DEFAULT 0,
                is_official INTEGER NOT NULL DEFAULT 0,
                arch_support TEXT NOT NULL DEFAULT 'arm64,x86_64',
                tags_csv TEXT NOT NULL,
                mcp_cmd TEXT NOT NULL,
                is_mcp_url INTEGER NOT NULL DEFAULT 0,
                rank_score INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_plugins_rank ON plugins(rank_score DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_plugins_kind ON plugins(kind)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_plugins_official ON plugins(is_official)")
        db.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS plugins_fts USING fts4(
                plugin_id,
                name,
                description,
                author,
                category,
                tags_csv,
                marketplace,
                agents_csv
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS plugins_fts")
        db.execSQL("DROP TABLE IF EXISTS plugins")
        onCreate(db)
    }

    @Synchronized
    fun replaceCatalog(items: List<UnifiedPluginEntry>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("plugins_fts", null, null)
            db.delete("plugins", null, null)

            val insertPlugin = db.compileStatement(
                """
                INSERT OR REPLACE INTO plugins (
                    id, slug, name, author, version, description, category, agents_csv, kind,
                    marketplace, repo_url, install_spec, install_command, install_count, stars,
                    is_official, arch_support, tags_csv, mcp_cmd, is_mcp_url, rank_score
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            val insertFts = db.compileStatement(
                "INSERT INTO plugins_fts(plugin_id, name, description, author, category, tags_csv, marketplace, agents_csv) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
            )

            for (item in items) {
                val slug = normalizeSlug(item.name.ifBlank { item.id })
                val agentsCsv = item.agents.joinToString(",") { it.name }
                val tagsCsv = item.tags.joinToString(" ")
                val score = (if (item.isOfficial) 1_000_000_000L else 0L) +
                    item.installCount + (item.stars.toLong() * 25L)

                insertPlugin.clearBindings()
                insertPlugin.bindString(1, item.id)
                insertPlugin.bindString(2, slug)
                insertPlugin.bindString(3, item.name)
                insertPlugin.bindString(4, item.author)
                insertPlugin.bindString(5, item.version)
                insertPlugin.bindString(6, item.description)
                insertPlugin.bindString(7, item.category)
                insertPlugin.bindString(8, agentsCsv)
                insertPlugin.bindString(9, item.kind.name)
                insertPlugin.bindString(10, item.marketplace)
                insertPlugin.bindString(11, item.repoUrl)
                insertPlugin.bindString(12, item.installSpec)
                insertPlugin.bindString(13, item.installCommand)
                insertPlugin.bindLong(14, item.installCount)
                insertPlugin.bindLong(15, item.stars.toLong())
                insertPlugin.bindLong(16, if (item.isOfficial) 1L else 0L)
                insertPlugin.bindString(17, item.archSupport)
                insertPlugin.bindString(18, tagsCsv)
                insertPlugin.bindString(19, item.mcpCommandOrUrl)
                insertPlugin.bindLong(20, if (item.isMcpUrl) 1L else 0L)
                insertPlugin.bindLong(21, score)
                insertPlugin.executeInsert()

                insertFts.clearBindings()
                insertFts.bindString(1, item.id)
                insertFts.bindString(2, item.name)
                insertFts.bindString(3, item.description)
                insertFts.bindString(4, item.author)
                insertFts.bindString(5, item.category)
                insertFts.bindString(6, tagsCsv)
                insertFts.bindString(7, item.marketplace)
                insertFts.bindString(8, agentsCsv)
                insertFts.executeInsert()
            }
            db.setTransactionSuccessful()
        } catch (e: Exception) {
            Log.w(TAG, "replaceCatalog error: ${e.message}")
        } finally {
            db.endTransaction()
        }
    }

    fun countTotal(): Int {
        val db = readableDatabase
        return db.rawQuery("SELECT COUNT(*) FROM plugins", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun queryPage(
        search: String,
        agent: MarketplaceAgent? = null,
        kind: UnifiedPluginKind? = null,
        officialOnly: Boolean = false,
        mostInstalledOnly: Boolean = false,
        x86Only: Boolean = false,
        installedIds: Set<String> = emptySet(),
        installedOnly: Boolean = false,
        limit: Int = 50,
        offset: Int = 0
    ): PluginPageResult {
        val db = readableDatabase
        val totalAll = countTotal()

        val where = mutableListOf<String>()
        val args = mutableListOf<String>()

        val tokens = search.trim()
            .split(Regex("""\s+"""))
            .map { it.replace(Regex("""[^\w-]"""), "").trim() }
            .filter { it.isNotEmpty() }

        val fromClause = if (tokens.isNotEmpty()) {
            val ftsQuery = tokens.joinToString(" ") { "$it*" }
            where += "plugins_fts MATCH ?"
            args += ftsQuery
            "plugins p INNER JOIN plugins_fts ON plugins_fts.plugin_id = p.id"
        } else {
            "plugins p"
        }

        if (agent != null) {
            where += "p.agents_csv LIKE ?"
            args += "%${agent.name}%"
        }
        if (kind != null) {
            where += "p.kind = ?"
            args += kind.name
        }
        if (officialOnly) {
            where += "p.is_official = 1"
        }
        if (x86Only) {
            where += "p.arch_support LIKE '%x86_64%'"
        }
        if (installedOnly) {
            if (installedIds.isEmpty()) {
                return PluginPageResult(0, totalAll, emptyList())
            }
            val placeholders = installedIds.joinToString(",") { "?" }
            where += "p.id IN ($placeholders)"
            args.addAll(installedIds)
        }

        val whereSql = if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")
        val orderSql = if (mostInstalledOnly) {
            " ORDER BY p.install_count DESC, p.stars DESC, p.is_official DESC, p.name ASC"
        } else {
            " ORDER BY p.rank_score DESC, p.name ASC"
        }

        val totalMatched = db.rawQuery("SELECT COUNT(*) FROM $fromClause$whereSql", args.toTypedArray()).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

        val pageArgs = args + limit.toString() + offset.toString()
        val items = mutableListOf<UnifiedPluginEntry>()
        db.rawQuery(
            """
            SELECT p.id, p.name, p.author, p.version, p.description, p.category, p.agents_csv, p.kind,
                   p.marketplace, p.repo_url, p.install_spec, p.install_command, p.install_count, p.stars,
                   p.is_official, p.arch_support, p.tags_csv, p.mcp_cmd, p.is_mcp_url
            FROM $fromClause$whereSql$orderSql LIMIT ? OFFSET ?
            """.trimIndent(),
            pageArgs.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) {
                val agentsList = c.getString(6).split(',')
                    .mapNotNull { runCatching { MarketplaceAgent.valueOf(it.trim()) }.getOrNull() }
                val entryKind = runCatching { UnifiedPluginKind.valueOf(c.getString(7)) }
                    .getOrDefault(UnifiedPluginKind.PLUGIN)
                items += UnifiedPluginEntry(
                    id = c.getString(0),
                    name = c.getString(1),
                    author = c.getString(2),
                    version = c.getString(3),
                    description = c.getString(4),
                    category = c.getString(5),
                    agents = agentsList,
                    kind = entryKind,
                    marketplace = c.getString(8),
                    repoUrl = c.getString(9),
                    installSpec = c.getString(10),
                    installCommand = c.getString(11),
                    installCount = c.getLong(12),
                    stars = c.getInt(13),
                    isOfficial = c.getInt(14) == 1,
                    archSupport = c.getString(15),
                    tags = c.getString(16).split(' ').filter { it.isNotBlank() },
                    mcpCommandOrUrl = c.getString(17),
                    isMcpUrl = c.getInt(18) == 1
                )
            }
        }
        return PluginPageResult(totalMatched, totalAll, items)
    }

    companion object {
        private const val TAG = "PluginCatalogDB"
        private const val DB_NAME = "openagent_plugin_catalog_v2.db"
        private const val DB_VERSION = 2

        @Volatile private var instance: PluginCatalogDatabase? = null

        fun get(context: Context): PluginCatalogDatabase =
            instance ?: synchronized(this) {
                instance ?: PluginCatalogDatabase(context.applicationContext).also { instance = it }
            }

        fun normalizeSlug(raw: String): String =
            raw.trim().lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-').ifBlank { "plugin" }
    }
}
