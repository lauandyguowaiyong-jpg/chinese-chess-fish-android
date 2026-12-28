package com.zfdang.chess.mubu

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class MubuNote(
    val id: Long,
    val gameId: String,
    val sourceType: String, // game | manual | sandbox | undo
    val ply: Int,
    val fen: String,
    val moveZh: String,
    val tags: String,
    val noteText: String,
    val includeInGlobal: Boolean,
    val createdAt: Long,
)

data class MubuMemoryItem(
    val id: Long,
    val category: String, // note | game_summary | mistake | manual_insight
    val title: String,
    val content: String,
    val tags: String,
    val pinned: Boolean,
    val enabled: Boolean,
    val createdAt: Long,
)

data class MubuEvent(
    val id: Long,
    val gameId: String,
    val eventType: String, // MOVE | UNDO | SANDBOX_ENTER | SANDBOX_MOVE | SANDBOX_EXIT | NOTE_ADDED | AI_EXPLAINED
    val ply: Int,
    val fen: String,
    val moveZh: String,
    val detail: String,
    val createdAt: Long,
)

/**
 * Local-first layered memory database using Android built-in SQLite + FTS5 (BM25).
 * Automatically falls back to LIKE search if FTS5 is unavailable on a device build.
 */
class MubuMemoryDb private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private var ftsAvailable = false

    companion object {
        private const val TAG = "MubuMemoryDb"
        private const val DB_NAME = "mubu_memory.db"
        private const val DB_VERSION = 1

        @Volatile
        private var instance: MubuMemoryDb? = null

        fun get(context: Context): MubuMemoryDb {
            return instance ?: synchronized(this) {
                instance ?: MubuMemoryDb(context).also { instance = it }
            }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS mubu_notes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                game_id TEXT NOT NULL,
                source_type TEXT NOT NULL,
                ply INTEGER NOT NULL,
                fen TEXT NOT NULL,
                move_zh TEXT NOT NULL DEFAULT '',
                tags TEXT NOT NULL DEFAULT '',
                note_text TEXT NOT NULL,
                include_in_global INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS mubu_game_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                game_id TEXT NOT NULL,
                event_type TEXT NOT NULL,
                ply INTEGER NOT NULL,
                fen TEXT NOT NULL DEFAULT '',
                move_zh TEXT NOT NULL DEFAULT '',
                detail TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS mubu_memory_items (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                category TEXT NOT NULL,
                title TEXT NOT NULL DEFAULT '',
                content TEXT NOT NULL,
                tags TEXT NOT NULL DEFAULT '',
                pinned INTEGER NOT NULL DEFAULT 0,
                enabled INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS mubu_profile (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                text TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        tryCreateFts(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        ftsAvailable = checkFtsExists(db)
        if (!ftsAvailable && !db.isReadOnly) {
            tryCreateFts(db)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    private fun tryCreateFts(db: SQLiteDatabase) {
        try {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS mubu_memory_fts USING fts5(
                    title, content, tags,
                    content='mubu_memory_items',
                    content_rowid='id'
                )
                """.trimIndent()
            )
            ftsAvailable = true
        } catch (e: Exception) {
            Log.w(TAG, "FTS5 unavailable, using LIKE fallback: ${e.message}")
            ftsAvailable = false
        }
    }

    private fun checkFtsExists(db: SQLiteDatabase): Boolean {
        return runCatching {
            db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='mubu_memory_fts'", null).use {
                it.moveToFirst()
            }
        }.getOrDefault(false)
    }

    private fun syncFtsInsert(db: SQLiteDatabase, id: Long, title: String, content: String, tags: String) {
        if (!ftsAvailable) return
        runCatching {
            db.execSQL(
                "INSERT INTO mubu_memory_fts(rowid, title, content, tags) VALUES (?, ?, ?, ?)",
                arrayOf(id, title, content, tags)
            )
        }
    }

    private fun syncFtsDelete(db: SQLiteDatabase, id: Long, title: String, content: String, tags: String) {
        if (!ftsAvailable) return
        runCatching {
            db.execSQL(
                "INSERT INTO mubu_memory_fts(mubu_memory_fts, rowid, title, content, tags) VALUES ('delete', ?, ?, ?, ?)",
                arrayOf(id, title, content, tags)
            )
        }
    }

    // ---- Append-Only Events (L0) ----
    fun logEvent(gameId: String, eventType: String, ply: Int, fen: String, moveZh: String, detail: String = "") {
        runCatching {
            writableDatabase.insert("mubu_game_events", null, ContentValues().apply {
                put("game_id", gameId)
                put("event_type", eventType)
                put("ply", ply)
                put("fen", fen)
                put("move_zh", moveZh)
                put("detail", detail.take(400))
                put("created_at", System.currentTimeMillis())
            })
        }.onFailure { Log.w(TAG, "logEvent failed: ${it.message}") }
    }

    fun getRecentEvents(gameId: String, limit: Int = 20): List<MubuEvent> {
        val out = mutableListOf<MubuEvent>()
        readableDatabase.rawQuery(
            "SELECT id, game_id, event_type, ply, fen, move_zh, detail, created_at FROM mubu_game_events WHERE game_id=? ORDER BY id DESC LIMIT ?",
            arrayOf(gameId, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    MubuEvent(
                        c.getLong(0), c.getString(1), c.getString(2), c.getInt(3),
                        c.getString(4), c.getString(5), c.getString(6), c.getLong(7)
                    )
                )
            }
        }
        return out.reversed()
    }

    // ---- Book-style Notes (L0 + optional sync to L1) ----
    fun addNote(
        gameId: String,
        sourceType: String,
        ply: Int,
        fen: String,
        moveZh: String,
        tags: String,
        noteText: String,
        includeInGlobal: Boolean,
    ): Long {
        val now = System.currentTimeMillis()
        val id = writableDatabase.insert("mubu_notes", null, ContentValues().apply {
            put("game_id", gameId)
            put("source_type", sourceType)
            put("ply", ply)
            put("fen", fen)
            put("move_zh", moveZh)
            put("tags", tags)
            put("note_text", noteText.trim())
            put("include_in_global", if (includeInGlobal) 1 else 0)
            put("created_at", now)
        })
        logEvent(gameId, "NOTE_ADDED", ply, fen, moveZh, noteText.take(120))
        if (includeInGlobal && noteText.isNotBlank()) {
            addMemoryItem(
                category = "note",
                title = "第${ply}步 ${moveZh.ifBlank { "局面" }}".trim(),
                content = noteText.trim(),
                tags = tags,
                pinned = false,
            )
        }
        return id
    }

    fun getNotesForGame(gameId: String): List<MubuNote> {
        val out = mutableListOf<MubuNote>()
        readableDatabase.rawQuery(
            "SELECT id, game_id, source_type, ply, fen, move_zh, tags, note_text, include_in_global, created_at FROM mubu_notes WHERE game_id=? ORDER BY ply ASC, id DESC",
            arrayOf(gameId)
        ).use { c ->
            while (c.moveToNext()) {
                out.add(readNote(c))
            }
        }
        return out
    }

    fun getNotesForFen(fen: String): List<MubuNote> {
        val key = MubuAnnotationStore.normalizeFenKey(fen)
        val out = mutableListOf<MubuNote>()
        readableDatabase.rawQuery(
            "SELECT id, game_id, source_type, ply, fen, move_zh, tags, note_text, include_in_global, created_at FROM mubu_notes WHERE fen LIKE ? ORDER BY id DESC LIMIT 10",
            arrayOf("$key%")
        ).use { c ->
            while (c.moveToNext()) out.add(readNote(c))
        }
        return out
    }

    fun getAllNotes(limit: Int = 100): List<MubuNote> {
        val out = mutableListOf<MubuNote>()
        readableDatabase.rawQuery(
            "SELECT id, game_id, source_type, ply, fen, move_zh, tags, note_text, include_in_global, created_at FROM mubu_notes ORDER BY id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(readNote(c))
        }
        return out
    }

    fun deleteNote(id: Long) {
        writableDatabase.delete("mubu_notes", "id=?", arrayOf(id.toString()))
    }

    private fun readNote(c: android.database.Cursor): MubuNote = MubuNote(
        id = c.getLong(0),
        gameId = c.getString(1),
        sourceType = c.getString(2),
        ply = c.getInt(3),
        fen = c.getString(4),
        moveZh = c.getString(5),
        tags = c.getString(6),
        noteText = c.getString(7),
        includeInGlobal = c.getInt(8) == 1,
        createdAt = c.getLong(9),
    )

    // ---- L1 Episodic Memory Items (FTS5 BM25 + LIKE fallback) ----
    fun addMemoryItem(category: String, title: String, content: String, tags: String, pinned: Boolean = false): Long {
        val db = writableDatabase
        val id = db.insert("mubu_memory_items", null, ContentValues().apply {
            put("category", category)
            put("title", title.trim())
            put("content", content.trim())
            put("tags", tags.trim())
            put("pinned", if (pinned) 1 else 0)
            put("enabled", 1)
            put("created_at", System.currentTimeMillis())
        })
        if (id > 0) syncFtsInsert(db, id, title.trim(), content.trim(), tags.trim())
        return id
    }

    fun listMemories(query: String = "", onlyEnabled: Boolean = false, limit: Int = 60): List<MubuMemoryItem> {
        val trimmed = query.trim()
        val out = mutableListOf<MubuMemoryItem>()
        if (trimmed.isNotEmpty() && ftsAvailable) {
            val safeQuery = trimmed.replace("\"", "").split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" OR ")
            if (safeQuery.isNotEmpty()) {
                val ok = runCatching {
                    val whereEnabled = if (onlyEnabled) "AND m.enabled=1" else ""
                    readableDatabase.rawQuery(
                        """
                        SELECT m.id, m.category, m.title, m.content, m.tags, m.pinned, m.enabled, m.created_at
                        FROM mubu_memory_fts f
                        JOIN mubu_memory_items m ON f.rowid = m.id
                        WHERE mubu_memory_fts MATCH ? $whereEnabled
                        ORDER BY m.pinned DESC, rank
                        LIMIT ?
                        """.trimIndent(),
                        arrayOf(safeQuery, limit.toString())
                    ).use { c ->
                        while (c.moveToNext()) out.add(readMemory(c))
                    }
                }.isSuccess
                if (ok && out.isNotEmpty()) return out
            }
        }
        val conds = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (onlyEnabled) conds.add("enabled=1")
        if (trimmed.isNotEmpty()) {
            conds.add("(title LIKE ? OR content LIKE ? OR tags LIKE ?)")
            val like = "%$trimmed%"
            args.add(like); args.add(like); args.add(like)
        }
        val where = if (conds.isEmpty()) "" else "WHERE " + conds.joinToString(" AND ")
        args.add(limit.toString())
        readableDatabase.rawQuery(
            "SELECT id, category, title, content, tags, pinned, enabled, created_at FROM mubu_memory_items $where ORDER BY pinned DESC, id DESC LIMIT ?",
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) out.add(readMemory(c))
        }
        return out
    }

    fun toggleMemoryPinned(id: Long, pinned: Boolean) {
        writableDatabase.update("mubu_memory_items", ContentValues().apply { put("pinned", if (pinned) 1 else 0) }, "id=?", arrayOf(id.toString()))
    }

    fun toggleMemoryEnabled(id: Long, enabled: Boolean) {
        writableDatabase.update("mubu_memory_items", ContentValues().apply { put("enabled", if (enabled) 1 else 0) }, "id=?", arrayOf(id.toString()))
    }

    fun deleteMemory(id: Long) {
        val db = writableDatabase
        readableDatabase.rawQuery("SELECT title, content, tags FROM mubu_memory_items WHERE id=?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) {
                syncFtsDelete(db, id, c.getString(0), c.getString(1), c.getString(2))
            }
        }
        db.delete("mubu_memory_items", "id=?", arrayOf(id.toString()))
    }

    private fun readMemory(c: android.database.Cursor): MubuMemoryItem = MubuMemoryItem(
        id = c.getLong(0),
        category = c.getString(1),
        title = c.getString(2),
        content = c.getString(3),
        tags = c.getString(4),
        pinned = c.getInt(5) == 1,
        enabled = c.getInt(6) == 1,
        createdAt = c.getLong(7),
    )

    // ---- L2 Profile Statements ----
    fun listProfile(): List<Pair<Long, String>> {
        val out = mutableListOf<Pair<Long, String>>()
        readableDatabase.rawQuery("SELECT id, text FROM mubu_profile WHERE enabled=1 ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) out.add(c.getLong(0) to c.getString(1))
        }
        return out
    }

    fun addProfileLine(text: String): Long {
        return writableDatabase.insert("mubu_profile", null, ContentValues().apply {
            put("text", text.trim())
            put("enabled", 1)
            put("updated_at", System.currentTimeMillis())
        })
    }

    fun deleteProfileLine(id: Long) {
        writableDatabase.delete("mubu_profile", "id=?", arrayOf(id.toString()))
    }

    fun clearAllMemories() {
        val db = writableDatabase
        db.delete("mubu_memory_items", null, null)
        db.delete("mubu_profile", null, null)
        db.delete("mubu_notes", null, null)
        db.delete("mubu_game_events", null, null)
        if (ftsAvailable) {
            runCatching { db.execSQL("DELETE FROM mubu_memory_fts") }
        }
    }

    // ---- Export JSON backup & JSONL training corpus ----
    fun exportTrainingJsonl(context: Context): File {
        val outFile = File(context.getExternalFilesDir(null) ?: context.filesDir, "mubu_training_corpus.jsonl")
        val notes = getAllNotes(500)
        val lines = notes.map { n ->
            JSONObject().apply {
                put("game_id", n.gameId)
                put("source_type", n.sourceType)
                put("ply", n.ply)
                put("fen", n.fen)
                put("move_zh", n.moveZh)
                put("tags", n.tags)
                put("user_note", n.noteText)
                put("timestamp", n.createdAt)
            }.toString()
        }
        outFile.writeText(lines.joinToString("\n"), Charsets.UTF_8)
        return outFile
    }

    fun exportBackupJson(context: Context): File {
        val outFile = File(context.getExternalFilesDir(null) ?: context.filesDir, "mubu_memory_backup.json")
        val root = JSONObject().apply {
            put("schema_version", "1.0")
            put("exported_at", System.currentTimeMillis())
            put("profile", JSONArray(listProfile().map { it.second }))
            put("memories", JSONArray().apply {
                listMemories(limit = 500).forEach { m ->
                    put(JSONObject().apply {
                        put("category", m.category)
                        put("title", m.title)
                        put("content", m.content)
                        put("tags", m.tags)
                        put("pinned", m.pinned)
                        put("enabled", m.enabled)
                    })
                }
            })
            put("notes", JSONArray().apply {
                getAllNotes(500).forEach { n ->
                    put(JSONObject().apply {
                        put("game_id", n.gameId)
                        put("source_type", n.sourceType)
                        put("ply", n.ply)
                        put("fen", n.fen)
                        put("move_zh", n.moveZh)
                        put("tags", n.tags)
                        put("note_text", n.noteText)
                    })
                }
            })
        }
        outFile.writeText(root.toString(2), Charsets.UTF_8)
        return outFile
    }

    fun statsText(): String {
        val notes = runCatching { readableDatabase.rawQuery("SELECT COUNT(*) FROM mubu_notes", null).use { if (it.moveToFirst()) it.getInt(0) else 0 } }.getOrDefault(0)
        val mems = runCatching { readableDatabase.rawQuery("SELECT COUNT(*) FROM mubu_memory_items WHERE enabled=1", null).use { if (it.moveToFirst()) it.getInt(0) else 0 } }.getOrDefault(0)
        val prof = listProfile().size
        val evs = runCatching { readableDatabase.rawQuery("SELECT COUNT(*) FROM mubu_game_events", null).use { if (it.moveToFirst()) it.getInt(0) else 0 } }.getOrDefault(0)
        return "画像 $prof 条 · 跨局记忆 $mems 条 · 批注 $notes 条 · 事件 $evs 条" + if (ftsAvailable) "（FTS5 就绪）" else "（LIKE 模式）"
    }
}
