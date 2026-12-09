package com.xhyyxl.paperbutterfly.openui

import com.xhyyxl.paperbutterfly.localization.appText
import android.content.Intent
import android.graphics.Bitmap
import android.webkit.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.domain.*
import com.xhyyxl.paperbutterfly.ui.chat.markdown.GalleryImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener

private val documents = android.util.LruCache<String, String>(5)

@Composable
internal fun OpenUISurface(
    node: JSONObject,
    group: String,
    dark: Boolean,
    enabled: Boolean,
    change: (String, Any?) -> Unit,
) =
    key(group) {
        val context = LocalContext.current
        val currentChange by rememberUpdatedState(change)
        val props = node.getJSONObject("props")
        val currentBinding by rememberUpdatedState(props.optString("binding"))
        val active by rememberUpdatedState(enabled)
        val currentName by rememberUpdatedState(node.optString("name"))
        var height by remember { mutableIntStateOf(44) }
        var ready by remember { mutableStateOf(false) }
        var hasContent by remember { mutableStateOf(false) }
        val reportMeasured = LocalOpenUISurfaceMeasured.current
        val stage = node.entrance("entranceSurface")
        LaunchedEffect(stage, hasContent, reportMeasured != null) {
            if (hasContent && stage != null) reportMeasured?.invoke(stage)
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().height(height.dp)
                .openUIReveal(node.entrance("entranceStep")),
            factory = {
                WebView(it).apply {
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    isVerticalScrollBarEnabled = false
                    settings.javaScriptEnabled = true
                    settings.allowContentAccess = false
                    settings.allowFileAccess = false
                    settings.setSupportMultipleWindows(false)
                    webViewClient =
                        object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String?) {
                                ready = true
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                if (!request.isForMainFrame) return false
                                val url = request.url
                                if (
                                    active &&
                                        request.hasGesture() &&
                                        currentName == "YouTube" &&
                                        url.scheme == "https" &&
                                        url.host == "www.youtube.com"
                                ) {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, url))
                                    }
                                }
                                return true
                            }
                        }
                    // A signal can come from any frame. Read the data only from our packaged main
                    // document.
                    var scheduled = false
                    webChromeClient =
                        object : WebChromeClient() {
                            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                if (message.message() != "PaperButterfly surface updated")
                                    return super.onConsoleMessage(message)
                                if (!scheduled) {
                                    scheduled = true
                                    post {
                                        scheduled = false
                                        if (isAttachedToWindow)
                                            evaluateJavascript("window.takeSurfaceUpdate?.()") { raw
                                                ->
                                                val result =
                                                    runCatching {
                                                            JSONObject(
                                                                JSONTokener(raw).nextValue()
                                                                    as String
                                                            )
                                                        }
                                                        .getOrNull()
                                                if (result != null) {
                                                    val measured = result.optInt("height", 44)
                                                    height = measured.coerceIn(1, 3600)
                                                    if (result.optBoolean("presented")) hasContent = true
                                                    val event = result.optJSONObject("change")
                                                    if (
                                                        active &&
                                                            currentBinding.isNotEmpty() &&
                                                            event?.optString("binding") ==
                                                                currentBinding
                                                    )
                                                        currentChange(
                                                            currentBinding,
                                                            event.get("value"),
                                                        )
                                                }
                                            }
                                    }
                                }
                                return true
                            }
                        }
                    val page =
                        documents.get(group)
                            ?: context.assets
                                .open("openui-$group.html")
                                .bufferedReader()
                                .use { it.readText() }
                                .also { documents.put(group, it) }
                    loadDataWithBaseURL(
                        "https://com.xhyyxl.paperbutterfly/",
                        page,
                        "text/html",
                        "UTF-8",
                        null,
                    )
                }
            },
            update = { web ->
                val payload =
                    "window.showSurface(" + node.toString() + "," + dark + "," + enabled + ")"
                if (ready && web.tag != payload) {
                    web.tag = payload
                    web.evaluateJavascript(payload, null)
                }
            },
            onRelease = { web ->
                web.webChromeClient = null
                web.stopLoading()
                web.destroy()
            },
        )
    }

internal fun surfaceRadius(p: JSONObject, fallback: Int = 0): Int =
    p.optString("radius").toIntOrNull()?.coerceIn(0, 512)
        ?: when (p.optString("radius")) {
            "sm" -> 5
            "md" -> 9
            "lg" -> 14
            "xl" -> 20
            "full" -> 512
            else -> fallback
        }

@Composable
internal fun OpenUIPhoto(p: JSONObject) {
    val app = LocalContext.current.applicationContext as PaperButterflyApplication
    val uri = LocalUriHandler.current
    val query = p.optString("query")
    val alt = p.optString("alt", query)
    data class Photo(
        val bitmap: Bitmap? = null,
        val source: ChatWebImage? = null,
        val loading: Boolean = true,
    )
    val src = p.optString("src")
    val photo by
        produceState(Photo(), src, query) {
            value = Photo()
            val candidates = mutableListOf<Pair<String, ChatWebImage?>>()
            if (src.isNotEmpty()) candidates.add(src to null)
            if (query.isNotBlank()) {
                val results =
                    withContext(Dispatchers.IO) {
                        val official = VerifiedPortraits.forImageQuery(app, query)
                        if (official != null) return@withContext listOf(official)
                        val key = app.apiKeyStore.getApiKey(WebResearchOptions.BOCHA_CREDENTIAL_ID)
                        if (key.isNullOrBlank()) emptyList()
                        else
                            runCatching { ChatImageSearch.lookup(query, key) }
                                .getOrDefault(emptyList())
                    }
                for (image in GalleryImageLoader.displayable(results.take(6), 1)) {
                    GalleryImageLoader.cachedPreview(image)?.let {
                        value = Photo(it, image, false)
                        return@produceState
                    }
                    for (url in listOfNotNull(image.thumbnailUrl, image.url).distinct()) candidates
                        .add(url to image)
                }
            }
            for ((url, source) in candidates) {
                val bitmap = GalleryImageLoader.load(url, 960)
                if (bitmap != null) {
                    value = Photo(bitmap, source, false)
                    return@produceState
                }
            }
            value = Photo(loading = false)
        }
    Column {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(p.optDouble("aspectRatio", 1.5).coerceIn(.2, 5.0).toFloat())
                .clip(RoundedCornerShape(surfaceRadius(p, 12).dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val image = photo.bitmap
            if (image != null)
                Image(
                    image.asImageBitmap(),
                    alt,
                    Modifier.fillMaxSize(),
                    contentScale =
                        if (p.optString("fit") == "contain") ContentScale.Fit else ContentScale.Crop,
                )
            else if (photo.loading) CircularProgressIndicator(Modifier.size(24.dp))
            else Text(alt.ifBlank { appText("图片不可用") })
        }
        photo.source?.let { item ->
            item.sourceUrl?.let { url ->
                Text(
                    item.sourcePageTitle ?: url,
                    Modifier.clickable { runCatching { uri.openUri(url) } },
                    maxLines = 1,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}
