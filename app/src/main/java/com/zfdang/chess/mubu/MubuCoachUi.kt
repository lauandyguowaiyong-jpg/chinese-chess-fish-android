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

        if (ann.evalDesc.isNotBlank() || ann.bestZh.isNotBlank()) {
            addSection(
                "评估与主变",
                buildString {
                    if (ann.evalDesc.isNotBlank()) append("评估：${ann.evalDesc}")
                    if (ann.bestZh.isNotBlank()) append(" ｜ 引擎首选：${ann.bestZh}")
                    if (ann.pv1Zh.isNotBlank()) append("\nPV1：${ann.pv1Zh}")
                    if (ann.pv2Zh.isNotBlank()) append("\nPV2：${ann.pv2Zh}")
                }
            )
        }
        addSection("核心意图", ann.card.summary)
        addSection("关键后续变化", ann.card.mainLineExplanation)
        addSection("方案对比与取舍", ann.card.comparison)
        addSection("实战口诀", ann.card.takeaway)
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
            hint = "Base URL（如 https://ai.api.tm/v1）"
            setText(cfg.baseUrl)
            isSingleLine = true
        }
        val modelInput = EditText(activity).apply {
            hint = "模型名（如 deepseek-flash-economy）"
            setText(cfg.model)
            isSingleLine = true
        }
        val keyInput = EditText(activity).apply {
            hint = "API Key（仅保存在本机私有存储）"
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
                        baseUrl = urlInput.text.toString().ifBlank { MubuApiConfig.DEFAULT_BASE_URL },
                        model = modelInput.text.toString().ifBlank { MubuApiConfig.DEFAULT_MODEL },
                        apiKey = keyInput.text.toString(),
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
}
