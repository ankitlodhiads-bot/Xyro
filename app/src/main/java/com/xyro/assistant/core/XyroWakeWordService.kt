package com.xyro.assistant.core

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.xyro.assistant.R
import com.xyro.assistant.data.XyroDatabaseHelper
import com.xyro.assistant.model.ConfirmPayload
import com.xyro.assistant.model.ExecutionResult
import com.xyro.assistant.model.LanguageMode
import com.xyro.assistant.model.ParsedCommand
import com.xyro.assistant.model.XyroIntent
import com.xyro.assistant.nlu.WakeWordMatcher
import com.xyro.assistant.ui.MainActivity
import java.util.Locale

enum class HandsFreeState {
    STOPPED,
    SLEEPING_WAKE,
    AWAKE_COMMAND,
    SPEAKING,
    MUTED,
    PAUSED
}

/**
 * Crash-hardened Foreground Service for continuous hands-free wake word ("Hey Xyro"),
 * voice Mute/Unmute ("mute xyro" / "unmute xyro"), partial-result fast wake triggering,
 * barge-in speech interruption, and live floating status overlay bubble.
 */
class XyroWakeWordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: XyroPrefs
    private lateinit var db: XyroDatabaseHelper
    private lateinit var device: DeviceController
    private lateinit var executor: XyroCommandExecutor
    private lateinit var bubble: XyroOverlayBubble

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private lateinit var noiseGate: NoiseGate
    private var state: HandsFreeState = HandsFreeState.STOPPED
    private var isDestroyed = false
    private var activeWindowDeadlineMs = 0L
    private var errorStreak = 0
    private var wakeHandledThisCycle = false
    private var activeUtteranceId: String? = null

    private val restartRunnable = Runnable { startRecognizerCycle() }
    private val ttsWatchdogRunnable = Runnable {
        if (state == HandsFreeState.SPEAKING) {
            onTtsFinished(activeUtteranceId)
        }
    }
    private val stallWatchdogRunnable = Runnable {
        if (!isDestroyed && state != HandsFreeState.PAUSED && state != HandsFreeState.STOPPED && state != HandsFreeState.SPEAKING) {
            destroyRecognizerSafe()
            scheduleRestart(300L)
        }
    }
    private val sleepTimeoutRunnable = Runnable {
        if (state == HandsFreeState.AWAKE_COMMAND) {
            setState(
                if (prefs.assistantMuted) HandsFreeState.MUTED else HandsFreeState.SLEEPING_WAKE,
                if (prefs.assistantMuted) "Muted — say 'unmute Xyro'" else "Listening for \"${prefs.wakePhrase}\""
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = XyroPrefs(this)
        db = XyroDatabaseHelper(this)
        device = DeviceController(this)
        executor = XyroCommandExecutor(device, db)
        bubble = XyroOverlayBubble(this)
        noiseGate = NoiseGate(NoiseFilterLevel.fromName(prefs.noiseFilterLevel))
        ensureChannel()
        initTts()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                prefs.handsFreeEnabled = false
                bubble.hide()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SET_MUTE -> {
                val muted = intent.getBooleanExtra(EXTRA_MUTED, !prefs.assistantMuted)
                applyMuteState(muted, speakConfirmation = false)
                return START_STICKY
            }
            ACTION_INTERRUPT_SPEECH -> {
                stopSpeakingAndListen()
                return START_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                if (state == HandsFreeState.PAUSED) {
                    val next = if (prefs.assistantMuted) HandsFreeState.MUTED else HandsFreeState.SLEEPING_WAKE
                    setState(next, if (prefs.assistantMuted) "Muted — say 'unmute Xyro'" else "Listening for \"${prefs.wakePhrase}\"")
                    scheduleRestart(250L)
                } else {
                    mainHandler.removeCallbacks(restartRunnable)
                    mainHandler.removeCallbacks(sleepTimeoutRunnable)
                    destroyRecognizerSafe()
                    setState(HandsFreeState.PAUSED, "Hands-free paused")
                }
                return START_STICKY
            }
            ACTION_MANUAL_PAUSE -> {
                mainHandler.removeCallbacks(restartRunnable)
                destroyRecognizerSafe()
                if (state != HandsFreeState.STOPPED) {
                    setState(HandsFreeState.PAUSED, "Paused for tap mic")
                }
                return START_STICKY
            }
            ACTION_MANUAL_RESUME -> {
                if (prefs.handsFreeEnabled && !isDestroyed) {
                    val next = if (prefs.assistantMuted) HandsFreeState.MUTED else HandsFreeState.SLEEPING_WAKE
                    setState(next, if (prefs.assistantMuted) "Muted — say 'unmute Xyro'" else "Listening for \"${prefs.wakePhrase}\"")
                    scheduleRestart(450L)
                }
                return START_STICKY
            }
        }

        // Guard Android 14+ foregroundServiceType="microphone" requirement
        val micGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!micGranted) {
            XyroCrashGuard.recordMessage(this, "WAKE_START", "RECORD_AUDIO not granted")
            stopSelf()
            return START_NOT_STICKY
        }

        val initialState = if (prefs.assistantMuted) HandsFreeState.MUTED else HandsFreeState.SLEEPING_WAKE
        val initialText = if (prefs.assistantMuted) "Muted — say 'unmute Xyro'" else "Listening for \"${prefs.wakePhrase}\""

        try {
            val notification = buildNotification(initialText)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (t: Throwable) {
            XyroCrashGuard.record(this, "WAKE_FG", t)
            stopSelf()
            return START_NOT_STICKY
        }

        prefs.handsFreeEnabled = true
        isRunning = true
        errorStreak = 0
        setState(initialState, initialText)
        scheduleRestart(350L)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isDestroyed = true
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        destroyRecognizerSafe()
        bubble.hide()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Throwable) {
        }
        tts = null
        setState(HandsFreeState.STOPPED, "Hands-free off")
        super.onDestroy()
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(this) { status ->
                if (isDestroyed) return@TextToSpeech
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    runCatching {
                        tts?.setAudioAttributes(
                            android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        tts?.language = Locale("en", "IN")
                        tts?.setSpeechRate(prefs.speechRate)
                        tts?.setPitch(1.02f)
                        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {}
                            override fun onDone(utteranceId: String?) {
                                mainHandler.post { onTtsFinished(utteranceId) }
                            }
                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                mainHandler.post { onTtsFinished(utteranceId) }
                            }
                            override fun onError(utteranceId: String?, errorCode: Int) {
                                mainHandler.post { onTtsFinished(utteranceId) }
                            }
                        })
                    }.onFailure { XyroCrashGuard.record(this, "WAKE_TTS_INIT", it) }
                }
            }
        } catch (t: Throwable) {
            XyroCrashGuard.record(this, "WAKE_TTS_CREATE", t)
        }
    }

    private fun onTtsFinished(utteranceId: String?) {
        mainHandler.removeCallbacks(ttsWatchdogRunnable)
        if (activeUtteranceId != null && utteranceId != null && utteranceId != activeUtteranceId) return
        activeUtteranceId = null
        if (isDestroyed || state == HandsFreeState.PAUSED || state == HandsFreeState.STOPPED) return
        if (!prefs.assistantEnabled) return
        when {
            prefs.assistantMuted -> setState(HandsFreeState.MUTED, "Muted — say 'unmute Xyro'")
            utteranceId?.startsWith("wake_") == true || isAppInForeground -> {
                // Continuous hands-free loop while Xyro is open — no tapping needed!
                enterActiveCommandWindow()
            }
            else -> setState(HandsFreeState.SLEEPING_WAKE, "Listening for \"${prefs.wakePhrase}\"")
        }
        scheduleRestart(320L)
    }

    private fun stopSpeakingAndListen() {
        try {
            tts?.stop()
        } catch (_: Throwable) {
        }
        if (prefs.assistantMuted) {
            setState(HandsFreeState.MUTED, "Muted — say 'unmute Xyro'")
            return
        }
        mainHandler.removeCallbacks(restartRunnable)
        enterActiveCommandWindow()
        scheduleRestart(180L)
    }

    private fun applyMuteState(muted: Boolean, speakConfirmation: Boolean) {
        prefs.assistantMuted = muted
        mainHandler.removeCallbacks(sleepTimeoutRunnable)
        val isHindi = prefs.recognitionLocale.startsWith("hi")
        if (muted) {
            if (speakConfirmation && prefs.speakReplies && ttsReady) {
                speakInternal(
                    if (isHindi) "Thik hai, mute ho gaya." else "Muted.",
                    if (isHindi) LanguageMode.HINGLISH else LanguageMode.ENGLISH,
                    "mute_${System.currentTimeMillis()}"
                )
            } else {
                setState(HandsFreeState.MUTED, "Muted — say 'unmute Xyro'")
                scheduleRestart(320L)
            }
        } else {
            if (speakConfirmation && prefs.speakReplies && ttsReady) {
                speakInternal(
                    if (isHindi) "Wapas sun raha hoon, boliye!" else "I'm listening again!",
                    if (isHindi) LanguageMode.HINGLISH else LanguageMode.ENGLISH,
                    "unmute_${System.currentTimeMillis()}"
                )
            } else {
                setState(HandsFreeState.SLEEPING_WAKE, "Listening for \"${prefs.wakePhrase}\"")
                scheduleRestart(300L)
            }
        }
    }

    private fun startRecognizerCycle() {
        if (isDestroyed ||
            state == HandsFreeState.PAUSED ||
            state == HandsFreeState.SPEAKING ||
            state == HandsFreeState.STOPPED
        ) {
            return
        }

        val available = try {
            SpeechRecognizer.isRecognitionAvailable(this)
        } catch (t: Throwable) {
            XyroCrashGuard.record(this, "WAKE_SR_AVAIL", t)
            false
        }
        if (!available) {
            setState(HandsFreeState.PAUSED, "Speech recognition unavailable")
            return
        }

        destroyRecognizerSafe()
        wakeHandledThisCycle = false
        noiseGate.updateLevel(NoiseFilterLevel.fromName(prefs.noiseFilterLevel))
        noiseGate.resetCycle()

        try {
            val sr = SpeechRecognizer.createSpeechRecognizer(this)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    errorStreak = 0
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {
                    val isSpeech = noiseGate.onRms(rmsdB)
                    if (isSpeech && (state == HandsFreeState.AWAKE_COMMAND || isAppInForeground)) {
                        listener?.onRms(rmsdB)
                    }
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    // CRITICAL: Never call destroy() synchronously inside callback!
                    mainHandler.post {
                        destroyRecognizerSafe()
                        if (isDestroyed || state == HandsFreeState.PAUSED || state == HandsFreeState.SPEAKING || state == HandsFreeState.STOPPED) {
                            return@post
                        }
                        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                            setState(HandsFreeState.PAUSED, "Mic permission required")
                            return@post
                        }
                        errorStreak = (errorStreak + 1).coerceAtMost(5)
                        val delay = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                                errorStreak = 0
                                320L
                            }
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                            SpeechRecognizer.ERROR_CLIENT -> 600L + (errorStreak * 350L)
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> 2000L
                            else -> 900L
                        }
                        if (state == HandsFreeState.AWAKE_COMMAND && !isAppInForeground && System.currentTimeMillis() > activeWindowDeadlineMs) {
                            setState(
                                if (prefs.assistantMuted) HandsFreeState.MUTED else HandsFreeState.SLEEPING_WAKE,
                                if (prefs.assistantMuted) "Muted — say 'unmute Xyro'" else "Listening for \"${prefs.wakePhrase}\""
                            )
                        }
                        scheduleRestart(delay)
                    }
                }

                override fun onResults(results: Bundle?) {
                    mainHandler.removeCallbacks(stallWatchdogRunnable)
                    val matches = runCatching {
                        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    }.getOrDefault(emptyList())
                    val scores = runCatching {
                        results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                    }.getOrNull()
                    if (matches.isNotEmpty()) {
                        prefs.lastHeardDebug = matches.take(3).joinToString(" | ")
                    }
                    // CRITICAL: Always post teardown & handling to Main Looper!
                    mainHandler.post {
                        destroyRecognizerSafe()
                        if (!wakeHandledThisCycle) {
                            handleTranscripts(matches, scores?.firstOrNull())
                        } else {
                            scheduleRestart(280L)
                        }
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partialList = runCatching {
                        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    }.getOrDefault(emptyList())
                    if (partialList.isEmpty()) return
                    val first = partialList.first().trim()
                    if (first.isEmpty()) return
                    prefs.lastHeardDebug = "[partial] $first"

                    mainHandler.post {
                        if (state == HandsFreeState.AWAKE_COMMAND) {
                            if (noiseGate.hasSpeechEnergy()) {
                                listener?.onPartial(first)
                            }
                            return@post
                        }
                        if (state == HandsFreeState.SLEEPING_WAKE && !wakeHandledThisCycle) {
                            if (WakeWordMatcher.isMuteCommand(first)) {
                                wakeHandledThisCycle = true
                                destroyRecognizerSafe()
                                applyMuteState(true, speakConfirmation = true)
                                return@post
                            }
                            val w = WakeWordMatcher.match(first, prefs.wakePhrase, prefs.strictWakeWord)
                            if (w.detected && w.remainderCommand.isBlank()) {
                                wakeHandledThisCycle = true
                                destroyRecognizerSafe()
                                playWakeChime()
                                val isHindi = prefs.recognitionLocale.startsWith("hi")
                                speakInternal(
                                    if (isHindi) "Haan boliye" else "Yes, listening",
                                    if (isHindi) LanguageMode.HINGLISH else LanguageMode.ENGLISH,
                                    "wake_${System.currentTimeMillis()}"
                                )
                            }
                        } else if (state == HandsFreeState.MUTED && !wakeHandledThisCycle) {
                            if (WakeWordMatcher.isUnmuteCommand(first)) {
                                wakeHandledThisCycle = true
                                destroyRecognizerSafe()
                                playWakeChime()
                                applyMuteState(false, speakConfirmation = true)
                            }
                        }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            recognizer = sr

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.recognitionLocale)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 6)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
                if (prefs.preferOfflineSpeech) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
            }
            mainHandler.removeCallbacks(stallWatchdogRunnable)
            mainHandler.postDelayed(stallWatchdogRunnable, 18000L)
            sr.startListening(intent)
        } catch (t: Throwable) {
            XyroCrashGuard.record(this, "WAKE_SR_START", t)
            destroyRecognizerSafe()
            scheduleRestart(1500L)
        }
    }

    private fun handleTranscripts(matches: List<String>, topConfidence: Float?) {
        if (matches.isEmpty()) {
            scheduleRestart(320L)
            return
        }

        // 1. MUTED MODE: Ignore EVERY command EXCEPT unmute!
        if (prefs.assistantMuted || state == HandsFreeState.MUTED) {
            for (c in matches) {
                if (WakeWordMatcher.isUnmuteCommand(c)) {
                    playWakeChime()
                    applyMuteState(false, speakConfirmation = true)
                    return
                }
            }
            scheduleRestart(350L)
            return
        }

        // 2. Check for global Mute command anytime
        for (c in matches) {
            if (WakeWordMatcher.isMuteCommand(c)) {
                playWakeChime()
                applyMuteState(true, speakConfirmation = true)
                return
            }
        }

        // 3. Direct in-app listening OR post wake-word active window!
        //    Apply NoiseGate so wind/fan noise & tiny background hum are silently ignored.
        val directActive = isAppInForeground || (state == HandsFreeState.AWAKE_COMMAND && System.currentTimeMillis() <= activeWindowDeadlineMs)
        if (directActive) {
            val best = matches.first().trim()
            if (!noiseGate.acceptTranscript(best, topConfidence)) {
                scheduleRestart(260L)
                return
            }
            mainHandler.removeCallbacks(sleepTimeoutRunnable)
            val wakeCheck = WakeWordMatcher.match(best, prefs.wakePhrase, prefs.strictWakeWord)
            val command = if (wakeCheck.detected && wakeCheck.remainderCommand.isNotBlank()) {
                wakeCheck.remainderCommand
            } else if (wakeCheck.detected && wakeCheck.remainderCommand.isBlank()) {
                val isHindi = prefs.recognitionLocale.startsWith("hi")
                speakInternal(
                    if (isHindi) "Haan boliye" else "Yes, listening",
                    if (isHindi) LanguageMode.HINGLISH else LanguageMode.ENGLISH,
                    "wake_${System.currentTimeMillis()}"
                )
                return
            } else {
                best
            }
            executeAndSpeak(command)
            return
        }

        // 4. Background mode: require wake word ("Hey Xyro") so ambient chatter doesn't fire commands
        for (candidate in matches) {
            val match = WakeWordMatcher.match(candidate, prefs.wakePhrase, prefs.strictWakeWord)
            if (match.detected) {
                playWakeChime()
                if (match.remainderCommand.isNotBlank()) {
                    executeAndSpeak(match.remainderCommand)
                } else {
                    val isHindi = prefs.recognitionLocale.startsWith("hi")
                    speakInternal(
                        if (isHindi) "Haan boliye" else "Yes, listening",
                        if (isHindi) LanguageMode.HINGLISH else LanguageMode.ENGLISH,
                        "wake_${System.currentTimeMillis()}"
                    )
                }
                return
            }
        }

        scheduleRestart(320L)
    }

    private fun enterActiveCommandWindow() {
        activeWindowDeadlineMs = System.currentTimeMillis() + ACTIVE_WINDOW_MS
        setState(HandsFreeState.AWAKE_COMMAND, "Sun raha hai — boliye...")
        mainHandler.removeCallbacks(sleepTimeoutRunnable)
        mainHandler.postDelayed(sleepTimeoutRunnable, ACTIVE_WINDOW_MS)
    }

    private fun executeAndSpeak(commandText: String) {
        val (parsed, result) = executor.execute(commandText)
        if (parsed.intent is XyroIntent.MuteAssistant) {
            listener?.onCommandExecuted(parsed, result)
            applyMuteState(true, speakConfirmation = true)
            return
        }
        if (parsed.intent is XyroIntent.UnmuteAssistant) {
            listener?.onCommandExecuted(parsed, result)
            applyMuteState(false, speakConfirmation = true)
            return
        }

        listener?.onCommandExecuted(parsed, result)

        // If a command opens a specific in-app window (e.g. Planner/Controls) or confirms a call, open MainActivity
        if ((result.requiresConfirmation && result.confirmPayload is ConfirmPayload.Call) || result.openTabHint != null) {
            val uiIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                result.openTabHint?.let { putExtra(EXTRA_OPEN_TAB, it) }
                if (result.confirmPayload is ConfirmPayload.Call) {
                    putExtra(EXTRA_CONFIRM_CALL_NAME, result.confirmPayload.displayName)
                    putExtra(EXTRA_CONFIRM_CALL_NUMBER, result.confirmPayload.phoneNumber)
                }
            }
            runCatching { startActivity(uiIntent) }
        }

        if (prefs.speakReplies && ttsReady) {
            speakInternal(result.spokenText, parsed.detectedLanguage, "reply_${System.currentTimeMillis()}")
        } else {
            setState(HandsFreeState.SLEEPING_WAKE, "Listening for \"${prefs.wakePhrase}\"")
            scheduleRestart(350L)
        }
    }

    private fun speakInternal(text: String, language: LanguageMode, utteranceId: String) {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.removeCallbacks(stallWatchdogRunnable)
        mainHandler.removeCallbacks(ttsWatchdogRunnable)
        destroyRecognizerSafe()
        activeUtteranceId = utteranceId
        setState(HandsFreeState.SPEAKING, text)
        if (!ttsReady || text.isBlank()) {
            onTtsFinished(utteranceId)
            return
        }
        val locale = when (language) {
            LanguageMode.HINDI, LanguageMode.HINGLISH -> Locale("hi", "IN")
            LanguageMode.ENGLISH -> Locale("en", "IN")
        }
        // Watchdog fallback in case OEM TTS engine drops onDone callback
        val timeoutMs = (2400L + text.length * 95L).coerceAtMost(12000L)
        mainHandler.postDelayed(ttsWatchdogRunnable, timeoutMs)
        try {
            tts?.setSpeechRate(prefs.speechRate)
            tts?.setPitch(1.02f)
            val desiredVoiceName = if (language == LanguageMode.ENGLISH) prefs.preferredTtsVoiceEn else prefs.preferredTtsVoiceHi
            val bestVoice = if (desiredVoiceName.isNotBlank()) {
                tts?.voices?.firstOrNull { it.name == desiredVoiceName }
            } else {
                tts?.voices.orEmpty()
                    .filter { v ->
                        val tag = v.locale?.toLanguageTag()?.lowercase(Locale.ROOT).orEmpty()
                        if (language == LanguageMode.ENGLISH) tag.startsWith("en-in") || tag.startsWith("en")
                        else tag.startsWith("hi")
                    }
                    .sortedWith(compareBy<android.speech.tts.Voice> { it.isNetworkConnectionRequired }.thenByDescending { it.quality })
                    .firstOrNull()
            }
            if (bestVoice != null) {
                tts?.voice = bestVoice
            } else {
                val avail = tts?.isLanguageAvailable(locale) ?: TextToSpeech.LANG_NOT_SUPPORTED
                tts?.language = if (avail >= TextToSpeech.LANG_AVAILABLE) locale else Locale("en", "IN")
            }
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        } catch (t: Throwable) {
            XyroCrashGuard.record(this, "WAKE_TTS_SPEAK", t)
            onTtsFinished(utteranceId)
        }
    }

    private fun playWakeChime() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 130)
            mainHandler.postDelayed({ runCatching { tone.release() } }, 260L)
        } catch (_: Throwable) {
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(50L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                v.vibrate(VibrationEffect.createOneShot(50L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Throwable) {
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (!isDestroyed && state != HandsFreeState.PAUSED && state != HandsFreeState.STOPPED && state != HandsFreeState.SPEAKING) {
            mainHandler.postDelayed(restartRunnable, delayMs)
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

    private fun setState(newState: HandsFreeState, statusText: String) {
        state = newState
        currentState = newState
        listener?.onStateChanged(newState, statusText)
        bubble.showOrUpdate(newState)
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(statusText))
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openPi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val mutePi = PendingIntent.getService(
            this, 1,
            Intent(this, XyroWakeWordService::class.java).apply {
                action = ACTION_SET_MUTE
                putExtra(EXTRA_MUTED, !prefs.assistantMuted)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this, 2,
            Intent(this, XyroWakeWordService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val muteLabel = if (prefs.assistantMuted) "Unmute" else "Mute"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_xyro_spark)
            .setContentTitle("Xyro — ${if (prefs.assistantMuted) "Muted" else "Hands-Free Active"}")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(0, muteLabel, mutePi)
            .addAction(0, "Stop", stopPi)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Xyro Hands-Free Wake Word",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows live status while Xyro listens for your wake word"
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    interface WakeEventListener {
        fun onStateChanged(state: HandsFreeState, statusText: String)
        fun onPartial(text: String)
        fun onRms(rmsDb: Float)
        fun onCommandExecuted(parsed: ParsedCommand, result: ExecutionResult)
    }

    companion object {
        const val CHANNEL_ID = "xyro_hands_free"
        const val NOTIF_ID = 7001
        const val ACTIVE_WINDOW_MS = 9000L

        const val ACTION_START = "com.xyro.assistant.action.START_WAKE"
        const val ACTION_STOP = "com.xyro.assistant.action.STOP_WAKE"
        const val ACTION_SET_MUTE = "com.xyro.assistant.action.SET_MUTE_WAKE"
        const val ACTION_INTERRUPT_SPEECH = "com.xyro.assistant.action.INTERRUPT_SPEECH"
        const val ACTION_TOGGLE_PAUSE = "com.xyro.assistant.action.TOGGLE_PAUSE_WAKE"
        const val ACTION_MANUAL_PAUSE = "com.xyro.assistant.action.MANUAL_PAUSE"
        const val ACTION_MANUAL_RESUME = "com.xyro.assistant.action.MANUAL_RESUME"

        const val EXTRA_MUTED = "extra_muted"
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        const val EXTRA_CONFIRM_CALL_NAME = "confirm_call_name"
        const val EXTRA_CONFIRM_CALL_NUMBER = "confirm_call_number"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isAppInForeground: Boolean = false

        @Volatile
        var currentState: HandsFreeState = HandsFreeState.STOPPED
            private set

        @Volatile
        var listener: WakeEventListener? = null

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context, XyroWakeWordService::class.java).apply { action = ACTION_START }
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { XyroCrashGuard.record(context, "WAKE_START_CALL", it) }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, XyroWakeWordService::class.java).apply { action = ACTION_STOP }
                context.startService(intent)
            }
        }

        fun setMuted(context: Context, muted: Boolean) {
            if (!isRunning) return
            runCatching {
                val intent = Intent(context, XyroWakeWordService::class.java).apply {
                    action = ACTION_SET_MUTE
                    putExtra(EXTRA_MUTED, muted)
                }
                context.startService(intent)
            }
        }

        fun interruptSpeech(context: Context) {
            if (!isRunning) return
            runCatching {
                val intent = Intent(context, XyroWakeWordService::class.java).apply { action = ACTION_INTERRUPT_SPEECH }
                context.startService(intent)
            }
        }

        fun pauseTemporarily(context: Context) {
            if (!isRunning) return
            runCatching {
                val intent = Intent(context, XyroWakeWordService::class.java).apply { action = ACTION_MANUAL_PAUSE }
                context.startService(intent)
            }
        }

        fun resumeAfterManual(context: Context) {
            if (!isRunning) return
            runCatching {
                val intent = Intent(context, XyroWakeWordService::class.java).apply { action = ACTION_MANUAL_RESUME }
                context.startService(intent)
            }
        }
    }
}
