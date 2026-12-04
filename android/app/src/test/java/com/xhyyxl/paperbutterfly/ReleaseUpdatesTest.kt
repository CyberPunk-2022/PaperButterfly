package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.updates.ReleaseUpdates
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpStatusCode
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseUpdatesTest {
    private val apk = "PaperButterfly-1.0.2-android.apk"
    private val payload = "abc".encodeToByteArray()
    private val sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val github = "https://github.com/CyberPunk-2022/PaperButterfly/releases/download"
    private val gitcode = "https://gitcode.com/CyberPunk-2022/PaperButterfly/releases/download"

    @Test fun takesHighestAndroidVersionAndShowsItsNotes() = runBlocking {
        client(
            githubRelease = release(github, "v1.0.1", "GitHub notes"),
            gitcodeRelease = release(gitcode, "v1.0.2", "GitCode notes")
        ).use { client ->
            val update = checkNotNull(ReleaseUpdates(client).latest(1, 36))
            assertEquals("v1.0.2", update.tag)
            assertEquals(3L, update.versionCode)
            assertEquals("GitCode notes", update.notes)
            assertEquals("GitCode", update.downloads.single().source)
        }
    }

    @Test fun triesOtherSourceWhenPrimaryIsUnreachable() = runBlocking {
        client(githubRelease = null).use { client ->
            val update = checkNotNull(ReleaseUpdates(client).latest(1, 36))
            assertEquals("GitCode", update.downloads.single().source)
        }
    }

    @Test fun skipsPreReleasesAndVersionsAlreadyInstalledOrUnsupported() = runBlocking {
        client(githubRelease = release(github, "v1.0.2", "beta", prerelease = true)).use { client ->
            val repository = ReleaseUpdates(client)
            assertEquals("GitCode", checkNotNull(repository.latest(1, 36)).downloads.single().source)
            assertNull(repository.latest(3, 36))
            assertNull(repository.latest(1, 25))
        }
    }

    @Test fun usesSecondMirrorIfFirstDownloadFailsHashCheck() = runBlocking {
        val folder = kotlin.io.path.createTempDirectory("updates-test-").toFile()
        try {
            client(firstApk = "bad").use { client ->
                val repository = ReleaseUpdates(client)
                val update = checkNotNull(repository.latest(1, 36))
                assertEquals(listOf("GitHub", "GitCode"), update.downloads.map { it.source })
                val saved = repository.download(update, folder) { }
                assertArrayEquals(payload, saved.readBytes())
                assertEquals(listOf(saved), folder.listFiles()?.toList())
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun leavesNoApkWhenBothDownloadsFailVerification() = runBlocking {
        val folder = kotlin.io.path.createTempDirectory("updates-test-").toFile()
        try {
            client(firstApk = "bad", secondApk = "bad").use { client ->
                val repository = ReleaseUpdates(client)
                val update = checkNotNull(repository.latest(1, 36))
                val error = runCatching { repository.download(update, folder) { } }.exceptionOrNull()
                assertTrue(error is IOException)
                assertTrue(folder.listFiles().orEmpty().isEmpty())
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun ignoresAReleaseWithMissingManifest() = runBlocking {
        client(
            githubRelease = """{"tag_name":"v1.0.2","assets":[]}""",
            gitcodeRelease = """{"tag_name":"v1.0.2","assets":[]}"""
        ).use { client ->
            assertNull(ReleaseUpdates(client).latest(1, 36))
        }
    }

    @Test fun recognizesGitCodesEmptyRepositoryResponseWhenGitHubIsUnavailable() = runBlocking {
        client(
            githubRelease = null,
            gitcodeRelease = """{"error_code":400,"error_message":"No latest release found"}""",
            gitcodeStatus = HttpStatusCode.BadRequest
        ).use { client ->
            assertNull(ReleaseUpdates(client).latest(1, 36))
        }
    }

    private fun release(base: String, tag: String, notes: String, prerelease: Boolean = false): String =
        """{"tag_name":"$tag","body":"$notes","prerelease":$prerelease,"assets":[
            {"name":"update.json","browser_download_url":"$base/$tag/update.json"},
            {"name":"$apk","browser_download_url":"$base/$tag/$apk","size":3}
        ]}"""

    private fun client(
        githubRelease: String? = release(github, "v1.0.2", "GitHub notes"),
        gitcodeRelease: String = release(gitcode, "v1.0.2", "GitCode notes"),
        firstApk: String = "abc",
        secondApk: String = "abc",
        gitcodeStatus: HttpStatusCode = HttpStatusCode.OK
    ): HttpClient = HttpClient(MockEngine { request ->
        when {
            request.url.host == "api.github.com" -> githubRelease?.let { respond(it) }
                ?: respond("timeout", HttpStatusCode.ServiceUnavailable)
            request.url.host == "api.gitcode.com" -> respond(gitcodeRelease, gitcodeStatus)
            request.url.encodedPath.endsWith("/update.json") -> {
                val older = "/v1.0.1/" in request.url.encodedPath
                val name = if (older) "1.0.1" else "1.0.2"
                val code = if (older) 2 else 3
                respond("""{"tag":"v$name","versionName":"$name","versionCode":$code,"minSdk":26,"apk":"$apk","sha256":"$sha"}""")
            }
            request.url.host == "github.com" -> respond(firstApk)
            request.url.host == "gitcode.com" -> respond(secondApk)
            else -> error("Unexpected URL ${request.url}")
        }
    }) { install(HttpTimeout) }
}
