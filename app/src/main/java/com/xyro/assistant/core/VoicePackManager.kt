package com.xyro.assistant.core

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.ModelDownloadListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.core.content.ContextCompat
import java.util.Locale

data class VoicePackStatus(
    val localeTag: String,
    val displayName: String,
    val sttState: SttPackState,
    val ttsInstalled: Boolean,
    val ttsOfflineReady: Boolean,
    val ttsVoiceCount: Int
)

enum class SttPackState {
    INSTALLED,
    PENDING,
    DOWNLOADABLE,
    CHECK_IN_SETTINGS,
    UNAVAILABLE
}

/**
 * Checks and downloads official on-device Hindi (hi-IN) and English India (en-IN)
 * speech recognition (STT) and speaking (TTS) voice packs directly on the user's phone.
 *
 * Hinglish works offline when BOTH hi-IN and en-IN packs are installed together.
 */
class VoicePackManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var checkerRecognizer: SpeechRecognizer? = null

    fun checkAllPacks(
        tts: TextToSpeech?,
        onResult: (List<VoicePackStatus>, String) -> Unit
    ) {
        val hiTts = inspectTts(tts, Locale("hi", "IN"))
        val enTts = inspectTts(tts, Locale("en", "IN"))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                releaseChecker()
                val sr = if (SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                } else if (SpeechRecognizer.isRecognitionAvailable(appContext)) {
                    SpeechRecognizer.createSpeechRecognizer(appContext)
                } else {
                    null
                }

                if (sr == null) {
                    val note = "On-device recognizer not detected — use Settings buttons below."
                    onResult(
                        listOf(
                            VoicePackStatus("hi-IN", "Hindi (हिंदी)", SttPackState.CHECK_IN_SETTINGS, hiTts.first, hiTts.second, hiTts.third),
                            VoicePackStatus("en-IN", "English (India)", SttPackState.CHECK_IN_SETTINGS, enTts.first, enTts.second, enTts.third)
                        ),
                        note
                    )
                    return
                }

                checkerRecognizer = sr
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                }

                sr.checkRecognitionSupport(
                    intent,
                    ContextCompat.getMainExecutor(appContext),
                    object : RecognitionSupportCallback {
                        override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                            val installed = recognitionSupport.installedOnDeviceLanguages.map { normalizeTag(it) }
                            val pending = recognitionSupport.pendingOnDeviceLanguages.map { normalizeTag(it) }
                            val supported = recognitionSupport.supportedOnDeviceLanguages.map { normalizeTag(it) }

                            val hiStt = resolveSttState("hi-in", "hi", installed, pending, supported)
                            val enStt = resolveSttState("en-in", "en", installed, pending, supported)

                            val note = when {
                                hiStt == SttPackState.INSTALLED && enStt == SttPackState.INSTALLED ->
                                    "Hindi + English offline ready! Hinglish works offline too."
                                else -> "Tap Download below to install missing offline packs."
                            }

                            releaseChecker()
                            mainHandler.post {
                                onResult(
                                    listOf(
                                        VoicePackStatus("hi-IN", "Hindi (हिंदी)", hiStt, hiTts.first, hiTts.second, hiTts.third),
                                        VoicePackStatus("en-IN", "English (India)", enStt, enTts.first, enTts.second, enTts.third)
                                    ),
                                    note
                                )
                            }
                        }

                        override fun onError(error: Int) {
                            releaseChecker()
                            mainHandler.post {
                                onResult(
                                    listOf(
                                        VoicePackStatus("hi-IN", "Hindi (हिंदी)", SttPackState.CHECK_IN_SETTINGS, hiTts.first, hiTts.second, hiTts.third),
                                        VoicePackStatus("en-IN", "English (India)", SttPackState.CHECK_IN_SETTINGS, enTts.first, enTts.second, enTts.third)
                                    ),
                                    "Check status in Android Speech Settings (code $error)."
                                )
                            }
                        }
                    }
                )
            } catch (t: Throwable) {
                XyroCrashGuard.record(appContext, "VOICE_PACK_CHECK", t)
                releaseChecker()
                onResult(
                    listOf(
                        VoicePackStatus("hi-IN", "Hindi (हिंदी)", SttPackState.CHECK_IN_SETTINGS, hiTts.first, hiTts.second, hiTts.third),
                        VoicePackStatus("en-IN", "English (India)", SttPackState.CHECK_IN_SETTINGS, enTts.first, enTts.second, enTts.third)
                    ),
                    "Tap buttons below to download packs from Android Settings."
                )
            }
        } else {
            onResult(
                listOf(
                    VoicePackStatus("hi-IN", "Hindi (हिंदी)", SttPackState.CHECK_IN_SETTINGS, hiTts.first, hiTts.second, hiTts.third),
                    VoicePackStatus("en-IN", "English (India)", SttPackState.CHECK_IN_SETTINGS, enTts.first, enTts.second, enTts.third)
                ),
                "Android 12 or below: tap buttons to open Google Offline Speech Settings."
            )
        }
    }

    fun downloadSttPack(
        localeTag: String,
        onStatus: (String) -> Unit,
        onCompleted: () -> Unit
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                releaseChecker()
                val sr = if (SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(appContext)
                }
                checkerRecognizer = sr

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    onStatus("Starting $localeTag offline pack download...")
                    sr.triggerModelDownload(
                        intent,
                        ContextCompat.getMainExecutor(appContext),
                        object : ModelDownloadListener {
                            override fun onProgress(completedPercent: Int) {
                                mainHandler.post { onStatus("Downloading $localeTag: $completedPercent%") }
                            }

                            override fun onSuccess() {
                                releaseChecker()
                                mainHandler.post {
                                    onStatus("$localeTag offline pack downloaded! ✓")
                                    onCompleted()
                                }
                            }

                            override fun onScheduled() {
                                releaseChecker()
                                mainHandler.post {
                                    onStatus("$localeTag download scheduled by Android.")
                                    onCompleted()
                                }
                            }

                            override fun onError(error: Int) {
                                releaseChecker()
                                mainHandler.post {
                                    onStatus("In-app download unavailable (code $error) — opening Settings...")
                                    openOfflineSpeechSettings()
                                }
                            }
                        }
                    )
                } else {
                    sr.triggerModelDownload(intent)
                    onStatus("Requested $localeTag pack download from Android!")
                    releaseChecker()
                    mainHandler.postDelayed({ onCompleted() }, 2000L)
                }
            } catch (t: Throwable) {
                XyroCrashGuard.record(appContext, "VOICE_PACK_DL", t)
                releaseChecker()
                onStatus("Opening Android Offline Speech Settings...")
                openOfflineSpeechSettings()
            }
        } else {
            onStatus("Opening Android Offline Speech Settings...")
            openOfflineSpeechSettings()
        }
    }

    fun openTtsVoicePackInstaller() {
        val candidates = listOf(
            Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA),
            Intent("com.android.settings.TTS_SETTINGS")
        )
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return
            } catch (_: Throwable) {
            }
        }
    }

    fun openOfflineSpeechSettings() {
        val candidates = listOf(
            Intent("android.settings.VOICE_INPUT_SETTINGS"),
            Intent("com.google.android.googlequicksearchbox.action.SETTING_OFFLINE_SPEECH_RECOGNITION"),
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent(android.provider.Settings.ACTION_LOCALE_SETTINGS)
        )
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return
            } catch (_: Throwable) {
            }
        }
    }

    fun listVoicesFor(tts: TextToSpeech?, localePrefix: String): List<Voice> {
        return try {
            tts?.voices.orEmpty()
                .filter { v ->
                    val tag = v.locale?.toLanguageTag()?.lowercase(Locale.ROOT).orEmpty()
                    tag.startsWith(localePrefix.lowercase(Locale.ROOT))
                }
                .sortedWith(compareBy<Voice> { it.isNetworkConnectionRequired }.thenBy { it.name })
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun inspectTts(tts: TextToSpeech?, locale: Locale): Triple<Boolean, Boolean, Int> {
        if (tts == null) return Triple(false, false, 0)
        return try {
            val avail = tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE
            val voices = listVoicesFor(tts, locale.language)
            val offlineReady = voices.any { !it.isNetworkConnectionRequired }
            Triple(avail || voices.isNotEmpty(), offlineReady, voices.size)
        } catch (_: Throwable) {
            Triple(false, false, 0)
        }
    }

    private fun resolveSttState(
        exactTag: String,
        prefix: String,
        installed: List<String>,
        pending: List<String>,
        supported: List<String>
    ): SttPackState {
        return when {
            installed.any { it == exactTag || it.startsWith("$prefix-") || it == prefix } -> SttPackState.INSTALLED
            pending.any { it == exactTag || it.startsWith("$prefix-") || it == prefix } -> SttPackState.PENDING
            supported.any { it == exactTag || it.startsWith("$prefix-") || it == prefix } -> SttPackState.DOWNLOADABLE
            else -> SttPackState.CHECK_IN_SETTINGS
        }
    }

    private fun normalizeTag(raw: String): String = raw.replace('_', '-').lowercase(Locale.ROOT)

    fun releaseChecker() {
        val sr = checkerRecognizer ?: return
        checkerRecognizer = null
        try {
            sr.destroy()
        } catch (_: Throwable) {
        }
    }
}
