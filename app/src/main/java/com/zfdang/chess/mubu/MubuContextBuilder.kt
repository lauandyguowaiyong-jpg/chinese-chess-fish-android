package com.zfdang.chess.mubu

import android.content.Context
import com.zfdang.chess.Settings

/**
 * Assembles token-budgeted AI context:
 * - 有限记忆 (L0 only): current game moves + undo events + sandbox branch + notes
 * - 全局记忆 (L0 + L1 Top-K + L2): also recalls cross-game memories via SQLite FTS5 & player profile
 */
object MubuContextBuilder {
    // Hard char budgets (approx. 1 CJK char ~ 1 token)
    private const val L0_MAX_CHARS = 900
    private const val L1_MAX_CHARS = 500
    private const val L2_MAX_CHARS = 250

    fun buildContext(
        context: Context,
        settings: Settings?,
        gameId: String,
        fen: String,
        recentMovesZh: List<String>,
        sandboxMovesZh: List<String> = emptyList(),
        origComment: String = "",
        extraQuery: String = "",
        undoMoveZh: String = "",
    ): String {
        val db = MubuMemoryDb.get(context)
        val globalMode = settings?.mubu_global_memory == true
        val sb = StringBuilder()

        // L0: Current game working memory (always included)
        val l0 = StringBuilder()
        if (recentMovesZh.isNotEmpty()) {
            val tail = recentMovesZh.takeLast(14).joinToString(" ")
            l0.appendLine("本局近期走法：$tail")
        }
        if (undoMoveZh.isNotBlank()) {
            l0.appendLine("用户刚悔棋的着法：$undoMoveZh（请结合指出风险或改进思路）")
        }
        if (sandboxMovesZh.isNotEmpty()) {
            l0.appendLine("用户正在推演沙盘假设：${sandboxMovesZh.joinToString(" → ")}")
        }
        val events = db.getRecentEvents(gameId, 12).filter { it.eventType == "UNDO" }
        if (events.isNotEmpty()) {
            l0.appendLine("本局悔棋记录：${events.takeLast(4).joinToString("、") { "第${it.ply}步${it.moveZh}" }}")
        }
        val gameNotes = db.getNotesForGame(gameId).takeLast(6)
        if (gameNotes.isNotEmpty()) {
            l0.appendLine("本局用户批注：")
            gameNotes.forEach { n ->
                val tagStr = if (n.tags.isNotBlank()) "[${n.tags}]" else ""
                l0.appendLine("- 第${n.ply}步 ${n.moveZh}$tagStr：${n.noteText}")
            }
        }
        if (origComment.isNotBlank()) {
            l0.appendLine("原谱注释：${origComment.take(200)}")
        }
        if (l0.isNotEmpty()) {
            sb.appendLine("【当局记忆 L0】")
            sb.appendLine(l0.toString().trim().take(L0_MAX_CHARS))
        }

        // L1 & L2: Only when 全局记忆 is explicitly enabled
        if (globalMode) {
            val profileLines = db.listProfile()
            if (profileLines.isNotEmpty()) {
                val l2 = profileLines.joinToString("；") { it.second }.take(L2_MAX_CHARS)
                sb.appendLine()
                sb.appendLine("【棋风画像 L2】")
                sb.appendLine(l2)
            }
            val queryTerms = buildString {
                append(extraQuery)
                if (recentMovesZh.isNotEmpty()) append(" ").append(recentMovesZh.takeLast(4).joinToString(" "))
                if (sandboxMovesZh.isNotEmpty()) append(" ").append(sandboxMovesZh.takeLast(2).joinToString(" "))
            }.trim()
            val recalled = db.listMemories(query = queryTerms, onlyEnabled = true, limit = 5)
            if (recalled.isNotEmpty()) {
                val l1 = recalled.joinToString("\n") { m ->
                    val tag = if (m.tags.isNotBlank()) "[${m.tags}]" else ""
                    "- ${m.title}$tag：${m.content.take(90)}"
                }.take(L1_MAX_CHARS)
                sb.appendLine()
                sb.appendLine("【跨局参考记忆 L1】")
                sb.appendLine(l1)
            }
        } else {
            sb.appendLine()
            sb.appendLine("（当前为有限记忆模式：仅使用当局信息）")
        }

        return sb.toString().trim()
    }
}
