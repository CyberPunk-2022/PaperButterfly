package com.xhyyxl.paperbutterfly.ui.navigation

/**
 * 导航路由定义
 */
object Routes {
    const val CONVERSATIONS_TAB = "conversations_tab"
    const val CHARACTERS_TAB = "characters_tab"
    const val CHARACTERS = "characters"
    const val CHARACTER_CHAT = "character-chat/{conversationId}"
    fun characterChat(conversationId: String) = "character-chat/$conversationId"

    const val SETTINGS_TAB = "settings_tab"
    const val CONVERSATIONS = "conversations"
    const val SETTINGS = "settings"
    const val MODEL_MANAGEMENT = "model_management"
    const val IMAGE_MODEL_SETTINGS = "image_model_settings"
    const val VIDEO_MODEL_SETTINGS = "video_model_settings"

    const val CHAT = "chat/{conversationId}?draftModelId={draftModelId}"
    const val ARG_CONVERSATION_ID = "conversationId"
    const val ARG_DRAFT_MODEL_ID = "draftModelId"
    fun chat(conversationId: String) = "chat/$conversationId"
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
