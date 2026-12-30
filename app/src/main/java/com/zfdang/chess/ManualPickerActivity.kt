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
import com.zfdang.chess.manuals.ManualEntry
import com.zfdang.chess.mubu.MubuCoachUi
import com.zfdang.chess.mubu.MubuPersonalManuals
import com.zfdang.chess.utils.PathUtil
import com.zfdang.chess.utils.WindowInsetsUtil
import java.io.File
import java.util.concurrent.Executors

/**
 * Unified manual browser with cleanly separated tabs:
 * - 经典棋谱 (read-only built-in XQF library in "XQF/")
 * - 个人棋谱 (user's saved games in "PersonalManuals/", supports long-press delete)
 */
class ManualPickerActivity : AppCompatActivity() {
    private data class PickerRow(
        val file: File,
        val isDir: Boolean,
        val isPersonal: Boolean,
        val title: String,
        val subtitle: String,
    )

    private lateinit var binding: ActivityManualPickerBinding
    private lateinit var library: File
    private lateinit var directory: File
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

        library = File(PathUtil.getInternalAppFilesDir(this, "XQF")).canonicalFile
        val requested = savedInstanceState?.getString("directory") ?: intent.getStringExtra(EXTRA_DIRECTORY)
        directory = requested?.let { safeDirectory(File(it)) } ?: library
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
                if (activeTab == TAB_CLASSIC && directory != library) {
                    openDirectory(directory.parentFile ?: library)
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
        if (activeTab == TAB_PERSONAL) loadPersonalList() else loadClassicDirectory()
    }

    private fun safeDirectory(file: File): File? = runCatching {
        file.canonicalFile.takeIf { it.isDirectory && (it == library || it.path.startsWith(library.path + File.separator)) }
    }.getOrNull()

    private fun openDirectory(file: File) {
        directory = safeDirectory(file) ?: library
        binding.searchManual.setText("")
        binding.searchManual.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(binding.searchManual.windowToken, 0)
        loadClassicDirectory()
    }

    private fun loadClassicDirectory() {
        val requested = directory
        val requestGeneration = ++generation
        rows = emptyList()
        filterEntries()
        binding.emptyList.visibility = View.GONE
        binding.listSummary.text = getString(R.string.manual_picker_loading)
        binding.breadcrumbs.removeAllViews()
        val chain = generateSequence(directory) { if (it == library) null else it.parentFile }.toList().reversed()
        chain.forEachIndexed { index, folder ->
            val button = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = if (folder == library) getString(R.string.manual_library) else folder.name
                setTextColor(ContextCompat.getColor(this@ManualPickerActivity, if (folder == directory) R.color.ui_red else R.color.ui_muted))
                textSize = 13f
                minimumHeight = dp(48)
                setOnClickListener { openDirectory(folder) }
            }
            binding.breadcrumbs.addView(button)
            if (index != chain.lastIndex) {
                binding.breadcrumbs.addView(
                    TextView(this).apply { text = "›"; gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(dp(16), dp(48))
                )
            }
        }
        binding.breadcrumbScroll.post { binding.breadcrumbScroll.fullScroll(View.FOCUS_RIGHT) }
        executor.execute {
            val files = runCatching { ManualEntry.readDirectory(requested) }.getOrNull()
            runOnUiThread {
                if (isDestroyed || isFinishing || requestGeneration != generation) return@runOnUiThread
                rows = files.orEmpty().map { entry ->
                    PickerRow(
                        file = entry.file,
                        isDir = entry.isDir,
                        isPersonal = false,
                        title = entry.title,
                        subtitle = if (entry.isDir) getString(R.string.manual_folder_hint) else getString(R.string.manual_file_hint),
                    )
                }
                filterEntries()
                if (files == null) {
                    binding.emptyList.text = getString(R.string.manual_picker_unavailable)
                    binding.emptyList.visibility = View.VISIBLE
                }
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
        } else {
            binding.listSummary.text = getString(R.string.manual_picker_summary, visible.count { it.isDir }, visible.count { !it.isDir })
            binding.emptyList.text = if (query.isEmpty()) getString(R.string.manual_empty_folder) else getString(R.string.manual_search_empty)
        }
        binding.emptyList.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("directory", directory.path)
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
        override fun areItemsTheSame(oldItem: PickerRow, newItem: PickerRow) = oldItem.file.path == newItem.file.path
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
            val file = entry.file
            holder.title.text = entry.title
            holder.subtitle.text = entry.subtitle
            holder.icon.setImageResource(if (entry.isDir) R.drawable.ic_manual_folder else R.drawable.manual)
            val tint = when {
                entry.isDir -> ContextCompat.getColor(this@ManualPickerActivity, R.color.ui_muted)
                entry.isPersonal -> Color.parseColor("#0F766E")
                else -> ContextCompat.getColor(this@ManualPickerActivity, R.color.ui_red)
            }
            holder.icon.setColorFilter(tint)
            holder.itemView.setOnClickListener {
                if (entry.isDir) {
                    openDirectory(file)
                } else {
                    setResult(
                        Activity.RESULT_OK,
                        Intent()
                            .putExtra(EXTRA_MANUAL, file.path)
                            .putExtra(EXTRA_TAB, if (entry.isPersonal) TAB_PERSONAL else TAB_CLASSIC)
                    )
                    finish()
                }
            }
            if (entry.isPersonal) {
                holder.itemView.setOnLongClickListener {
                    MaterialAlertDialogBuilder(this@ManualPickerActivity)
                        .setTitle("删除个人棋谱？")
                        .setMessage("确定要删除「${entry.title}」吗？此操作不影响经典棋谱。")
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
        const val EXTRA_DIRECTORY = "manual_directory"
        const val EXTRA_MANUAL = "manual_path"
        const val EXTRA_TAB = "manual_tab"
        const val TAB_CLASSIC = "classic"
        const val TAB_PERSONAL = "personal"
    }
}
