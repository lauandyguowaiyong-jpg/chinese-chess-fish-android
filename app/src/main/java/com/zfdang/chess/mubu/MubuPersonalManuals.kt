package com.zfdang.chess.mubu

import android.content.Context
import com.zfdang.chess.gamelogic.Board
import com.zfdang.chess.gamelogic.Game
import com.zfdang.chess.gamelogic.Move
import com.zfdang.chess.gamelogic.Position
import com.zfdang.chess.manuals.XQFManual
import com.zfdang.chess.utils.PathUtil
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Stores user's personal saved games in a dedicated directory ("PersonalManuals"),
 * completely separated from the read-only classic XQF library ("XQF").
 */
object MubuPersonalManuals {
    const val DIR_NAME = "PersonalManuals"

    data class PersonalSummary(
        val file: File,
        val title: String,
        val dateStr: String,
        val moveCount: Int,
        val result: String,
        val red: String,
        val black: String,
        val createdAt: Long,
    )

    fun getPersonalDir(context: Context): File {
        val dir = File(PathUtil.getInternalAppFilesDir(context, DIR_NAME))
        if (!dir.exists()) dir.mkdirs()
        return dir.canonicalFile
    }

    fun isPersonalFile(file: File): Boolean = file.extension.equals("json", ignoreCase = true)

    fun saveGame(
        context: Context,
        title: String,
        redName: String,
        blackName: String,
        result: String,
        game: Game,
        gameId: String,
    ): File {
        val dir = getPersonalDir(context)
        val now = System.currentTimeMillis()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date(now))
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(now))
        val safeTitle = title.trim().ifBlank { "对弈 $dateStr" }
        val fileSlug = safeTitle.replace(Regex("""[\\/:*?"<>|\s]+"""), "_").take(24).ifBlank { "game" }
        val outFile = File(dir, "mubu_${stamp}_${fileSlug}.json")

        val history = game.history
        val initFen = if (history.isNotEmpty() && history[0].move?.board != null) {
            history[0].move.board.toFENString()
        } else {
            game.currentBoard.toFENString()
        }

        // Attach notes from MubuMemoryDb indexed by ply
        val notesByPly = runCatching {
            MubuMemoryDb.get(context).getNotesForGame(gameId)
                .groupBy { it.ply }
                .mapValues { (_, list) -> list.joinToString("\n") { it.noteText } }
        }.getOrDefault(emptyMap())

        val movesArr = JSONArray()
        history.forEachIndexed { idx, rec ->
            val m = rec.move ?: return@forEachIndexed
            val ply = idx + 1
            val item = JSONObject()
                .put("fx", m.fromPosition.x)
                .put("fy", m.fromPosition.y)
                .put("tx", m.toPosition.x)
                .put("ty", m.toPosition.y)
                .put("uci", rec.ucciString.orEmpty())
                .put("zh", rec.chsString.orEmpty())
                .put("comment", notesByPly[ply].orEmpty())
            movesArr.put(item)
        }

        val rootNote = notesByPly[0].orEmpty()
        val json = JSONObject()
            .put("schema", "mubu_personal_v1")
            .put("title", safeTitle)
            .put("date_str", dateStr)
            .put("created_at", now)
            .put("red", redName.ifBlank { "红方" })
            .put("black", blackName.ifBlank { "黑方" })
            .put("result", result.ifBlank { "未完" })
            .put("init_fen", initFen)
            .put("annotation", buildString {
                append("【个人棋谱】保存于 $dateStr · 共 ${history.size} 步")
                if (rootNote.isNotBlank()) append("\n$rootNote")
            })
            .put("moves", movesArr)

        outFile.writeText(json.toString(2), Charsets.UTF_8)
        return outFile
    }

    fun listManuals(context: Context): List<PersonalSummary> {
        val dir = getPersonalDir(context)
        val files = dir.listFiles { f -> f.isFile && f.extension.equals("json", ignoreCase = true) }
            ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching {
                val obj = JSONObject(file.readText(Charsets.UTF_8))
                val moves = obj.optJSONArray("moves")
                PersonalSummary(
                    file = file,
                    title = obj.optString("title", file.nameWithoutExtension),
                    dateStr = obj.optString("date_str", ""),
                    moveCount = moves?.length() ?: 0,
                    result = obj.optString("result", "未完"),
                    red = obj.optString("red", "红方"),
                    black = obj.optString("black", "黑方"),
                    createdAt = obj.optLong("created_at", file.lastModified()),
                )
            }.getOrNull()
        }.sortedByDescending { it.createdAt }
    }

    fun deleteManual(context: Context, file: File): Boolean {
        val dir = getPersonalDir(context)
        return runCatching {
            val canon = file.canonicalFile
            canon.isFile && canon.path.startsWith(dir.path + File.separator) && canon.delete()
        }.getOrDefault(false)
    }

    fun loadAsXqfManual(file: File): XQFManual? = runCatching {
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val manual = XQFManual()
        manual.setFilename(file.nameWithoutExtension)
        manual.setTitle(obj.optString("title", file.nameWithoutExtension))
        manual.setRed(obj.optString("red", "红方"))
        manual.setBlack(obj.optString("black", "黑方"))
        manual.setResult(obj.optString("result", "未完"))
        manual.setDate(obj.optString("date_str", ""))
        manual.setAnnotation(obj.optString("annotation", ""))
        manual.setCategory("个人棋谱")

        val initFen = obj.optString("init_fen", "")
        val board = Board()
        if (initFen.isNotBlank()) {
            board.restoreFromFEN(initFen)
        }
        manual.board = board

        val sim = Board(board)
        var parentNode = manual.getHeadMove()
        val moves = obj.optJSONArray("moves") ?: JSONArray()
        for (i in 0 until moves.length()) {
            val item = moves.optJSONObject(i) ?: continue
            val mv = if (item.has("fx") && item.has("fy") && item.has("tx") && item.has("ty")) {
                Move(
                    Position(item.getInt("fx"), item.getInt("fy")),
                    Position(item.getInt("tx"), item.getInt("ty")),
                    Board(sim)
                )
            } else {
                val uci = item.optString("uci", "")
                val parsed = Move(Board(sim))
                if (!parsed.fromUCCIString(uci)) break
                parsed
            }
            val comment = item.optString("comment", "")
            if (comment.isNotBlank()) mv.setComment(comment)
            if (!sim.doMove(Move(mv.fromPosition, mv.toPosition, sim))) break

            val node = XQFManual.MoveNode(mv)
            node.setParent(parentNode)
            parentNode.addNextMove(node)
            parentNode = node
        }
        manual
    }.getOrNull()
}
