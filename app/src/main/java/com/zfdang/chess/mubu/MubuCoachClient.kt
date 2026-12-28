package com.zfdang.chess.mubu

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class MubuApiConfig(
    val baseUrl: String = DEFAULT_BASE_URL,
    val apiKey: String = "",
    val model: String = DEFAULT_MODEL,
) {
    val isConfigured: Boolean get() = apiKey.isNotBlank()

    companion object {
        const val DEFAULT_BASE_URL = "https://ai.api.tm/v1"
        const val DEFAULT_MODEL = "deepseek-flash-economy"
        private const val PREF_NAME = "mubu_api_prefs"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_MODEL = "model"

        fun load(context: Context): MubuApiConfig {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return MubuApiConfig(
                baseUrl = sp.getString(KEY_BASE_URL, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL,
                apiKey = sp.getString(KEY_API_KEY, "") ?: "",
                model = sp.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL,
            )
        }

        fun save(context: Context, config: MubuApiConfig) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_BASE_URL, config.baseUrl.trim())
                .putString(KEY_API_KEY, config.apiKey.trim())
                .putString(KEY_MODEL, config.model.trim())
                .apply()
        }
    }
}

/**
 * OpenAI-compatible BYOK client with L0/L1/L2 memory context injection.
 * Never logs or hardcodes API keys.
 */
object MubuCoachClient {
    private fun completionsUrl(baseUrl: String): String {
        val base = baseUrl.trim().trimEnd('/')
        return when {
            base.endsWith("/chat/completions") -> base
            base.endsWith("/v1") -> "$base/chat/completions"
            else -> "$base/v1/chat/completions"
        }
    }

    fun explainCurrentPosition(
        context: Context,
        fen: String,
        gameTitle: String,
        ply: Int,
        origComment: String,
        contextBlock: String = "",
        globalMemoryUsed: Boolean = false,
    ): MubuAnnotation {
        val cfg = MubuApiConfig.load(context)
        require(cfg.isConfigured) { "请先在「API Key 设置」中填入 API Key" }

        val sideZh = if (fen.trim().split(Regex("\\s+")).getOrNull(1) == "b") "黑方" else "红方"
        val sysPrompt = "你是严谨、通俗的中国象棋私人教练。请简洁思考，不要冗长推演，直接输出合法 JSON 对象，不要包含 Markdown 代码块。"
        val userPrompt = buildString {
            appendLine("请为以下中国象棋局面生成教学卡片：")
            appendLine("- 棋谱/对局：$gameTitle（第 $ply 步）")
            appendLine("- 行棋方：$sideZh")
            appendLine("- FEN：$fen")
            if (origComment.isNotBlank()) appendLine("- 原谱注释：$origComment")
            if (contextBlock.isNotBlank()) {
                appendLine()
                appendLine(contextBlock)
            }
            appendLine()
            appendLine("注意：若未提供引擎长变，请侧重战略意图、关键子力与常见得失，不要硬编非法长变。如果提供了用户批注/跨局记忆/推演序列，请在讲解中自然回应。")
            appendLine(
                """请按 JSON 输出：{"summary":"核心意图(1-2句)","main_line_explanation":"关键攻防计划","comparison":"常见误区/推演评估","takeaway":"一句口诀","cited_moves":[]}"""
            )
        }

        val payload = JSONObject().apply {
            put("model", cfg.model)
            put("temperature", 0.2)
            put("max_tokens", 4096)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", sysPrompt))
                put(JSONObject().put("role", "user").put("content", userPrompt))
            })
        }

        val conn = (URL(completionsUrl(cfg.baseUrl)).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 75000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer ${cfg.apiKey}")
        }

        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload.toString())
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            if (code !in 200..299) {
                throw RuntimeException("HTTP $code: ${body.take(200)}")
            }
            val resp = JSONObject(body)
            val content = resp.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .optString("content", "")
                .trim()
            if (content.isBlank()) {
                throw RuntimeException("模型返回空内容，请稍后重试")
            }
            val cardJson = extractJson(content)
            val modeTag = if (globalMemoryUsed) "全局记忆" else "当局记忆"
            val ann = MubuAnnotation(
                slug = "live",
                gameTitle = gameTitle,
                ply = ply,
                fenBefore = fen,
                bookZh = "",
                bookUci = "",
                bestZh = "",
                bestUci = "",
                evalDesc = "AI 讲解 · $modeTag",
                pv1Zh = "",
                pv2Zh = "",
                valid = true,
                hallucinatedMoves = emptyList(),
                card = MubuCard(
                    summary = cardJson.optString("summary", "-"),
                    mainLineExplanation = cardJson.optString("main_line_explanation", "-"),
                    comparison = cardJson.optString("comparison", "-"),
                    takeaway = cardJson.optString("takeaway", "-"),
                    citedMoves = emptyList(),
                ),
                sourceLabel = "AI 实时 (${cfg.model})",
            )
            MubuAnnotationStore.saveLiveAnnotation(context, ann)
            return ann
        } finally {
            conn.disconnect()
        }
    }

    private fun extractJson(text: String): JSONObject {
        var cleaned = text.trim()
        if (cleaned.startsWith("```")) {
            cleaned = cleaned.replace(Regex("^```(?:json)?\\s*"), "")
                .replace(Regex("\\s*```$"), "")
        }
        runCatching { return JSONObject(cleaned) }
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return JSONObject(cleaned.substring(start, end + 1))
        }
        throw RuntimeException("模型未返回合法 JSON")
    }
}
