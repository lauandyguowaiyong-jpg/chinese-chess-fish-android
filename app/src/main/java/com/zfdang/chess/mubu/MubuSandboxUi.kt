package com.zfdang.chess.mubu

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.Settings
import com.zfdang.chess.gamelogic.Board
import com.zfdang.chess.gamelogic.Move
import com.zfdang.chess.gamelogic.PvInfo

/**
 * M9 Variation Sandbox (推演沙盘):
 * - Runs completely on an isolated cloned Board (never mutates live game!)
 * - Supports stepping through Pikafish MultiPV lines (prev/next/autoplay)
 * - Supports free user move exploration directly on the mini board
 * - Supports live AI coaching inside the sandbox with full L0/L1/L2 context
 */
object MubuSandboxUi {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun showSandboxDialog(
        activity: Activity,
        baseBoard: Board,
        pvInfos: List<PvInfo>,
        settings: Settings?,
        gameId: String,
        gameTitle: String,
        basePly: Int,
        isFlipped: Boolean,
        recentMovesZh: List<String>,
    ) {
        val db = MubuMemoryDb.get(activity)
        val baseFen = baseBoard.toFENString()
        db.logEvent(gameId, "SANDBOX_ENTER", basePly, baseFen, "", "pv_count=${pvInfos.size}")

        val density = activity.resources.displayMetrics.density
        val pad = (12 * density).toInt()

        // Sandbox history: boards[0] is baseBoard, boards[i] is after lineMoves[i-1]
        val boards = mutableListOf(Board(baseBoard))
        val moves = mutableListOf<Move>()
        val moveLabels = mutableListOf<String>()
        var cursor = 0
        var autoPlaying = false
        var activePvLabel = "自由推演"

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        // Amber banner clearly signaling sandbox isolation
        val bannerTv = TextView(activity).apply {
            text = "⚑ 推演沙盘（不影响真实对局） · 可点选推荐方案或直接落子假设"
            textSize = 12f
            setTextColor(Color.parseColor("#7C4200"))
            setBackgroundColor(Color.parseColor("#FEF3DF"))
            setPadding(pad / 2, pad / 3, pad / 2, pad / 3)
        }
        root.addView(bannerTv)

        val statusTv = TextView(activity).apply {
            text = "初始推演局面（第 0 步）"
            textSize = 12.5f
            setTextColor(Color.parseColor("#0F766E"))
            setPadding(0, pad / 2, 0, pad / 4)
        }
        root.addView(statusTv)

        val pvChipsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val pvScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(pvChipsRow)
        }
        root.addView(pvScroll)

        val sandboxBoard = MubuSandboxView(activity).apply {
            this.isFlipped = isFlipped
            board = Board(baseBoard)
        }
        root.addView(
            sandboxBoard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = pad / 2
            }
        )

        val seqTv = TextView(activity).apply {
            text = "推演序列：（尚未走子）"
            textSize = 12f
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, pad / 2, 0, pad / 3)
        }
        root.addView(seqTv)

        fun render() {
            sandboxBoard.board = Board(boards[cursor])
            sandboxBoard.selectedPos = null
            if (cursor > 0) {
                sandboxBoard.lastMoveFrom = moves[cursor - 1].fromPosition
                sandboxBoard.lastMoveTo = moves[cursor - 1].toPosition
            } else {
                sandboxBoard.lastMoveFrom = null
                sandboxBoard.lastMoveTo = null
            }
            val sideZh = if (boards[cursor].bRedGo) "红方走" else "黑方走"
            statusTv.text = "$activePvLabel ｜ 第 $cursor / ${moves.size} 步 ｜ $sideZh"
            seqTv.text = if (moveLabels.isEmpty()) {
                "推演序列：（可点上方方案，或直接在棋盘上点子推演）"
            } else {
                "推演序列：" + moveLabels.mapIndexed { i, s ->
                    if (i + 1 == cursor) "【${i + 1}.$s】" else "${i + 1}.$s"
                }.joinToString(" → ")
            }
        }

        val autoRunnable = object : Runnable {
            override fun run() {
                if (!autoPlaying || activity.isFinishing || activity.isDestroyed) return
                if (cursor < moves.size) {
                    cursor++
                    render()
                    mainHandler.postDelayed(this, 1000)
                } else {
                    autoPlaying = false
                }
            }
        }

        fun loadPvLine(idx: Int, pv: PvInfo) {
            autoPlaying = false
            mainHandler.removeCallbacks(autoRunnable)
            boards.clear(); moves.clear(); moveLabels.clear()
            boards.add(Board(baseBoard))
            var cur = Board(baseBoard)
            for (rawMove in pv.pv) {
                val mv = Move(rawMove.fromPosition, rawMove.toPosition, cur)
                val zh = mv.getChsString()
                val next = Board(cur)
                val mvNext = Move(rawMove.fromPosition, rawMove.toPosition, next)
                next.doMove(mvNext)
                moves.add(mv)
                moveLabels.add(zh)
                boards.add(next)
                cur = next
            }
            cursor = if (moves.isNotEmpty()) 1 else 0
            val scoreStr = if (pv.isMate()) "杀${kotlin.math.abs(pv.getScore())}" else String.format("%+.2f", pv.getScore() / 100f)
            activePvLabel = "引擎方案${idx + 1} ($scoreStr)"
            render()
        }

        // Populate MultiPV chips
        if (pvInfos.isEmpty()) {
            pvChipsRow.addView(TextView(activity).apply {
                text = "提示：先在对弈界面点「提示」可加载 3 路引擎方案；当前可直接落子自由推演。"
                textSize = 11.5f
                setTextColor(Color.parseColor("#6E6454"))
            })
        } else {
            pvInfos.take(3).forEachIndexed { idx, pv ->
                if (pv.pv.isEmpty()) return@forEachIndexed
                val firstZh = runCatching {
                    val m = pv.pv[0]
                    Move(m.fromPosition, m.toPosition, baseBoard).getChsString()
                }.getOrDefault("方案${idx + 1}")
                val chip = MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "方案${idx + 1}: $firstZh"
                    textSize = 12f
                    minWidth = 0
                    setPadding(pad / 2, 0, pad / 2, 0)
                    setOnClickListener { loadPvLine(idx, pv) }
                }
                pvChipsRow.addView(
                    chip,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (36 * density).toInt()).apply {
                        marginEnd = (6 * density).toInt()
                    }
                )
            }
            // Auto-load PV1 on enter so user immediately sees "下一步" working!
            loadPvLine(0, pvInfos[0])
        }

        // Free user move directly inside sandbox board!
        sandboxBoard.onMovePlayed = { mv ->
            autoPlaying = false
            mainHandler.removeCallbacks(autoRunnable)
            // Truncate forward branch if stepping from middle
            while (boards.size > cursor + 1) boards.removeAt(boards.size - 1)
            while (moves.size > cursor) moves.removeAt(moves.size - 1)
            while (moveLabels.size > cursor) moveLabels.removeAt(moveLabels.size - 1)

            val cur = Board(boards[cursor])
            val zh = Move(mv.fromPosition, mv.toPosition, cur).getChsString()
            val next = Board(cur)
            next.doMove(Move(mv.fromPosition, mv.toPosition, next))
            moves.add(mv)
            moveLabels.add(zh)
            boards.add(next)
            cursor++
            activePvLabel = "自由推演"
            db.logEvent(gameId, "SANDBOX_MOVE", basePly + cursor, next.toFENString(), zh, "")
            render()
        }

        // Stepper controls
        val navRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, pad / 3, 0, 0)
        }
        fun mkBtn(label: String, action: () -> Unit): MaterialButton =
            MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = label
                textSize = 12f
                minWidth = 0
                setPadding(pad / 2, 0, pad / 2, 0)
                setOnClickListener { action() }
                layoutParams = LinearLayout.LayoutParams(0, (38 * density).toInt(), 1f).apply {
                    marginEnd = (4 * density).toInt()
                }
            }
        navRow.addView(mkBtn("|◀") { autoPlaying = false; mainHandler.removeCallbacks(autoRunnable); cursor = 0; render() })
        navRow.addView(mkBtn("◀ 上步") { autoPlaying = false; mainHandler.removeCallbacks(autoRunnable); if (cursor > 0) { cursor--; render() } })
        navRow.addView(mkBtn("▶ 下步") { autoPlaying = false; mainHandler.removeCallbacks(autoRunnable); if (cursor < moves.size) { cursor++; render() } })
        navRow.addView(mkBtn("▶|") { autoPlaying = false; mainHandler.removeCallbacks(autoRunnable); cursor = moves.size; render() })
        navRow.addView(mkBtn("⏯ 自动") {
            autoPlaying = !autoPlaying
            if (autoPlaying) {
                if (cursor >= moves.size) cursor = 0
                mainHandler.post(autoRunnable)
            } else {
                mainHandler.removeCallbacks(autoRunnable)
            }
        })
        root.addView(navRow)

        // Action row: AI Explain + Save as Note
        val actRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, pad / 3, 0, 0)
        }
        actRow.addView(
            MaterialButton(activity).apply {
                text = "✦ AI 讲解此推演"
                textSize = 12f
                setBackgroundColor(Color.parseColor("#8C2D19"))
                setTextColor(Color.WHITE)
                setOnClickListener {
                    val activeSeq = moveLabels.take(cursor)
                    MubuCoachUi.requestLiveExplanation(
                        activity = activity,
                        settings = settings,
                        gameId = gameId,
                        fen = boards[cursor].toFENString(),
                        gameTitle = "$gameTitle（推演）",
                        ply = basePly,
                        recentMovesZh = recentMovesZh,
                        sandboxMovesZh = activeSeq,
                        origComment = "",
                    ) { ann ->
                        MubuCoachUi.showAnnotationDialog(activity, ann, "", {}, false)
                    }
                }
            },
            LinearLayout.LayoutParams(0, (40 * density).toInt(), 1f).apply { marginEnd = (6 * density).toInt() }
        )
        actRow.addView(
            MaterialButton(activity).apply {
                text = "✎ 存为批注"
                textSize = 12f
                setBackgroundColor(Color.parseColor("#0F766E"))
                setTextColor(Color.WHITE)
                setOnClickListener {
                    val prefill = if (moveLabels.isNotEmpty()) "推演（$activePvLabel）：${moveLabels.joinToString("→")}" else ""
                    MubuMemoryUi.showAddNoteDialog(
                        activity = activity,
                        gameId = gameId,
                        sourceType = "sandbox",
                        ply = basePly,
                        fen = baseFen,
                        moveZh = moveLabels.firstOrNull().orEmpty(),
                        prefillText = prefill,
                    )
                }
            },
            LinearLayout.LayoutParams(0, (40 * density).toInt(), 1f)
        )
        root.addView(actRow)

        render()

        val scroll = ScrollView(activity).apply { addView(root) }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("推演沙盘")
            .setView(scroll)
            .setPositiveButton("↩ 返回对局") { _, _ ->
                autoPlaying = false
                mainHandler.removeCallbacks(autoRunnable)
                db.logEvent(gameId, "SANDBOX_EXIT", basePly, baseFen, "", "explored=${moveLabels.size}")
            }
            .create()
        dialog.setOnDismissListener {
            autoPlaying = false
            mainHandler.removeCallbacks(autoRunnable)
        }
        dialog.show()
    }
}
