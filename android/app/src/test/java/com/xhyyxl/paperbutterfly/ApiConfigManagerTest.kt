package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.ApiConfigExport
import com.xhyyxl.paperbutterfly.domain.ImportResult
import com.xhyyxl.paperbutterfly.domain.ImportStrategy
import com.xhyyxl.paperbutterfly.domain.ProviderConfigEntry
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

/**
 * API 配置导入导出格式测试
 */
class ApiConfigExportTest {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    @Test
    fun `导出格式序列化正确`() {
        val export = ApiConfigExport(
            version = 1,
            providers = listOf(
                ProviderConfigEntry(
                    id = "provider-1",
                    name = "DeepSeek",
                    providerType = "openai_compatible",
                    baseUrl = "https://api.deepseek.com",
                    apiKey = "sk-test-key"
                )
            )
        )

        val serialized = json.encodeToString(ApiConfigExport.serializer(), export)

        // 验证 JSON 包含关键字段
        assertNotNull(serialized)
        assertTrue(serialized.isNotEmpty())
        assertTrue(serialized.contains("provider-1"))
        assertTrue(serialized.contains("DeepSeek"))
        assertTrue(serialized.contains("https://api.deepseek.com"))
    }

    @Test
    fun `导入格式反序列化正确`() {
        val jsonString = """
            {
              "version": 1,
              "providers": [
                {
                  "id": "provider-1",
                  "name": "DeepSeek",
                  "providerType": "openai_compatible",
                  "baseUrl": "https://api.deepseek.com",
                  "apiKey": "sk-test-key"
                }
              ]
            }
        """.trimIndent()

        val config = json.decodeFromString(ApiConfigExport.serializer(), jsonString)

        assertEquals(1, config.version)
        assertEquals(1, config.providers.size)

        val provider = config.providers[0]
        assertEquals("provider-1", provider.id)
        assertEquals("DeepSeek", provider.name)
        assertEquals("openai_compatible", provider.providerType)
        assertEquals("https://api.deepseek.com", provider.baseUrl)
        assertEquals("sk-test-key", provider.apiKey)
    }

    @Test
    fun `支持无API Key的配置`() {
        val jsonString = """
            {
              "version": 1,
              "providers": [
                {
                  "id": "test",
                  "name": "Test",
                  "providerType": "openai_compatible",
                  "baseUrl": "https://test.com"
                }
              ]
            }
        """.trimIndent()

        val config = json.decodeFromString(ApiConfigExport.serializer(), jsonString)

        assertEquals(1, config.providers.size)
        assertNull(config.providers[0].apiKey)
    }

    @Test
    fun `导入结果Success格式正确`() {
        val result = ImportResult.Success(added = 2, updated = 1, skipped = 3)

        assertTrue(result is ImportResult.Success)
        assertEquals(2, result.added)
        assertEquals(1, result.updated)
        assertEquals(3, result.skipped)
    }

    @Test
    fun `导入结果Error格式正确`() {
        val result = ImportResult.Error("测试错误")

        assertTrue(result is ImportResult.Error)
        assertEquals("测试错误", result.message)
    }

    @Test
    fun `导入策略枚举值正确`() {
        assertEquals("MERGE", ImportStrategy.MERGE.name)
        assertEquals("REPLACE", ImportStrategy.REPLACE.name)
    }
}

