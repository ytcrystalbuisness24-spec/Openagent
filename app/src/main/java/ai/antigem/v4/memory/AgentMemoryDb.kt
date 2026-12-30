package ai.antigem.v4.memory

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build

data class MemoryRecord(
    val id: Long,
    val title: String,
    val category: String,
    val content: String,
    val updatedAtMs: Long
)

/**
 * Persistent Cross-Session Memory & Local RAG Engine backed by SQLite (`filesDir/agent_memory.db`)
 * with FTS5 (or FTS4 fallback on API 24-25) full-text indexing across all coding sessions.
 */
class AgentMemoryDb private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val ftsSupportedTable: String by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) "memories_fts5" else "memories_fts4"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS memories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                category TEXT NOT NULL DEFAULT 'general',
                content TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        runCatching {
            db.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS memories_fts5 USING fts5(title, category, content, content='memories', content_rowid='id')"
            )
        }.onFailure {
            db.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS memories_fts4 USING fts4(title, category, content)"
            )
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized
    fun upsert(title: String, category: String, content: String, id: Long? = null): Long {
        val cleanTitle = title.trim().ifBlank { "Note" }
        val cleanCat = category.trim().ifBlank { "general" }
        val cleanBody = content.trim()
        val now = System.currentTimeMillis()
        val db = writableDatabase
        val values = ContentValues().apply {
            put("title", cleanTitle)
            put("category", cleanCat)
            put("content", cleanBody)
            put("updated_at", now)
        }
        val rowId = if (id != null && id > 0) {
            db.update("memories", values, "id=?", arrayOf(id.toString()))
            id
        } else {
            db.insert("memories", null, values)
        }
        rebuildFts(db)
        return rowId
    }

    private fun rebuildFts(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("INSERT INTO memories_fts5(memories_fts5) VALUES('rebuild')")
        }.onFailure {
            runCatching {
                db.execSQL("DELETE FROM memories_fts4")
                db.execSQL("INSERT INTO memories_fts4(docid, title, category, content) SELECT id, title, category, content FROM memories")
            }
        }
    }

    @Synchronized
    fun listAll(limit: Int = 200): List<MemoryRecord> {
        val db = readableDatabase
        val out = mutableListOf<MemoryRecord>()
        db.rawQuery("SELECT id, title, category, content, updated_at FROM memories ORDER BY updated_at DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) {
                out.add(MemoryRecord(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)))
            }
        }
        return out
    }

    @Synchronized
    fun search(query: String, limit: Int = 20): List<MemoryRecord> {
        val clean = query.trim()
        if (clean.isEmpty()) return listAll(limit)
        val db = readableDatabase
        val ftsQuery = clean.split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" OR ") {
            it.replace(Regex("[^A-Za-z0-9_-]"), "") + "*"
        }.ifBlank { return listAll(limit) }

        val out = mutableListOf<MemoryRecord>()
        val sql5 = "SELECT m.id, m.title, m.category, m.content, m.updated_at FROM memories_fts5 f JOIN memories m ON m.id = f.rowid WHERE memories_fts5 MATCH ? LIMIT ?"
        val sqlLike = "SELECT id, title, category, content, updated_at FROM memories WHERE title LIKE ? OR content LIKE ? ORDER BY updated_at DESC LIMIT ?"

        val ok = runCatching {
            db.rawQuery(sql5, arrayOf(ftsQuery, limit.toString())).use { c ->
                while (c.moveToNext()) {
                    out.add(MemoryRecord(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)))
                }
            }
        }.isSuccess

        if (!ok || out.isEmpty()) {
            out.clear()
            val pat = "%$clean%"
            db.rawQuery(sqlLike, arrayOf(pat, pat, limit.toString())).use { c ->
                while (c.moveToNext()) {
                    out.add(MemoryRecord(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)))
                }
            }
        }
        return out
    }

    /** Injects up to 3 top relevant memory blocks into agent system prompts automatically. */
    fun topRelevantContext(query: String, limit: Int = 3): String {
        val hits = search(query, limit)
        if (hits.isEmpty()) return ""
        return buildString {
            appendLine("## Relevant Cross-Session Memory")
            hits.forEach { rec ->
                appendLine("- [${rec.category}] ${rec.title}: ${rec.content.take(400)}")
            }
        }.trim()
    }

    @Synchronized
    fun delete(id: Long) {
        val db = writableDatabase
        db.delete("memories", "id=?", arrayOf(id.toString()))
        rebuildFts(db)
    }

    @Synchronized
    fun wipeAll() {
        val db = writableDatabase
        db.delete("memories", null, null)
        rebuildFts(db)
    }

    companion object {
        private const val DB_NAME = "agent_memory.db"
        private const val DB_VERSION = 1

        @Volatile private var instance: AgentMemoryDb? = null

        fun get(context: Context): AgentMemoryDb =
            instance ?: synchronized(this) {
                instance ?: AgentMemoryDb(context).also { instance = it }
            }
    }
}
