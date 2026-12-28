package com.zfdang.chess

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.isGone
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.controllers.ControllerListener
import com.zfdang.chess.controllers.ManualController
import com.zfdang.chess.databinding.ActivityManualBinding
import com.zfdang.chess.gamelogic.GameStatus
import com.zfdang.chess.manuals.ManualLibrary
import com.zfdang.chess.manuals.ManualLibraryPreparation
import com.zfdang.chess.mubu.MubuAnnotation
import com.zfdang.chess.mubu.MubuAnnotationStore
import com.zfdang.chess.mubu.MubuArrowOverlayView
import com.zfdang.chess.mubu.MubuCoachUi
import com.zfdang.chess.mubu.MubuMemoryUi
import com.zfdang.chess.mubu.MubuPersonalManuals
import com.zfdang.chess.mubu.MubuSandboxUi
import com.zfdang.chess.utils.PathUtil
import com.zfdang.chess.views.ChessView
import java.io.File

class ManualActivity() : AppCompatActivity(), ControllerListener,
    View.OnClickListener {

    private lateinit var waitingDialog: AlertDialog
    private var last_selected_path = ""
    private var last_tab = ManualPickerActivity.TAB_CLASSIC
    private var currentManualId = "manual_default"

    private val manualPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val tab = result.data?.getStringExtra(ManualPickerActivity.EXTRA_TAB) ?: ManualPickerActivity.TAB_CLASSIC
            last_tab = tab
            result.data?.getStringExtra(ManualPickerActivity.EXTRA_MANUAL)?.let { path ->
                if (tab == ManualPickerActivity.TAB_CLASSIC) {
                    last_selected_path = File(path).parent.orEmpty()
                }
                loadManualFromFile(path)
            }
        }
    }

    private val packImporter = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: error("无法读取文件")
            val added = MubuAnnotationStore.importPackJson(this, raw)
            Toast.makeText(this, "导入成功，新增 $added 条新注（总计 ${MubuAnnotationStore.count(this)} 条）", Toast.LENGTH_LONG).show()
            updateMubuOverlay()
        }.onFailure {
            Toast.makeText(this, "导入失败：${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private lateinit var binding: ActivityManualBinding
    private lateinit var chessLayout: FrameLayout
    private lateinit var chessView: ChessView
    private lateinit var mubuOverlay: MubuArrowOverlayView
    private lateinit var controller: ManualController
    private lateinit var soundPlayer: SoundPlayer
    private var currentMubuAnnotation: MubuAnnotation? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding = ActivityManualBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.zfdang.chess.utils.WindowInsetsUtil.apply(this, binding.root) { binding.root.post { fitBoardToScreen() } }
        binding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitBoardToScreen() }
        binding.manualContent.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitBoardToScreen() }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { saveThenExit() }
        })

        controller = ManualController(this)

        chessLayout = binding.chesslayout
        chessView = ChessView(this, controller)
        chessLayout.addView(chessView)

        mubuOverlay = MubuArrowOverlayView(this)
        chessLayout.addView(mubuOverlay)
        MubuAnnotationStore.ensureLoaded(this)

        listOf(
            binding.openbt,
            binding.firstbt,
            binding.backbt,
            binding.forwardbt,
            binding.gamebt,
            binding.exitbt,
            binding.mubuCoachBt,
            binding.mubuPackBt,
            binding.mubuNoteBt,
            binding.mubuSandboxBt,
        ).forEach { it.setOnClickListener(this) }

        soundPlayer = SoundPlayer(this, controller)
        updateNavigation()
        updateMubuOverlay()
        setStatusText(getString(R.string.manual_not_loaded))
        binding.openbt.isEnabled = false

        Handler(Looper.getMainLooper()).postDelayed({
            if (!isFinishing && !isDestroyed) initManual()
        }, 500)

        last_selected_path = PathUtil.getInternalAppFilesDir(this, "XQF")
    }

    private fun initManual() {
        ManualLibrary.prepare().observe(this) { state ->
            if (isFinishing || isDestroyed) return@observe
            when (state) {
                ManualLibraryPreparation.State.Checking -> binding.openbt.isEnabled = false
                ManualLibraryPreparation.State.Copying -> {
                    binding.openbt.isEnabled = false
                    if (!::waitingDialog.isInitialized || !waitingDialog.isShowing) {
                        waitingDialog = MaterialAlertDialogBuilder(this)
                            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
                            .setCancelable(false)
                            .setTitle(R.string.manual_initializing_title)
                            .setMessage(R.string.manual_initializing_message)
                            .create()
                        waitingDialog.show()
                    }
                }
                ManualLibraryPreparation.State.Ready -> {
                    binding.openbt.isEnabled = true
                    if (::waitingDialog.isInitialized && waitingDialog.isShowing) {
                        waitingDialog.dismiss()
                        Toast.makeText(this, R.string.manual_initializing_done, Toast.LENGTH_SHORT).show()
                    }
                }
                is ManualLibraryPreparation.State.Failed -> {
                    if (::waitingDialog.isInitialized) waitingDialog.dismiss()
                    waitingDialog = MaterialAlertDialogBuilder(this)
                        .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
                        .setTitle(R.string.manual_initializing_failed)
                        .setMessage(R.string.manual_initializing_retry_message)
                        .setCancelable(false)
                        .setPositiveButton(R.string.manual_retry) { _, _ -> ManualLibrary.prepare() }
                        .setNegativeButton(R.string.manual_return_home) { _, _ -> saveThenExit() }
                        .create()
                    waitingDialog.show()
                }
            }
        }
    }

    fun setStatusText(text: String) {
        binding.statustv.text = text
    }

    fun saveThenExit() {
        controller.close()
        finish()
    }

    private fun currentOrigComment(): String {
        val m = controller.manual ?: return ""
        val node = controller.moveNode ?: return m.annotation.orEmpty()
        return if (node.move == null) m.annotation.orEmpty() else node.move.comment.orEmpty()
    }

    private fun updateMubuOverlay() {
        val fen = runCatching { controller.game.currentBoard.toFENString() }.getOrDefault("")
        val ann = if (fen.isNotBlank()) MubuAnnotationStore.findByFen(this, fen) else null
        currentMubuAnnotation = ann

        if (ann != null) {
            mubuOverlay.setMoves(ann.bestUci, ann.bookUci)
            binding.mubuBanner.setBackgroundColor(Color.parseColor("#FEF3DF"))
            binding.mubuStatusTv.setTextColor(Color.parseColor("#8C2D19"))
            binding.mubuStatusTv.text = "★ ${ann.sourceLabel} · ${ann.evalDesc.ifBlank { "可点击查看" }}"
            binding.mubuPvPreviewTv.setTextColor(Color.parseColor("#5B3A10"))
            binding.mubuPvPreviewTv.text = if (ann.pv1Zh.isNotBlank()) "首选 ${ann.bestZh} ｜ PV1：${ann.pv1Zh}" else ann.card.summary
            binding.mubuCoachBt.text = "★ 查看讲解"
        } else {
            mubuOverlay.clear()
            val total = MubuAnnotationStore.count(this)
            binding.mubuBanner.setBackgroundColor(Color.parseColor("#E6F6F4"))
            binding.mubuStatusTv.setTextColor(Color.parseColor("#0F766E"))
            binding.mubuStatusTv.text = "慕步 AI 教练已就绪（新注库 $total 条）"
            binding.mubuPvPreviewTv.setTextColor(Color.parseColor("#2C5E5A"))
            binding.mubuPvPreviewTv.text = "此步暂无离线新注；可点「✦ AI 讲解」实时分析或「✎ 批注」记笔记"
            binding.mubuCoachBt.text = "✦ AI 讲解"
        }
    }

    private fun onMubuCoachClicked() {
        val existing = currentMubuAnnotation
        if (existing != null) {
            MubuCoachUi.showAnnotationDialog(
                activity = this,
                ann = existing,
                origComment = currentOrigComment(),
                arrowsVisible = mubuOverlay.showArrows,
                onToggleArrows = { mubuOverlay.showArrows = !mubuOverlay.showArrows },
            )
            return
        }
        if (controller.manual == null) {
            MubuCoachUi.showPackSummaryAndActions(
                activity = this,
                settings = controller.settings,
                onImportClicked = { packImporter.launch("application/json") },
                onApiSettingsClicked = { MubuCoachUi.showApiSettingsDialog(this) },
            )
            return
        }
        val fen = controller.game.currentBoard.toFENString()
        val title = controller.manual.title?.takeIf { it.isNotBlank() } ?: controller.manual.filename
        MubuCoachUi.requestLiveExplanation(
            activity = this,
            settings = controller.settings,
            gameId = currentManualId,
            fen = fen,
            gameTitle = title,
            ply = controller.game.history.size,
            origComment = currentOrigComment(),
            recentMovesZh = controller.game.history.map { it.chsString },
        ) { ann ->
            updateMubuOverlay()
            MubuCoachUi.showAnnotationDialog(
                activity = this,
                ann = ann,
                origComment = currentOrigComment(),
                arrowsVisible = mubuOverlay.showArrows,
                onToggleArrows = { mubuOverlay.showArrows = !mubuOverlay.showArrows },
            )
        }
    }

    override fun onClick(v: View?) {
        when (v) {
            binding.openbt -> showOpenManualDialog()
            binding.forwardbt -> controller.manualForward()
            binding.backbt -> controller.manualBack()
            binding.firstbt -> controller.manualFirst()
            binding.gamebt -> {
                controller.player.close()
                val intent = Intent(this, GameActivity::class.java)
                intent.putExtra("FENString", controller.game.currentBoard.toFENString())
                startActivity(intent)
            }
            binding.exitbt -> saveThenExit()
            binding.mubuCoachBt -> onMubuCoachClicked()
            binding.mubuPackBt -> MubuCoachUi.showPackSummaryAndActions(
                activity = this,
                settings = controller.settings,
                onImportClicked = { packImporter.launch("application/json") },
                onApiSettingsClicked = { MubuCoachUi.showApiSettingsDialog(this) },
            )
            binding.mubuNoteBt -> {
                MubuMemoryUi.showAddNoteDialog(
                    activity = this,
                    gameId = currentManualId,
                    sourceType = "manual",
                    ply = controller.game.history.size,
                    fen = controller.game.currentBoard.toFENString(),
                    moveZh = controller.game.lastMoveDesc,
                )
            }
            binding.mubuSandboxBt -> {
                val title = controller.manual?.title?.takeIf { it.isNotBlank() } ?: "棋谱推演"
                MubuSandboxUi.showSandboxDialog(
                    activity = this,
                    baseBoard = controller.game.currentBoard,
                    pvInfos = controller.getSuggestedPVsSnapshot(),
                    settings = controller.settings,
                    gameId = currentManualId,
                    gameTitle = title,
                    basePly = controller.game.history.size,
                    isFlipped = false,
                    recentMovesZh = controller.game.history.map { it.chsString },
                    onRequestEngineHint = { targetBoard, callback ->
                        controller.analyzeBoardMultiPV(targetBoard, 3) { pvs -> callback(pvs) }
                    },
                    onCancelEngineHint = { controller.cancelSandboxAnalysis() },
                )
            }
        }
    }

    private fun hideAllChoiceBts() {
        binding.branchScroll.visibility = View.GONE
        binding.branchChoices.removeAllViews()
    }

    private fun showBranches() {
        binding.branchChoices.removeAllViews()
        controller.moveNode?.nextMoves?.forEachIndexed { index, node ->
            val choice = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                val move = node.move
                val description = move?.let {
                    com.zfdang.chess.gamelogic.Move(it.fromPosition, it.toPosition, controller.game.currentBoard).chsString
                }.orEmpty()
                text = getString(R.string.manual_branch_label, index + 1, description)
                textSize = 13f
                setOnClickListener {
                    hideAllChoiceBts()
                    controller.selectBranch(index)
                }
            }
            binding.branchChoices.addView(choice, android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = (8 * resources.displayMetrics.density).toInt() })
        }
        binding.branchScroll.visibility = View.VISIBLE
        binding.branchScroll.scrollTo(0, 0)
    }

    private fun updateNavigation() {
        val loaded = controller.manual != null && controller.moveNode != null
        binding.firstbt.isEnabled = loaded && controller.moveNode.parent != null
        binding.backbt.isEnabled = loaded && controller.moveNode.parent != null
        binding.forwardbt.isEnabled = loaded && controller.moveNode.nextMoves.isNotEmpty()
        binding.gamebt.isEnabled = loaded
        listOf(binding.firstbt, binding.backbt, binding.forwardbt, binding.gamebt).forEach {
            it.alpha = if (it.isEnabled) 1f else 0.35f
        }
        val steps = controller.game.history.size
        binding.moveCounter.text = if (steps == 0) getString(R.string.manual_opening) else getString(R.string.manual_step_label, steps)
    }

    private fun fitBoardToScreen() {
        val content = binding.manualContent
        var fixedHeight = content.paddingTop + content.paddingBottom
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            if (child === binding.chesslayout || child === binding.branchScroll || child.isGone) continue
            val margins = child.layoutParams as ViewGroup.MarginLayoutParams
            fixedHeight += child.measuredHeight + margins.topMargin + margins.bottomMargin
        }
        val params = binding.chesslayout.layoutParams as ViewGroup.MarginLayoutParams
        val available = binding.root.height - binding.root.paddingTop - binding.root.paddingBottom - fixedHeight - params.topMargin - params.bottomMargin
        val fullHeight = (content.width - content.paddingLeft - content.paddingRight) * ChessView.BOARD_HEIGHT / ChessView.BOARD_WIDTH
        val height = minOf(fullHeight, available.coerceAtLeast((240 * resources.displayMetrics.density).toInt()))
        if (height > 0 && params.height != height) {
            params.height = height
            binding.chesslayout.layoutParams = params
        }
    }

    private fun showOpenManualDialog() {
        manualPicker.launch(
            Intent(this, ManualPickerActivity::class.java)
                .putExtra(ManualPickerActivity.EXTRA_DIRECTORY, last_selected_path)
                .putExtra(ManualPickerActivity.EXTRA_TAB, last_tab)
        )
    }

    private fun showNote(note: String?) {
        binding.textViewNote.text = note?.takeIf { it.isNotBlank() } ?: getString(R.string.manual_no_comment)
        binding.notescroll.scrollTo(0, 0)
    }

    fun loadManualFromFile(file: String) {
        val f = File(file)
        val result = if (MubuPersonalManuals.isPersonalFile(f)) {
            val loaded = MubuPersonalManuals.loadAsXqfManual(f)
            if (loaded != null) controller.loadManualObject(loaded) else false
        } else {
            controller.loadManualFromFile(file)
        }
        if (result) {
            currentManualId = if (MubuPersonalManuals.isPersonalFile(f)) "personal_${f.name}" else "manual_${f.name}"
            val srcTag = if (MubuPersonalManuals.isPersonalFile(f)) "【个人】" else ""
            binding.textViewTitle.text = srcTag + (if (controller.manual.title.isNullOrEmpty()) controller.manual.filename else controller.manual.title)
            binding.textViewRed.visibility = View.VISIBLE
            binding.textViewRed.text = controller.manual.red.ifEmpty { getString(R.string.manual_red_unknown) }
            binding.textViewBlack.visibility = View.VISIBLE
            binding.textViewBlack.text = controller.manual.black.ifEmpty { getString(R.string.manual_black_unknown) }
            binding.textViewResult.text = controller.manual.result.ifBlank { "·" }
            showNote(controller.manual.annotation)
            hideAllChoiceBts()
            binding.statustv.text = "棋谱加载成功," + controller.getFirstMoveColor()
        } else {
            controller.manual = null
            controller.moveNode = null
            controller.game = com.zfdang.chess.gamelogic.Game(true)
            controller.setSatate(true)
            hideAllChoiceBts()
            binding.textViewTitle.setText(R.string.manual_empty_title)
            binding.textViewRed.setText(R.string.manual_red)
            binding.textViewBlack.setText(R.string.manual_black)
            binding.textViewResult.setText(R.string.manual_separator)
            binding.textViewNote.setText(R.string.manual_load_failed_note)
            binding.notescroll.scrollTo(0, 0)
            binding.statustv.setText(R.string.manual_load_failed)
        }
        updateNavigation()
        updateMubuOverlay()
    }

    override fun onGameEvent(status: GameStatus?, message: String?) {
        Log.d("ManualActivity", "onGameEvent: $status, $message")
        when (status) {
            GameStatus.ILLEGAL -> { message?.let { setStatusText(it) }; soundPlayer.illegal() }
            GameStatus.MOVE -> { message?.let { setStatusText(it) }; soundPlayer.move(); hideAllChoiceBts() }
            GameStatus.CAPTURE -> { message?.let { setStatusText(it) }; soundPlayer.capture() }
            GameStatus.CHECK -> { message?.let { setStatusText(it) }; soundPlayer.check() }
            GameStatus.CHECKMATE -> { message?.let { setStatusText(it) }; soundPlayer.checkmate() }
            GameStatus.SELECT -> { message?.let { setStatusText(it) }; soundPlayer.select() }
            GameStatus.WIN, GameStatus.LOSE, GameStatus.DRAW, GameStatus.ENGINE -> message?.let { setStatusText(it) }
            null -> return
            GameStatus.MULTIPV -> { message?.let { setStatusText(it) }; showBranches(); soundPlayer.ready() }
            GameStatus.UPDATEUI -> message?.let { setStatusText(it) }
        }
        updateNavigation()
        if (controller.manual != null && controller.moveNode != null) {
            if (controller.moveNode.move == null) showNote(controller.manual.annotation)
            else showNote(controller.moveNode.move.comment)
        }
        updateMubuOverlay()
    }

    override fun onDestroy() {
        if (::waitingDialog.isInitialized) waitingDialog.dismiss()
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
}
