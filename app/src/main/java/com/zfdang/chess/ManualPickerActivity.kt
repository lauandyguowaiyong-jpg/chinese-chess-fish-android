package com.zfdang.chess

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.withStyledAttributes
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.databinding.ActivityManualPickerBinding
import com.zfdang.chess.mubu.MubuAnnotatedLibrary
import com.zfdang.chess.mubu.MubuCoachUi
import com.zfdang.chess.mubu.MubuPersonalManuals
import com.zfdang.chess.utils.WindowInsetsUtil
import java.io.File
import java.util.concurrent.Executors

/**
 * Unified manual browser with cleanly separated tabs:
 * - 经典棋谱: ONLY engine-annotated classical books from MubuAnnotatedLibrary (instant, zero XQF init).
 * - 个人棋谱: user's saved games in "PersonalManuals/" (supports long-press delete).
 */
class ManualPickerActivity : AppCompatActivity() {
    private data class PickerRow(
        val idKey: String,
        val file: File? = null,
        val bookKey: String = "",
        val slug: String = "",
        val isDir: Boolean,
        val isPersonal: Boolean,
        val title: String,
        val subtitle: String,
    )

    private lateinit var binding: ActivityManualPickerBinding
    private var selectedBookKey: String = ""
    private var activeTab: String = TAB_CLASSIC
    private val executor = Executors.newSingleThreadExecutor()
    private var generation = 0
    private var rows = emptyList<PickerRow>()
    private val adapter = ManualAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityManualPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        WindowInsetsUtil.apply(this, binding.root)

        selectedBookKey = savedInstanceState?.getString("bookKey") ?: intent.getStringExtra(EXTRA_BOOK_KEY).orEmpty()
        activeTab = savedInstanceState?.getString("tab") ?: intent.getStringExtra(EXTRA_TAB) ?: TAB_CLASSIC

        binding.manualList.layoutManager = LinearLayoutManager(this)
        binding.manualList.adapter = adapter
        binding.closePicker.setOnClickListener { finish() }
        binding.searchManual.doAfterTextChanged { filterEntries() }
        binding.searchManual.setOnEditorActionListener { view, _, _ ->
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(view.windowToken, 0)
            view.clearFocus()
            true
        }

        binding.tabClassicBt.setOnClickListener { switchTab(TAB_CLASSIC) }
        binding.tabPersonalBt.setOnClickListener { switchTab(TAB_PERSONAL) }
        binding.btnLibraryOverview.setOnClickListener { MubuCoachUi.showLibraryOverviewDialog(this) }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeTab == TAB_CLASSIC && selectedBookKey.isNotEmpty()) {
                    openBook("")
                } else {
                    finish()
                }
            }
        })

        renderTabButtons()
        loadCurrentTab()
    }

    private fun switchTab(tab: String) {
        if (activeTab == tab) return
        activeTab = tab
        binding.searchManual.setText("")
        binding.searchManual.clearFocus()
        renderTabButtons()
        loadCurrentTab()
    }

    private fun renderTabButtons() {
        val red = ContextCompat.getColor(this, R.color.ui_red)
        val ink = ContextCompat.getColor(this, R.color.ui_ink)
        val surface = ContextCompat.getColor(this, R.color.ui_surface)
        val line = ContextCompat.getColor(this, R.color.ui_line)

        fun styleTab(btn: MaterialButton, selected: Boolean) {
            btn.backgroundTintList = ColorStateList.valueOf(if (selected) red else surface)
            btn.setTextColor(if (selected) Color.WHITE else ink)
            btn.strokeWidth = if (selected) 0 else dp(1)
            btn.strokeColor = ColorStateList.valueOf(line)
        }
        styleTab(binding.tabClassicBt, activeTab == TAB_CLASSIC)
        styleTab(binding.tabPersonalBt, activeTab == TAB_PERSONAL)
        binding.breadcrumbScroll.visibility = if (activeTab == TAB_CLASSIC) View.VISIBLE else View.GONE
    }

    private fun loadCurrentTab() {
        if (activeTab == TAB_PERSONAL) loadPersonalList() else loadAnnotatedClassic()
    }

    private fun openBook(bookKey: String) {
        selectedBookKey = bookKey
        binding.searchManual.setText("")
        binding.searchManual.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(binding.searchManual.windowToken, 0)
        loadAnnotatedClassic()
    }

    private fun renderBreadcrumbs() {
        binding.breadcrumbs.removeAllViews()
        val rootBtn = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "已精注典籍"
            setTextColor(ContextCompat.getColor(this@ManualPickerActivity, if (selectedBookKey.isEmpty()) R.color.ui_red else R.color.ui_muted))
            textSize = 13f
            minimumHeight = dp(48)
            setOnClickListener { openBook("") }
        }
        binding.breadcrumbs.addView(rootBtn)
        if (selectedBookKey.isNotEmpty()) {
            binding.breadcrumbs.addView(
                TextView(this).apply { text = "›"; gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(dp(16), dp(48))
            )
            val bookBtn = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = MubuAnnotatedLibrary.findBookTitle(this@ManualPickerActivity, selectedBookKey)
                setTextColor(ContextCompat.getColor(this@ManualPickerActivity, R.color.ui_red))
                textSize = 13f
                minimumHeight = dp(48)
            }
            binding.breadcrumbs.addView(bookBtn)
        }
        binding.breadcrumbScroll.post { binding.breadcrumbScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    private fun loadAnnotatedClassic() {
        val requestGeneration = ++generation
        val requestedBook = selectedBookKey
        rows = emptyList()
        filterEntries()
        binding.emptyList.visibility = View.GONE
        binding.listSummary.text = "正在读取已精注典籍…"
        executor.execute {
            val books = MubuAnnotatedLibrary.listBooks(this)
            val validBook = requestedBook.takeIf { k -> books.any { it.key == k } }.orEmpty()
            val mappedRows = if (validBook.isEmpty()) {
                books.map { b ->
                    val extra = buildString {
                        append("【${b.phase}】${b.games} 局 · ${b.cards} 卡")
                        if (b.better > 0) append(" · ★${b.better}更优")
                        if (b.errata > 0) append(" · ${b.errata}校勘")
                    }
                    PickerRow(
                        idKey = "book::${b.key}",
                        bookKey = b.key,
                        isDir = true,
                        isPersonal = false,
                        title = "《${b.title}》",
                        subtitle = "$extra\n${b.subtitle}",
                    )
                }
            } else {
                MubuAnnotatedLibrary.listGames(this, validBook).map { g ->
                    val meta = buildList {
                        if (g.subGroup.isNotBlank()) add(g.subGroup)
                        add("${g.moves.size}步")
                        add("${g.cardCount}处新注")
                        if (g.betterCount > 0) add("★${g.betterCount}更优")
                        if (g.initEval.isNotBlank()) add(g.initEval)
                    }.joinToString(" · ")
                    PickerRow(
                        idKey = "game::${g.bookKey}::${g.slug}",
                        bookKey = g.bookKey,
                        slug = g.slug,
                        isDir = false,
                        isPersonal = false,
                        title = g.title,
                        subtitle = meta,
                    )
                }
            }
            runOnUiThread {
                if (isDestroyed || isFinishing || requestGeneration != generation) return@runOnUiThread
                selectedBookKey = validBook
                binding.btnLibraryOverview.text = "${books.size}部新注"
                renderBreadcrumbs()
                rows = mappedRows
                filterEntries()
            }
        }
    }

    private fun loadPersonalList() {
        val requestGeneration = ++generation
        rows = emptyList()
        filterEntries()
        binding.emptyList.visibility = View.GONE
        binding.listSummary.text = "正在读取个人棋谱…"
        executor.execute {
            val list = MubuPersonalManuals.listManuals(this)
            runOnUiThread {
                if (isDestroyed || isFinishing || requestGeneration != generation) return@runOnUiThread
                rows = list.map { item ->
                    val meta = listOfNotNull(
                        item.dateStr.takeIf { it.isNotBlank() },
                        "${item.moveCount}步",
                        item.result.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    PickerRow(
                        idKey = "personal::${item.file.path}",
                        file = item.file,
                        isDir = false,
                        isPersonal = true,
                        title = item.title,
                        subtitle = "$meta（长按可删除）",
                    )
                }
                filterEntries()
            }
        }
    }

    private fun filterEntries() {
        val query = binding.searchManual.text?.toString()?.trim().orEmpty()
        val visible = rows.filter { it.title.contains(query, ignoreCase = true) || it.subtitle.contains(query, ignoreCase = true) }
        adapter.submitList(visible) { binding.manualList.scrollToPosition(0) }
        if (activeTab == TAB_PERSONAL) {
            binding.listSummary.text = "个人棋谱 · 共 ${visible.size} 局 · 点击回看，长按删除"
            binding.emptyList.text = if (query.isEmpty()) {
                "还没有保存的个人棋谱\n在对弈界面点击「存棋谱」即可保存到这里"
            } else {
                "没有找到匹配的个人棋谱"
            }
        } else if (selectedBookKey.isEmpty()) {
            binding.listSummary.text = "仅展示已完成引擎精注的典籍 · 共 ${visible.size} 部（免初始化秒开）"
            binding.emptyList.text = if (query.isEmpty()) "暂无已精注典籍" else "没有找到匹配的典籍"
        } else {
            val bookName = MubuAnnotatedLibrary.findBookTitle(this, selectedBookKey)
            binding.listSummary.text = "《$bookName》 · 共 ${visible.size} 局（均含精注讲解）"
            binding.emptyList.text = if (query.isEmpty()) "当前典籍暂无棋局" else "没有找到匹配的棋局"
        }
        binding.emptyList.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("bookKey", selectedBookKey)
        outState.putString("tab", activeTab)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        ++generation
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private inner class ManualAdapter : ListAdapter<PickerRow, ManualRow>(object : DiffUtil.ItemCallback<PickerRow>() {
        override fun areItemsTheSame(oldItem: PickerRow, newItem: PickerRow) = oldItem.idKey == newItem.idKey
        override fun areContentsTheSame(oldItem: PickerRow, newItem: PickerRow) = oldItem == newItem
    }) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ManualRow {
            val row = LinearLayout(this@ManualPickerActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(76)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setBackgroundResource(R.drawable.ui_card)
                withStyledAttributes(attrs = intArrayOf(android.R.attr.selectableItemBackground)) {
                    foreground = getDrawable(0)
                }
                isClickable = true
                isFocusable = true
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
            }
            val icon = ImageView(this@ManualPickerActivity)
            row.addView(icon, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(14) })
            val text = LinearLayout(this@ManualPickerActivity).apply { orientation = LinearLayout.VERTICAL }
            val title = TextView(this@ManualPickerActivity).apply {
                textSize = 15.5f
                setTextColor(ContextCompat.getColor(context, R.color.ui_ink))
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val subtitle = TextView(this@ManualPickerActivity).apply {
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.ui_muted))
                setPadding(0, dp(4), 0, 0)
            }
            text.addView(title)
            text.addView(subtitle)
            row.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this@ManualPickerActivity).apply {
                this.text = "›"
                textSize = 24f
                setTextColor(ContextCompat.getColor(context, R.color.ui_muted))
                setPadding(dp(12), 0, 0, 0)
            })
            return ManualRow(row, icon, title, subtitle)
        }

        override fun onBindViewHolder(holder: ManualRow, position: Int) {
            val entry = getItem(position)
            holder.title.text = entry.title
            holder.subtitle.text = entry.subtitle
            holder.icon.setImageResource(if (entry.isDir) R.drawable.ic_manual_folder else R.drawable.manual)
            val tint = when {
                entry.isDir -> ContextCompat.getColor(this@ManualPickerActivity, R.color.ui_red)
                entry.isPersonal -> Color.parseColor("#0F766E")
                else -> ContextCompat.getColor(this@ManualPickerActivity, R.color.ui_red)
            }
            holder.icon.setColorFilter(tint)
            holder.itemView.setOnClickListener {
                if (entry.isDir) {
                    openBook(entry.bookKey)
                } else if (entry.isPersonal && entry.file != null) {
                    setResult(
                        Activity.RESULT_OK,
                        Intent()
                            .putExtra(EXTRA_MANUAL, entry.file.path)
                            .putExtra(EXTRA_TAB, TAB_PERSONAL)
                    )
                    finish()
                } else {
                    setResult(
                        Activity.RESULT_OK,
                        Intent()
                            .putExtra(EXTRA_ANNOTATED_BOOK, entry.bookKey)
                            .putExtra(EXTRA_ANNOTATED_SLUG, entry.slug)
                            .putExtra(EXTRA_TAB, TAB_CLASSIC)
                    )
                    finish()
                }
            }
            if (entry.isPersonal && entry.file != null) {
                val file = entry.file
                holder.itemView.setOnLongClickListener {
                    MaterialAlertDialogBuilder(this@ManualPickerActivity)
                        .setTitle("删除个人棋谱？")
                        .setMessage("确定要删除「${entry.title}」吗？此操作不影响精注典籍。")
                        .setPositiveButton("删除") { _, _ ->
                            if (MubuPersonalManuals.deleteManual(this@ManualPickerActivity, file)) {
                                Toast.makeText(this@ManualPickerActivity, "已删除", Toast.LENGTH_SHORT).show()
                                loadPersonalList()
                            } else {
                                Toast.makeText(this@ManualPickerActivity, "删除失败", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton("取消", null)
                        .show()
                    true
                }
            } else {
                holder.itemView.setOnLongClickListener(null)
            }
        }
    }

    private class ManualRow(view: View, val icon: ImageView, val title: TextView, val subtitle: TextView) : RecyclerView.ViewHolder(view)

    companion object {
        const val EXTRA_BOOK_KEY = "manual_book_key"
        const val EXTRA_ANNOTATED_BOOK = "manual_annotated_book"
        const val EXTRA_ANNOTATED_SLUG = "manual_annotated_slug"
        const val EXTRA_MANUAL = "manual_path"
        const val EXTRA_TAB = "manual_tab"
        const val TAB_CLASSIC = "classic"
        const val TAB_PERSONAL = "personal"
    }
}
