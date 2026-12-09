package com.xhyyxl.paperbutterfly.openui

import android.content.Context
import android.view.View.MeasureSpec
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID
import kotlin.coroutines.resume

internal object OfflineHtmlSearch {
    private const val BASE = "https://paperbutterfly-card-search.invalid/"
    private val frameUrls = setOf("about:blank", "about:srcdoc")

    suspend fun capture(context: Context, document: String, markup: String): List<String>? =
        withContext(Dispatchers.Main.immediate) {
            val web = WebView(context)
            var rendererGone = false
            try {
                web.settings.javaScriptEnabled = true
                web.settings.blockNetworkLoads = true
                web.settings.allowFileAccess = false
                web.settings.allowContentAccess = false
                val width = (390 * context.resources.displayMetrics.density).toInt()
                val height = (600 * context.resources.displayMetrics.density).toInt()
                web.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
                web.layout(0, 0, width, height)
                withTimeoutOrNull(3_000) {
                    load(web, document) { rendererGone = true }
                    if (rendererGone) return@withTimeoutOrNull null
                    val token = UUID.randomUUID().toString()
                    evaluate(web, "window.readCardText(${JSONObject.quote(markup)}, ${JSONObject.quote(token)})" +
                        ".then(text => { window.cardSearchResult = { text }; });")
                    awaitResult(web)
                }
            } finally {
                if (!rendererGone) web.stopLoading()
                web.destroy()
            }
        }

    private suspend fun load(web: WebView, document: String, onRendererGone: () -> Unit) =
        suspendCancellableCoroutine<Unit> { continuation ->
            web.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.isForMainFrame || request.url.toString() !in frameUrls

                override fun onPageFinished(view: WebView, url: String?) {
                    if (url == BASE && continuation.isActive) continuation.resume(Unit)
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    onRendererGone()
                    if (continuation.isActive) continuation.resume(Unit)
                    return true
                }
            }
            web.loadDataWithBaseURL(BASE, document, "text/html", "UTF-8", null)
        }

    private suspend fun awaitResult(web: WebView): List<String>? {
        while (true) {
            val raw = evaluate(web, "window.cardSearchResult ?? null")
            if (raw != "null") {
                val result = JSONTokener(raw).nextValue() as? JSONObject ?: return null
                if (result.isNull("text")) return null
                return result.getString("text").lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
            }
            delay(60)
        }
    }

    private suspend fun evaluate(web: WebView, script: String): String =
        suspendCancellableCoroutine { continuation ->
            web.evaluateJavascript(script) { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }
}
