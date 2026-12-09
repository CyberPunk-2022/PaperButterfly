package com.xhyyxl.paperbutterfly.ui.navigation

import android.net.Uri

/**
 * 导航路由定义
 */
object Routes {
    const val CONVERSATIONS_TAB = "conversations_tab"
    const val CHARACTERS_TAB = "characters_tab"
    const val CHARACTERS = "characters"
    const val ARG_INITIAL_MESSAGE_ID = "initialMessageId"
    const val ARG_SEARCH_TARGET_ID = "targetId"
    const val ARG_SEARCH_TITLE = "title"
    const val ARG_SEARCH_QUERY = "query"
    const val CONVERSATION_MATCHES = "conversation-matches/{targetId}?title={title}&query={query}"
    const val CHARACTER_MATCHES = "character-matches/{targetId}?title={title}&query={query}"
    fun conversationMatches(targetId: String, title: String, query: String, characters: Boolean): String {
        val path = if (characters) "character-matches" else "conversation-matches"
        return "$path/${Uri.encode(targetId)}?title=${Uri.encode(title)}&query=${Uri.encode(query)}"
    }

    const val CHARACTER_CHAT = "character-chat/{conversationId}?initialMessageId={initialMessageId}"
    fun characterChat(conversationId: String, messageId: String? = null) =
        "character-chat/$conversationId" + messageArgument(messageId)

    const val SETTINGS_TAB = "settings_tab"
    const val CONVERSATIONS = "conversations"
    const val SETTINGS = "settings"
    const val MODEL_MANAGEMENT = "model_management"
    const val IMAGE_MODEL_SETTINGS = "image_model_settings"
    const val VIDEO_MODEL_SETTINGS = "video_model_settings"

    const val CHAT = "chat/{conversationId}?draftModelId={draftModelId}&initialMessageId={initialMessageId}"
    const val ARG_CONVERSATION_ID = "conversationId"
    const val ARG_DRAFT_MODEL_ID = "draftModelId"
    fun chat(conversationId: String, messageId: String? = null) =
        "chat/$conversationId" + messageArgument(messageId)

    private fun messageArgument(messageId: String?): String =
        messageId?.let { "?$ARG_INITIAL_MESSAGE_ID=${Uri.encode(it)}" }.orEmpty()
    fun draftChat(conversationId: String, modelId: String) = "${chat(conversationId)}?draftModelId=$modelId"

    const val PROVIDER_EDIT = "provider_edit?providerId={providerId}"
    const val ARG_PROVIDER_ID = "providerId"
    fun providerEdit(providerId: String? = null) =
        if (providerId == null) "provider_edit" else "provider_edit?providerId=$providerId"

    const val MODEL_EDIT = "model_edit/{providerId}?modelId={modelId}"
    const val ARG_MODEL_ID = "modelId"
    fun modelEdit(providerId: String, modelId: String? = null) =
        if (modelId == null) "model_edit/$providerId" else "model_edit/$providerId?modelId=$modelId"
}
