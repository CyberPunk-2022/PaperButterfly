package com.xhyyxl.paperbutterfly

import android.app.Application
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.data.repository.MessageRepository
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.ChatResponder
import com.xhyyxl.paperbutterfly.domain.OpenAICompatibleProvider
import com.xhyyxl.paperbutterfly.domain.ImageUnderstandingPipeline
import com.xhyyxl.paperbutterfly.domain.ApiConfigManager
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import com.xhyyxl.paperbutterfly.localization.AppLocalization
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

class PaperButterflyApplication : Application() {
    // 延迟初始化数据库实例
    val database: AppDatabase by lazy {
        AppDatabase.getInstance(this)
    }

    val providerRepository: ProviderRepository by lazy {
        ProviderRepository(database.providerProfileDao())
    }

    val modelRepository: ModelRepository by lazy {
        ModelRepository(database.modelProfileDao())
    }

    val conversationRepository: ConversationRepository by lazy {
        ConversationRepository(database)
    }

    val messageRepository: MessageRepository by lazy {
        MessageRepository(database.messageDao())
    }

    val apiKeyStore: ApiKeyStore by lazy {
        ApiKeyStore(this)
    }

    private val httpClient: HttpClient by lazy {
        HttpClient(Android) {
            install(ContentNegotiation) {
                json(Json {
                    ignoreUnknownKeys = true
                    coerceInputValues = true
                })
            }
        }
    }

    /**
     * 聊天响应生成器。使用基于 Ktor 和 SSE 的 OpenAI 兼容 Provider 实现。
     */
    val chatResponder: ChatResponder by lazy {
        OpenAICompatibleProvider(
            client = httpClient,
            messageRepository = messageRepository
        )
    }

    /**
     * 标题生成调用的 Provider 实例，与 chatResponder 共享同一底层实现，
     * 对外类型为 OpenAICompatibleProvider 以便调用 respondDirectly。
     */
    val titleProvider: OpenAICompatibleProvider get() = chatResponder as OpenAICompatibleProvider

    val imageUnderstandingPipeline: ImageUnderstandingPipeline by lazy {
        ImageUnderstandingPipeline(
            client = httpClient,
            messageRepository = messageRepository,
            apiKeyStore = apiKeyStore
        )
    }

    /**
     * API 配置导入导出管理器
     */
    val apiConfigManager: ApiConfigManager by lazy {
        ApiConfigManager(
            providerRepository = providerRepository,
            apiKeyStore = apiKeyStore
        )
    }

    override fun onCreate() {
        super.onCreate()
        AppLocalization.initialize(this)
        com.xhyyxl.paperbutterfly.openui.OpenUIRuntime.initialize(this)
    }
}
