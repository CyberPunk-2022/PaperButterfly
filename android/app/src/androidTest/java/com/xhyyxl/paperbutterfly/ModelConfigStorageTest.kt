package com.xhyyxl.paperbutterfly

import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.MediaPreferences
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import com.xhyyxl.paperbutterfly.ui.settings.ApiConfigTransfer
import com.xhyyxl.paperbutterfly.ui.settings.ImportPreview
import com.xhyyxl.paperbutterfly.ui.settings.SettingsViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ModelConfigStorageTest {
    @Test
    fun transfersGenerationParametersAndKeepsThemWhenAnOldConfigOmitsThem(): Unit = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "model-config-${UUID.randomUUID()}"
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(key: String, mode: Int) = base.getSharedPreferences("$name-$key", mode)
        }
        val db = AppDatabase.open(context, "$name.db")
        val settings = SettingsViewModel(db, ProviderRepository(db.providerProfileDao()), ModelRepository(db.modelProfileDao()),
            ApiKeyStore(context), MediaPreferences(context))

        suspend fun importModel(generationFields: String) {
            val payload = """
                {
                  "format": "paperbutterfly-api-config",
                  "version": 1,
                  "providers": [{
                    "name": "Anthropic transfer probe",
                    "providerType": "anthropic",
                    "baseUrl": "https://probe.invalid/v1",
                    "models": [{
                      "modelIdentifier": "claude-probe",
                      "displayName": "Claude Probe",
                      "capabilities": 3,
                      "isDefault": true,
                      "contextWindowTokens": 400000$generationFields
                    }]
                  }]
                }
            """.trimIndent()
            val preview = CompletableDeferred<ImportPreview>()
            withContext(Dispatchers.Main) {
                settings.previewImport(payload, { preview.complete(it) },
                    { preview.completeExceptionally(AssertionError(it)) })
            }
            val parsed = withTimeout(8_000) { preview.await() }
            val done = CompletableDeferred<String>()
            withContext(Dispatchers.Main) { settings.applyImport(parsed) { done.complete(it) } }
            withTimeout(8_000) { done.await() }
        }

        try {
            importModel(""", "temperature": 0.4, "maximumOutputTokens": 4096""")
            val original = db.modelProfileDao().getAllModelsFlow().first().single()
            assertEquals(0.4, original.temperature)
            assertEquals(4096, original.maximumOutputTokens)

            importModel("")
            val merged = db.modelProfileDao().getAllModelsFlow().first().single()
            assertEquals(original.id, merged.id)
            assertEquals(0.4, merged.temperature)
            assertEquals(4096, merged.maximumOutputTokens)

            importModel(""", "temperature": 0.0, "maximumOutputTokens": null""")
            assertEquals(4096, db.modelProfileDao().getAllModelsFlow().first().single().maximumOutputTokens)
            importModel(""", "maximumOutputTokens": 8192""")
            val pendingExport = CompletableDeferred<String?>()
            withContext(Dispatchers.Main) { settings.exportConfig { pendingExport.complete(it) } }
            val text = checkNotNull(withTimeout(8_000) { pendingExport.await() })
            val provider = ApiConfigTransfer.validateAndParse(text).providers.single()
            assertEquals("anthropic", provider.providerType)
            val model = provider.models.single()
            assertEquals(0.0, model.temperature)
            assertEquals(8192, model.maximumOutputTokens)
            assertEquals(400_000, model.contextWindowTokens)
            settings.viewModelScope.cancel()
            db.close()

            val reopened = AppDatabase.open(context, "$name.db")
            try {
                val stored = reopened.modelProfileDao().getAllModelsFlow().first().single()
                assertEquals(original.id, stored.id)
                assertEquals(0.0, stored.temperature)
                assertEquals(8192, stored.maximumOutputTokens)
            } finally {
                reopened.close()
            }
        } finally {
            settings.viewModelScope.cancel()
            if (db.isOpen) db.close()
            base.deleteDatabase("$name.db")
            base.deleteSharedPreferences("$name-paperbutterfly_api_keys")
        }
    }
}
