package com.zfdang.chess.mubu

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File

data class MubuCard(
    val summary: String,
    val mainLineExplanation: String,
    val comparison: String,
    val takeaway: String,
    val citedMoves: List<String>,
)

data class MubuAnnotation(
    val slug: String,
    val gameTitle: String,
    val ply: Int,
    val fenBefore: String,
    val bookZh: String,
    val bookUci: String,
    val bestZh: String,
    val bestUci: String,
    val evalDesc: String,
    val pv1Zh: String,
    val pv2Zh: String,
    val valid: Boolean,
    val hallucinatedMoves: List<String>,
    val card: MubuCard,
    val sourceLabel: String = "离线古谱新注",
)

object MubuAnnotationStore {
    private const val TAG = "MubuStore"
    private const val BUNDLED_ASSET = "mubu/mubu_annotations_pack_v1.json"
    private const val IMPORTED_FILE = "mubu_imported_pack.json"
    private const val LIVE_CACHE_FILE = "mubu_live_cache.json"

    private val byFenKey = LinkedHashMap<String, MubuAnnotation>()
    private var loaded = false

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            context.assets.open(BUNDLED_ASSET).bufferedReader(Charsets.UTF_8).use {
                loadPackJson(it.readText(), "内置古谱新注")
            }
        }.onFailure { Log.w(TAG, "No bundled pack: ${it.message}") }

        val imported = File(context.filesDir, IMPORTED_FILE)
        if (imported.isFile) {
            runCatching { loadPackJson(imported.readText(Charsets.UTF_8), "已导入新注包") }
                .onFailure { Log.w(TAG, "Failed reading imported pack: ${it.message}") }
        }

        val liveCache = File(context.filesDir, LIVE_CACHE_FILE)
        if (liveCache.isFile) {
            runCatching {
                val root = JSONObject(liveCache.readText(Charsets.UTF_8))
                val keys = root.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val obj = root.getJSONObject(k)
                    byFenKey[k] = parseAnnotation(obj, obj.optString("slug", "live"), obj.optString("game_title", "实时分析"), "AI 实时缓存")
                }
            }.onFailure { Log.w(TAG, "Failed reading live cache: ${it.message}") }
        }
        Log.i(TAG, "Loaded ${byFenKey.size} Mubu annotations")
    }

    fun normalizeFenKey(fen: String): String {
        val parts = fen.trim().split(Regex("\\s+"))
        return if (parts.size >= 2) "${parts[0]} ${parts[1]}" else fen.trim()
    }

    fun findByFen(context: Context, fen: String): MubuAnnotation? {
        ensureLoaded(context)
        return byFenKey[normalizeFenKey(fen)]
    }

    fun count(context: Context): Int {
        ensureLoaded(context)
        return byFenKey.size
    }

    fun listGamesSummary(context: Context): List<Pair<String, Int>> {
        ensureLoaded(context)
        val counts = LinkedHashMap<String, Int>()
        byFenKey.values.forEach {
            val label = it.gameTitle.ifBlank { it.slug }
            counts[label] = (counts[label] ?: 0) + 1
        }
        return counts.entries.map { it.key to it.value }
    }

    fun importPackJson(context: Context, rawJson: String): Int {
        ensureLoaded(context)
        val before = byFenKey.size
        loadPackJson(rawJson, "已导入新注包")
        File(context.filesDir, IMPORTED_FILE).writeText(rawJson, Charsets.UTF_8)
        return (byFenKey.size - before).coerceAtLeast(0)
    }

    @Synchronized
    fun saveLiveAnnotation(context: Context, ann: MubuAnnotation) {
        ensureLoaded(context)
        val key = normalizeFenKey(ann.fenBefore)
        byFenKey[key] = ann
        runCatching {
            val f = File(context.filesDir, LIVE_CACHE_FILE)
            val root = if (f.isFile) JSONObject(f.readText(Charsets.UTF_8)) else JSONObject()
            root.put(key, JSONObject().apply {
                put("slug", ann.slug)
                put("game_title", ann.gameTitle)
                put("ply", ann.ply)
                put("fen_before", ann.fenBefore)
                put("book_zh", ann.bookZh)
                put("book_uci", ann.bookUci)
                put("best_zh", ann.bestZh)
                put("best_uci", ann.bestUci)
                put("eval_desc", ann.evalDesc)
                put("pv1_zh", ann.pv1Zh)
                put("pv2_zh", ann.pv2Zh)
                put("validation", JSONObject().apply {
                    put("valid", ann.valid)
                    put("hallucinated_moves", org.json.JSONArray(ann.hallucinatedMoves))
                })
                put("card", JSONObject().apply {
                    put("summary", ann.card.summary)
                    put("main_line_explanation", ann.card.mainLineExplanation)
                    put("comparison", ann.card.comparison)
                    put("takeaway", ann.card.takeaway)
                    put("cited_moves", org.json.JSONArray(ann.card.citedMoves))
                })
            })
            f.writeText(root.toString(), Charsets.UTF_8)
        }.onFailure { Log.w(TAG, "Failed saving live cache: ${it.message}") }
    }

    private fun loadPackJson(raw: String, sourceLabel: String) {
        val root = JSONObject(raw)
        val games = root.optJSONArray("games") ?: return
        for (i in 0 until games.length()) {
            val g = games.getJSONObject(i)
            val slug = g.optString("slug", "game_$i")
            val title = g.optString("title", slug)
            val anns = g.optJSONArray("annotations") ?: continue
            for (j in 0 until anns.length()) {
                val obj = anns.getJSONObject(j)
                val parsed = parseAnnotation(obj, slug, title, sourceLabel)
                if (parsed.fenBefore.isNotBlank()) {
                    byFenKey[normalizeFenKey(parsed.fenBefore)] = parsed
                }
            }
        }
    }

    private fun parseAnnotation(
        obj: JSONObject,
        slug: String,
        title: String,
        sourceLabel: String,
    ): MubuAnnotation {
        val valObj = obj.optJSONObject("validation") ?: JSONObject()
        val halArr = valObj.optJSONArray("hallucinated_moves")
        val halList = mutableListOf<String>()
        if (halArr != null) {
            for (k in 0 until halArr.length()) halList.add(halArr.optString(k))
        }
        val cardObj = obj.optJSONObject("card") ?: JSONObject()
        val citedArr = cardObj.optJSONArray("cited_moves")
        val citedList = mutableListOf<String>()
        if (citedArr != null) {
            for (k in 0 until citedArr.length()) citedList.add(citedArr.optString(k))
        }
        return MubuAnnotation(
            slug = slug,
            gameTitle = title,
            ply = obj.optInt("ply", 0),
            fenBefore = obj.optString("fen_before", ""),
            bookZh = obj.optString("book_zh", ""),
            bookUci = obj.optString("book_uci", ""),
            bestZh = obj.optString("best_zh", ""),
            bestUci = obj.optString("best_uci", ""),
            evalDesc = obj.optString("eval_desc", ""),
            pv1Zh = obj.optString("pv1_zh", ""),
            pv2Zh = obj.optString("pv2_zh", ""),
            valid = valObj.optBoolean("valid", true),
            hallucinatedMoves = halList,
            card = MubuCard(
                summary = cardObj.optString("summary", ""),
                mainLineExplanation = cardObj.optString("main_line_explanation", ""),
                comparison = cardObj.optString("comparison", ""),
                takeaway = cardObj.optString("takeaway", ""),
                citedMoves = citedList,
            ),
            sourceLabel = sourceLabel,
        )
    }
}
