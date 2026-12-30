package com.xyro.assistant.core

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.xyro.assistant.model.LanguageMode
import java.util.Locale

/**
 * Crash-hardened bilingual speech recognition (hi-IN / en-IN) & Hindi/English TTS.
 *
 * Key stability fixes:
 * - Always runs SpeechRecognizer creation, start, stop, and destroy on the Main Looper.
 * - NEVER destroys SpeechRecognizer synchronously inside onResults()/onError() (prevents
 *   native binder crashes on Android 12-15 OEM ROMs).
 * - Reports unavailable/busy recognizer cleanly so MainActivity can fall back to the
 *   system speech dialog instead of crashing.
 */
class XyroVoiceManager(
    context: Context,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onPartialResult: (String) -> Unit,
    private val onFinalResult: (String) -> Unit,
    private val onError: (String, Boolean) -> Unit,
    private val onRmsChanged: (Float) -> Unit,
    private val onSpeakStateChanged: ((Boolean) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isListening = false
    private var isSpeaking = false
    private var released = false

    private val noiseGate = NoiseGate(NoiseFilterLevel.fromName(XyroPrefs(appContext).noiseFilterLevel))

    var recognitionLocale: String = "hi-IN"

    init {
        initTts()
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(appContext) { status ->
                if (released) return@TextToSpeech
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    runCatching {
                        tts?.setAudioAttributes(
                            android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        val prefs = XyroPrefs(appContext)
                        tts?.language = Locale("en", "IN")
                        tts?.setSpeechRate(prefs.speechRate)
                        tts?.setPitch(1.02f)
                        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                isSpeaking = true
                                mainHandler.post { if (!released) onSpeakStateChanged?.invoke(true) }
                            }

                            override fun onDone(utteranceId: String?) {
                                isSpeaking = false
                                mainHandler.post { if (!released) onSpeakStateChanged?.invoke(false) }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                isSpeaking = false
                                mainHandler.post { if (!released) onSpeakStateChanged?.invoke(false) }
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                isSpeaking = false
                                mainHandler.post { if (!released) onSpeakStateChanged?.invoke(false) }
                            }
                        })
                    }.onFailure { XyroCrashGuard.record(appContext, "TTS_INIT", it) }
                }
            }
        } catch (t: Throwable) {
            XyroCrashGuard.record(appContext, "TTS_CREATE", t)
        }
    }

    fun isCurrentlySpeaking(): Boolean = isSpeaking

    fun stopSpeaking() {
        try {
            tts?.stop()
        } catch (_: Throwable) {
        }
        if (isSpeaking) {
            isSpeaking = false
            mainHandler.post { if (!released) onSpeakStateChanged?.invoke(false) }
        }
    }

    fun startListening(): Boolean {
        if (released) return false
        mainHandler.post { startListeningOnMain() }
        return true
    }

    private fun startListeningOnMain() {
        if (released) return
        stopSpeaking() // Barge-in: stop speaking immediately when user starts speaking

        val available = try {
            SpeechRecognizer.isRecognitionAvailable(appContext)
        } catch (t: Throwable) {
            XyroCrashGuard.record(appContext, "SR_AVAIL", t)
            false
        }
        if (!available) {
            onError("Inline speech unavailable — opening Android voice popup.", true)
            return
        }

        destroyRecognizerSafe()
        noiseGate.updateLevel(NoiseFilterLevel.fromName(XyroPrefs(appContext).noiseFilterLevel))
        noiseGate.resetCycle()

        try {
            val sr = SpeechRecognizer.createSpeechRecognizer(appContext)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    mainHandler.post { if (!released) onListeningChanged(true) }
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val isSpeech = noiseGate.onRms(rmsdB)
                    if (isSpeech) {
                        mainHandler.post { if (!released && isListening) onRmsChanged(rmsdB) }
                    }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    // CRITICAL FIX: Do NOT call onListeningChanged(false) here!
                    // Android fires onEndOfSpeech BEFORE transcribing; resuming WakeWordService
                    // here stole the microphone before onResults() could arrive!
                    mainHandler.post { if (!released) onPartialResult("Samajh raha hoon...") }
                }

                override fun onError(error: Int) {
                    isListening = false
                    mainHandler.post {
                        if (released) return@post
                        destroyRecognizerSafe()
                        onListeningChanged(false)
                        val shouldFallback = error == SpeechRecognizer.ERROR_CLIENT ||
                            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                            error == SpeechRecognizer.ERROR_SERVER
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_AUDIO -> "Audio error — try again."
                            SpeechRecognizer.ERROR_NO_MATCH -> "Samajh nahi aaya — dobara boliye."
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Kuch sunai nahi diya."
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission chahiye."
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                                "Internet slow — offline Hindi/English voice pack download karein."
                            else -> "Voice error ($error) — using popup mic."
                        }
                        XyroCrashGuard.recordMessage(appContext, "SR_ERR", "manual code=$error")
                        onError(msg, shouldFallback)
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = try {
                        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    } catch (t: Throwable) {
                        XyroCrashGuard.record(appContext, "SR_RESULTS", t)
                        emptyList()
                    }
                    val scores = runCatching {
                        results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                    }.getOrNull()
                    val best = matches.firstOrNull()?.trim().orEmpty()
                    val bestScore = scores?.firstOrNull()
                    if (matches.isNotEmpty()) {
                        XyroPrefs(appContext).lastHeardDebug = "[tap] ${matches.take(3).joinToString(" | ")}"
                    }
                    val accepted = best.isNotEmpty() && noiseGate.acceptTranscript(best, bestScore)
                    mainHandler.post {
                        if (released) return@post
                        destroyRecognizerSafe()
                        onListeningChanged(false)
                        if (accepted) {
                            onFinalResult(best)
                        } else {
                            onError("Noise ignored — dobara saaf boliye.", false)
                        }
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = runCatching {
                        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                    }.getOrDefault("")
                    if (partial.isNotEmpty()) {
                        XyroPrefs(appContext).lastHeardDebug = "[tap-partial] $partial"
                        mainHandler.post { if (!released) onPartialResult(partial) }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            recognizer = sr

            val prefs = XyroPrefs(appContext)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, recognitionLocale)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                if (prefs.preferOfflineSpeech) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
            }
            sr.startListening(intent)
        } catch (t: Throwable) {
            XyroCrashGuard.record(appContext, "SR_START", t)
            destroyRecognizerSafe()
            onListeningChanged(false)
            onError("Mic start error — opening voice popup.", true)
        }
    }

    fun getTtsInstance(): TextToSpeech? = if (ttsReady) tts else null

    fun stopListening() {
        mainHandler.post {
            destroyRecognizerSafe()
            if (isListening) {
                isListening = false
                if (!released) onListeningChanged(false)
            }
        }
    }

    private fun destroyRecognizerSafe() {
        val sr = recognizer ?: return
        recognizer = null
        try {
            sr.cancel()
        } catch (_: Throwable) {
        }
        try {
            sr.destroy()
        } catch (_: Throwable) {
        }
    }

    fun speak(text: String, language: LanguageMode) {
        if (released || !ttsReady || text.isBlank()) {
            mainHandler.post { if (!released) onSpeakStateChanged?.invoke(false) }
            return
        }
        val locale = when (language) {
            LanguageMode.HINDI, LanguageMode.HINGLISH -> Locale("hi", "IN")
            LanguageMode.ENGLISH -> Locale("en", "IN")
        }
        try {
            val prefs = XyroPrefs(appContext)
            tts?.setSpeechRate(prefs.speechRate)
            tts?.setPitch(1.02f)

            val desiredVoiceName = if (language == LanguageMode.ENGLISH) {
                prefs.preferredTtsVoiceEn
            } else {
                prefs.preferredTtsVoiceHi
            }
            val matchedVoice = if (desiredVoiceName.isNotBlank()) {
                tts?.voices?.firstOrNull { it.name == desiredVoiceName }
            } else {
                // Auto-pick the clearest offline voice for the language
                tts?.voices.orEmpty()
                    .filter { v ->
                        val tag = v.locale?.toLanguageTag()?.lowercase(Locale.ROOT).orEmpty()
                        if (language == LanguageMode.ENGLISH) tag.startsWith("en-in") || tag.startsWith("en")
                        else tag.startsWith("hi")
                    }
                    .sortedWith(compareBy<android.speech.tts.Voice> { it.isNetworkConnectionRequired }.thenByDescending { it.quality })
                    .firstOrNull()
            }

            if (matchedVoice != null) {
                tts?.voice = matchedVoice
            } else {
                val availability = tts?.isLanguageAvailable(locale) ?: TextToSpeech.LANG_NOT_SUPPORTED
                tts?.language = if (availability >= TextToSpeech.LANG_AVAILABLE) locale else Locale("en", "IN")
            }
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "xyro_${System.currentTimeMillis()}")
        } catch (t: Throwable) {
            XyroCrashGuard.record(appContext, "TTS_SPEAK", t)
            isSpeaking = false
            mainHandler.post { if (!released) onSpeakStateChanged?.invoke(false) }
        }
    }

    fun playWakeChime() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
            // Delay release so OEM AudioTrack never cuts off or crashes
            mainHandler.postDelayed({ runCatching { tone.release() } }, 240L)
        } catch (_: Throwable) {
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(40L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = appContext.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                v.vibrate(VibrationEffect.createOneShot(40L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Throwable) {
        }
    }

    fun release() {
        released = true
        mainHandler.removeCallbacksAndMessages(null)
        destroyRecognizerSafe()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Throwable) {
        }
        tts = null
    }
}
