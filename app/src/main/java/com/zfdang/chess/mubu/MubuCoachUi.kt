package com.zfdang.chess.mubu

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.Settings
import java.util.concurrent.Executors

object MubuCoachUi {
    private val ioPool = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun showAnnotationDialog(
        activity: Activity,
        ann: MubuAnnotation,
        origComment: String,
        onToggleArrows: () -> Unit,
        arrowsVisible: Boolean,
        contextPreview: String = "",
    ) {
        val pad = (16 * activity.resources.displayMetrics.density).toInt()
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        fun addBadge(text: String, bgHex: String, fgHex: String) {
            val tv = TextView(activity).apply {
                this.text = text
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(fgHex))
                setBackgroundColor(Color.parseColor(bgHex))
                setPadding(pad / 2, pad / 4, pad / 2, pad / 4)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = pad / 2 }
            }
            container.addView(tv)
        }

        fun addSection(title: String, body: String) {
            if (body.isBlank()) return
            container.addView(TextView(activity).apply {
                text = title
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#8C2D19"))
                setPadding(0, pad / 3, 0, 2)
            })
            container.addView(TextView(activity).apply {
                text = body
                textSize = 14f
                setTextColor(Color.parseColor("#241F18"))
                setLineSpacing(4f, 1.18f)
                setTextIsSelectable(true)
            })
        }

        val statusBadge = if (ann.valid) {
            "✓ ${ann.sourceLabel} · ${if (ann.card.citedMoves.isNotEmpty()) "${ann.card.citedMoves.size} 着通过白名单校验" else "策略分析"}"
        } else {
            "⚠ 检测到待核验着法：${ann.hallucinatedMoves.joinToString("、")}"
        }
        addBadge(statusBadge, if (ann.valid) "#E6F6F4" else "#FDE8E7", if (ann.valid) "#0F766E" else "#B42318")

        if (ann.claimedVerdict.isNotBlank() && ann.verdictAudit.isNotBlank()) {
            val isErr = !ann.verdictAudit.startsWith("印证")
            addBadge(
                "古谱定性校勘：原谱标「${ann.claimedVerdict}」 → ${ann.verdictAudit}",
                if (isErr) "#FAEAE7" else "#E9F4F0",
                if (isErr) "#B83B2A" else "#2B6C5B",
            )
        }
        if (ann.engineBetter) {
            val gainStr = if (ann.engineGainCp in 1..14999) "+${String.format("%.2f", ann.engineGainCp / 100.0)}" else "杀局/胜负级提升"
            addBadge(
                "★ 发现更优解（${ann.engineBetterLevel}）：原谱 ${ann.bookZh}（后变 ${ann.bookAfterEvalDesc}）→ 推荐 ${ann.bestZh}（$gainStr）",
                "#FDF4E2",
                "#9D6813",
            )
        }
        if (ann.material.isNotBlank()) {
            addSection("当前子力事实", ann.material)
        }
        if (ann.evalDesc.isNotBlank() || ann.bestZh.isNotBlank()) {
            addSection(
                "评估与主变",
                buildString {
                    if (ann.evalDesc.isNotBlank()) append("评估：${ann.evalDesc}")
                    if (ann.bestZh.isNotBlank()) append(" ｜ 推荐首选：${ann.bestZh}")
                    if (ann.pv1Zh.isNotBlank()) append("\n方案1：${ann.pv1Zh}")
                    if (ann.pv2Zh.isNotBlank()) append("\n方案2：${ann.pv2Zh}")
                    if (ann.pv3Zh.isNotBlank()) append("\n方案3：${ann.pv3Zh}")
                    if (ann.bookRefuteZh.isNotBlank()) append("\n原着反证：${ann.bookRefuteZh}")
                }
            )
        }
        addSection("定性", ann.card.endgameVerdict)
        addSection("战术母题", ann.card.tacticalMotif)
        addSection("全局思路与临界点", ann.card.macroIntent)
        addSection("核心正着", ann.card.summary)
        addSection("推进因果", ann.card.mainLineExplanation)
        addSection("方案对比", ann.card.comparison)
        addSection("误区警示", ann.card.trapWarning)
        addSection("沙盘追问", ann.card.sandboxPrompt)
        if (origComment.isNotBlank()) {
            addSection("原谱注释对照", origComment)
        }
        if (contextPreview.isNotBlank()) {
            addSection("本次已注入记忆上下文（透明可查）", contextPreview)
        }

        val scroll = ScrollView(activity).apply { addView(container) }
        MaterialAlertDialogBuilder(activity)
            .setTitle("慕步 AI 教练 · 第 ${ann.ply} 步")
            .setView(scroll)
            .setPositiveButton("知道了", null)
            .setNeutralButton(if (arrowsVisible) "隐藏棋盘箭头" else "显示棋盘箭头") { _, _ ->
                onToggleArrows()
            }
            .show()
    }

    fun showApiSettingsDialog(activity: Activity, onSaved: (() -> Unit)? = null) {
        val cfg = MubuApiConfig.load(activity)
        val pad = (16 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        val urlInput = EditText(activity).apply {
            hint = "请输入 API Base URL（如 https://你的端点/v1）"
            setText(cfg.baseUrl)
            isSingleLine = true
        }
        val modelInput = EditText(activity).apply {
            hint = "请输入模型名称"
            setText(cfg.model)
            isSingleLine = true
        }
        val keyInput = EditText(activity).apply {
            hint = "请输入 API Key（仅保存在本机私有存储）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(cfg.apiKey)
            isSingleLine = true
        }

        box.addView(TextView(activity).apply { text = "API 端点（兼容 OpenAI 格式）"; textSize = 12f })
        box.addView(urlInput)
        box.addView(TextView(activity).apply { text = "模型名称"; textSize = 12f; setPadding(0, pad / 2, 0, 0) })
        box.addView(modelInput)
        box.addView(TextView(activity).apply { text = "API Key"; textSize = 12f; setPadding(0, pad / 2, 0, 0) })
        box.addView(keyInput)

        MaterialAlertDialogBuilder(activity)
            .setTitle("慕步 AI API 设置（BYOK）")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                MubuApiConfig.save(
                    activity,
                    MubuApiConfig(
                        baseUrl = urlInput.text.toString().trim(),
                        model = modelInput.text.toString().trim(),
                        apiKey = keyInput.text.toString().trim(),
                    )
                )
                Toast.makeText(activity, "API 设置已保存", Toast.LENGTH_SHORT).show()
                onSaved?.invoke()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun showPackSummaryAndActions(
        activity: Activity,
        settings: Settings? = null,
        onImportClicked: () -> Unit,
        onApiSettingsClicked: () -> Unit,
    ) {
        val summary = MubuAnnotationStore.listGamesSummary(activity)
        val total = MubuAnnotationStore.count(activity)
        val memStats = MubuMemoryDb.get(activity).statsText()
        val msg = buildString {
            appendLine("离线新注库共收录 $total 条：")
            summary.forEach { (title, cnt) -> appendLine("• $title（$cnt 个关键步）") }
            appendLine()
            appendLine("AI 记忆库：$memStats")
            appendLine("（点击下方「记忆管理」可切换有限/全局记忆、管理批注与导出训练语料）")
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("慕步 AI 新注库")
            .setMessage(msg)
            .setPositiveButton("导入新注 JSON") { _, _ -> onImportClicked() }
            .setNeutralButton("记忆管理") { _, _ -> MubuMemoryUi.showMemoryManagerDialog(activity, settings) }
            .setNegativeButton("API 设置") { _, _ -> onApiSettingsClicked() }
            .show()
    }

    fun requestLiveExplanation(
        activity: Activity,
        settings: Settings? = null,
        gameId: String = "default",
        fen: String,
        gameTitle: String,
        ply: Int,
        origComment: String,
        recentMovesZh: List<String> = emptyList(),
        sandboxMovesZh: List<String> = emptyList(),
        undoMoveZh: String = "",
        onSuccess: (MubuAnnotation) -> Unit,
    ) {
        val cfg = MubuApiConfig.load(activity)
        if (!cfg.isConfigured) {
            Toast.makeText(activity, "请先配置 API Key", Toast.LENGTH_SHORT).show()
            showApiSettingsDialog(activity)
            return
        }
        val globalMode = settings?.mubu_global_memory == true
        val ctxBlock = MubuContextBuilder.buildContext(
            context = activity,
            settings = settings,
            gameId = gameId,
            fen = fen,
            recentMovesZh = recentMovesZh,
            sandboxMovesZh = sandboxMovesZh,
            origComment = origComment,
            undoMoveZh = undoMoveZh,
        )
        val waiting = MaterialAlertDialogBuilder(activity)
            .setTitle("慕步 AI 思考中…")
            .setMessage("模式：${if (globalMode) "全局记忆" else "当局有限记忆"}\n正在调用 ${cfg.model}（约 20–35 秒，完成后自动缓存到本机）。")
            .setCancelable(false)
            .create()
        waiting.show()

        ioPool.execute {
            try {
                val ann = MubuCoachClient.explainCurrentPosition(
                    context = activity,
                    fen = fen,
                    gameTitle = gameTitle,
                    ply = ply,
                    origComment = origComment,
                    contextBlock = ctxBlock,
                    globalMemoryUsed = globalMode,
                )
                MubuMemoryDb.get(activity).logEvent(gameId, "AI_EXPLAINED", ply, fen, "", "global=$globalMode")
                mainHandler.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        waiting.dismiss()
                        onSuccess(ann)
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        waiting.dismiss()
                        Toast.makeText(activity, "AI 调用失败：${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    fun showLibraryOverviewDialog(activity: Activity) {
        MubuAnnotationStore.ensureLoaded(activity)
        val books = MubuAnnotationStore.listBooks(activity)
        val errata = MubuAnnotationStore.listErrata(activity)
        val pad = (16 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        box.addView(TextView(activity).apply {
            text = "已离线加载 ${books.size} 部典籍 · ${MubuAnnotationStore.count(activity)} 条新注局面"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#2B6C5B"))
            setPadding(0, 0, 0, pad / 2)
        })
        books.forEach { bk ->
            val extra = buildString {
                if (bk.better > 0) append(" ｜ ★${bk.better}更优")
                if (bk.errata > 0) append(" ｜ ${bk.errata}校勘")
            }
            box.addView(TextView(activity).apply {
                text = "【${bk.phase}】《${bk.title}》\n${bk.games} 局 · ${bk.cards} 卡$extra\n${bk.subtitle}"
                textSize = 13f
                setTextColor(Color.parseColor("#1F2328"))
                setBackgroundColor(Color.parseColor("#F7F3EB"))
                setPadding(pad / 2, pad / 2, pad / 2, pad / 2)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = pad / 3 }
            })
        }
        if (errata.isNotEmpty()) {
            box.addView(TextView(activity).apply {
                text = "《烂柯神机》古谱定性校勘精选（${errata.size} 局）"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#B83B2A"))
                setPadding(0, pad / 2, 0, pad / 4)
            })
            errata.take(12).forEach { e ->
                box.addView(TextView(activity).apply {
                    text = "• ${e.title}：古谱「${e.claimedVerdict}」→ ${e.engineEval}"
                    textSize = 12f
                    setTextColor(Color.parseColor("#4B453D"))
                    setPadding(0, 2, 0, 4)
                })
            }
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("慕步离线新注总览")
            .setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton("知道了", null)
            .show()
    }
}
