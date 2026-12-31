package com.zfdang.chess.mubu

import android.content.Context
import android.util.Log
import com.zfdang.chess.gamelogic.Board
import com.zfdang.chess.gamelogic.Move
import com.zfdang.chess.manuals.XQFManual
import org.json.JSONArray
import org.json.JSONObject
import java.util.zip.GZIPInputStream

/**
 * Bundled library containing ONLY engine-annotated classical games (no unannotated XQF copying,
 * zero initialization wait). User's personal manuals remain managed separately in MubuPersonalManuals.
 */
object MubuAnnotatedLibrary {
    private const val TAG = "MubuAnnotatedLib"
    private const val ASSET_GZ = "mubu/mubu_annotated_games.json.gz"

    data class AnnotatedMove(val uci: String, val comment: String)

    data class AnnotatedGame(
        val bookKey: String,
        val slug: String,
        val title: String,
        val subGroup: String,
        val red: String,
        val black: String,
        val result: String,
        val initFen: String,
        val cardCount: Int,
        val betterCount: Int,
        val initEval: String,
        val verdictAudit: String,
        val annotation: String,
        val moves: List<AnnotatedMove>,
    )

    private val books = mutableListOf<MubuBookMeta>()
    private val gamesByBook = LinkedHashMap<String, MutableList<AnnotatedGame>>()
    private val gameByKey = HashMap<String, AnnotatedGame>()
    private var loaded = false

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            context.assets.open(ASSET_GZ).use { rawIn ->
                GZIPInputStream(rawIn).bufferedReader(Charsets.UTF_8).use { br ->
                    val root = JSONObject(br.readText())
                    books.clear()
                    gamesByBook.clear()
                    gameByKey.clear()

                    val bArr = root.optJSONArray("books") ?: JSONArray()
                    for (i in 0 until bArr.length()) {
                        val b = bArr.getJSONObject(i)
                        val meta = MubuBookMeta(
                            key = b.optString("key"),
                            title = b.optString("title"),
                            subtitle = b.optString("sub"),
                            phase = b.optString("phase"),
                            games = b.optInt("games"),
                            cards = b.optInt("cards"),
                            better = b.optInt("better"),
                            fatal = b.optInt("fatal"),
                            errata = b.optInt("errata"),
                        )
                        books.add(meta)
                        gamesByBook[meta.key] = mutableListOf()
                    }

                    val gArr = root.optJSONArray("games") ?: JSONArray()
                    for (i in 0 until gArr.length()) {
                        val g = gArr.getJSONObject(i)
                        val bKey = g.optString("b")
                        val slug = g.optString("slug")
                        val mArr = g.optJSONArray("m") ?: JSONArray()
                        val moves = ArrayList<AnnotatedMove>(mArr.length())
                        for (j in 0 until mArr.length()) {
                            val m = mArr.optJSONObject(j) ?: continue
                            val uci = m.optString("u")
                            if (uci.length == 4) {
                                moves.add(AnnotatedMove(uci, m.optString("c", "")))
                            }
                        }
                        val item = AnnotatedGame(
                            bookKey = bKey,
                            slug = slug,
                            title = g.optString("t", slug),
                            subGroup = g.optString("sub", ""),
                            red = g.optString("red", ""),
                            black = g.optString("blk", ""),
                            result = g.optString("res", ""),
                            initFen = g.optString("f", ""),
                            cardCount = g.optInt("ac", 0),
                            betterCount = g.optInt("eb", 0),
                            initEval = MubuAnnotationStore.scrubUi(g.optString("ev", "")),
                            verdictAudit = MubuAnnotationStore.scrubUi(g.optString("va", "")),
                            annotation = MubuAnnotationStore.scrubUi(g.optString("ann", "")),
                            moves = moves,
                        )
                        gamesByBook.getOrPut(bKey) { mutableListOf() }.add(item)
                        gameByKey["$bKey::$slug"] = item
                    }
                    Log.i(TAG, "Loaded ${books.size} annotated books, ${gameByKey.size} games")
                }
            }
        }.onFailure {
            Log.e(TAG, "Failed loading $ASSET_GZ: ${it.message}", it)
            loaded = false
        }
    }

    fun listBooks(context: Context): List<MubuBookMeta> {
        ensureLoaded(context)
        return books.filter { (gamesByBook[it.key]?.size ?: 0) > 0 }
    }

    fun listGames(context: Context, bookKey: String): List<AnnotatedGame> {
        ensureLoaded(context)
        return gamesByBook[bookKey].orEmpty()
    }

    fun totalGames(context: Context): Int {
        ensureLoaded(context)
        return gameByKey.size
    }

    fun findBookTitle(context: Context, bookKey: String): String {
        ensureLoaded(context)
        return books.firstOrNull { it.key == bookKey }?.title ?: bookKey
    }

    fun loadAsXqfManual(context: Context, bookKey: String, slug: String): XQFManual? {
        ensureLoaded(context)
        val g = gameByKey["$bookKey::$slug"] ?: return null
        return runCatching {
            val bookTitle = findBookTitle(context, bookKey)
            val manual = XQFManual()
            manual.setFilename(slug)
            manual.setTitle(g.title)
            manual.setCategory(bookTitle)
            manual.setRed(g.red.ifBlank { "红方" })
            manual.setBlack(g.black.ifBlank { "黑方" })
            manual.setResult(g.result.ifBlank { "·" })
            val intro = buildString {
                append("《$bookTitle》")
                if (g.subGroup.isNotBlank()) append(" · ${g.subGroup}")
                append("（精注 ${g.cardCount} 处")
                if (g.betterCount > 0) append(" · 发现 ${g.betterCount} 处更优解")
                append("）")
                if (g.initEval.isNotBlank()) append("\n初始评估：${g.initEval}")
                if (g.verdictAudit.isNotBlank()) append("\n古谱校勘：${g.verdictAudit}")
                if (g.annotation.isNotBlank()) append("\n${g.annotation}")
            }
            manual.setAnnotation(intro)

            val board = Board()
            if (g.initFen.isNotBlank()) {
                board.restoreFromFEN(g.initFen)
            }
            manual.board = board

            val sim = Board(board)
            var parentNode = manual.getHeadMove()
            for (am in g.moves) {
                val mv = Move(Board(sim))
                if (!mv.fromUCCIString(am.uci)) break
                if (am.comment.isNotBlank()) mv.setComment(am.comment)
                if (!sim.doMove(Move(mv.fromPosition, mv.toPosition, sim))) break

                val node = XQFManual.MoveNode(mv)
                node.setParent(parentNode)
                parentNode.addNextMove(node)
                parentNode = node
            }
            manual
        }.onFailure {
            Log.e(TAG, "Failed converting $bookKey::$slug to XQFManual: ${it.message}", it)
        }.getOrNull()
    }
}
