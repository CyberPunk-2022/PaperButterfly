@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.xhyyxl.paperbutterfly.ui.chat.markdown

import com.xhyyxl.paperbutterfly.localization.appText
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.ui.theme.AppEditorBar
import com.xhyyxl.paperbutterfly.ui.theme.AppEditorSheet
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.core.readBytes
import io.ktor.utils.io.readRemaining
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun ChatImageGallery(images: List<ChatWebImage>, comparison: Boolean = false, title: String? = null, note: String? = null) {
    val pager = rememberPagerState { images.size }
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var previewIndex by rememberSaveable { mutableStateOf(0) }
    val sideBySide = comparison && images.size == 2
    ImageGallerySurface(title ?: if (sideBySide) appText("图片对比") else appText("图片"), note) {
        if (sideBySide) {
            BoxWithConstraints {
                val columns = if (maxWidth >= 226.dp) 2 else 1
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    images.withIndex().toList().chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { (index, image) ->
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    GalleryPreview(image, Modifier.fillMaxWidth().height(148.dp)) {
                                        previewIndex = index
                                        expanded = true
                                    }
                                    GallerySource(image)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Box(Modifier.fillMaxWidth().height(172.dp)) {
                if (images.size == 1) {
                    GalleryPreview(images[0], Modifier.fillMaxSize()) {
                        previewIndex = 0
                        expanded = true
                    }
                } else {
                    HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { index ->
                        GalleryPreview(images[index], Modifier.fillMaxSize()) {
                            previewIndex = index
                            expanded = true
                        }
                    }
                }
                IconButton(
                    onClick = { previewIndex = pager.currentPage; expanded = true },
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), CircleShape)
                ) {
                    Icon(Icons.Default.OpenInFull, appText("打开大图预览"))
                }
            }
            if (images.size > 1) GalleryPagination(pager, images.size)
            images.getOrNull(pager.currentPage)?.let { GallerySource(it) }
        }
    }

    if (expanded) {
        val expandedPager = rememberPagerState(initialPage = previewIndex) { images.size }
        val dismiss = {
            val selected = expandedPager.currentPage
            expanded = false
            if (!sideBySide) scope.launch { pager.scrollToPage(selected) }
            Unit
        }
        AppEditorSheet(onDismiss = dismiss) {
            AppEditorBar(title = appText("图片"), onCancel = null, onConfirm = dismiss, confirmLabel = appText("关闭"))
            Column(modifier = Modifier.fillMaxWidth().weight(1f).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HorizontalPager(state = expandedPager, modifier = Modifier.fillMaxWidth().weight(1f)) { index ->
                    GalleryPhoto(images[index], Modifier.fillMaxSize().padding(horizontal = 10.dp), large = true)
                }
                if (images.size > 1) GalleryPagination(expandedPager, images.size)
                images.getOrNull(expandedPager.currentPage)?.let { GallerySource(it) }
            }
        }
    }
}

@Composable
private fun GalleryPreview(image: ChatWebImage, modifier: Modifier, onClick: () -> Unit) {
    GalleryPhoto(
        image,
        modifier.clip(RoundedCornerShape(9.dp)).clickable(role = Role.Button, onClick = onClick).semantics {
            contentDescription = image.title?.let { appText("查看大图，{title}").replace("{title}", it) }
                ?: appText("查看大图")
        },
        large = false
    )
}

@Composable
private fun GallerySource(image: ChatWebImage) {
    val uriHandler = LocalUriHandler.current
    val source = image.sourceUrl?.let(ChatWebImage::sourceLink)
    val link = source ?: ChatWebImage.secureUrl(image.url)
    Column {
        image.title?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        image.caption?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (link != null) {
            val host = link.host
            TextButton(
                onClick = { uriHandler.openUri(link.toASCIIString()) },
                modifier = Modifier.semantics {
                    contentDescription = appText(if (source != null) "打开图片来源，{host}" else "打开图片链接，{host}")
                        .replace("{host}", host)
                }
            ) { Text(host, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun GalleryPagination(pager: PagerState, count: Int) {
    val scope = rememberCoroutineScope()
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        IconButton(enabled = pager.currentPage > 0, onClick = {
            scope.launch { pager.animateScrollToPage(pager.currentPage - 1) }
        }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = appText("上一张图片")) }
        Text("${pager.currentPage + 1} / $count", style = MaterialTheme.typography.labelMedium)
        IconButton(enabled = pager.currentPage + 1 < count, onClick = {
            scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
        }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = appText("下一张图片")) }
    }
}

private data class GalleryImageState(val bitmap: Bitmap? = null, val failed: Boolean = false)

@Composable
private fun GalleryPhoto(image: ChatWebImage, modifier: Modifier, large: Boolean) {
    val state by produceState(initialValue = GalleryImageState(), image, large) {
        val cached = GalleryImageLoader.cachedPreview(image)
        value = GalleryImageState(cached)
        if (cached != null && !large) return@produceState
        val urls = if (large) listOf(image.url, image.thumbnailUrl) else listOf(image.thumbnailUrl, image.url)
        for (url in urls.filterNotNull().distinct()) {
            val bitmap = GalleryImageLoader.load(url, if (large) 1800 else 720)
            if (bitmap != null) {
                value = GalleryImageState(bitmap)
                return@produceState
            }
        }
        if (cached == null) value = GalleryImageState(failed = true)
    }

    Box(modifier.background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
        val bitmap = state.bitmap
        when {
            bitmap != null -> Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = if (large) image.title ?: appText("图片") else null,
                contentScale = if (large || image.portraitFor != null) ContentScale.Fit else ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            state.failed -> Text(appText("图片加载失败"), style = MaterialTheme.typography.bodySmall)
            else -> CircularProgressIndicator(modifier = Modifier.semantics { contentDescription = appText("正在加载图片") })
        }
    }
}

internal object GalleryImageLoader {
    private const val maxBytes = 8 * 1024 * 1024
    private const val referenceTag = "ReferenceImage"
    private val loggableMime = Regex("[a-zA-Z0-9.+_-]{1,32}/[a-zA-Z0-9.+_-]{1,48}")
    private val previews = object : LruCache<String, ByteArray>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }
    private val redirects = setOf(301, 302, 303, 307, 308)
    private val client by lazy {
        HttpClient(Android) {
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 8_000
                socketTimeoutMillis = 8_000
            }
        }
    }

    suspend fun load(raw: String, maximumEdge: Int): Bitmap? = load(raw, maximumEdge, report = null)

    private suspend fun load(raw: String, maximumEdge: Int, report: ((String) -> Unit)?): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val result = withTimeoutOrNull(12_000) {
                Result.success(download(raw, report)?.let { decode(it, maximumEdge, report) })
            }
            if (result == null) report?.invoke("reason=timeout")
            result?.getOrNull()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            report?.invoke("reason=read_error exception=${error.javaClass.simpleName}")
            null
        }
    }

    suspend fun displayable(candidates: List<ChatWebImage>, count: Int): List<ChatWebImage> {
        val result = mutableListOf<ChatWebImage>()
        for (batch in candidates.chunked(3)) {
            val verified = coroutineScope {
                batch.map { image -> async { image.takeIf { previewBytes(it) != null } } }.awaitAll().filterNotNull()
            }
            result.addAll(verified)
            if (result.size >= count) break
        }
        return result.take(count)
    }

    suspend fun cachedPreview(image: ChatWebImage): Bitmap? = withContext(Dispatchers.IO) {
        previews.get(image.url)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }

    suspend fun previewBytes(image: ChatWebImage): ByteArray? = previews.get(image.url)
        ?: sample(listOfNotNull(image.thumbnailUrl, image.url), minimumEdge = 40,
            referenceTrace = UUID.randomUUID().toString(), originalUrl = image.url, purpose = "display")
            .also { if (it != null) previews.put(image.url, it) }

    suspend fun sample(image: ChatWebImage, logReference: Boolean = false): ByteArray? {
        val trace = if (logReference) UUID.randomUUID().toString() else null
        val cached = previews.get(image.url)
        if (cached != null) {
            if (trace != null) Log.i(referenceTag, "trace=$trace result=cache_hit jpeg_bytes=${cached.size}")
            return cached
        }
        return sample(listOfNotNull(image.url, image.thumbnailUrl), referenceTrace = trace, originalUrl = image.url)
    }

    private suspend fun sample(urls: List<String>, minimumEdge: Int = 1, referenceTrace: String? = null,
                               originalUrl: String? = null, purpose: String = "creation"): ByteArray? = withContext(Dispatchers.IO) {
        for (url in urls.distinct()) {
            val report: ((String) -> Unit)? = referenceTrace?.let { trace ->
                val variant = if (url == originalUrl) "original" else "thumbnail"
                val host = ChatWebImage.secureUrl(url)?.host.orEmpty().ifEmpty { "unknown" }
                val log: (String) -> Unit = { detail -> Log.i(referenceTag, "trace=$trace purpose=$purpose variant=$variant host=$host $detail") }
                log
            }
            val decoded = load(url, 720, report) ?: continue
            val edge = maxOf(decoded.width, decoded.height)
            try {
                if (minOf(decoded.width, decoded.height) < minimumEdge) {
                    report?.invoke("reason=too_small width=${decoded.width} height=${decoded.height} minimum_edge=$minimumEdge")
                    continue
                }
                val bitmap = if (edge > 720) Bitmap.createScaledBitmap(
                    decoded, (decoded.width * 720 / edge).coerceAtLeast(1),
                    (decoded.height * 720 / edge).coerceAtLeast(1), true
                ) else decoded
                try {
                    val output = ByteArrayOutputStream()
                    for (quality in listOf(72, 55)) {
                        output.reset()
                        if (bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output) && output.size() <= 180 * 1024) {
                            report?.invoke("result=readable width=${bitmap.width} height=${bitmap.height} jpeg_bytes=${output.size()}")
                            return@withContext output.toByteArray()
                        }
                    }
                    report?.invoke("reason=jpeg_encode_failed_or_too_large limit_bytes=${180 * 1024}")
                } finally {
                    if (bitmap !== decoded) bitmap.recycle()
                }
            } finally {
                decoded.recycle()
            }
        }
        if (referenceTrace != null) Log.i(referenceTag, "trace=$referenceTrace result=no_readable_image")
        null
    }

    private suspend fun download(raw: String, report: ((String) -> Unit)?): ByteArray? {
        var current = ChatWebImage.secureUrl(raw) ?: run {
            report?.invoke("reason=invalid_url")
            return null
        }
        repeat(4) {
            var redirect: String? = null
            val bytes = client.prepareGet(current.toASCIIString()) {
                header(HttpHeaders.Accept, "image/avif,image/webp,image/*")
            }.execute { response ->
                val status = response.status.value
                val size = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                val mime = response.headers[HttpHeaders.ContentType]?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
                if (report != null) {
                    val mimeLabel = mime?.takeIf(loggableMime::matches) ?: "unknown"
                    report("response_host=${current.host} http_status=$status mime=$mimeLabel declared_bytes=${size ?: -1}")
                }
                if (status in redirects) {
                    redirect = response.headers[HttpHeaders.Location]
                    if (redirect == null) report?.invoke("reason=redirect_rejected")
                    return@execute null
                }
                if (status !in 200..299) {
                    report?.invoke("reason=http_error")
                    return@execute null
                }
                if (size != null && size > maxBytes) {
                    report?.invoke("reason=download_too_large limit_bytes=$maxBytes")
                    return@execute null
                }
                if (mime != null && mime != "application/octet-stream" && (!mime.startsWith("image/") || mime == "image/svg+xml")) {
                    report?.invoke("reason=invalid_mime")
                    return@execute null
                }
                val data = response.bodyAsChannel().readRemaining(maxBytes + 1L).readBytes()
                if (data.size > maxBytes) {
                    report?.invoke("reason=download_too_large limit_bytes=$maxBytes")
                    return@execute null
                }
                data
            }
            if (bytes != null) return bytes
            val location = redirect ?: return null
            current = runCatching { ChatWebImage.secureUrl(current.resolve(location).toASCIIString()) }.getOrNull() ?: run {
                report?.invoke("reason=redirect_rejected")
                return null
            }
        }
        report?.invoke("reason=redirect_limit")
        return null
    }

    private fun decode(bytes: ByteArray, maximumEdge: Int, report: ((String) -> Unit)?): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val width = options.outWidth
        val height = options.outHeight
        if (width <= 0 || height <= 0) {
            report?.invoke("reason=decode_failed bytes=${bytes.size}")
            return null
        }
        if (width.toLong() * height > 50_000_000) {
            report?.invoke("reason=too_many_pixels width=$width height=$height")
            return null
        }
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= maximumEdge) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            .also { if (it == null) report?.invoke("reason=decode_failed bytes=${bytes.size} width=$width height=$height") }
    }
}

@Composable
private fun ImageGallerySurface(title: String, note: String? = null, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() }
            )

            content()

            note?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}
