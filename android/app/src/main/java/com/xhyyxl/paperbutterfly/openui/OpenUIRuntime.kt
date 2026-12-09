package com.xhyyxl.paperbutterfly.openui

import android.content.Context
import android.util.LruCache
import com.xhyyxl.paperbutterfly.localization.AppLanguage
import com.xhyyxl.paperbutterfly.localization.AppLocalization
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

object OpenUIRuntime {
    private lateinit var app: Context

    fun initialize(context: Context) {
        app = context.applicationContext
    }

    private val loaded by lazy {
        try {
            System.loadLibrary("paperbutterfly_openui")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }
    private val bundle by lazy {
        app.assets.open("openui-runtime.js").bufferedReader().use { it.readText() }
    }
    val prompt by lazy {
        app.assets.open("openui-prompt.txt").bufferedReader().use { it.readText() }
    }

    @Synchronized
    fun promptFor(
        questions: List<String>,
        network: Boolean = true,
        searchImages: Boolean = true,
    ): String {
        val input = JSONObject().put("questions", org.json.JSONArray(questions)).toString()
        val group = if (loaded) evaluate(bundle, input)?.let { JSONObject(it).optString("group") } else null
        val domain = if (group in setOf("coach", "chess", "xiangqi")) "-" + group else ""
        val profile = if (!network) "-offline" else if (!searchImages) "-no-search" else ""
        val locale = if (AppLocalization.language == AppLanguage.ENGLISH) "-en" else ""
        return if (domain.isEmpty() && profile.isEmpty() && locale.isEmpty()) prompt
        else
            app.assets.open("openui" + domain + profile + locale + "-prompt.txt").bufferedReader().use {
                it.readText()
            }
    }

    private val initial by lazy { LruCache<String, String>(32) }

    private external fun evaluate(bundle: String, input: String): String?

    @Synchronized
    fun result(program: String, changes: JSONObject = JSONObject()): JSONObject? {
        if (program.length > 8192 || !::app.isInitialized || !loaded) return null
        val empty = changes.length() == 0
        val raw = if (empty) initial.get(program) else null
        val output =
            raw
                ?: evaluate(
                    bundle,
                    JSONObject().put("program", program).put("changes", changes).toString(),
                )
                ?: return null
        if (empty && raw == null) initial.put(program, output)
        return if (output == "null") null else JSONObject(output)
    }

    @Synchronized
    fun summary(program: String): String? {
        result(program)?.optString("summary")?.let {
            return it
        }
        if (program.length > 8192 || !::app.isInitialized || !loaded) return null
        val output =
            evaluate(bundle, JSONObject().put("program", program).put("legacy", true).toString())
                ?: return null
        val legacy = JSONObject(output)
        return if (legacy.isNull("summary")) null else legacy.getString("summary")
    }

    private external fun evaluateSearch(bundle: String, input: String): String?

    private val searchCache = LruCache<String, List<String>>(128)
    private val htmlSearchDocument by lazy {
        app.assets.open("openui-html-search.html").bufferedReader().use { it.readText() }
    }
    // Keep all calls into the search VM on its own worker, separate from rendering.
    private val searchDispatcher by lazy {
        Executors.newSingleThreadExecutor { Thread(it, "OpenUI history search").apply { isDaemon = true } }
            .asCoroutineDispatcher()
    }

    suspend fun searchText(program: String): List<String> = withContext(searchDispatcher) {
        searchCache.get(program)?.let { return@withContext it }
        if (program.length > 8192 || !::app.isInitialized || !loaded) return@withContext emptyList()
        val request = JSONObject().put("program", program).put("searchText", true)
        val result = evaluateSearch(bundle, request.toString())?.let { runCatching { JSONObject(it) }.getOrNull() }
        var renderedAllPages = true
        val texts = buildList {
            result?.optString("summary")?.takeIf { it.isNotBlank() }?.let(::add)
            result?.optJSONArray("searchText")?.let { values ->
                for (index in 0 until values.length()) add(values.getString(index))
            }
            result?.optJSONArray("htmlPages")?.let { pages ->
                for (index in 0 until pages.length()) {
                    val page = pages.getJSONObject(index)
                    val rendered = OfflineHtmlSearch.capture(app, htmlSearchDocument, page.getString("markup"))
                    if (rendered != null) {
                        addAll(rendered)
                    } else {
                        renderedAllPages = false
                        page.optJSONArray("fallback")?.let { fallback ->
                            for (part in 0 until fallback.length()) add(fallback.getString(part))
                        }
                    }
                }
            }
        }.distinct()
        val resolved = if (texts.isNotEmpty()) texts else {
            val legacyRequest = JSONObject().put("program", program).put("legacy", true)
            val legacy = evaluateSearch(bundle, legacyRequest.toString())
                ?.let { output ->
                    runCatching {
                        val card = JSONObject(output)
                        if (card.isNull("summary")) null else card.optString("summary")
                    }.getOrNull()
                }
            listOfNotNull(legacy?.takeIf { it.isNotBlank() })
        }
        if (renderedAllPages) searchCache.put(program, resolved)
        resolved
    }

    @Synchronized
    fun closeCompletedFence(text: String): String {
        if (
            !text.contains("```openui-lang") ||
                text.length > 262144 ||
                !::app.isInitialized ||
                !loaded
        )
            return text
        val output =
            evaluate(bundle, JSONObject().put("completedText", text).toString()) ?: return text
        return runCatching { JSONObject(output).getString("text") }.getOrDefault(text)
    }

    internal data class CardRepair(
        val program: String,
        val start: Int,
        val end: Int,
        val instructions: String,
        val input: String,
    )

    @Synchronized
    internal fun repairPlan(text: String, prompt: String): CardRepair? {
        if (!text.contains("```openui-lang") || text.length > 262144 || !::app.isInitialized || !loaded) return null
        val plan = repairResult("repairReply", JSONObject().put("text", text).put("prompt", prompt)
            .put("language", AppLocalization.language.tag)) ?: return null
        return CardRepair(plan.getString("program"), plan.getInt("start"), plan.getInt("end"),
            plan.getString("instructions"), plan.getString("input"))
    }

    @Synchronized
    internal fun repairedProgram(reply: String, plan: CardRepair, prompt: String): String? =
        repairResult("checkRepair", JSONObject().put("program", plan.program).put("reply", reply).put("prompt", prompt))
            ?.getString("program")

    private fun repairResult(operation: String, payload: JSONObject): JSONObject? {
        val output = evaluate(bundle, JSONObject().put(operation, payload).toString()) ?: return null
        return if (output == "null") null else JSONObject(output)
    }

    fun preferences(context: Context) =
        context.getSharedPreferences("generative-ui", Context.MODE_PRIVATE)

    private val supportsCards by lazy { result("root = Col([Text(\"OK\")])")?.has("tree") == true }

    fun enabled(context: Context) =
        preferences(context).getBoolean("enabled", false) && supportsCards
}
