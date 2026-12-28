package com.zfdang.chess.mubu

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.zfdang.chess.Settings
import com.zfdang.chess.gamelogic.Board
import com.zfdang.chess.gamelogic.Move
import com.zfdang.chess.gamelogic.PvInfo

/**
 * M9 / v2.3 Fullscreen Variation Sandbox (全屏推演沙盘):
 * - Runs completely on an isolated cloned Board (never mutates live game!)
 * - Fullscreen layout with balanced board height so controls are always visible
 * - In-sandbox live Pikafish MultiPV (3-line) hint at ANY sandbox step
 * - Free user move exploration + step-by-step / autoplay + AI explain + Save as Note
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
        onRequestEngineHint: ((Board, (List<PvInfo>) -> Unit) -> Unit)? = null,
        onCancelEngineHint: (() -> Unit)? = null,
    ) {
        val db = MubuMemoryDb.get(activity)
        val baseFen = baseBoard.toFENString()
        db.logEvent(gameId, "SANDBOX_ENTER", basePly, baseFen, "", "pv_count=${pvInfos.size}")

        val density = activity.resources.displayMetrics.density
        val pad = (12 * density).toInt()

        // Full history: boards[0] is baseBoard, boards[i] is after moves[i-1]
        val boards = mutableListOf(Board(baseBoard))
        val moves = mutableListOf<Move>()
        val moveLabels = mutableListOf<String>()
        var cursor = 0
        var autoPlaying = false
        var activePvLabel = "自由推演"
        var isAnalyzing = false

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val outer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F7F3EA"))
        }

        // Apply safe-area insets so fullscreen never collides with status/navigation bars
        ViewCompat.setOnApplyWindowInsetsListener(outer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        // Top Header Bar
        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#FFFFFF"))
            setPadding(pad, (8 * density).toInt(), pad, (8 * density).toInt())
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        titleCol.addView(TextView(activity).apply {
            text = "⚑ 推演沙盘（不影响真实对局）"
            textSize = 15.5f
            paint.isFakeBoldText = true
            setTextColor(Color.parseColor("#2B2118"))
        })
        val statusTv = TextView(activity).apply {
            text = "初始推演局面（第 0 步）"
            textSize = 11.5f
            setTextColor(Color.parseColor("#0F766E"))
        }
        titleCol.addView(statusTv)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val closeBtn = MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "返回对局"
            textSize = 12f
            minWidth = 0
            setPadding(pad, 0, pad, 0)
            setTextColor(Color.parseColor("#8C2D19"))
            setOnClickListener { dialog.dismiss() }
        }
        topBar.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (36 * density).toInt()))
        outer.addView(topBar)

        // Subtle divider
        outer.addView(TextView(activity).apply {
            setBackgroundColor(Color.parseColor("#E3DAC8"))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * density).toInt()))

        // Interactive Board (gets flexible height to fill available space cleanly!)
        val boardWrap = FrameLayout(activity).apply {
            setPadding(pad / 2, pad / 2, pad / 2, pad / 4)
        }
        val sandboxBoard = MubuSandboxView(activity).apply {
            this.isFlipped = isFlipped
            board = Board(baseBoard)
        }
        boardWrap.addView(
            sandboxBoard,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
        )
        outer.addView(
            boardWrap,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        // Bottom Control Sheet (scrollable only if screen is very short)
        val controls = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#FFFFFF"))
            setPadding(pad, (8 * density).toInt(), pad, pad)
        }

        // Row 1: Pikafish live hint button + MultiPV chips
        val pvRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val hintBtn = MaterialButton(activity).apply {
            text = "皮卡鱼提示"
            textSize = 11.5f
            minWidth = 0
            setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
            setBackgroundColor(Color.parseColor("#0F766E"))
            setTextColor(Color.WHITE)
            cornerRadius = (10 * density).toInt()
        }
        if (onRequestEngineHint != null) {
            pvRow.addView(
                hintBtn,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (36 * density).toInt()).apply {
                    marginEnd = (6 * density).toInt()
                }
            )
        }
        val pvChipsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val pvScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(pvChipsRow)
        }
        pvRow.addView(pvScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        controls.addView(pvRow)

        val seqTv = TextView(activity).apply {
            text = "推演序列：（尚未走子）"
            textSize = 11.5f
            setTextColor(Color.parseColor("#475569"))
            maxLines = 2
            setPadding(0, (6 * density).toInt(), 0, (4 * density).toInt())
        }
        controls.addView(seqTv)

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
                "可点上方「皮卡鱼提示」获取 3 路方案，或直接在棋盘上落子假设"
            } else {
                "序列：" + moveLabels.mapIndexed { i, s ->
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

        // Load a PV continuation anchored at an arbitrary prefix snapshot
        fun loadPvLine(
            prefixBoards: List<Board>,
            prefixMoves: List<Move>,
            prefixLabels: List<String>,
            idx: Int,
            pv: PvInfo,
        ) {
            autoPlaying = false
            mainHandler.removeCallbacks(autoRunnable)
            boards.clear(); moves.clear(); moveLabels.clear()
            boards.addAll(prefixBoards.map { Board(it) })
            moves.addAll(prefixMoves)
            moveLabels.addAll(prefixLabels)
            val anchorIdx = boards.size - 1
            var cur = Board(boards.last())
            for (rawMove in pv.pv) {
                if (rawMove?.fromPosition == null || rawMove.toPosition == null) break
                val beforeBoard = Board(cur)
                val mv = Move(rawMove.fromPosition, rawMove.toPosition, beforeBoard)
                val zh = mv.getChsString()
                if (!cur.doMove(Move(rawMove.fromPosition, rawMove.toPosition, cur))) {
                    break
                }
                moves.add(mv)
                moveLabels.add(zh)
                boards.add(Board(cur))
            }
            cursor = if (anchorIdx + 1 < boards.size) anchorIdx + 1 else anchorIdx
            val scoreStr = if (pv.isMate()) "杀${kotlin.math.abs(pv.getScore())}" else String.format("%+.2f", pv.getScore() / 100f)
            activePvLabel = "方案${idx + 1} ($scoreStr)"
            render()
        }

        fun bindPvChips(
            list: List<PvInfo>,
            prefixBoards: List<Board>,
            prefixMoves: List<Move>,
            prefixLabels: List<String>,
            autoLoadFirst: Boolean,
        ) {
            pvChipsRow.removeAllViews()
            val anchorBoard = prefixBoards.last()
            if (list.isEmpty()) {
                pvChipsRow.addView(TextView(activity).apply {
                    text = if (onRequestEngineHint != null) "点左侧「皮卡鱼提示」计算当前局面 3 路着法" else "可直接落子自由推演"
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#6E6454"))
                })
                return
            }
            var loadedFirst = false
            list.take(3).forEachIndexed { idx, pv ->
                if (pv.pv.isEmpty()) return@forEachIndexed
                val firstZh = runCatching {
                    val m = pv.pv[0]
                    Move(m.fromPosition, m.toPosition, anchorBoard).getChsString()
                }.getOrDefault("方案${idx + 1}")
                val chip = MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "方案${idx + 1}: $firstZh"
                    textSize = 11.5f
                    minWidth = 0
                    setPadding((8 * density).toInt(), 0, (8 * density).toInt(), 0)
                    setOnClickListener { loadPvLine(prefixBoards, prefixMoves, prefixLabels, idx, pv) }
                }
                pvChipsRow.addView(
                    chip,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (36 * density).toInt()).apply {
                        marginEnd = (6 * density).toInt()
                    }
                )
                if (autoLoadFirst && !loadedFirst) {
                    loadedFirst = true
                    loadPvLine(prefixBoards, prefixMoves, prefixLabels, idx, pv)
                }
            }
        }

        // Initial PV chips (if user already fetched hints outside)
        bindPvChips(
            list = pvInfos,
            prefixBoards = listOf(Board(baseBoard)),
            prefixMoves = emptyList(),
            prefixLabels = emptyList(),
            autoLoadFirst = pvInfos.isNotEmpty(),
        )

        // In-sandbox live Pikafish hint button
        hintBtn.setOnClickListener {
            val requester = onRequestEngineHint ?: return@setOnClickListener
            if (isAnalyzing) {
                onCancelEngineHint?.invoke()
                isAnalyzing = false
                hintBtn.text = "皮卡鱼提示"
                statusTv.text = "已取消分析"
                return@setOnClickListener
            }
            autoPlaying = false
            mainHandler.removeCallbacks(autoRunnable)
            val snapBoards = boards.take(cursor + 1).map { Board(it) }
            val snapMoves = moves.take(cursor).toList()
            val snapLabels = moveLabels.take(cursor).toList()
            val targetBoard = Board(snapBoards.last())

            isAnalyzing = true
            hintBtn.text = "计算中…点取消"
            statusTv.text = "皮卡鱼正在分析当前推演局面（第 $cursor 步）…"
            requester(targetBoard) { result ->
                isAnalyzing = false
                if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
                    hintBtn.text = "皮卡鱼提示"
                    if (result.isEmpty()) {
                        Toast.makeText(activity, "未能获取推荐走法，请重试", Toast.LENGTH_SHORT).show()
                        render()
                    } else {
                        bindPvChips(result, snapBoards, snapMoves, snapLabels, autoLoadFirst = true)
                        Toast.makeText(activity, "已生成当前局面 ${result.size.coerceAtMost(3)} 路推演方案", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        // Free user move directly inside sandbox board!
        sandboxBoard.onMovePlayed = { mv ->
            autoPlaying = false
            mainHandler.removeCallbacks(autoRunnable)
            if (isAnalyzing) {
                onCancelEngineHint?.invoke()
                isAnalyzing = false
                hintBtn.text = "皮卡鱼提示"
            }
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
            setPadding(0, (4 * density).toInt(), 0, 0)
        }
        fun mkBtn(label: String, action: () -> Unit): MaterialButton =
            MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = label
                textSize = 11.5f
                minWidth = 0
                setPadding((4 * density).toInt(), 0, (4 * density).toInt(), 0)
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
        controls.addView(navRow)

        // Action row: AI Explain + Save as Note
        val actRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (6 * density).toInt(), 0, 0)
        }
        actRow.addView(
            MaterialButton(activity).apply {
                text = "✦ AI 讲解此推演"
                textSize = 12f
                cornerRadius = (10 * density).toInt()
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
                cornerRadius = (10 * density).toInt()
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
        controls.addView(actRow)

        val bottomScroll = ScrollView(activity).apply { addView(controls) }
        outer.addView(bottomScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        dialog.setContentView(outer)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.parseColor("#F7F3EA")))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        dialog.setOnDismissListener {
            autoPlaying = false
            mainHandler.removeCallbacks(autoRunnable)
            if (isAnalyzing) {
                isAnalyzing = false
                onCancelEngineHint?.invoke()
            }
            db.logEvent(gameId, "SANDBOX_EXIT", basePly, baseFen, "", "explored=${moveLabels.size}")
        }

        render()
        dialog.show()
    }
}
