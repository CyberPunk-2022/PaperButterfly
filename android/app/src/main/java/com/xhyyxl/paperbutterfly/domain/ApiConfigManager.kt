package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * API 配置导入导出管理器
 * 支持明文 JSON 格式的配置导入导出
 */
class ApiConfigManager(
    private val providerRepository: ProviderRepository,
    private val apiKeyStore: ApiKeyStore
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    /**
     * 导出所有服务商配置（包含明文 API Key）
     */
    suspend fun exportConfig(): String {
        val providers = providerRepository.getAllProviders()
        val entries = providers.map { provider ->
            ProviderConfigEntry(
                id = provider.id,
                name = provider.name,
                providerType = provider.providerType,
                baseUrl = provider.baseUrl,
                apiKey = apiKeyStore.getApiKey(provider.id)
            )
        }

        return json.encodeToString(
            ApiConfigExport.serializer(),
            ApiConfigExport(providers = entries)
        )
    }

    /**
     * 从 JSON 字符串导入配置
     * @param jsonString 导入的 JSON 配置
     * @param strategy 导入策略
     * @return 导入结果
     */
    suspend fun importConfig(
        jsonString: String,
        strategy: ImportStrategy = ImportStrategy.MERGE
    ): ImportResult {
        return try {
            val config = json.decodeFromString(
                ApiConfigExport.serializer(),
                jsonString
            )

            // 验证格式
            if (config.version != 1) {
                return ImportResult.Error("不支持的配置版本: ${config.version}")
            }

            if (config.providers.isEmpty()) {
                return ImportResult.Error("配置为空，没有服务商数据")
            }

            // 验证每个服务商配置
            config.providers.forEachIndexed { index, entry ->
                if (entry.name.isBlank()) {
                    return ImportResult.Error("第 ${index + 1} 个服务商名称为空")
                }
                if (entry.baseUrl.isBlank()) {
                    return ImportResult.Error("第 ${index + 1} 个服务商 Base URL 为空")
                }
            }

            // 执行导入
            when (strategy) {
                ImportStrategy.MERGE -> importMerge(config)
                ImportStrategy.REPLACE -> importReplace(config)
            }
        } catch (e: SerializationException) {
            ImportResult.Error("配置格式错误: ${e.message}")
        } catch (e: Exception) {
            ImportResult.Error("导入失败: ${e.message}")
        }
    }

    /**
     * 合并策略：保留现有配置，只添加新的
     */
    private suspend fun importMerge(config: ApiConfigExport): ImportResult {
        val existingProviders = providerRepository.getAllProviders()
        val existingIds = existingProviders.map { it.id }.toSet()

        var addedCount = 0
        var skippedCount = 0

        config.providers.forEach { entry ->
            if (entry.id in existingIds) {
                skippedCount++
            } else {
                val provider = ProviderProfileEntity(
                    id = entry.id,
                    name = entry.name,
                    providerType = entry.providerType,
                    baseUrl = entry.baseUrl
                )
                providerRepository.insertProvider(provider)

                entry.apiKey?.takeIf { it.isNotBlank() }?.let { apiKey ->
                    apiKeyStore.setApiKey(entry.id, apiKey)
                }

                addedCount++
            }
        }

        return ImportResult.Success(
            added = addedCount,
            updated = 0,
            skipped = skippedCount
        )
    }

    /**
     * 替换策略：删除现有配置，导入新配置
     */
    private suspend fun importReplace(config: ApiConfigExport): ImportResult {
        val existingProviders = providerRepository.getAllProviders()

        // 删除现有配置
        existingProviders.forEach { provider ->
            providerRepository.deleteProvider(provider)
            apiKeyStore.removeApiKey(provider.id)
        }

        // 导入新配置
        config.providers.forEach { entry ->
            val provider = ProviderProfileEntity(
                id = entry.id,
                name = entry.name,
                providerType = entry.providerType,
                baseUrl = entry.baseUrl
            )
            providerRepository.insertProvider(provider)

            entry.apiKey?.takeIf { it.isNotBlank() }?.let { apiKey ->
                apiKeyStore.setApiKey(entry.id, apiKey)
            }
        }

        return ImportResult.Success(
            added = config.providers.size,
            updated = 0,
            skipped = 0
        )
    }
}

/**
 * 导入策略
 */
enum class ImportStrategy {
    /** 合并：保留现有配置，只添加新的 */
    MERGE,
    /** 替换：删除现有配置，导入新配置 */
    REPLACE
}

/**
 * 导入结果
 */
sealed class ImportResult {
    data class Success(
        val added: Int,
        val updated: Int,
        val skipped: Int
    ) : ImportResult()

    data class Error(val message: String) : ImportResult()
}
