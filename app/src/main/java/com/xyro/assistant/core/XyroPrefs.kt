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

    var assistantMuted: Boolean
        get() = prefs.getBoolean(KEY_ASSISTANT_MUTED, false)
        set(value) = prefs.edit().putBoolean(KEY_ASSISTANT_MUTED, value).apply()

    var selectedAvatar: String
        get() = prefs.getString(KEY_AVATAR, "aria") ?: "aria"
        set(value) = prefs.edit().putString(KEY_AVATAR, value).apply()

    var overlayBubbleEnabled: Boolean
        get() = prefs.getBoolean(KEY_OVERLAY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_OVERLAY_ENABLED, value).apply()

    var assistantEnabled: Boolean
        get() = prefs.getBoolean(KEY_ASSISTANT_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ASSISTANT_ENABLED, value).apply()

    var preferOfflineSpeech: Boolean
        get() = prefs.getBoolean(KEY_PREFER_OFFLINE, false)
        set(value) = prefs.edit().putBoolean(KEY_PREFER_OFFLINE, value).apply()

    var preferredTtsVoiceHi: String
        get() = prefs.getString(KEY_TTS_VOICE_HI, "") ?: ""
        set(value) = prefs.edit().putString(KEY_TTS_VOICE_HI, value).apply()

    var preferredTtsVoiceEn: String
        get() = prefs.getString(KEY_TTS_VOICE_EN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_TTS_VOICE_EN, value).apply()

    var speechRate: Float
        get() = prefs.getFloat(KEY_SPEECH_RATE, 0.85f)
        set(value) = prefs.edit().putFloat(KEY_SPEECH_RATE, value.coerceIn(0.6f, 1.3f)).apply()

    var noiseFilterLevel: String
        get() = prefs.getString(KEY_NOISE_FILTER, NoiseFilterLevel.MEDIUM.name) ?: NoiseFilterLevel.MEDIUM.name
        set(value) = prefs.edit().putString(KEY_NOISE_FILTER, value).apply()

    // When true (default), turning Xyro ON listens continuously with NO repeated wake word!
    var continuousNoWake: Boolean
        get() = prefs.getBoolean(KEY_CONTINUOUS_NO_WAKE, true)
        set(value) = prefs.edit().putBoolean(KEY_CONTINUOUS_NO_WAKE, value).apply()

    // Temporarily mutes system beep stream only during SpeechRecognizer restart to stop "tug-tug" noise
    var silentMicRestarts: Boolean
        get() = prefs.getBoolean(KEY_SILENT_MIC_RESTARTS, true)
        set(value) = prefs.edit().putBoolean(KEY_SILENT_MIC_RESTARTS, value).apply()

    // Auto-skip ads on YouTube, Instagram, and Facebook via AccessibilityService
    var autoSkipAds: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SKIP_ADS, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SKIP_ADS, value).apply()

    var lastHeardDebug: String
        get() = prefs.getString(KEY_LAST_HEARD, "Waiting for speech...") ?: "Waiting for speech..."
        set(value) = prefs.edit().putString(KEY_LAST_HEARD, value).apply()

    var lastErrorLog: String
        get() = prefs.getString(KEY_LAST_ERROR, "No errors recorded") ?: "No errors recorded"
        set(value) = prefs.edit().putString(KEY_LAST_ERROR, value).apply()

    companion object {
        private const val KEY_WAKE_PHRASE = "wake_phrase"
        private const val KEY_LOCALE = "recognition_locale"
        private const val KEY_STRICT_WAKE = "strict_wake_word"
        private const val KEY_SPEAK_REPLIES = "speak_replies"
        private const val KEY_HANDS_FREE = "hands_free_enabled"
        private const val KEY_ASSISTANT_MUTED = "assistant_muted"
        private const val KEY_ASSISTANT_ENABLED = "assistant_enabled"
        private const val KEY_PREFER_OFFLINE = "prefer_offline_speech"
        private const val KEY_TTS_VOICE_HI = "tts_voice_hi"
        private const val KEY_TTS_VOICE_EN = "tts_voice_en"
        private const val KEY_SPEECH_RATE = "speech_rate"
        private const val KEY_NOISE_FILTER = "noise_filter_level"
        private const val KEY_CONTINUOUS_NO_WAKE = "continuous_no_wake"
        private const val KEY_SILENT_MIC_RESTARTS = "silent_mic_restarts"
        private const val KEY_AUTO_SKIP_ADS = "auto_skip_ads"
        private const val KEY_AVATAR = "selected_avatar"
        private const val KEY_OVERLAY_ENABLED = "overlay_enabled"
        private const val KEY_LAST_HEARD = "last_heard_debug"
        private const val KEY_LAST_ERROR = "last_error_log"
    }
}
