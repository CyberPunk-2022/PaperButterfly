package com.xhyyxl.paperbutterfly.localization

import android.content.Context
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

enum class AppLanguage(val tag: String, val displayName: String) {
    CHINESE("zh-Hans", "简体中文"),
    ENGLISH("en", "English");

    val locale: Locale get() = Locale.forLanguageTag(tag)

    companion object {
        fun fromTag(tag: String?): AppLanguage = entries.firstOrNull { it.tag == tag } ?: CHINESE
    }
}

object AppLocalization {
    private const val KEY = "application.language"
    private lateinit var application: Context
    private val preferences get() = application.getSharedPreferences("app-language", Context.MODE_PRIVATE)
    private val selected = MutableStateFlow(AppLanguage.CHINESE)
    val selection = selected.asStateFlow()

    private val turnLanguage = ThreadLocal<AppLanguage>()
    val language: AppLanguage get() = turnLanguage.get() ?: selection.value

    private val catalog by lazy {
        application.assets.open("app-localization.json").bufferedReader().use { JSONObject(it.readText()) }
    }

    fun initialize(context: Context) {
        application = context.applicationContext
        selected.value = AppLanguage.fromTag(preferences.getString(KEY, null))
    }

    fun select(language: AppLanguage) {
        preferences.edit().putString(KEY, language.tag).apply()
        selected.value = language
    }

    suspend fun <T> inTurn(language: AppLanguage, block: suspend () -> T): T =
        withContext(turnLanguage.asContextElement(language)) { block() }

    fun text(chinese: String, english: String? = null): String =
        if (language == AppLanguage.ENGLISH) english ?: catalog.getJSONObject("strings").optString(chinese, chinese)
        else chinese

    fun prompt(key: String, chinese: () -> String): String =
        if (language == AppLanguage.ENGLISH) catalog.getJSONObject("prompts").getString(key) else chinese()
}

internal fun appText(chinese: String, english: String? = null) = AppLocalization.text(chinese, english)
