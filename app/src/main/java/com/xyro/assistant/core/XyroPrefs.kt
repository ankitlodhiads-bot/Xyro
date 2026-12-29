package com.xyro.assistant.core

import android.content.Context

class XyroPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("xyro_prefs", Context.MODE_PRIVATE)

    var wakePhrase: String
        get() = prefs.getString(KEY_WAKE_PHRASE, "Hey Xyro") ?: "Hey Xyro"
        set(value) = prefs.edit().putString(KEY_WAKE_PHRASE, value.trim().ifEmpty { "Hey Xyro" }).apply()

    var recognitionLocale: String
        get() = prefs.getString(KEY_LOCALE, "hi-IN") ?: "hi-IN"
        set(value) = prefs.edit().putString(KEY_LOCALE, value).apply()

    var strictWakeWord: Boolean
        get() = prefs.getBoolean(KEY_STRICT_WAKE, false)
        set(value) = prefs.edit().putBoolean(KEY_STRICT_WAKE, value).apply()

    var speakReplies: Boolean
        get() = prefs.getBoolean(KEY_SPEAK_REPLIES, true)
        set(value) = prefs.edit().putBoolean(KEY_SPEAK_REPLIES, value).apply()

    var handsFreeEnabled: Boolean
        get() = prefs.getBoolean(KEY_HANDS_FREE, false)
        set(value) = prefs.edit().putBoolean(KEY_HANDS_FREE, value).apply()

    var selectedAvatar: String
        get() = prefs.getString(KEY_AVATAR, "bot") ?: "bot"
        set(value) = prefs.edit().putString(KEY_AVATAR, value).apply()

    companion object {
        private const val KEY_WAKE_PHRASE = "wake_phrase"
        private const val KEY_LOCALE = "recognition_locale"
        private const val KEY_STRICT_WAKE = "strict_wake_word"
        private const val KEY_SPEAK_REPLIES = "speak_replies"
        private const val KEY_HANDS_FREE = "hands_free_enabled"
        private const val KEY_AVATAR = "selected_avatar"
    }
}
