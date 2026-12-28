package com.zfdang.chess.mubu

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.Settings

/**
 * M9 Book-style Notes dialog + M10 AI Memory Management Center UI.
 */
object MubuMemoryUi {
    private val PRESET_TAGS = listOf("好棋", "疑问", "漏算", "关键转折", "杀法", "开局心得", "残局技巧")

    fun showAddNoteDialog(
        activity: Activity,
        gameId: String,
        sourceType: String,
        ply: Int,
        fen: String,
        moveZh: String,
        prefillText: String = "",
        onSaved: (() -> Unit)? = null,
    ) {
        val db = MubuMemoryDb.get(activity)
        val density = activity.resources.displayMetrics.density
        val pad = (14 * density).toInt()
        val selectedTags = linkedSetOf<String>()

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        val infoTv = TextView(activity).apply {
            text = "第 $ply 步 ${moveZh.ifBlank { "当前局面" }} · 像读书批注一样记下你的想法"
            textSize = 12.5f
            setTextColor(Color.parseColor("#6E6454"))
            setPadding(0, 0, 0, pad / 2)
        }
        box.addView(infoTv)

        // Tag selector buttons wrapped in two neat rows
        box.addView(TextView(activity).apply {
            text = "快捷标签（可多选）"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#241F18"))
        })
        PRESET_TAGS.chunked(4).forEach { chunk ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (4 * density).toInt(), 0, 0)
            }
            chunk.forEach { tag ->
                val btn = MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = tag
                    textSize = 11.5f
                    minWidth = 0
                    setPadding((8 * density).toInt(), 0, (8 * density).toInt(), 0)
                    setOnClickListener {
                        if (selectedTags.contains(tag)) {
                            selectedTags.remove(tag)
                            setBackgroundColor(Color.TRANSPARENT)
                            setTextColor(Color.parseColor("#241F18"))
                        } else {
                            selectedTags.add(tag)
                            setBackgroundColor(Color.parseColor("#0F766E"))
                            setTextColor(Color.WHITE)
                        }
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        (34 * density).toInt()
                    ).apply { marginEnd = (6 * density).toInt() }
                }
                row.addView(btn)
            }
            box.addView(row)
        }

        val noteInput = EditText(activity).apply {
            hint = "记下你的思考、漏算之处、或者这一步的口诀…"
            setText(prefillText)
            minLines = 3
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        box.addView(noteInput)

        val globalChk = CheckBox(activity).apply {
            text = "纳入全局 AI 长期记忆（未来其他对局可参考）"
            isChecked = true
            textSize = 12.5f
        }
        box.addView(globalChk)

        val existing = db.getNotesForFen(fen)
        if (existing.isNotEmpty()) {
            box.addView(TextView(activity).apply {
                text = "\n此局面已有批注："
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#8C2D19"))
            })
            existing.take(3).forEach { n ->
                val t = if (n.tags.isNotBlank()) "[${n.tags}] " else ""
                box.addView(TextView(activity).apply {
                    text = "• $t${n.noteText}"
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#475569"))
                    setPadding(0, 2, 0, 2)
                })
            }
        }

        val scroll = ScrollView(activity).apply { addView(box) }
        MaterialAlertDialogBuilder(activity)
            .setTitle("✎ 记笔记 / 批注")
            .setView(scroll)
            .setPositiveButton("保存批注") { _, _ ->
                val txt = noteInput.text.toString().trim()
                if (txt.isEmpty() && selectedTags.isEmpty()) {
                    Toast.makeText(activity, "批注和标签不能同时为空", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                db.addNote(
                    gameId = gameId,
                    sourceType = sourceType,
                    ply = ply,
                    fen = fen,
                    moveZh = moveZh,
                    tags = selectedTags.joinToString(","),
                    noteText = txt.ifBlank { selectedTags.joinToString("、") },
                    includeInGlobal = globalChk.isChecked,
                )
                Toast.makeText(activity, "批注已保存", Toast.LENGTH_SHORT).show()
                onSaved?.invoke()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun showMemoryManagerDialog(
        activity: Activity,
        settings: Settings?,
        onModeChanged: (() -> Unit)? = null,
    ) {
        val db = MubuMemoryDb.get(activity)
        val density = activity.resources.displayMetrics.density
        val pad = (14 * density).toInt()
        var currentTab = 0 // 0=L1 memories, 1=L2 profile, 2=L0 notes
        var searchQuery = ""

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        val statsTv = TextView(activity).apply {
            text = db.statsText()
            textSize = 11.5f
            setTextColor(Color.parseColor("#6E6454"))
            setPadding(0, 0, 0, pad / 3)
        }
        root.addView(statsTv)

        val modeSwitch = CheckBox(activity).apply {
            text = "开启全局记忆（关闭则仅使用当前这一盘）"
            isChecked = settings?.mubu_global_memory == true
            textSize = 13f
            setOnCheckedChangeListener { _, checked ->
                settings?.let {
                    it.mubu_global_memory = checked
                    it.saveSettings()
                }
                onModeChanged?.invoke()
            }
        }
        root.addView(modeSwitch)

        val tabRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val searchInput = EditText(activity).apply {
            hint = "搜索记忆关键词/标签（FTS5）…"
            isSingleLine = true
            textSize = 13f
        }
        val contentBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        lateinit var refreshContent: () -> Unit
        fun mkTab(label: String, idx: Int): MaterialButton =
            MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = label
                textSize = 11.5f
                minWidth = 0
                setPadding(pad / 3, 0, pad / 3, 0)
                setOnClickListener {
                    currentTab = idx
                    refreshContent()
                }
                layoutParams = LinearLayout.LayoutParams(0, (36 * density).toInt(), 1f).apply {
                    marginEnd = (4 * density).toInt()
                }
            }
        tabRow.addView(mkTab("跨局记忆", 0))
        tabRow.addView(mkTab("棋风画像", 1))
        tabRow.addView(mkTab("全部批注", 2))
        root.addView(tabRow)
        root.addView(searchInput)

        val searchBtn = MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "搜索 / 刷新"
            textSize = 12f
            setOnClickListener {
                searchQuery = searchInput.text.toString()
                refreshContent()
            }
        }
        root.addView(searchBtn)
        root.addView(contentBox)

        refreshContent = {
            statsTv.text = db.statsText()
            contentBox.removeAllViews()
            when (currentTab) {
                0 -> {
                    val items = db.listMemories(query = searchQuery, onlyEnabled = false, limit = 30)
                    if (items.isEmpty()) {
                        contentBox.addView(TextView(activity).apply {
                            text = "暂无跨局记忆。对任意一步写批注并勾选「纳入全局记忆」即可自动沉淀。"
                            textSize = 12.5f
                            setTextColor(Color.parseColor("#6E6454"))
                            setPadding(0, pad / 2, 0, pad / 2)
                        })
                    } else {
                        items.forEach { item ->
                            val row = LinearLayout(activity).apply {
                                orientation = LinearLayout.VERTICAL
                                setBackgroundColor(Color.parseColor(if (item.pinned) "#FEF3DF" else "#F6F2E9"))
                                setPadding(pad / 2, pad / 3, pad / 2, pad / 3)
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { bottomMargin = (6 * density).toInt() }
                            }
                            val pinTag = if (item.pinned) "📌 " else ""
                            val offTag = if (!item.enabled) " [已停用]" else ""
                            row.addView(TextView(activity).apply {
                                text = "$pinTag${item.title}$offTag"
                                textSize = 12.5f
                                setTypeface(null, Typeface.BOLD)
                                setTextColor(Color.parseColor("#241F18"))
                            })
                            row.addView(TextView(activity).apply {
                                text = "${if (item.tags.isNotBlank()) "[${item.tags}] " else ""}${item.content}"
                                textSize = 12f
                                setTextColor(Color.parseColor("#475569"))
                            })
                            val ops = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                            ops.addView(MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                                text = if (item.pinned) "取消置顶" else "置顶"
                                textSize = 11f; minWidth = 0; setPadding(10, 0, 10, 0)
                                setOnClickListener { db.toggleMemoryPinned(item.id, !item.pinned); refreshContent() }
                            })
                            ops.addView(MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                                text = if (item.enabled) "停用" else "启用"
                                textSize = 11f; minWidth = 0; setPadding(10, 0, 10, 0)
                                setOnClickListener { db.toggleMemoryEnabled(item.id, !item.enabled); refreshContent() }
                            })
                            ops.addView(MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                                text = "删除"
                                textSize = 11f; minWidth = 0; setPadding(10, 0, 10, 0)
                                setTextColor(Color.parseColor("#B42318"))
                                setOnClickListener { db.deleteMemory(item.id); refreshContent() }
                            })
                            row.addView(ops)
                            contentBox.addView(row)
                        }
                    }
                }
                1 -> {
                    val addInput = EditText(activity).apply {
                        hint = "新增棋风画像（如：偏爱中炮，残局注意防守马后炮）"
                        isSingleLine = true
                        textSize = 12.5f
                    }
                    contentBox.addView(addInput)
                    contentBox.addView(MaterialButton(activity).apply {
                        text = "+ 添加画像"
                        textSize = 12f
                        setBackgroundColor(Color.parseColor("#0F766E"))
                        setTextColor(Color.WHITE)
                        setOnClickListener {
                            val t = addInput.text.toString().trim()
                            if (t.isNotEmpty()) { db.addProfileLine(t); refreshContent() }
                        }
                    })
                    db.listProfile().forEach { (id, text) ->
                        val row = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(0, 6, 0, 6)
                        }
                        row.addView(TextView(activity).apply {
                            this.text = "• $text"
                            textSize = 13f
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        row.addView(MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                            this.text = "删"
                            textSize = 11f; minWidth = 0
                            setTextColor(Color.parseColor("#B42318"))
                            setOnClickListener { db.deleteProfileLine(id); refreshContent() }
                        })
                        contentBox.addView(row)
                    }
                }
                2 -> {
                    val notes = db.getAllNotes(40)
                    if (notes.isEmpty()) {
                        contentBox.addView(TextView(activity).apply {
                            text = "暂无批注记录。"
                            textSize = 12.5f
                            setTextColor(Color.parseColor("#6E6454"))
                        })
                    } else {
                        notes.forEach { n ->
                            val row = LinearLayout(activity).apply {
                                orientation = LinearLayout.VERTICAL
                                setBackgroundColor(Color.parseColor("#F6F2E9"))
                                setPadding(pad / 2, pad / 3, pad / 2, pad / 3)
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { bottomMargin = (6 * density).toInt() }
                            }
                            row.addView(TextView(activity).apply {
                                text = "[${n.sourceType}] 第${n.ply}步 ${n.moveZh} ${if (n.tags.isNotBlank()) "(${n.tags})" else ""}"
                                textSize = 12f
                                setTypeface(null, Typeface.BOLD)
                            })
                            row.addView(TextView(activity).apply {
                                text = n.noteText
                                textSize = 12f
                                setTextColor(Color.parseColor("#475569"))
                            })
                            contentBox.addView(row)
                        }
                    }
                }
            }
        }
        refreshContent()

        val scroll = ScrollView(activity).apply { addView(root) }
        MaterialAlertDialogBuilder(activity)
            .setTitle("AI 记忆管理中心")
            .setView(scroll)
            .setPositiveButton("关闭", null)
            .setNeutralButton("导出训练语料") { _, _ ->
                runCatching {
                    val backup = db.exportBackupJson(activity)
                    val jsonl = db.exportTrainingJsonl(activity)
                    Toast.makeText(activity, "已导出：\n${backup.name}\n${jsonl.name}", Toast.LENGTH_LONG).show()
                }.onFailure {
                    Toast.makeText(activity, "导出失败：${it.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("清空全部") { _, _ ->
                MaterialAlertDialogBuilder(activity)
                    .setTitle("确认清空全部记忆？")
                    .setMessage("这将清除本机保存的所有批注、画像、跨局记忆和事件日志，无法撤销。")
                    .setPositiveButton("确定清空") { _, _ ->
                        db.clearAllMemories()
                        Toast.makeText(activity, "已清空", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .show()
    }
}
