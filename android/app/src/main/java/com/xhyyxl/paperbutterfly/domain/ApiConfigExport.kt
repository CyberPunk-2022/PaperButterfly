package com.xhyyxl.paperbutterfly.domain

import kotlinx.serialization.Serializable

/**
 * API 配置导出格式
 * 包含服务商配置和对应的 API Key
 */
@Serializable
data class ApiConfigExport(
    val version: Int = 1,
    val providers: List<ProviderConfigEntry>
)

@Serializable
data class ProviderConfigEntry(
    val id: String,
    val name: String,
    val providerType: String,
    val baseUrl: String,
    val apiKey: String? = null
)
