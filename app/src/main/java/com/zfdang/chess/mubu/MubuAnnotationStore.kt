package com.zfdang.chess.mubu

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.GZIPInputStream

data class MubuBookMeta(
    val key: String,
    val title: String,
    val subtitle: String,
    val phase: String,
    val games: Int,
    val cards: Int,
    val better: Int,
    val fatal: Int,
    val errata: Int,
)

data class MubuErrataItem(
    val bookKey: String,
    val title: String,
    val claimedVerdict: String,
    val engineEval: String,
    val verdictAudit: String,
)

data class MubuCard(
    val summary: String,
    val mainLineExplanation: String,
    val comparison: String,
    val citedMoves: List<String>,
    val endgameVerdict: String = "",
    val tacticalMotif: String = "",
    val macroIntent: String = "",
    val trapWarning: String = "",
    val sandboxPrompt: String = "",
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
    val roleTag: String = "",
    val material: String = "",
    val pv3Zh: String = "",
    val bookAfterEvalDesc: String = "",
    val bookRefuteZh: String = "",
    val engineBetter: Boolean = false,
    val engineBetterLevel: String = "",
    val engineGainCp: Int = 0,
    val claimedVerdict: String = "",
    val verdictAudit: String = "",
)

object MubuAnnotationStore {
    private const val TAG = "MubuStore"
    private const val BUNDLED_V3_GZ = "mubu/mubu_books_v3.json.gz"
    private const val LEGACY_ASSET = "mubu/mubu_annotations_pack_v1.json"
    private const val IMPORTED_FILE = "mubu_imported_pack.json"
    private const val LIVE_CACHE_FILE = "mubu_live_cache.json"

    private val byFenKey = LinkedHashMap<String, MubuAnnotation>()
    private val booksList = mutableListOf<MubuBookMeta>()
    private val errataList = mutableListOf<MubuErrataItem>()
    private var loaded = false

    fun scrubUi(raw: String): String = raw
        .replace("皮卡鱼发现致命更优解", "发现致命更优解")
        .replace("皮卡鱼发现重大更优解", "发现重大更优解")
        .replace("皮卡鱼发现更优解", "发现更优解")
        .replace("皮卡鱼", "引擎")

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true

        // 1. Primary bundled 7-book gzip pack (v3.2)
        val loadedV3 = runCatching {
            context.assets.open(BUNDLED_V3_GZ).use { rawIn ->
                GZIPInputStream(rawIn).bufferedReader(Charsets.UTF_8).use { br ->
                    loadV3BundleJson(br.readText())
                }
            }
            true
        }.getOrElse {
            Log.w(TAG, "No v3 gz pack: ${it.message}")
            false
        }

        // 2. Fallback legacy v1 pack if v3 asset missing
        if (!loadedV3) {
            runCatching {
                context.assets.open(LEGACY_ASSET).bufferedReader(Charsets.UTF_8).use {
                    loadPackJson(it.readText(), "内置古谱新注")
                }
            }.onFailure { Log.w(TAG, "No legacy pack: ${it.message}") }
        }

        // 3. Optional user-imported JSON pack
        val imported = File(context.filesDir, IMPORTED_FILE)
        if (imported.isFile) {
            runCatching { loadPackJson(imported.readText(Charsets.UTF_8), "已导入新注包") }
                .onFailure { Log.w(TAG, "Failed reading imported pack: ${it.message}") }
        }

        // 4. Local AI live cache
        val liveCache = File(context.filesDir, LIVE_CACHE_FILE)
        if (liveCache.isFile) {
            runCatching {
                val root = JSONObject(liveCache.readText(Charsets.UTF_8))
                val keys = root.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val obj = root.getJSONObject(k)
                    byFenKey[k] = parseLegacyAnnotation(obj, obj.optString("slug", "live"), obj.optString("game_title", "实时分析"), "AI 实时缓存")
                }
            }.onFailure { Log.w(TAG, "Failed reading live cache: ${it.message}") }
        }
        Log.i(TAG, "Loaded ${booksList.size} books, ${byFenKey.size} annotations, ${errataList.size} errata")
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

    fun listBooks(context: Context): List<MubuBookMeta> {
        ensureLoaded(context)
        return booksList.toList()
    }

    fun listErrata(context: Context): List<MubuErrataItem> {
        ensureLoaded(context)
        return errataList.toList()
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
        if (rawJson.contains("\"schema\":\"mubu_books_v3\"") || rawJson.contains("\"schema\": \"mubu_books_v3\"")) {
            loadV3BundleJson(rawJson)
        } else {
            loadPackJson(rawJson, "已导入新注包")
        }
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
                    put("hallucinated_moves", JSONArray(ann.hallucinatedMoves))
                })
                put("card", JSONObject().apply {
                    put("summary", ann.card.summary)
                    put("main_line_explanation", ann.card.mainLineExplanation)
                    put("comparison", ann.card.comparison)
                    put("endgame_verdict", ann.card.endgameVerdict)
                    put("macro_intent", ann.card.macroIntent)
                    put("trap_warning", ann.card.trapWarning)
                    put("sandbox_prompt", ann.card.sandboxPrompt)
                    put("cited_moves", JSONArray(ann.card.citedMoves))
                })
            })
            f.writeText(root.toString(), Charsets.UTF_8)
        }.onFailure { Log.w(TAG, "Failed saving live cache: ${it.message}") }
    }

    private fun loadV3BundleJson(raw: String) {
        val root = JSONObject(raw)
        booksList.clear()
        val booksArr = root.optJSONArray("books")
        if (booksArr != null) {
            for (i in 0 until booksArr.length()) {
                val b = booksArr.getJSONObject(i)
                booksList.add(
                    MubuBookMeta(
                        key = b.optString("key"),
                        title = b.optString("title"),
                        subtitle = b.optString("sub"),
                        phase = b.optString("phase"),
                        games = b.optInt("games"),
                        cards = b.optInt("cards"),
                        better = b.optInt("better"),
                        fatal = b.optInt("fatal"),
                        errata = b.optInt("errata"),
                    )
                )
            }
        }
        errataList.clear()
        val errArr = root.optJSONArray("errata")
        if (errArr != null) {
            for (i in 0 until errArr.length()) {
                val e = errArr.getJSONObject(i)
                errataList.add(
                    MubuErrataItem(
                        bookKey = e.optString("b"),
                        title = e.optString("t"),
                        claimedVerdict = e.optString("cv"),
                        engineEval = scrubUi(e.optString("ev")),
                        verdictAudit = scrubUi(e.optString("va")),
                    )
                )
            }
        }
        val anns = root.optJSONArray("annotations") ?: return
        for (i in 0 until anns.length()) {
            val o = anns.getJSONObject(i)
            val fen = o.optString("f")
            if (fen.isBlank()) continue
            val cObj = o.optJSONObject("c") ?: JSONObject()
            val citedArr = cObj.optJSONArray("cited_moves")
            val cited = mutableListOf<String>()
            if (citedArr != null) {
                for (k in 0 until citedArr.length()) cited.add(citedArr.optString(k))
            }
            val src = scrubUi(o.optString("s", "离线古谱新注"))
            val ann = MubuAnnotation(
                slug = o.optString("b", "book"),
                gameTitle = o.optString("t", ""),
                ply = o.optInt("p", 0),
                fenBefore = fen,
                bookZh = o.optString("bz", ""),
                bookUci = o.optString("bu", ""),
                bestZh = o.optString("ez", ""),
                bestUci = o.optString("eu", ""),
                evalDesc = scrubUi(o.optString("ev", "")),
                pv1Zh = o.optString("p1", ""),
                pv2Zh = o.optString("p2", ""),
                valid = o.optInt("v", 1) == 1,
                hallucinatedMoves = emptyList(),
                card = MubuCard(
                    summary = scrubUi(cObj.optString("summary", "")),
                    mainLineExplanation = scrubUi(cObj.optString("main_line_explanation", "")),
                    comparison = scrubUi(cObj.optString("comparison", "")),
                    citedMoves = cited,
                    endgameVerdict = scrubUi(cObj.optString("endgame_verdict", "")),
                    tacticalMotif = scrubUi(cObj.optString("tactical_motif", "")),
                    macroIntent = scrubUi(cObj.optString("macro_intent", "")),
                    trapWarning = scrubUi(cObj.optString("trap_warning", "")),
                    sandboxPrompt = scrubUi(cObj.optString("sandbox_prompt", "")),
                ),
                sourceLabel = src,
                roleTag = scrubUi(o.optString("r", "")),
                material = o.optString("mat", ""),
                pv3Zh = o.optString("p3", ""),
                bookAfterEvalDesc = scrubUi(o.optString("ba", "")),
                bookRefuteZh = o.optString("br", ""),
                engineBetter = o.optInt("eb", 0) == 1,
                engineBetterLevel = scrubUi(o.optString("el", "")),
                engineGainCp = o.optInt("eg", 0),
                claimedVerdict = o.optString("cv", ""),
                verdictAudit = scrubUi(o.optString("va", "")),
            )
            byFenKey[normalizeFenKey(fen)] = ann
        }
    }

    private fun loadPackJson(raw: String, sourceLabel: String) {
        val root = JSONObject(raw)
        val games = root.optJSONArray("games")
        if (games != null) {
            for (i in 0 until games.length()) {
                val g = games.getJSONObject(i)
                val slug = g.optString("slug", "game_$i")
                val title = g.optString("title", slug)
                val anns = g.optJSONArray("annotations") ?: continue
                for (j in 0 until anns.length()) {
                    val obj = anns.getJSONObject(j)
                    val fen = obj.optString("fen_before", obj.optString("fen", ""))
                    if (fen.isNotBlank()) {
                        byFenKey[normalizeFenKey(fen)] = parseLegacyAnnotation(obj, slug, title, sourceLabel)
                    }
                }
            }
            return
        }
        val anns = root.optJSONArray("annotations") ?: return
        for (i in 0 until anns.length()) {
            val obj = anns.getJSONObject(i)
            val fen = obj.optString("fen_before", obj.optString("fen", ""))
            if (fen.isNotBlank()) {
                byFenKey[normalizeFenKey(fen)] = parseLegacyAnnotation(
                    obj,
                    obj.optString("slug", "pack"),
                    obj.optString("game_title", ""),
                    obj.optString("source_label", sourceLabel),
                )
            }
        }
    }

    private fun parseLegacyAnnotation(
        obj: JSONObject,
        slug: String,
        title: String,
        sourceLabel: String,
    ): MubuAnnotation {
        val valObj = obj.optJSONObject("validation") ?: JSONObject()
        val halArr = obj.optJSONArray("hallucinated_moves") ?: valObj.optJSONArray("hallucinated_moves")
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
            fenBefore = obj.optString("fen_before", obj.optString("fen", "")),
            bookZh = obj.optString("book_zh", ""),
            bookUci = obj.optString("book_uci", ""),
            bestZh = obj.optString("best_zh", ""),
            bestUci = obj.optString("best_uci", ""),
            evalDesc = scrubUi(obj.optString("eval_desc", "")),
            pv1Zh = obj.optString("pv1_zh", ""),
            pv2Zh = obj.optString("pv2_zh", ""),
            valid = obj.optBoolean("valid", valObj.optBoolean("valid", true)),
            hallucinatedMoves = halList,
            card = MubuCard(
                summary = scrubUi(cardObj.optString("summary", "")),
                mainLineExplanation = scrubUi(cardObj.optString("main_line_explanation", "")),
                comparison = scrubUi(cardObj.optString("comparison", "")),
                citedMoves = citedList,
                endgameVerdict = scrubUi(cardObj.optString("endgame_verdict", "")),
                tacticalMotif = scrubUi(cardObj.optString("tactical_motif", "")),
                macroIntent = scrubUi(cardObj.optString("macro_intent", "")),
                trapWarning = scrubUi(cardObj.optString("trap_warning", "")),
                sandboxPrompt = scrubUi(cardObj.optString("sandbox_prompt", "")),
            ),
            sourceLabel = scrubUi(sourceLabel),
            roleTag = scrubUi(obj.optString("role_tag", "")),
            material = obj.optString("material", ""),
            pv3Zh = obj.optString("pv3_zh", ""),
            bookAfterEvalDesc = scrubUi(obj.optString("book_after_eval_desc", "")),
            bookRefuteZh = obj.optString("book_refute_zh", ""),
            engineBetter = obj.optBoolean("engine_better", false),
            engineBetterLevel = scrubUi(obj.optString("engine_better_level", "")),
            engineGainCp = obj.optInt("engine_gain_cp", 0),
        )
    }
}
