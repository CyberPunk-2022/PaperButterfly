package com.xhyyxl.paperbutterfly

import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.MediaPreferences
import com.xhyyxl.paperbutterfly.domain.WebResearchOptions
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import com.xhyyxl.paperbutterfly.ui.settings.ApiConfigTransfer
import com.xhyyxl.paperbutterfly.ui.settings.ImportPreview
import com.xhyyxl.paperbutterfly.ui.settings.SettingsViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BochaConfigStorageTest {
    @Test
    fun transfersBochaThroughEncryptedStorageAndKeepsItWhenAnOldFileOmitsIt() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "bocha-config-${UUID.randomUUID()}"
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(key: String, mode: Int) = base.getSharedPreferences("$name-$key", mode)
        }
        val db = AppDatabase.open(context, "$name.db")
        val keys = ApiKeyStore(context)
        val viewModel = SettingsViewModel(db, ProviderRepository(db.providerProfileDao()), ModelRepository(db.modelProfileDao()),
            keys, MediaPreferences(context))

        suspend fun applyConfig(text: String) {
            val payload = ApiConfigTransfer.validateAndParse(text)
            val done = CompletableDeferred<String>()
            withContext(Dispatchers.Main) {
                viewModel.applyImport(ImportPreview(payload, emptyList(), emptyList(), 0), onDone = { done.complete(it) })
            }
            withTimeout(8_000) { done.await() }
        }

        try {
            applyConfig("""{"format":"paperbutterfly-api-config","version":2,"bocha":{"apiKey":" test-bocha "}}""")
            assertEquals("test-bocha", ApiKeyStore(context).getApiKey(WebResearchOptions.BOCHA_CREDENTIAL_ID))
            val exported = CompletableDeferred<String?>()
            withContext(Dispatchers.Main) { viewModel.exportConfig { exported.complete(it) } }
            val contents = ApiConfigTransfer.validateAndParse(checkNotNull(withTimeout(8_000) { exported.await() }))
            assertEquals(2, contents.version)
            assertEquals("test-bocha", contents.bocha?.apiKey)
            applyConfig("""{"format":"paperbutterfly-api-config","version":1,"providers":[{"name":"Demo","baseUrl":"https://example.invalid"}]}""")
            assertEquals("test-bocha", ApiKeyStore(context).getApiKey(WebResearchOptions.BOCHA_CREDENTIAL_ID))
        } finally {
            viewModel.viewModelScope.cancel()
            db.close()
            base.deleteDatabase("$name.db")
            base.deleteSharedPreferences("$name-paperbutterfly_api_keys")
        }
    }
}
