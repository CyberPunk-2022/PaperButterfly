package com.xhyyxl.paperbutterfly

import android.app.Application
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.data.repository.MessageRepository
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.data.repository.TurnEventRepository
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

    /** 保留兼容性，新代码应使用 turnEventRepository */
    @Suppress("DEPRECATION")
    val messageRepository: MessageRepository by lazy {
        MessageRepository(com.xhyyxl.paperbutterfly.data.dao.StubMessageDao())
    }

    /** 事件流仓储，替代 messageRepository */
    val turnEventRepository: TurnEventRepository by lazy {
        TurnEventRepository(database.turnEventDao())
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

    val chatResponder: ChatResponder by lazy {
        OpenAICompatibleProvider(
            client = httpClient,
            messageRepository = messageRepository
        )
    }

    val titleProvider: OpenAICompatibleProvider get() = chatResponder as OpenAICompatibleProvider

    val imageUnderstandingPipeline: ImageUnderstandingPipeline by lazy {
        ImageUnderstandingPipeline(
            client = httpClient,
            messageRepository = messageRepository,
            apiKeyStore = apiKeyStore
        )
    }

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
