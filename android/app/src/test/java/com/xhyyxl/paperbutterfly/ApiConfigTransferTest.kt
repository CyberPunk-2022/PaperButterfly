package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.MediaModelSettings
import com.xhyyxl.paperbutterfly.ui.settings.ApiConfigException
import com.xhyyxl.paperbutterfly.ui.settings.ApiConfigTransfer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiConfigTransferTest {
    @Test
    fun `Bocha only config round trips and older v2 remains accepted`() {
        val text = """{"format":"paperbutterfly-api-config","version":2,"exportedAt":1700000000000,"bocha":{"apiKey":" test-bocha "}}"""
        val payload = ApiConfigTransfer.validateAndParse(text)
        assertEquals("test-bocha", payload.bocha?.apiKey)
        assertEquals(payload, ApiConfigTransfer.validateAndParse(ApiConfigTransfer.serialize(payload)))
        val old = """{"format":"paperbutterfly-api-config","version":2,"mediaModels":{"image":{"modelIdentifier":"x","baseUrl":"https://example.test/v3"}}}"""
        assertNull(ApiConfigTransfer.validateAndParse(old).bocha)
        assertThrows(ApiConfigException::class.java) {
            ApiConfigTransfer.validateAndParse(text.replace(" test-bocha ", " "))
        }
        assertThrows(ApiConfigException::class.java) {
            ApiConfigTransfer.validateAndParse(text.replace("\"version\":2", "\"version\":1"))
        }
    }


    private fun validPayload() = ApiConfigTransfer.Payload(
        format = ApiConfigTransfer.FORMAT,
        version = ApiConfigTransfer.CHAT_ONLY_VERSION,
        exportedAt = 1_700_000_000_000,
        providers = listOf(
            ApiConfigTransfer.ProviderPayload(
                name = "DeepSeek",
                providerType = "openai_compatible",
                baseUrl = "https://api.deepseek.com/v1",
                apiKey = "sk-test",
                models = listOf(
                    ApiConfigTransfer.ModelPayload(
                        modelIdentifier = "deepseek-chat",
                        displayName = "deepseek-chat",
                        capabilities = 5,
                        isDefault = true
                    )
                )
            )
        )
    )

    @Test
    fun `generation parameters and context window round trip as optional chat model fields`() {
        val old = ApiConfigTransfer.serialize(validPayload())
        val defaults = ApiConfigTransfer.validateAndParse(old).providers.single().models.single()
        assertNull(defaults.contextWindowTokens)
        assertNull(defaults.temperature)
        assertNull(defaults.maximumOutputTokens)
        val configured = old.replace(
            "\"isDefault\": true",
            "\"isDefault\": true, \"contextWindowTokens\": 131072, \"temperature\": 0.0, \"maximumOutputTokens\": 8192"
        )
        val payload = ApiConfigTransfer.validateAndParse(configured)
        val model = payload.providers.single().models.single()
        assertEquals(131_072, model.contextWindowTokens)
        assertEquals(0.0, model.temperature)
        assertEquals(8192, model.maximumOutputTokens)
        assertEquals(payload, ApiConfigTransfer.validateAndParse(ApiConfigTransfer.serialize(payload)))
        assertThrows(ApiConfigException::class.java) {
            ApiConfigTransfer.validateAndParse(configured.replace("131072", "0"))
        }
    }

    @Test
    fun `blank text is rejected`() {
        val e = assertThrows(ApiConfigException::class.java) {
            ApiConfigTransfer.validateAndParse("   ")
        }
        assertTrue(e.message!!.contains("为空"))
    }

    @Test
    fun `non json text is rejected`() {
        val e = assertThrows(ApiConfigException::class.java) {
            ApiConfigTransfer.validateAndParse("hello world")
        }
        assertTrue(e.message!!.contains("JSON"))
    }

    @Test
    fun `wrong format marker is rejected`() {
        val e = assertThrows(ApiConfigException::class.java) {
            ApiConfigTransfer.validateAndParse(
                """{"format":"other-app","version":1,"providers":[{"name":"A","baseUrl":"https://a.com/v1"}]}"""
            )
        }
        assertTrue(e.message!!.contains("format"))
    }

    @Test
    fun `newer version is rejected`() {
        val e = assertThrows(ApiConfigException::class.java) {
            ApiConfigTransfer.validateAndParse(
                """{"format":"paperbutterfly-api-config","version":99,"providers":[{"name":"A","baseUrl":"https://a.com/v1"}]}"""
            )
        }
        assertTrue(e.message!!.contains("过新"))
    }

    @Test
    fun `empty providers is rejected`() {
        val e = assertThrows(ApiConfigException::class.java) {
            ApiConfigTransfer.validateAndParse(
                """{"format":"paperbutterfly-api-config","version":1,"providers":[]}"""
            )
        }
        assertTrue(e.message!!.contains("没有"))
    }

    @Test
    fun `blank provider name is rejected`() {
        val e = assertThrows(ApiConfigException::class.java) {
            ApiConfigTransfer.validateAndParse(
                """{"format":"paperbutterfly-api-config","version":1,"providers":[{"name":"  ","baseUrl":"https://a.com/v1"}]}"""
            )
        }
        assertTrue(e.message!!.contains("名称"))
    }

    @Test
    fun `invalid base url is rejected`() {
        val e = assertThrows(ApiConfigException::class.java) {
            ApiConfigTransfer.validateAndParse(
                """{"format":"paperbutterfly-api-config","version":1,"providers":[{"name":"A","baseUrl":"ftp://a.com"}]}"""
            )
        }
        assertTrue(e.message!!.contains("Base URL"))
    }

    @Test
    fun `blank model identifier is rejected`() {
        val e = assertThrows(ApiConfigException::class.java) {
            ApiConfigTransfer.validateAndParse(
                """{"format":"paperbutterfly-api-config","version":1,"providers":[{"name":"A","baseUrl":"https://a.com/v1","models":[{"modelIdentifier":"","displayName":"x"}]}]}"""
            )
        }
        assertTrue(e.message!!.contains("模型 ID"))
    }

    @Test
    fun `valid payload parses with all fields`() {
        val parsed = ApiConfigTransfer.validateAndParse(
            ApiConfigTransfer.serialize(validPayload())
        )
        assertEquals(1, parsed.providers.size)
        val provider = parsed.providers[0]
        assertEquals("DeepSeek", provider.name)
        assertEquals("https://api.deepseek.com/v1", provider.baseUrl)
        assertEquals("sk-test", provider.apiKey)
        assertEquals(1, provider.models.size)
        assertEquals("deepseek-chat", provider.models[0].modelIdentifier)
        assertEquals(5, provider.models[0].capabilities)
        assertTrue(provider.models[0].isDefault)
    }

    @Test
    fun `serialize parse roundtrip preserves providers`() {
        val payload = validPayload().copy(
            providers = validPayload().providers + ApiConfigTransfer.ProviderPayload(
                name = "Local model service",
                baseUrl = "http://localhost:8080/v1",
                apiKey = "",
                models = emptyList()
            )
        )
        val parsed = ApiConfigTransfer.validateAndParse(ApiConfigTransfer.serialize(payload))
        assertEquals(2, parsed.providers.size)
        assertEquals("Local model service", parsed.providers[1].name)
        assertEquals("", parsed.providers[1].apiKey)
    }

    @Test
    fun `version 2 can import separate creation models without chat providers`() {
        val payload = ApiConfigTransfer.Payload(
            format = ApiConfigTransfer.FORMAT,
            version = ApiConfigTransfer.SUPPORTED_VERSION,
            mediaModels = ApiConfigTransfer.MediaModelsPayload(
                image = ApiConfigTransfer.MediaModelPayload(
                    "https://stills.example/v1", "still-model", "test-stills-key", MediaModelSettings.ImageFormat.OPENAI_COMPATIBLE
                ),
                video = ApiConfigTransfer.MediaModelPayload("https://motion.example/v3", "motion-model", "test-motion-key")
            )
        )
        val serialized = ApiConfigTransfer.serialize(payload)
        val parsed = ApiConfigTransfer.validateAndParse(serialized)
        assertTrue(parsed.providers.isEmpty())
        assertEquals(payload.mediaModels, parsed.mediaModels)
        assertTrue(serialized.contains("\"openai_compatible\""))
    }

    @Test
    fun `video only payload describes no image update`() {
        val parsed = ApiConfigTransfer.validateAndParse(
            """{"format":"paperbutterfly-api-config","version":2,"mediaModels":{"video":{"baseUrl":"https://motion.example/v3","modelIdentifier":"motion-model"}}}"""
        )
        val (kind, model) = parsed.mediaModels.entries().single()
        assertEquals(CreatedMedia.Kind.VIDEO, kind)
        assertEquals(MediaModelSettings.ImageFormat.ARK, model.apiFormat)
        assertNull(model.apiKey)
    }

    @Test
    fun `invalid creation endpoints and unsupported video formats fail validation`() {
        for ((url, format) in listOf(
            "http://motion.example/v3" to "ark",
            "https://user:pass@motion.example/v3" to "ark",
            "https://motion.example/v3" to "openai_compatible"
        )) {
            assertThrows(ApiConfigException::class.java) {
                ApiConfigTransfer.validateAndParse(
                    """{"format":"paperbutterfly-api-config","version":2,"mediaModels":{"video":{"baseUrl":"$url","modelIdentifier":"motion-model","apiFormat":"$format"}}}"""
                )
            }
        }
    }
}
