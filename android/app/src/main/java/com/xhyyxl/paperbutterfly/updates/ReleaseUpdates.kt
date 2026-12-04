package com.xhyyxl.paperbutterfly.updates

import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.core.readBytes
import io.ktor.utils.io.readRemaining
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal data class AndroidUpdate(
    val tag: String,
    val versionName: String,
    val versionCode: Long,
    val notes: String,
    val sha256: String,
    val downloads: List<UpdateDownload>
)

internal data class UpdateDownload(
    val source: String,
    val url: String,
    val bytes: Long?
)

private enum class ReleaseSource(val label: String, val latestUrl: String) {
    GitHub("GitHub", "https://api.github.com/repos/CyberPunk-2022/PaperButterfly/releases/latest"),
    GitCode("GitCode", "https://api.gitcode.com/api/v5/repos/CyberPunk-2022/PaperButterfly/releases/latest?type=latest");

    fun assetUrl(asset: ReleaseAsset, tag: String): String {
        val uri = runCatching { URI(asset.url) }.getOrNull()
        val hosts = when (this) {
            GitHub -> setOf("github.com", "api.github.com", "release-assets.githubusercontent.com")
            GitCode -> setOf("gitcode.com", "api.gitcode.com", "atomgit.com")
        }
        if (uri?.scheme == "https" && uri.host in hosts && uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
        ) {
            return asset.url
        }
        if (this == GitCode) {
            return "https://api.gitcode.com/api/v5/repos/CyberPunk-2022/PaperButterfly/releases/" +
                "$tag/attach_files/${asset.name}/download"
        }
        throw IOException("Unexpected asset URL")
    }
}

@Serializable
private data class RepositoryRelease(
    @SerialName("tag_name") val tag: String,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("release_status") val status: String? = null,
    val assets: List<ReleaseAsset> = emptyList()
)

@Serializable
private data class ReleaseAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String = "",
    val size: Long? = null
)

@Serializable
private data class UpdateManifest(
    val tag: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val apk: String,
    val sha256: String
)

@Serializable
private data class ReleaseError(@SerialName("error_message") val message: String? = null)

internal class ReleaseUpdates(private val client: HttpClient = updateHttpClient) {
    suspend fun latest(installedVersion: Long, sdk: Int): AndroidUpdate? = coroutineScope {
        val outcomes = ReleaseSource.entries.map { source ->
            async {
                try {
                    Result.success(lookup(source, installedVersion, sdk))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
        }.awaitAll()
        if (outcomes.none { it.isSuccess }) throw IOException("Release sources are unavailable")
        val updates = outcomes.mapNotNull { it.getOrNull() }
        val newest = updates.maxByOrNull { it.versionCode } ?: return@coroutineScope null
        newest.copy(downloads = updates.filter {
            it.tag == newest.tag && it.versionCode == newest.versionCode && it.sha256 == newest.sha256
        }.flatMap { it.downloads }.distinctBy { it.url })
    }

    private suspend fun lookup(source: ReleaseSource, installedVersion: Long, sdk: Int): AndroidUpdate? {
        val release = getJson<RepositoryRelease>(source.latestUrl, gitCodeLatest = source == ReleaseSource.GitCode)
            ?: return null
        if (release.draft || release.prerelease || release.status == "pre" ||
            !stableTag.matches(release.tag)
        ) return null

        val manifestAsset = release.assets.firstOrNull { it.name == "update.json" } ?: return null
        val manifest = getJson<UpdateManifest>(source.assetUrl(manifestAsset, release.tag))
            ?: throw IOException("Update manifest is missing")
        if (manifest.tag != release.tag || "v${manifest.versionName}" != release.tag ||
            manifest.versionCode <= 0 || manifest.minSdk < 26 ||
            !apkName.matches(manifest.apk) || !checksum.matches(manifest.sha256)
        ) throw IOException("Invalid update manifest")
        if (manifest.versionCode <= installedVersion || manifest.minSdk > sdk) return null

        val apk = release.assets.firstOrNull { it.name == manifest.apk }
            ?: throw IOException("APK is missing")
        val bytes = apk.size?.takeIf { it > 0 }
        if (bytes != null && bytes > maxApkBytes) throw IOException("APK is too large")
        return AndroidUpdate(
            release.tag, manifest.versionName, manifest.versionCode,
            release.body.orEmpty().trim().take(24_000), manifest.sha256.lowercase(),
            listOf(UpdateDownload(source.label, source.assetUrl(apk, release.tag), bytes))
        )
    }

    private suspend inline fun <reified T> getJson(url: String, gitCodeLatest: Boolean = false): T? =
        client.prepareGet(url) {
            header(HttpHeaders.Accept, "application/json")
            timeout { requestTimeoutMillis = 6_000 }
        }.execute { response ->
            val status = response.status.value
            if (status == 404) return@execute null
            if (status != 200 && !(gitCodeLatest && status == 400)) throw IOException("Release HTTP $status")
            val bytes = response.bodyAsChannel().readRemaining(maxJsonBytes + 1).readBytes()
            if (bytes.size > maxJsonBytes) throw IOException("Release metadata is too large")
            val body = bytes.decodeToString()
            if (status == 400) {
                val message = json.decodeFromString<ReleaseError>(body).message
                if (message == "No latest release found" || message == "Release not found") return@execute null
                throw IOException("Release HTTP $status")
            }
            json.decodeFromString<T>(body)
        }

    suspend fun download(
        update: AndroidUpdate,
        folder: File,
        onProgress: (Float?) -> Unit
    ): File {
        var completed: File? = null
        try {
            return withContext(Dispatchers.IO) {
                if (!folder.mkdirs() && !folder.isDirectory) throw IOException("Cannot create APK directory")
                for (source in update.downloads) {
                    onProgress(null)
                    val partial = File.createTempFile("paperbutterfly-", ".part", folder)
                    try {
                        downloadFrom(source, update.sha256, partial, onProgress)
                        val apk = File(folder, partial.nameWithoutExtension + ".apk")
                        if (!partial.renameTo(apk)) throw IOException("Cannot save verified APK")
                        completed = apk
                        return@withContext apk
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: IOException) {
                        // Try the other mirror when it advertises the same checksum.
                    } finally {
                        partial.delete()
                    }
                }
                throw IOException("No valid APK could be downloaded")
            }
        } catch (error: CancellationException) {
            completed?.delete()
            throw error
        }
    }

    private suspend fun downloadFrom(
        source: UpdateDownload,
        expectedHash: String,
        partial: File,
        onProgress: (Float?) -> Unit
    ) {
        client.prepareGet(source.url) {
            timeout { requestTimeoutMillis = 300_000 }
        }.execute { response ->
            if (response.status.value != 200) throw IOException("APK HTTP ${response.status.value}")
            val headerLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            val expectedBytes = source.bytes ?: headerLength
            if (expectedBytes != null && expectedBytes !in 1..maxApkBytes) throw IOException("Invalid APK size")
            val channel = response.bodyAsChannel()
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            var lastPercent = -1
            partial.outputStream().buffered().use { output ->
                while (true) {
                    val count = channel.readAvailable(buffer, 0, buffer.size)
                    if (count < 0) break
                    total += count
                    if (total > maxApkBytes || (expectedBytes != null && total > expectedBytes)) {
                        throw IOException("APK exceeds advertised size")
                    }
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                    if (expectedBytes != null) {
                        val percent = (100 * total / expectedBytes).toInt()
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent / 100f)
                        }
                    }
                }
            }
            if (total == 0L || (expectedBytes != null && total != expectedBytes) ||
                digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) } != expectedHash
            ) throw IOException("APK integrity check failed")
        }
    }

    private companion object {
        const val maxJsonBytes = 512 * 1024L
        const val maxApkBytes = 512 * 1024 * 1024L
        val stableTag = Regex("""v[0-9]{1,9}\.[0-9]{1,9}\.[0-9]{1,9}""")
        val apkName = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,119}\.apk""")
        val checksum = Regex("[a-fA-F0-9]{64}")
        val json = Json { ignoreUnknownKeys = true }
        val updateHttpClient by lazy {
            HttpClient(Android) {
                expectSuccess = false
                install(HttpRedirect) { allowHttpsDowngrade = false }
                install(HttpTimeout) {
                    connectTimeoutMillis = 5_000
                    socketTimeoutMillis = 12_000
                }
            }
        }
    }
}
