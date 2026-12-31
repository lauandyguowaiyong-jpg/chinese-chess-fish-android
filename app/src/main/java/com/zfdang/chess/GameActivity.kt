package com.zfdang.chess

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.DialogInterface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import com.github.mikephil.charting.components.Description
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.adapters.HistoryAndTrendAdapter
import com.zfdang.chess.controllers.ControllerListener
import com.zfdang.chess.controllers.GameController
import com.zfdang.chess.databinding.ActivityGameBinding
import com.zfdang.chess.gamelogic.GameStatus
import com.zfdang.chess.mubu.MubuAnnotationStore
import com.zfdang.chess.mubu.MubuArrowOverlayView
import com.zfdang.chess.mubu.MubuClockController
import com.zfdang.chess.mubu.MubuCoachUi
import com.zfdang.chess.mubu.MubuMemoryDb
import com.zfdang.chess.mubu.MubuMemoryUi
import com.zfdang.chess.mubu.MubuPersonalManuals
import com.zfdang.chess.mubu.MubuSandboxUi
import com.zfdang.chess.openbook.BHOpenBook
import com.zfdang.chess.views.ChessView

class GameActivity() : AppCompatActivity(), View.OnTouchListener, ControllerListener,
    View.OnClickListener, SettingDialogFragment.SettingDialogListener {

    private val MIN_CLICK_DELAY_TIME: Int = 100
    private var curClickTime: Long = 0
    private var lastClickTime: Long = 0

    private lateinit var binding: ActivityGameBinding
    private lateinit var chessLayout: FrameLayout
    private lateinit var chessView: ChessView
    private lateinit var mubuOverlay: MubuArrowOverlayView
    private lateinit var mubuClock: MubuClockController
    private lateinit var historyAndTrendAdapter: HistoryAndTrendAdapter
    private lateinit var controller: GameController
    private lateinit var soundPlayer: SoundPlayer
    private lateinit var bhBook: BHOpenBook

    private var isFromManual = false
    private var currentGameId = "game_${System.currentTimeMillis()}"
    private var isHistoryExpanded = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashRecorder()

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding = ActivityGameBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.zfdang.chess.utils.WindowInsetsUtil.apply(this, binding.root) {
            binding.root.post { fitBoardToScreen() }
        }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { saveThenExit() }
        })
        binding.historyHeader.setOnClickListener {
            setHistoryExpanded(!isHistoryExpanded)
        }
        binding.morebt.setOnClickListener {
            val expanded = binding.advancedTools.visibility != View.VISIBLE
            binding.advancedTools.visibility = if (expanded) View.VISIBLE else View.GONE
            binding.morebt.text = if (expanded) "收起更多棋局工具  ▴" else "更多棋局工具  ▾"
        }

        binding.root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                binding.root.post { fitBoardToScreen() }
            }
        }

        controller = GameController(this)
        controller.loadGameStatus()

        chessLayout = binding.chesslayout
        chessView = ChessView(this, controller)
        chessView.isFlipped = !controller.isHumanRed()
        chessLayout.addView(chessView)
        chessView.setOnTouchListener(this)

        mubuOverlay = MubuArrowOverlayView(this)
        mubuOverlay.isFlipped = chessView.isFlipped
        chessLayout.addView(mubuOverlay)
        MubuAnnotationStore.ensureLoaded(this)

        bhBook = BHOpenBook(this)

        val buttons = listOf(
            binding.playerbt,
            binding.playerbackbt,
            binding.playerforwardbt,
            binding.autoplaybt,
            binding.optionbt,
            binding.newbt,
            binding.backbt,
            binding.helpbt,
            binding.mubuSaveBt,
            binding.trendsbt,
            binding.exitbt,
            binding.choice1bt,
            binding.choice2bt,
            binding.choice3bt,
            binding.mubuFlipBt,
            binding.mubuAiBt,
            binding.mubuSandboxBt,
            binding.mubuNoteBt,
            binding.mubuMemBt,
        )
        for (button in buttons) {
            button.setOnClickListener(this)
        }

        soundPlayer = SoundPlayer(this, controller)

        val historyTable = binding.historyTable
        val chart = binding.trendchart
        historyAndTrendAdapter = HistoryAndTrendAdapter(this, historyTable, chart, controller)
        updateGameHistory()

        chart.description = Description().apply { text = "" }
        val xAxis = chart.xAxis
        xAxis.setGranularityEnabled(true)
        xAxis.position = com.github.mikephil.charting.components.XAxis.XAxisPosition.BOTTOM
        xAxis.granularity = 1f
        chart.axisLeft.setDrawGridLines(false)
        chart.axisLeft.setDrawZeroLine(true)
        chart.axisRight.setDrawGridLines(false)

        binding.autoplaybt.setImageResource(if (controller.isAutoPlay) R.drawable.play_circle else R.drawable.pause_circle)
        binding.playerbt.setImageResource(if (controller.isComputerPlaying) R.drawable.computer else R.drawable.person)

        updateMemoryChip()
        initMubuClockAndTip()
        showCrashReportIfAny()
        if (controller.isRedTurn) {
            setStatusText("等待红方走棋")
        } else if (controller.isBlackTurn) {
            setStatusText("等待黑方走棋")
        }

        val fenString = intent.getStringExtra("FENString")
        if (fenString != null) {
            controller.startFENGame(fenString)
            isFromManual = true
            controller.toggleComputerAutoPlay()
            binding.autoplaybt.setImageResource(R.drawable.pause_circle)
        } else if (controller.isComputerPlaying && controller.isAutoPlay && controller.isComputerTurn()) {
            Handler(Looper.getMainLooper()).postDelayed({
                if (!isFinishing && !isDestroyed && controller.isComputerTurn()) {
                    controller.computerForward()
                }
            }, 900)
        }
    }

    private fun updateMemoryChip() {
        val global = controller.settings?.mubu_global_memory == true
        binding.mubuMemBt.text = if (global) "记忆:全局" else "记忆:当局"
    }

    private fun recentMovesZh(): List<String> = controller.game.history.map { it.chsString }

    private fun applyFlipState(flipped: Boolean) {
        chessView.isFlipped = flipped
        mubuOverlay.isFlipped = flipped
    }

    override fun onTouch(v: View?, event: MotionEvent?): Boolean {
        if (event == null) return false
        if (event.action != MotionEvent.ACTION_UP) return true
        lastClickTime = System.currentTimeMillis()
        if (lastClickTime - curClickTime < MIN_CLICK_DELAY_TIME) return true
        curClickTime = lastClickTime
        v?.performClick()
        val pos = chessView.getPosByCoord(event.x, event.y) ?: return true
        try {
            controller.touchPosition(pos)
        } catch (t: Throwable) {
            reportInlineError("touchPosition", t)
        }
        return true
    }

    private fun fitBoardToScreen() {
        val content = binding.gameContent
        var fixedHeight = content.paddingTop + content.paddingBottom
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            if (child === binding.chesslayout || child === binding.advancedTools) continue
            val margins = child.layoutParams as ViewGroup.MarginLayoutParams
            fixedHeight += child.measuredHeight + margins.topMargin + margins.bottomMargin
        }
        val boardParams = binding.chesslayout.layoutParams as ViewGroup.MarginLayoutParams
        val available = binding.root.height - binding.root.paddingTop - binding.root.paddingBottom - fixedHeight - boardParams.topMargin - boardParams.bottomMargin
        val fullWidthHeight = (content.width - content.paddingLeft - content.paddingRight) * ChessView.BOARD_HEIGHT / ChessView.BOARD_WIDTH
        val height = minOf(fullWidthHeight, available.coerceAtLeast((220 * resources.displayMetrics.density).toInt()))
        if (boardParams.height != height) {
            boardParams.height = height
            binding.chesslayout.layoutParams = boardParams
        }
    }

    private fun setHistoryExpanded(expanded: Boolean) {
        isHistoryExpanded = expanded
        binding.historyBody.visibility = if (expanded) View.VISIBLE else View.GONE
        binding.historyToggleTv.text = if (expanded) "收起 ▴" else "展开 ▾"
        binding.root.post { fitBoardToScreen() }
    }

    private fun showSaveManualDialog() {
        val steps = controller.game.history.size
        if (steps == 0) {
            Toast.makeText(this, "当前尚未落子，暂无需保存", Toast.LENGTH_SHORT).show()
            return
        }
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val timeStr = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date())
        val sideNote = when {
            !controller.isComputerPlaying -> "双人对弈"
            controller.isHumanRed() -> "我执红"
            else -> "我执黑"
        }
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val titleInput = EditText(this).apply {
            setText("对弈 $timeStr（$sideNote）")
            hint = "输入棋谱名称"
            setSelection(text.length)
        }
        layout.addView(titleInput)

        val results = arrayOf("未完", "红胜", "黑胜", "和棋")
        var pickedResult = 0
        val rg = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.HORIZONTAL
            setPadding(0, pad / 2, 0, 0)
        }
        results.forEachIndexed { idx, label ->
            val rb = android.widget.RadioButton(this).apply {
                text = label
                isChecked = idx == 0
                setOnClickListener { pickedResult = idx }
            }
            rg.addView(rb, android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        layout.addView(rg)

        MaterialAlertDialogBuilder(this)
            .setTitle("保存到个人棋谱（共 $steps 步）")
            .setMessage("个人棋谱独立保存在「棋谱 → 个人棋谱」中，与经典棋谱分开管理，并会自动带上本局批注。")
            .setView(layout)
            .setPositiveButton("保存") { _, _ ->
                val redName = when {
                    !controller.isComputerPlaying -> "红方"
                    controller.isHumanRed() -> "我（红）"
                    else -> "电脑（${Settings.skillLabel(controller.settings.skill_level)}）"
                }
                val blackName = when {
                    !controller.isComputerPlaying -> "黑方"
                    controller.isHumanRed() -> "电脑（${Settings.skillLabel(controller.settings.skill_level)}）"
                    else -> "我（黑）"
                }
                runCatching {
                    MubuPersonalManuals.saveGame(
                        context = this,
                        title = titleInput.text.toString(),
                        redName = redName,
                        blackName = blackName,
                        result = results[pickedResult],
                        game = controller.game,
                        gameId = currentGameId,
                    )
                }.onSuccess {
                    Toast.makeText(this, "已保存到「棋谱 → 个人棋谱」", Toast.LENGTH_LONG).show()
                }.onFailure { err ->
                    Toast.makeText(this, "保存失败：${err.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun updateGameHistory() {
        runCatching {
            historyAndTrendAdapter.update()
        }.onFailure { err ->
            Log.e("GameActivity", "historyAndTrendAdapter.update failed", err)
        }
        val noteCount = runCatching {
            MubuMemoryDb.get(this).getNotesForGame(currentGameId).size
        }.getOrDefault(0)
        val stepCount = controller.game.history.size
        val noteSuffix = if (noteCount > 0) " · 批注$noteCount" else ""
        val stepSuffix = if (stepCount > 0) "（${stepCount}步$noteSuffix）" else if (noteCount > 0) "（批注$noteCount）" else ""
        binding.historyTitle.text = if (controller.isShowTrends) "局势评估$stepSuffix" else "棋局记录$stepSuffix"
        binding.historyBody.visibility = if (isHistoryExpanded) View.VISIBLE else View.GONE
        binding.historyToggleTv.text = if (isHistoryExpanded) "收起 ▴" else "展开 ▾"
        binding.historyEmpty.visibility =
            if (controller.game.history.isEmpty() && !controller.isShowTrends) View.VISIBLE else View.GONE
        binding.trendchart.visibility = if (controller.isShowTrends) View.VISIBLE else View.GONE
        binding.historyscroll.visibility = if (controller.isShowTrends) View.GONE else View.VISIBLE
    }

    private fun showCrashReportIfAny() {
        val f = java.io.File(filesDir, "mubu_last_crash.txt")
        if (!f.isFile) return
        val trace = runCatching { f.readText(Charsets.UTF_8) }.getOrDefault("")
        runCatching { f.delete() }
        if (trace.isBlank()) return
        MaterialAlertDialogBuilder(this)
            .setTitle("检测到上次闪退日志")
            .setMessage(trace.take(1500))
            .setPositiveButton("复制日志") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("MubuCrash", trace))
                Toast.makeText(this, "已复制崩溃日志，可贴给助手秒修", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun installCrashRecorder() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = java.io.StringWriter()
                throwable.printStackTrace(java.io.PrintWriter(sw))
                java.io.File(filesDir, "mubu_last_crash.txt").writeText(
                    "Thread: ${thread.name}\n${sw.toString()}",
                    Charsets.UTF_8
                )
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    private fun reportInlineError(where: String, err: Throwable) {
        Log.e("GameActivity", "Error in $where", err)
        val msg = "$where: ${err.javaClass.simpleName}: ${err.message}\n${err.stackTrace.take(5).joinToString("\n")}"
        runOnUIThread {
            if (!isFinishing && !isDestroyed) {
                MaterialAlertDialogBuilder(this)
                    .setTitle("发生异常（已拦截防闪退）")
                    .setMessage(msg)
                    .setPositiveButton("复制详情") { _, _ ->
                        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("MubuError", msg))
                    }
                    .setNegativeButton("关闭", null)
                    .show()
            }
        }
    }

    fun setStatusText(text: String) {
        binding.statustv.text = text
        binding.opponentLabel.text = when {
            !controller.isComputerPlaying -> "双人对弈 · 人工执棋"
            controller.isHumanRed() -> "你执红 · 电脑执黑（${Settings.skillLabel(controller.settings.skill_level)}）"
            else -> "你执黑 · 电脑执红（${Settings.skillLabel(controller.settings.skill_level)}）"
        }
    }

    fun showNewGameConfirmDialog() {
        val options = arrayOf(
            "我执红（先手，电脑执黑）",
            "我执黑（后手，电脑执红先走）",
            "双人对弈（红黑均由人走）",
        )
        var picked = when {
            !controller.isComputerPlaying -> 2
            controller.isHumanRed() -> 0
            else -> 1
        }
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("开始新的一局")
            .setSingleChoiceItems(options, picked) { _, which -> picked = which }
            .setPositiveButton("开始新局") { _, _ ->
                currentGameId = "game_${System.currentTimeMillis()}"
                when (picked) {
                    0 -> {
                        controller.isComputerPlaying = true
                        controller.settings.human_plays_red = true
                        controller.settings.saveSettings()
                        applyFlipState(false)
                    }
                    1 -> {
                        controller.isComputerPlaying = true
                        controller.settings.human_plays_red = false
                        controller.settings.saveSettings()
                        applyFlipState(true)
                    }
                    2 -> {
                        controller.isComputerPlaying = false
                    }
                }
                binding.playerbt.setImageResource(if (controller.isComputerPlaying) R.drawable.computer else R.drawable.person)
                controller.startNewGame()
                if (::mubuClock.isInitialized) mubuClock.reset(true)
                mubuOverlay.clear()
                updateGameHistory()
                binding.choice1bt.visibility = View.GONE
                binding.choice2bt.visibility = View.GONE
                binding.choice3bt.visibility = View.GONE
                setStatusText(if (controller.isHumanRed() || !controller.isComputerPlaying) "新局开始，红方先走" else "新局开始，你执黑，电脑执红先走…")

                if (controller.isComputerPlaying && controller.isAutoPlay && controller.isComputerTurn()) {
                    Handler(Looper.getMainLooper()).postDelayed({
                        if (!isFinishing && !isDestroyed && controller.isComputerTurn()) {
                            controller.computerForward()
                        }
                    }, 800)
                }
            }
            .setNegativeButton("继续对弈", null)
            .show()
    }

    fun saveThenExit() {
        controller.close()
        if (!isFromManual) controller.saveGameStatus()
        finish()
    }

    private fun triggerAiExplain(undoMoveZh: String = "") {
        val fen = controller.game.currentBoard.toFENString()
        val cached = MubuAnnotationStore.findByFen(this, fen)
        if (cached != null && undoMoveZh.isBlank()) {
            MubuCoachUi.showAnnotationDialog(
                activity = this,
                ann = cached,
                origComment = "",
                arrowsVisible = mubuOverlay.showArrows,
                onToggleArrows = { mubuOverlay.showArrows = !mubuOverlay.showArrows },
            )
            return
        }
        val title = if (controller.isHumanRed()) "人机对弈(我执红)" else "人机对弈(我执黑)"
        MubuCoachUi.requestLiveExplanation(
            activity = this,
            settings = controller.settings,
            gameId = currentGameId,
            fen = fen,
            gameTitle = title,
            ply = controller.game.history.size,
            origComment = "",
            recentMovesZh = recentMovesZh(),
            undoMoveZh = undoMoveZh,
        ) { ann ->
            MubuCoachUi.showAnnotationDialog(
                activity = this,
                ann = ann,
                origComment = "",
                arrowsVisible = mubuOverlay.showArrows,
                onToggleArrows = { mubuOverlay.showArrows = !mubuOverlay.showArrows },
            )
        }
    }

    override fun onClick(v: View?) {
        when (v) {
            binding.mubuFlipBt -> {
                val next = !chessView.isFlipped
                applyFlipState(next)
                Toast.makeText(this, if (next) "已翻转为黑方视角" else "已翻转为红方视角", Toast.LENGTH_SHORT).show()
            }
            binding.mubuAiBt -> triggerAiExplain()
            binding.mubuSandboxBt -> {
                MubuSandboxUi.showSandboxDialog(
                    activity = this,
                    baseBoard = controller.game.currentBoard,
                    pvInfos = controller.getSuggestedPVsSnapshot(),
                    settings = controller.settings,
                    gameId = currentGameId,
                    gameTitle = if (controller.isHumanRed()) "对弈(我执红)" else "对弈(我执黑)",
                    basePly = controller.game.history.size,
                    isFlipped = chessView.isFlipped,
                    recentMovesZh = recentMovesZh(),
                    onRequestEngineHint = { targetBoard, callback ->
                        controller.analyzeBoardMultiPV(targetBoard, 3) { pvs -> callback(pvs) }
                    },
                    onCancelEngineHint = { controller.cancelSandboxAnalysis() },
                )
            }
            binding.mubuNoteBt -> {
                val ply = controller.game.history.size
                val lastZh = controller.game.lastMoveDesc
                MubuMemoryUi.showAddNoteDialog(
                    activity = this,
                    gameId = currentGameId,
                    sourceType = "game",
                    ply = ply,
                    fen = controller.game.currentBoard.toFENString(),
                    moveZh = lastZh,
                ) { updateGameHistory() }
            }
            binding.mubuMemBt -> {
                MubuMemoryUi.showMemoryManagerDialog(this, controller.settings) {
                    updateMemoryChip()
                    setStatusText(if (controller.settings.mubu_global_memory) "已开启全局记忆" else "已切回当局有限记忆")
                }
            }
            binding.playerbt -> {
                controller.toggleComputer()
                binding.playerbt.setImageResource(if (controller.isComputerPlaying) R.drawable.computer else R.drawable.person)
                setStatusText(if (controller.isComputerPlaying) "已切换为人机对弈" else "已切换为双人对弈")
            }
            binding.playerbackbt, binding.backbt -> {
                val ok = controller.stepBack()
                if (ok) {
                    val undone = controller.lastUndoneRecord
                    if (undone != null) {
                        MubuMemoryDb.get(this).logEvent(
                            currentGameId, "UNDO", controller.game.history.size + 1,
                            controller.game.currentBoard.toFENString(), undone.chsString, ""
                        )
                        // M11: gentle undo coaching hint
                        Toast.makeText(this, "已记录悔棋：${undone.chsString}（点「✦ AI 讲解」可复盘）", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            binding.playerforwardbt -> controller.computerForward()
            binding.autoplaybt -> {
                controller.toggleComputerAutoPlay()
                binding.autoplaybt.setImageResource(if (controller.isAutoPlay) R.drawable.play_circle else R.drawable.pause_circle)
                setStatusText(if (controller.isAutoPlay) "已开启电脑自动应子" else "已暂停电脑自动应子")
                if (controller.isAutoPlay && controller.isComputerTurn()) {
                    controller.computerForward()
                }
            }
            binding.optionbt -> {
                val dialog = SettingDialogFragment()
                dialog.setController(controller)
                dialog.listener = this
                dialog.setEngineInfo(controller.engineInfo)
                dialog.show(supportFragmentManager, "CustomDialog")
            }
            binding.newbt -> showNewGameConfirmDialog()
            binding.mubuSaveBt -> showSaveManualDialog()
            binding.helpbt -> {
                setStatusText("正在计算 3 路推荐变化…")
                controller.playerAskForHelp()
            }
            binding.trendsbt -> {
                controller.toggleShowTrends()
                binding.trendsbt.setImageResource(if (controller.isShowTrends) R.drawable.trend else R.drawable.history)
                if (!isHistoryExpanded) setHistoryExpanded(true)
                updateGameHistory()
            }
            binding.exitbt -> saveThenExit()
            binding.choice1bt -> { hideChoices(); controller.selectMultiPV(0) }
            binding.choice2bt -> { hideChoices(); controller.selectMultiPV(1) }
            binding.choice3bt -> { hideChoices(); controller.selectMultiPV(2) }
        }
    }

    private fun hideChoices() {
        binding.choice1bt.visibility = View.GONE
        binding.choice2bt.visibility = View.GONE
        binding.choice3bt.visibility = View.GONE
    }

    override fun onGameEvent(status: GameStatus?, message: String?) {
        runOnUIThread {
            try {
                when (status) {
                    GameStatus.ILLEGAL -> { message?.let { setStatusText(it) }; runCatching { soundPlayer.illegal() } }
                    GameStatus.MOVE -> {
                        message?.let { setStatusText(it) }
                        runCatching { soundPlayer.move() }
                        hideChoices()
                        if (::mubuClock.isInitialized) {
                            mubuClock.onMoveCompleted(controller.isRedTurn)
                        }
                        val last = controller.game.lastMoveDesc.orEmpty()
                        if (last.isNotBlank() && !message.orEmpty().startsWith("已悔棋")) {
                            runCatching {
                                MubuMemoryDb.get(this).logEvent(
                                    currentGameId, "MOVE", controller.game.history.size,
                                    controller.game.currentBoard.toFENString(), last, ""
                                )
                            }
                        }
                    }
                    GameStatus.CAPTURE -> { message?.let { setStatusText(it) }; runCatching { soundPlayer.capture() } }
                    GameStatus.CHECK -> { message?.let { setStatusText(it) }; runCatching { soundPlayer.check() } }
                    GameStatus.CHECKMATE -> { message?.let { setStatusText(it) }; runCatching { soundPlayer.checkmate() } }
                    GameStatus.SELECT -> { message?.let { setStatusText(it) }; runCatching { soundPlayer.select() } }
                    GameStatus.WIN, GameStatus.LOSE, GameStatus.DRAW, GameStatus.ENGINE -> message?.let { setStatusText(it) }
                    null -> return@runOnUIThread
                    GameStatus.MULTIPV -> {
                        message?.let { setStatusText(it) }
                        binding.choice1bt.visibility = View.VISIBLE
                        if (controller.getMultiPVSize() >= 2) binding.choice2bt.visibility = View.VISIBLE
                        if (controller.getMultiPVSize() >= 3) binding.choice3bt.visibility = View.VISIBLE
                        runCatching { soundPlayer.ready() }
                    }
                    GameStatus.UPDATEUI -> message?.let { setStatusText(it) }
                }
                updateGameHistory()
            } catch (t: Throwable) {
                reportInlineError("onGameEvent($status)", t)
            }
        }
    }

    override fun onPause() {
        if (::mubuClock.isInitialized) mubuClock.pause()
        super.onPause()
    }

    override fun onDestroy() {
        if (::mubuClock.isInitialized) mubuClock.release()
        if (::controller.isInitialized) controller.close()
        if (::soundPlayer.isInitialized) soundPlayer.release()
        super.onDestroy()
    }

    override fun onGameEvent(event: GameStatus?) {
        onGameEvent(event, null)
    }

    override fun runOnUIThread(runnable: Runnable?) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) runnable?.run()
        }
    }

    override fun onDialogPositiveClick() {
        updateMemoryChip()
        syncPlayTipUi()
        if (::mubuClock.isInitialized) mubuClock.reset(controller.isRedTurn)
        applyFlipState(!controller.isHumanRed() && controller.isComputerPlaying)
        setStatusText("设置已保存")
    }

    private fun initMubuClockAndTip() {
        mubuClock = MubuClockController(
            activity = this,
            settings = controller.settings,
            onTick = { renderMubuClock() },
            onTimeout = { redTimedOut ->
                val msg = if (redTimedOut) "红方用时耗尽（超时判负）" else "黑方用时耗尽（超时判负）"
                setStatusText(msg)
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            },
        )
        mubuClock.reset(controller.isRedTurn)
        binding.mubuTcBt.setOnClickListener {
            MubuClockController.showTimeControlDialog(this, controller.settings) {
                mubuClock.reset(controller.isRedTurn)
            }
        }
        binding.mubuClockToggleBt.setOnClickListener { mubuClock.toggle() }
        binding.mubuClockResetBt.setOnClickListener {
            mubuClock.reset(controller.isRedTurn)
            Toast.makeText(this, "计时已重置", Toast.LENGTH_SHORT).show()
        }
        binding.mubuPlayTipCloseBt.setOnClickListener { dismissPlayTip() }
        binding.mubuPlayTipHideTv.setOnClickListener { dismissPlayTip() }
        syncPlayTipUi()
    }

    private fun renderMubuClock() {
        if (!::mubuClock.isInitialized) return
        val unlimited = mubuClock.isUnlimited()
        binding.mubuTcBt.text = "⏱ ${MubuClockController.describeSettings(controller.settings)} ▾"
        binding.mubuClockToggleBt.text = if (mubuClock.isRunning) "暂停" else "开始计时"
        binding.mubuClockToggleBt.setTextColor(
            android.graphics.Color.parseColor(if (mubuClock.isRunning) "#B83B2A" else "#2B6C5B")
        )
        val rStr = MubuClockController.formatSeconds(mubuClock.redRemainingSec, unlimited)
        val bStr = MubuClockController.formatSeconds(mubuClock.blkRemainingSec, unlimited)
        binding.mubuClockRedTv.text = "红 $rStr"
        binding.mubuClockBlkTv.text = "黑 $bStr"

        fun styleClock(tv: TextView, sec: Long, isTurn: Boolean, isRed: Boolean) {
            val bg = when {
                !unlimited && sec <= 15L -> "#B83B2A"
                !unlimited && sec <= 60L -> "#FDF4E2"
                isTurn && isRed -> "#FAEAE7"
                isTurn -> "#E9F4F0"
                else -> "#F1EBE0"
            }
            val fg = when {
                !unlimited && sec <= 15L -> "#FFFFFF"
                !unlimited && sec <= 60L -> "#9D6813"
                isRed -> "#B83B2A"
                else -> "#1F2328"
            }
            tv.setBackgroundColor(android.graphics.Color.parseColor(bg))
            tv.setTextColor(android.graphics.Color.parseColor(fg))
        }
        styleClock(binding.mubuClockRedTv, mubuClock.redRemainingSec, mubuClock.isRedTurn, true)
        styleClock(binding.mubuClockBlkTv, mubuClock.blkRemainingSec, !mubuClock.isRedTurn, false)
    }

    private fun dismissPlayTip() {
        controller.settings.mubu_show_play_tip = false
        controller.settings.saveSettings()
        syncPlayTipUi()
        Toast.makeText(this, "已关闭对局小提示（可在设置中重新开启）", Toast.LENGTH_SHORT).show()
    }

    private fun syncPlayTipUi() {
        binding.mubuPlayTipCard.visibility = if (controller.settings.mubu_show_play_tip) View.VISIBLE else View.GONE
    }

    override fun onDialogNegativeClick() {}
}
