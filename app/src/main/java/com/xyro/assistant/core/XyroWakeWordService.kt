package com.xyro.assistant.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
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
import com.xyro.assistant.nlu.WakeWordMatcher
import com.xyro.assistant.ui.MainActivity
import java.util.Locale

enum class HandsFreeState {
    STOPPED,
    SLEEPING_WAKE,
    AWAKE_COMMAND,
    SPEAKING,
    PAUSED
}

/**
 * Foreground service enabling continuous hands-free voice control with wake-word detection.
 *
 * Uses Android's built-in SpeechRecognizer in a resilient restart loop (no API key needed):
 * - Single-utterance: "Hey Xyro light chalu kar do" executes immediately.
 * - Two-step: "Hey Xyro" chimes, replies "Haan boliye", and opens an 8s active command window.
 * Automatically mutes listening while TTS speaks to prevent self-triggering loops.
 */
class XyroWakeWordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: XyroPrefs
    private lateinit var db: XyroDatabaseHelper
    private lateinit var device: DeviceController
    private lateinit var executor: XyroCommandExecutor

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var state: HandsFreeState = HandsFreeState.STOPPED
    private var isDestroyed = false
    private var activeWindowDeadlineMs = 0L

    private val restartRunnable = Runnable { startRecognizerCycle() }
    private val sleepTimeoutRunnable = Runnable {
        if (state == HandsFreeState.AWAKE_COMMAND) {
            setState(HandsFreeState.SLEEPING_WAKE, "Listening for \"${prefs.wakePhrase}\"")
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = XyroPrefs(this)
        db = XyroDatabaseHelper(this)
        device = DeviceController(this)
        executor = XyroCommandExecutor(device, db)
        initTts()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                prefs.handsFreeEnabled = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                if (state == HandsFreeState.PAUSED) {
                    setState(HandsFreeState.SLEEPING_WAKE, "Listening for \"${prefs.wakePhrase}\"")
                    scheduleRestart(150L)
                } else {
                    mainHandler.removeCallbacks(restartRunnable)
                    mainHandler.removeCallbacks(sleepTimeoutRunnable)
                    destroyRecognizer()
                    setState(HandsFreeState.PAUSED, "Hands-free paused")
                }
                return START_STICKY
            }
            ACTION_MANUAL_PAUSE -> {
                mainHandler.removeCallbacks(restartRunnable)
                destroyRecognizer()
                if (state != HandsFreeState.STOPPED) {
                    setState(HandsFreeState.PAUSED, "Paused while mic button is active")
                }
                return START_STICKY
            }
            ACTION_MANUAL_RESUME -> {
                if (prefs.handsFreeEnabled && !isDestroyed) {
                    setState(HandsFreeState.SLEEPING_WAKE, "Listening for \"${prefs.wakePhrase}\"")
                    scheduleRestart(300L)
                }
                return START_STICKY
            }
        }

        prefs.handsFreeEnabled = true
        val notification = buildNotification("Listening for \"${prefs.wakePhrase}\"")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        isRunning = true
        setState(HandsFreeState.SLEEPING_WAKE, "Listening for \"${prefs.wakePhrase}\"")
        scheduleRestart(250L)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isDestroyed = true
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        destroyRecognizer()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        setState(HandsFreeState.STOPPED, "Hands-free off")
        super.onDestroy()
    }

    private fun initTts() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                tts?.language = Locale("en", "IN")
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
            }
        }
    }

    private fun onTtsFinished(utteranceId: String?) {
        if (isDestroyed || state == HandsFreeState.PAUSED || state == HandsFreeState.STOPPED) return
        if (utteranceId?.startsWith("wake_") == true) {
            enterActiveCommandWindow()
        } else {
            setState(HandsFreeState.SLEEPING_WAKE, "Listening for \"${prefs.wakePhrase}\"")
        }
        scheduleRestart(220L)
    }

    private fun startRecognizerCycle() {
        if (isDestroyed || state == HandsFreeState.PAUSED || state == HandsFreeState.SPEAKING || state == HandsFreeState.STOPPED) {
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setState(HandsFreeState.PAUSED, "Speech recognition unavailable")
            return
        }

        destroyRecognizer()

        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {
                        listener?.onRms(rmsdB)
                    }
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        destroyRecognizer()
                        if (isDestroyed || state == HandsFreeState.PAUSED || state == HandsFreeState.SPEAKING) return
                        val delay = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 260L
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                            SpeechRecognizer.ERROR_CLIENT -> 900L
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> 2200L
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                                setState(HandsFreeState.PAUSED, "Mic permission required")
                                return
                            }
                            else -> 800L
                        }
                        if (state == HandsFreeState.AWAKE_COMMAND && System.currentTimeMillis() > activeWindowDeadlineMs) {
                            setState(HandsFreeState.SLEEPING_WAKE, "Listening for \"${prefs.wakePhrase}\"")
                        }
                        scheduleRestart(delay)
                    }

                    override fun onResults(results: Bundle?) {
                        destroyRecognizer()
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                        handleTranscripts(matches)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotEmpty() && state == HandsFreeState.AWAKE_COMMAND) {
                            listener?.onPartial(partial)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.recognitionLocale)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, prefs.recognitionLocale)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 4)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
            recognizer?.startListening(intent)
        } catch (_: Exception) {
            destroyRecognizer()
            scheduleRestart(1200L)
        }
    }

    private fun handleTranscripts(matches: List<String>) {
        if (matches.isEmpty()) {
            scheduleRestart(260L)
            return
        }

        // If already awake (post wake-word window), execute best transcript directly
        if (state == HandsFreeState.AWAKE_COMMAND && System.currentTimeMillis() <= activeWindowDeadlineMs) {
            mainHandler.removeCallbacks(sleepTimeoutRunnable)
            val best = matches.first().trim()
            val wakeCheck = WakeWordMatcher.match(best, prefs.wakePhrase, prefs.strictWakeWord)
            val command = if (wakeCheck.detected && wakeCheck.remainderCommand.isNotBlank()) {
                wakeCheck.remainderCommand
            } else {
                best
            }
            executeAndSpeak(command)
            return
        }

        // Otherwise, scan all N-best hypotheses for wake word (improves Hinglish recall!)
        for (candidate in matches) {
            val match = WakeWordMatcher.match(candidate, prefs.wakePhrase, prefs.strictWakeWord)
            if (match.detected) {
                playWakeChime()
                if (match.remainderCommand.isNotBlank()) {
                    // One-shot: "Hey Xyro light chalu kar do"
                    executeAndSpeak(match.remainderCommand)
                } else {
                    // Two-step: "Hey Xyro" -> prompt -> wait for command
                    val isHindi = prefs.recognitionLocale.startsWith("hi")
                    val ack = if (isHindi) "Haan boliye" else "Yes, listening"
                    speakInternal(ack, if (isHindi) LanguageMode.HINGLISH else LanguageMode.ENGLISH, "wake_${System.currentTimeMillis()}")
                }
                return
            }
        }

        scheduleRestart(260L)
    }

    private fun enterActiveCommandWindow() {
        activeWindowDeadlineMs = System.currentTimeMillis() + ACTIVE_WINDOW_MS
        setState(HandsFreeState.AWAKE_COMMAND, "Awake — speak your command...")
        mainHandler.removeCallbacks(sleepTimeoutRunnable)
        mainHandler.postDelayed(sleepTimeoutRunnable, ACTIVE_WINDOW_MS)
    }

    private fun executeAndSpeak(commandText: String) {
        val (parsed, result) = executor.execute(commandText)
        listener?.onCommandExecuted(parsed, result)

        // If a phone call requires safety confirmation, launch MainActivity so user can confirm
        if (result.requiresConfirmation && result.confirmPayload is ConfirmPayload.Call) {
            val uiIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_CONFIRM_CALL_NAME, result.confirmPayload.displayName)
                putExtra(EXTRA_CONFIRM_CALL_NUMBER, result.confirmPayload.phoneNumber)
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
        destroyRecognizer()
        setState(HandsFreeState.SPEAKING, text)
        if (!ttsReady || text.isBlank()) {
            onTtsFinished(utteranceId)
            return
        }
        val locale = when (language) {
            LanguageMode.HINDI, LanguageMode.HINGLISH -> Locale("hi", "IN")
            LanguageMode.ENGLISH -> Locale("en", "IN")
        }
        try {
            val avail = tts?.isLanguageAvailable(locale) ?: TextToSpeech.LANG_NOT_SUPPORTED
            tts?.language = if (avail >= TextToSpeech.LANG_AVAILABLE) locale else Locale("en", "IN")
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        } catch (_: Exception) {
            onTtsFinished(utteranceId)
        }
    }

    private fun playWakeChime() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 130)
            tone.release()
        } catch (_: Exception) {
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(55L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                v.vibrate(VibrationEffect.createOneShot(55L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Exception) {
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (!isDestroyed && state != HandsFreeState.PAUSED && state != HandsFreeState.STOPPED) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun destroyRecognizer() {
        try {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    private fun setState(newState: HandsFreeState, statusText: String) {
        state = newState
        currentState = newState
        listener?.onStateChanged(newState, statusText)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(statusText))
    }

    private fun buildNotification(statusText: String): Notification {
        val openPi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pausePi = PendingIntent.getService(
            this, 1,
            Intent(this, XyroWakeWordService::class.java).apply { action = ACTION_TOGGLE_PAUSE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this, 2,
            Intent(this, XyroWakeWordService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pauseLabel = if (state == HandsFreeState.PAUSED) "Resume" else "Pause"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_xyro_spark)
            .setContentTitle("Xyro Hands-Free Mode")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(0, pauseLabel, pausePi)
            .addAction(0, "Stop", stopPi)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Xyro Hands-Free Wake Word",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent status while Xyro listens for your wake word hands-free"
            }
            nm.createNotificationChannel(ch)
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
        const val ACTIVE_WINDOW_MS = 8000L

        const val ACTION_START = "com.xyro.assistant.action.START_WAKE"
        const val ACTION_STOP = "com.xyro.assistant.action.STOP_WAKE"
        const val ACTION_TOGGLE_PAUSE = "com.xyro.assistant.action.TOGGLE_PAUSE_WAKE"
        const val ACTION_MANUAL_PAUSE = "com.xyro.assistant.action.MANUAL_PAUSE"
        const val ACTION_MANUAL_RESUME = "com.xyro.assistant.action.MANUAL_RESUME"

        const val EXTRA_CONFIRM_CALL_NAME = "confirm_call_name"
        const val EXTRA_CONFIRM_CALL_NUMBER = "confirm_call_number"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var currentState: HandsFreeState = HandsFreeState.STOPPED
            private set

        @Volatile
        var listener: WakeEventListener? = null

        fun start(context: Context) {
            val intent = Intent(context, XyroWakeWordService::class.java).apply { action = ACTION_START }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, XyroWakeWordService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(intent) }
        }

        fun pauseTemporarily(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, XyroWakeWordService::class.java).apply { action = ACTION_MANUAL_PAUSE }
            runCatching { context.startService(intent) }
        }

        fun resumeAfterManual(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, XyroWakeWordService::class.java).apply { action = ACTION_MANUAL_RESUME }
            runCatching { context.startService(intent) }
        }
    }
}
