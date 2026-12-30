package com.zfdang.chess

import android.content.Context
import android.util.Log
import java.io.IOException
import java.util.Properties

class Settings(private val context: Context) {
    private val properties = Properties()

    companion object {
        private const val FILE_NAME = "settings.ini"
        const val SKILL_BEGINNER = 0
        const val SKILL_INTERMEDIATE = 1
        const val SKILL_ADVANCED = 2
        const val SKILL_MASTER = 3

        fun depthForSkill(level: Int): Int = when (level) {
            SKILL_BEGINNER -> 6
            SKILL_INTERMEDIATE -> 12
            SKILL_ADVANCED -> 18
            SKILL_MASTER -> 26
            else -> 12
        }

        fun skillLabel(level: Int): String = when (level) {
            SKILL_BEGINNER -> "入门"
            SKILL_INTERMEDIATE -> "进阶"
            SKILL_ADVANCED -> "高手"
            SKILL_MASTER -> "大师"
            else -> "进阶"
        }

        fun skillForDepth(depth: Int): Int = when {
            depth <= 8 -> SKILL_BEGINNER
            depth <= 14 -> SKILL_INTERMEDIATE
            depth <= 21 -> SKILL_ADVANCED
            else -> SKILL_MASTER
        }

        fun skillEquivalenceLabel(depth: Int): String {
            val level = skillForDepth(depth)
            val tier = skillLabel(level)
            val baseDepth = depthForSkill(level)
            return when {
                depth == baseDepth -> "相当于「$tier」标准档"
                depth > 26 -> "相当于「大师」加强（超深 $depth 层）"
                depth < 6 -> "相当于「入门」轻松模式"
                depth > baseDepth -> "相当于「$tier」偏强"
                else -> "相当于「$tier」偏轻"
            }
        }
    }

    private val openbook_key: String = "openbook"
    var openbook = true

    private val sound_effect_key: String = "sound_effect"
    var sound_effect = false
    private val history_moves_key: String = "history_moves"
    var history_moves = 0
    private val go_depth_key: String = "go_depth"
    var go_depth = false
    private val go_depth_value_key: String = "go_depth_value"
    var go_depth_value = 0
    private val go_time_key: String = "go_time"
    var go_time = false
    private val go_time_value_key: String = "go_time_value"
    var go_time_value = 0
    private val go_infinite_key: String = "go_infinite"
    var go_infinite = false

    private val red_go_first_key: String = "red_go_first"
    var red_go_first = true

    private val hash_size_key: String = "hash_size"
    var hash_size = 512

    private val random_move_key: String = "random_move"
    var random_move = true

    // M8: explicit player side & simplified skill preset
    private val human_plays_red_key: String = "human_plays_red"
    var human_plays_red = true

    private val skill_level_key: String = "skill_level"
    var skill_level = SKILL_INTERMEDIATE

    // M10: AI memory mode (false = 有限记忆/仅当局, true = 全局记忆/跨局教练)
    private val global_memory_key: String = "mubu_global_memory"
    var mubu_global_memory = false

    // v3.2: dismissible play tip & official Xiangqi time controls
    private val show_play_tip_key: String = "mubu_show_play_tip"
    var mubu_show_play_tip = true

    private val tc_id_key: String = "mubu_tc_id"
    var mubu_tc_id = "rapid10"

    private val tc_red_min_key: String = "mubu_tc_red_min"
    var mubu_tc_red_min = 10

    private val tc_blk_min_key: String = "mubu_tc_blk_min"
    var mubu_tc_blk_min = 10

    private val tc_inc_sec_key: String = "mubu_tc_inc_sec"
    var mubu_tc_inc_sec = 10

    init {
        loadSettings()

        openbook = getBoolean(openbook_key, true)
        sound_effect = getBoolean(sound_effect_key, true)
        history_moves = getInt(history_moves_key, 2)
        go_depth = getBoolean(go_depth_key, true)
        go_depth_value = getInt(go_depth_value_key, 12)
        go_time = getBoolean(go_time_key, false)
        go_time_value = getInt(go_time_value_key, 3000)
        go_infinite = getBoolean(go_infinite_key, false)
        red_go_first = getBoolean(red_go_first_key, true)
        hash_size = getInt(hash_size_key, 256)
        random_move = getBoolean(random_move_key, true)
        human_plays_red = getBoolean(human_plays_red_key, true)
        skill_level = getInt(skill_level_key, SKILL_INTERMEDIATE)
        mubu_global_memory = getBoolean(global_memory_key, false)
        mubu_show_play_tip = getBoolean(show_play_tip_key, true)
        mubu_tc_id = getString(tc_id_key, "rapid10")
        mubu_tc_red_min = getInt(tc_red_min_key, 10)
        mubu_tc_blk_min = getInt(tc_blk_min_key, 10)
        mubu_tc_inc_sec = getInt(tc_inc_sec_key, 10)
    }

    private fun loadSettings() {
        try {
            context.openFileInput(FILE_NAME).use { fis ->
                properties.load(fis)
            }
        } catch (e: IOException) {
            Log.e("SettingsManager", "Failed to load settings: " + e.message)
        }
    }

    fun saveSettings() {
        setBoolean(openbook_key, openbook)
        setBoolean(sound_effect_key, sound_effect)
        setInt(history_moves_key, history_moves)
        setBoolean(go_depth_key, go_depth)
        setInt(go_depth_value_key, go_depth_value)
        setBoolean(go_time_key, go_time)
        setInt(go_time_value_key, go_time_value)
        setBoolean(go_infinite_key, go_infinite)
        setBoolean(red_go_first_key, red_go_first)
        setInt(hash_size_key, hash_size)
        setBoolean(random_move_key, random_move)
        setBoolean(human_plays_red_key, human_plays_red)
        setInt(skill_level_key, skill_level)
        setBoolean(global_memory_key, mubu_global_memory)
        setBoolean(show_play_tip_key, mubu_show_play_tip)
        setString(tc_id_key, mubu_tc_id)
        setInt(tc_red_min_key, mubu_tc_red_min)
        setInt(tc_blk_min_key, mubu_tc_blk_min)
        setInt(tc_inc_sec_key, mubu_tc_inc_sec)

        try {
            context.openFileOutput(FILE_NAME, Context.MODE_PRIVATE).use { fos ->
                properties.store(fos, null)
            }
        } catch (e: IOException) {
            Log.e("SettingsManager", "Failed to save settings" + e.message)
        }
    }

    fun getGoCmd(): String {
        var goCmd = "go"
        if (go_depth) {
            goCmd += " depth $go_depth_value"
        } else if (go_time) {
            goCmd += " movetime $go_time_value"
        } else if (go_infinite) {
            goCmd += " infinite"
        }
        return goCmd
    }

    fun getString(key: String?, defaultValue: String?): String {
        return properties.getProperty(key, defaultValue)
    }

    fun setString(key: String?, value: String?) {
        properties.setProperty(key, value)
    }

    fun getInt(key: String?, defaultValue: Int): Int {
        return try {
            properties.getProperty(key, defaultValue.toString()).toInt()
        } catch (e: NumberFormatException) {
            defaultValue
        }
    }

    fun setInt(key: String?, value: Int) {
        properties.setProperty(key, value.toString())
    }

    fun getBoolean(key: String?, defaultValue: Boolean): Boolean {
        return properties.getProperty(key, defaultValue.toString()).toBoolean()
    }

    fun setBoolean(key: String?, value: Boolean) {
        properties.setProperty(key, value.toString())
    }
}
