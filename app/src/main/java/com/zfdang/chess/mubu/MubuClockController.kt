package com.zfdang.chess.mubu

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.Settings

data class MubuTimePreset(
    val id: String,
    val name: String,
    val shortLabel: String,
    val redMin: Int,
    val blkMin: Int,
    val incSec: Int,
    val note: String,
)

/**
 * Dual chess clock for Xiangqi games based on 《中国象棋竞赛规则（2020版）》:
 * - 不限时 / 慢棋 (60+30, 40+20) / 快棋 (10+10, 15包干) / 超快棋 (5+3) / 闪电战 (3+2) / 附加赛 (红6/黑4+3)
 * - Plus full custom red/black minutes & per-move Fischer increment seconds.
 */
class MubuClockController(
    private val activity: Activity,
    private val settings: Settings,
    private val onTick: () -> Unit,
    private val onTimeout: (redTimedOut: Boolean) -> Unit,
) {
    companion object {
        val PRESETS = listOf(
            MubuTimePreset("none", "不限时", "∞", 0, 0, 0, "休闲练棋 · 无钟"),
            MubuTimePreset("std60", "慢棋（传统）", "60+30", 60, 60, 30, "长时深度对局"),
            MubuTimePreset("std40", "慢棋（常规）", "40+20", 40, 40, 20, "世锦赛/公开赛常用"),
            MubuTimePreset("rapid10", "快棋（加秒）", "10+10", 10, 10, 10, "2020 竞赛规则标准"),
            MubuTimePreset("rapid15", "快棋（包干）", "15+0", 15, 15, 0, "2020 规则限时包干"),
            MubuTimePreset("blitz", "超快棋", "5+3", 5, 5, 3, "象甲加赛 / 2020 规则"),
            MubuTimePreset("bullet", "闪电战", "3+2", 3, 3, 2, "2020 规则闪电战"),
            MubuTimePreset("armag", "附加赛", "6/4+3", 6, 4, 3, "淘汰赛 · 和棋黑胜"),
        )

        fun describeSettings(settings: Settings): String {
            val id = settings.mubu_tc_id
            if (id == "none" || (settings.mubu_tc_red_min <= 0 && settings.mubu_tc_blk_min <= 0)) {
                return "不限时"
            }
            val preset = PRESETS.firstOrNull { it.id == id }
            val name = preset?.name ?: "自定义"
            val r = settings.mubu_tc_red_min
            val b = settings.mubu_tc_blk_min
            val inc = settings.mubu_tc_inc_sec
            val base = if (r == b) "${r}分" else "红${r}/黑${b}分"
            val incText = if (inc > 0) "+${inc}秒" else "包干"
            return "$name $base$incText"
        }

        fun formatSeconds(sec: Long, unlimited: Boolean): String {
            if (unlimited) return "∞"
            val s = sec.coerceAtLeast(0L)
            val m = s / 60L
            val r = s % 60L
            return String.format("%02d:%02d", m, r)
        }

        fun showTimeControlDialog(activity: Activity, settings: Settings, onChanged: () -> Unit) {
            val dp = { v: Int -> (v * activity.resources.displayMetrics.density).toInt() }
            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(8), dp(16), dp(8))
            }
            root.addView(TextView(activity).apply {
                text = "依据《中国象棋竞赛规则（2020版）》与主流大赛标准"
                textSize = 12f
                setTextColor(Color.parseColor("#6E655B"))
                setPadding(0, 0, 0, dp(8))
            })

            var dialogRef: androidx.appcompat.app.AlertDialog? = null
            PRESETS.forEach { preset ->
                val selected = settings.mubu_tc_id == preset.id
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    setBackgroundColor(Color.parseColor(if (selected) "#FAEAE7" else "#F7F3EB"))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(6) }
                    setOnClickListener {
                        settings.mubu_tc_id = preset.id
                        settings.mubu_tc_red_min = preset.redMin
                        settings.mubu_tc_blk_min = preset.blkMin
                        settings.mubu_tc_inc_sec = preset.incSec
                        settings.saveSettings()
                        onChanged()
                        Toast.makeText(activity, "已切换赛制：${preset.name}", Toast.LENGTH_SHORT).show()
                        dialogRef?.dismiss()
                    }
                }
                val left = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                left.addView(TextView(activity).apply {
                    text = if (selected) "✓ ${preset.name}" else preset.name
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor(if (selected) "#B83B2A" else "#1F2328"))
                })
                left.addView(TextView(activity).apply {
                    text = preset.note
                    textSize = 11f
                    setTextColor(Color.parseColor("#6E655B"))
                })
                row.addView(left)
                row.addView(TextView(activity).apply {
                    text = preset.shortLabel
                    textSize = 13f
                    setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                    setTextColor(Color.parseColor("#B83B2A"))
                })
                root.addView(row)
            }

            // Custom section
            root.addView(TextView(activity).apply {
                text = "自定义时限（支持红黑不等时）"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#1F2328"))
                setPadding(0, dp(10), 0, dp(4))
            })
            val redEt = EditText(activity).apply {
                hint = "红方基本用时（分钟，0=不限）"
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(settings.mubu_tc_red_min.coerceAtLeast(0).toString())
            }
            val blkEt = EditText(activity).apply {
                hint = "黑方基本用时（分钟，0=不限）"
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(settings.mubu_tc_blk_min.coerceAtLeast(0).toString())
            }
            val incEt = EditText(activity).apply {
                hint = "每步加秒（秒，0=包干）"
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(settings.mubu_tc_inc_sec.coerceAtLeast(0).toString())
            }
            root.addView(redEt)
            root.addView(blkEt)
            root.addView(incEt)

            dialogRef = MaterialAlertDialogBuilder(activity)
                .setTitle("对弈计时赛制")
                .setView(ScrollView(activity).apply { addView(root) })
                .setPositiveButton("应用自定义") { _, _ ->
                    val r = (redEt.text.toString().toIntOrNull() ?: 15).coerceIn(0, 180)
                    val b = (blkEt.text.toString().toIntOrNull() ?: 15).coerceIn(0, 180)
                    val inc = (incEt.text.toString().toIntOrNull() ?: 0).coerceIn(0, 60)
                    if (r == 0 && b == 0) {
                        settings.mubu_tc_id = "none"
                    } else {
                        settings.mubu_tc_id = "custom"
                    }
                    settings.mubu_tc_red_min = r
                    settings.mubu_tc_blk_min = b
                    settings.mubu_tc_inc_sec = inc
                    settings.saveSettings()
                    onChanged()
                    Toast.makeText(activity, "已应用：${describeSettings(settings)}", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    var redRemainingSec: Long = settings.mubu_tc_red_min.coerceAtLeast(0) * 60L
        private set
    var blkRemainingSec: Long = settings.mubu_tc_blk_min.coerceAtLeast(0) * 60L
        private set
    var isRedTurn: Boolean = true
        private set
    var isRunning: Boolean = false
        private set
    private var timeoutReported = false

    private val ticker = object : Runnable {
        override fun run() {
            if (!isRunning || isUnlimited()) return
            if (isRedTurn) {
                redRemainingSec = (redRemainingSec - 1L).coerceAtLeast(0L)
                if (redRemainingSec == 0L && !timeoutReported) {
                    timeoutReported = true
                    pause()
                    onTick()
                    onTimeout(true)
                    return
                }
            } else {
                blkRemainingSec = (blkRemainingSec - 1L).coerceAtLeast(0L)
                if (blkRemainingSec == 0L && !timeoutReported) {
                    timeoutReported = true
                    pause()
                    onTick()
                    onTimeout(false)
                    return
                }
            }
            onTick()
            handler.postDelayed(this, 1000L)
        }
    }

    // Do NOT call onTick() inside init: callers may reference the lateinit property holding this instance.

    fun isUnlimited(): Boolean =
        settings.mubu_tc_id == "none" || (settings.mubu_tc_red_min <= 0 && settings.mubu_tc_blk_min <= 0)

    fun reset(redToMove: Boolean = true) {
        isRunning = false
        handler.removeCallbacks(ticker)
        timeoutReported = false
        redRemainingSec = settings.mubu_tc_red_min.coerceAtLeast(0) * 60L
        blkRemainingSec = settings.mubu_tc_blk_min.coerceAtLeast(0) * 60L
        isRedTurn = redToMove
        onTick()
    }

    fun start() {
        if (isUnlimited() || timeoutReported || isRunning) return
        isRunning = true
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, 1000L)
        onTick()
    }

    fun pause() {
        isRunning = false
        handler.removeCallbacks(ticker)
        onTick()
    }

    fun toggle() {
        if (isUnlimited()) {
            Toast.makeText(activity, "当前为「不限时」模式，可点击左侧赛制按钮切换", Toast.LENGTH_SHORT).show()
            return
        }
        if (isRunning) pause() else start()
    }

    /** Called when a move completes; applies Fischer increment to the side that just moved. */
    fun onMoveCompleted(nextIsRedTurn: Boolean) {
        if (!isUnlimited() && isRunning && isRedTurn != nextIsRedTurn) {
            val inc = settings.mubu_tc_inc_sec.coerceAtLeast(0).toLong()
            if (inc > 0L) {
                if (isRedTurn) redRemainingSec += inc else blkRemainingSec += inc
            }
        }
        isRedTurn = nextIsRedTurn
        onTick()
    }

    fun release() {
        isRunning = false
        handler.removeCallbacks(ticker)
    }
}
