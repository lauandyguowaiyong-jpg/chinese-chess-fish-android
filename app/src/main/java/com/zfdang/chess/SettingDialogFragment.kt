package com.zfdang.chess

import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.fragment.app.DialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.controllers.GameController
import com.zfdang.chess.mubu.MubuClockController
import com.zfdang.chess.mubu.MubuCoachUi
import com.zfdang.chess.mubu.MubuMemoryUi

class SettingDialogFragment : DialogFragment() {
    interface SettingDialogListener {
        fun onDialogPositiveClick()
        fun onDialogNegativeClick()
    }

    private lateinit var settings: Settings
    private lateinit var controller: GameController
    private var engineInfo: String = "内置智能分析"
    var listener: SettingDialogListener? = null

    fun setController(controller: GameController) {
        this.controller = controller
        this.settings = controller.settings
    }

    fun setEngineInfo(info: String?) {
        engineInfo = info?.takeIf { it.isNotBlank() } ?: "内置智能分析"
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_Chess_Dialog)
            .setBackground(AppCompatResources.getDrawable(requireContext(), R.drawable.ui_dialog_background))
        val inflater = android.view.LayoutInflater.from(builder.context)
        val view: View = inflater.inflate(R.layout.setting_dialog, null)

        val engineInfoTV = view.findViewById<TextView>(R.id.textView_engine_info)
        engineInfoTV.text = "分析引擎：内置智能分析"

        val radioHumanRed = view.findViewById<RadioButton>(R.id.radio_human_red)
        val radioHumanBlack = view.findViewById<RadioButton>(R.id.radio_human_black)

        val skillRadios = listOf<RadioButton>(
            view.findViewById(R.id.radio_skill_0),
            view.findViewById(R.id.radio_skill_1),
            view.findViewById(R.id.radio_skill_2),
            view.findViewById(R.id.radio_skill_3),
        )

        val booleanSound = view.findViewById<CompoundButton>(R.id.boolean_sound)
        val booleanShowTip = view.findViewById<CompoundButton>(R.id.boolean_show_play_tip)
        val btnTimeControl = view.findViewById<MaterialButton>(R.id.btn_mubu_time_control)
        val historyInput = view.findViewById<SeekBar>(R.id.seekbar_history)
        val historyText = view.findViewById<TextView>(R.id.textview_history)
        val booleanGlobalMem = view.findViewById<CompoundButton>(R.id.boolean_global_memory)

        val booleanOpenbook = view.findViewById<CompoundButton>(R.id.boolean_openbook)
        val randomMove = view.findViewById<CompoundButton>(R.id.boolean_randommove)

        val radioDepth = view.findViewById<RadioButton>(R.id.radioButton_depth)
        val depthInput = view.findViewById<SeekBar>(R.id.seekBar_depth)
        val depthText = view.findViewById<TextView>(R.id.textView_depth)
        val depthEquiv = view.findViewById<TextView>(R.id.textView_depth_equiv)

        val radioTime = view.findViewById<RadioButton>(R.id.radioButton_time)
        val timeInput = view.findViewById<SeekBar>(R.id.seekBar_time)
        val timeText = view.findViewById<TextView>(R.id.textView_time)

        val radioInfinite = view.findViewById<RadioButton>(R.id.radioButton_infinite)

        val seekbarHash = view.findViewById<SeekBar>(R.id.seekbar_hash)
        val textviewHash = view.findViewById<TextView>(R.id.textview_hash)

        val btnToggleExpert = view.findViewById<MaterialButton>(R.id.btn_toggle_expert)
        val expertSection = view.findViewById<LinearLayout>(R.id.expert_section)
        val btnApiCfg = view.findViewById<MaterialButton>(R.id.btn_mubu_api_cfg)
        val btnMemMgr = view.findViewById<MaterialButton>(R.id.btn_mubu_memory_mgr)

        // Load current settings
        if (settings.human_plays_red) radioHumanRed.isChecked = true else radioHumanBlack.isChecked = true
        skillRadios.getOrNull(settings.skill_level.coerceIn(0, 3))?.isChecked = true

        booleanSound.isChecked = settings.sound_effect
        booleanShowTip.isChecked = settings.mubu_show_play_tip
        btnTimeControl.text = "⏱ 对弈计时赛制：${MubuClockController.describeSettings(settings)}"
        btnTimeControl.setOnClickListener {
            activity?.let { act ->
                MubuClockController.showTimeControlDialog(act, settings) {
                    btnTimeControl.text = "⏱ 对弈计时赛制：${MubuClockController.describeSettings(settings)}"
                }
            }
        }
        historyInput.progress = settings.history_moves.coerceIn(0, 6)
        historyText.text = historyInput.progress.toString()
        booleanGlobalMem.isChecked = settings.mubu_global_memory

        booleanOpenbook.isChecked = settings.openbook
        randomMove.isChecked = settings.random_move

        depthInput.progress = settings.go_depth_value.coerceIn(4, 40)
        depthText.text = depthInput.progress.toString()
        depthEquiv.text = Settings.skillEquivalenceLabel(depthInput.progress)
        val secValue = (settings.go_time_value / 1000).coerceIn(1, 20)
        timeInput.progress = secValue
        timeText.text = "$secValue 秒"

        when {
            settings.go_time -> radioTime.isChecked = true
            settings.go_infinite -> radioInfinite.isChecked = true
            else -> radioDepth.isChecked = true
        }

        seekbarHash.progress = settings.hash_size.coerceIn(64, 512)
        textviewHash.text = seekbarHash.progress.toString()

        // Selecting a skill preset automatically updates depth, equiv label & selects depth mode
        skillRadios.forEachIndexed { idx, rb ->
            rb.setOnClickListener {
                val mappedDepth = Settings.depthForSkill(idx)
                depthInput.progress = mappedDepth
                depthText.text = mappedDepth.toString()
                depthEquiv.text = Settings.skillEquivalenceLabel(mappedDepth)
                radioDepth.isChecked = true
            }
        }

        historyInput.setOnSeekBarChangeListener(simpleSeek { historyText.text = "$it" })
        depthInput.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                depthText.text = "$progress"
                depthEquiv.text = Settings.skillEquivalenceLabel(progress)
                if (fromUser) {
                    val matchedSkill = Settings.skillForDepth(progress)
                    skillRadios.getOrNull(matchedSkill)?.isChecked = true
                    radioDepth.isChecked = true
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })
        timeInput.setOnSeekBarChangeListener(simpleSeek { timeText.text = "$it 秒" })
        seekbarHash.setOnSeekBarChangeListener(simpleSeek { textviewHash.text = "$it" })

        btnToggleExpert.setOnClickListener {
            val show = expertSection.visibility != View.VISIBLE
            expertSection.visibility = if (show) View.VISIBLE else View.GONE
            btnToggleExpert.text = if (show) "▾ 收起专家与进阶设置" else "▸ 展开专家与进阶设置"
        }

        btnApiCfg.setOnClickListener {
            activity?.let { MubuCoachUi.showApiSettingsDialog(it) }
        }
        btnMemMgr.setOnClickListener {
            activity?.let { MubuMemoryUi.showMemoryManagerDialog(it, settings) }
        }

        builder.setView(view)
            .setTitle("对弈与 AI 教练设置")
            .setPositiveButton("保存设置") { _, _ ->
                settings.human_plays_red = radioHumanRed.isChecked
                val pickedSkill = skillRadios.indexOfFirst { it.isChecked }.takeIf { it >= 0 } ?: Settings.SKILL_INTERMEDIATE
                settings.skill_level = pickedSkill
                settings.sound_effect = booleanSound.isChecked
                settings.mubu_show_play_tip = booleanShowTip.isChecked
                settings.history_moves = historyInput.progress
                settings.mubu_global_memory = booleanGlobalMem.isChecked
                settings.openbook = booleanOpenbook.isChecked
                settings.random_move = randomMove.isChecked
                settings.go_depth = radioDepth.isChecked
                settings.go_depth_value = depthInput.progress
                settings.go_time = radioTime.isChecked
                settings.go_time_value = timeInput.progress * 1000
                settings.go_infinite = radioInfinite.isChecked
                settings.hash_size = seekbarHash.progress
                settings.saveSettings()
                controller.applyEngineSetting()
                listener?.onDialogPositiveClick()
            }
            .setNegativeButton("取消") { dialog, _ ->
                listener?.onDialogNegativeClick()
                dialog.cancel()
            }

        return builder.create()
    }

    private fun simpleSeek(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) = onChange(progress)
        override fun onStartTrackingTouch(seekBar: SeekBar) {}
        override fun onStopTrackingTouch(seekBar: SeekBar) {}
    }
}
