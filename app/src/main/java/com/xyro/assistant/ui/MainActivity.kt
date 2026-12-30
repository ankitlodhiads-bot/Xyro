package com.xyro.assistant.ui

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.xyro.assistant.R
import com.xyro.assistant.accessibility.XyroAccessibilityService
import com.xyro.assistant.core.DeviceController
import com.xyro.assistant.core.HandsFreeState
import com.xyro.assistant.core.SttPackState
import com.xyro.assistant.core.VoicePackManager
import com.xyro.assistant.core.VoicePackStatus
import com.xyro.assistant.core.XyroCommandExecutor
import com.xyro.assistant.core.XyroCrashGuard
import com.xyro.assistant.core.XyroPrefs
import com.xyro.assistant.core.XyroVoiceManager
import com.xyro.assistant.core.XyroWakeWordService
import com.xyro.assistant.data.XyroDatabaseHelper
import com.xyro.assistant.databinding.ActivityMainBinding
import com.xyro.assistant.model.ConfirmPayload
import com.xyro.assistant.model.ExecutionResult
import com.xyro.assistant.model.LanguageMode
import com.xyro.assistant.model.ParsedCommand
import com.xyro.assistant.model.SettingTarget
import com.xyro.assistant.model.XyroIntent
import com.xyro.assistant.nlu.WakeWordMatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class XyroAvatarOption(
    val id: String,
    val label: String,
    val drawableRes: Int
)

private enum class GlowState {
    OFF,
    IDLE,
    LISTENING,
    SPEAKING,
    MUTED
}

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: XyroPrefs
    private lateinit var db: XyroDatabaseHelper
    private lateinit var device: DeviceController
    private lateinit var executor: XyroCommandExecutor
    private lateinit var voice: XyroVoiceManager
    private lateinit var voicePacks: VoicePackManager

    private var packStatuses: List<VoicePackStatus> = emptyList()
    private var packStatusNote: String = "Tap 'Check Voice Packs' to inspect offline status."

    private val mainHandler = Handler(Looper.getMainLooper())
    private var glowAnimator: ObjectAnimator? = null
    private var modelBounceAnimator: ObjectAnimator? = null
    private var isVoiceListening = false
    private var isAssistantSpeaking = false
    private val timeFmt = SimpleDateFormat("hh:mm a", Locale.ROOT)

    private val resumeWakeRunnable = Runnable {
        if (prefs.assistantEnabled && !isVoiceListening) {
            XyroWakeWordService.resumeAfterManual(this)
        }
    }

    // Exactly the 5 user-uploaded avatar models
    private val avatars = listOf(
        XyroAvatarOption("aria", "Aria", R.drawable.model_aria),
        XyroAvatarOption("maya", "Maya", R.drawable.model_maya),
        XyroAvatarOption("hana", "Hana", R.drawable.model_hana),
        XyroAvatarOption("cyber", "Cyber", R.drawable.model_cyber),
        XyroAvatarOption("nova", "Nova", R.drawable.model_nova)
    )

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        renderPermissions()
    }

    // Rock-solid system speech dialog fallback if inline SpeechRecognizer errors out on OEM ROMs
    private val fallbackSpeechLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotEmpty()) {
                prefs.lastHeardDebug = "[popup] $spoken"
                handleCommand(spoken)
            }
        }
        scheduleWakeResume(900L)
        refreshVisualState()
    }

    private val wakeListener = object : XyroWakeWordService.WakeEventListener {
        override fun onStateChanged(state: HandsFreeState, statusText: String) {
            mainHandler.post { updateHandsFreeUi(state, statusText) }
        }

        override fun onPartial(text: String) {
            mainHandler.post { binding.tvVoiceStatus.text = text.take(28) }
        }

        override fun onRms(rmsDb: Float) {
            mainHandler.post {
                if (XyroWakeWordService.currentState == HandsFreeState.AWAKE_COMMAND) {
                    binding.voiceWaveRing.setVoiceRms(rmsDb)
                    val scale = (1.0f + (rmsDb.coerceIn(0f, 10f) / 26f)).coerceIn(1.0f, 1.28f)
                    binding.ambientGlow.scaleX = scale
                    binding.ambientGlow.scaleY = scale
                }
            }
        }

        override fun onCommandExecuted(parsed: ParsedCommand, result: ExecutionResult) {
            mainHandler.post {
                updateDrawerReply(parsed, result)
                routeTabIfNeeded(result.openTabHint)
                renderHistory()
                renderPlanner()
                renderControls()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = XyroPrefs(this)
        db = XyroDatabaseHelper(this)
        device = DeviceController(this)
        executor = XyroCommandExecutor(device, db, prefs)
        voicePacks = VoicePackManager(this)

        // Ensure valid avatar ID if upgrading from v1.1
        if (avatars.none { it.id == prefs.selectedAvatar }) {
            prefs.selectedAvatar = avatars.first().id
        }

        voice = XyroVoiceManager(
            context = this,
            onListeningChanged = { listening ->
                isVoiceListening = listening
                if (listening) {
                    mainHandler.removeCallbacks(resumeWakeRunnable)
                } else {
                    scheduleWakeResume(900L)
                }
                refreshVisualState()
            },
            onPartialResult = { partial ->
                binding.tvVoiceStatus.text = partial.take(28)
            },
            onFinalResult = { text ->
                binding.tvVoiceStatus.text = "Heard: ${text.take(24)}"
                handleCommand(text)
            },
            onError = { msg, shouldFallback ->
                binding.tvVoiceStatus.text = msg
                if (shouldFallback && prefs.assistantEnabled && !prefs.assistantMuted) {
                    launchSystemVoicePopup()
                } else {
                    scheduleWakeResume(900L)
                    refreshVisualState()
                }
            },
            onRmsChanged = { rms ->
                if (isVoiceListening) {
                    binding.voiceWaveRing.setVoiceRms(rms)
                    val scale = (1.0f + (rms.coerceIn(0f, 10f) / 26f)).coerceIn(1.0f, 1.28f)
                    binding.ambientGlow.scaleX = scale
                    binding.ambientGlow.scaleY = scale
                }
            },
            onSpeakStateChanged = { speaking ->
                isAssistantSpeaking = speaking
                refreshVisualState()
            }
        )
        voice.recognitionLocale = prefs.recognitionLocale

        setupTopAndDrawer()
        setupAvatars()
        setupMuteAndHandsFree()
        setupVoiceAndInput()
        setupQuickChips()
        setupPlannerButtons()
        renderAll()
        refreshVisualState()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        XyroWakeWordService.isAppInForeground = true
        XyroWakeWordService.listener = wakeListener
        if (prefs.assistantEnabled && !prefs.assistantMuted && hasPerm(Manifest.permission.RECORD_AUDIO) && !XyroWakeWordService.isRunning) {
            XyroWakeWordService.start(this)
        }
        updateHandsFreeUi(
            XyroWakeWordService.currentState,
            if (prefs.assistantMuted) "Muted" else "Listening directly"
        )
        refreshVisualState()
        renderPermissions()
        renderControls()
    }

    override fun onPause() {
        super.onPause()
        XyroWakeWordService.isAppInForeground = false
        if (XyroWakeWordService.listener === wakeListener) {
            XyroWakeWordService.listener = null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        glowAnimator?.cancel()
        modelBounceAnimator?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        voicePacks.releaseChecker()
        voice.release()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(XyroWakeWordService.EXTRA_OPEN_TAB)?.let { tab ->
            intent.removeExtra(XyroWakeWordService.EXTRA_OPEN_TAB)
            routeTabIfNeeded(tab)
        }
        val name = intent.getStringExtra(XyroWakeWordService.EXTRA_CONFIRM_CALL_NAME) ?: return
        val number = intent.getStringExtra(XyroWakeWordService.EXTRA_CONFIRM_CALL_NUMBER) ?: return
        intent.removeExtra(XyroWakeWordService.EXTRA_CONFIRM_CALL_NAME)
        intent.removeExtra(XyroWakeWordService.EXTRA_CONFIRM_CALL_NUMBER)
        showCallConfirmDialog(name, number)
    }

    private fun routeTabIfNeeded(hint: String?) {
        when (hint) {
            "PLANNER" -> {
                binding.commandsDrawer.visibility = View.GONE
                switchTab(1)
            }
            "CONTROLS" -> {
                binding.commandsDrawer.visibility = View.GONE
                switchTab(2)
            }
            "SETUP" -> {
                binding.commandsDrawer.visibility = View.GONE
                switchTab(3)
            }
        }
    }

    private fun setupTopAndDrawer() {
        binding.btnLangToggle.text = if (prefs.recognitionLocale == "hi-IN") "HI / EN" else "EN-IN"
        binding.btnLangToggle.setOnClickListener {
            val next = if (prefs.recognitionLocale == "hi-IN") "en-IN" else "hi-IN"
            prefs.recognitionLocale = next
            voice.recognitionLocale = next
            binding.btnLangToggle.text = if (next == "hi-IN") "HI / EN" else "EN-IN"
            Toast.makeText(
                this,
                if (next == "hi-IN") "Hindi + Hinglish + English" else "English (India)",
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.btnToggleDrawer.setOnClickListener {
            renderHistory()
            binding.commandsDrawer.visibility = View.VISIBLE
        }
        binding.btnCloseDrawer.setOnClickListener {
            binding.commandsDrawer.visibility = View.GONE
        }

        binding.navAssistant.setOnClickListener { switchTab(0) }
        binding.navPlanner.setOnClickListener { switchTab(1) }
        binding.navControls.setOnClickListener { switchTab(2) }
        binding.navSetup.setOnClickListener { switchTab(3) }
    }

    private fun setupAvatars() {
        val selected = avatars.firstOrNull { it.id == prefs.selectedAvatar } ?: avatars.first()
        binding.btnVoiceOrb.setImageResource(selected.drawableRes)

        binding.avatarPickerRow.removeAllViews()
        for (option in avatars) {
            val isSelected = option.id == selected.id
            val holder = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(2), dp(6), dp(2))
                setOnClickListener {
                    prefs.selectedAvatar = option.id
                    setupAvatars()
                }

                addView(CircularAvatarView(context).apply {
                    val size = if (isSelected) dp(52) else dp(44)
                    layoutParams = LinearLayout.LayoutParams(size, size)
                    alpha = if (isSelected) 1.0f else 0.62f
                    setImageResource(option.drawableRes)
                })
                addView(TextView(context).apply {
                    text = option.label
                    textSize = 10f
                    setTextColor(
                        ContextCompat.getColor(
                            context,
                            if (isSelected) R.color.xyro_cyan else R.color.xyro_text_muted
                        )
                    )
                    setPadding(0, dp(3), 0, 0)
                })
            }
            binding.avatarPickerRow.addView(holder)
        }
    }

    private fun scheduleWakeResume(delayMs: Long) {
        mainHandler.removeCallbacks(resumeWakeRunnable)
        mainHandler.postDelayed(resumeWakeRunnable, delayMs)
    }

    private fun setupMuteAndHandsFree() {
        binding.btnPowerToggle.setOnClickListener {
            val nextEnabled = !prefs.assistantEnabled
            applyAssistantPower(nextEnabled)
        }

        binding.btnMuteToggle.setOnClickListener {
            if (!prefs.assistantEnabled) {
                applyAssistantPower(true)
                return@setOnClickListener
            }
            val nextMuted = !prefs.assistantMuted
            applyAssistantMute(nextMuted)
        }

        binding.btnHandsFreeToggle.setOnClickListener {
            if (!prefs.assistantEnabled) {
                applyAssistantPower(true)
                return@setOnClickListener
            }
            if (XyroWakeWordService.isRunning) {
                XyroWakeWordService.stop(this)
                updateHandsFreeUi(HandsFreeState.STOPPED, "Off")
            } else {
                if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {
                    val req = mutableListOf(Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        req.add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    permLauncher.launch(req.toTypedArray())
                    Toast.makeText(this, "Allow Microphone permission first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                XyroWakeWordService.start(this)
                val msg = if (prefs.continuousNoWake) {
                    "Xyro Direct Listening ON — no wake word needed!"
                } else {
                    "Hands-free ON • Say \"${prefs.wakePhrase}\" once"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun applyAssistantPower(enabled: Boolean) {
        prefs.assistantEnabled = enabled
        mainHandler.removeCallbacks(resumeWakeRunnable)
        if (!enabled) {
            voice.stopSpeaking()
            voice.stopListening()
            XyroWakeWordService.stop(this)
            isVoiceListening = false
            isAssistantSpeaking = false
        } else {
            prefs.assistantMuted = false
            if (hasPerm(Manifest.permission.RECORD_AUDIO)) {
                XyroWakeWordService.start(this)
            }
        }
        refreshVisualState()
    }

    private fun applyAssistantMute(muted: Boolean) {
        prefs.assistantMuted = muted
        if (muted) {
            voice.stopSpeaking()
            voice.stopListening()
        }
        XyroWakeWordService.setMuted(this, muted)
        refreshVisualState()
    }

    private fun updateHandsFreeUi(state: HandsFreeState, @Suppress("UNUSED_PARAMETER") statusText: String) {
        when (state) {
            HandsFreeState.SLEEPING_WAKE -> {
                binding.btnHandsFreeToggle.text = if (prefs.continuousNoWake) "Direct: ON" else "Wake: Once"
                binding.btnHandsFreeToggle.setTextColor(ContextCompat.getColor(this, R.color.xyro_emerald))
            }
            HandsFreeState.AWAKE_COMMAND -> {
                binding.btnHandsFreeToggle.text = "LIVE"
                binding.btnHandsFreeToggle.setTextColor(ContextCompat.getColor(this, R.color.xyro_cyan))
            }
            HandsFreeState.SPEAKING -> {
                binding.btnHandsFreeToggle.text = "Speaking"
                binding.btnHandsFreeToggle.setTextColor(ContextCompat.getColor(this, R.color.xyro_amber))
            }
            HandsFreeState.MUTED -> {
                binding.btnHandsFreeToggle.text = "Muted"
                binding.btnHandsFreeToggle.setTextColor(ContextCompat.getColor(this, R.color.xyro_rose))
            }
            HandsFreeState.PAUSED -> {
                binding.btnHandsFreeToggle.text = "Paused"
                binding.btnHandsFreeToggle.setTextColor(ContextCompat.getColor(this, R.color.xyro_amber))
            }
            HandsFreeState.STOPPED -> {
                binding.btnHandsFreeToggle.text = "Mic: OFF"
                binding.btnHandsFreeToggle.setTextColor(ContextCompat.getColor(this, R.color.xyro_cyan))
            }
        }
        refreshVisualState()
    }

    private fun refreshVisualState() {
        val enabled = prefs.assistantEnabled
        val muted = enabled && (prefs.assistantMuted || XyroWakeWordService.currentState == HandsFreeState.MUTED)
        val speaking = enabled && (isAssistantSpeaking || XyroWakeWordService.currentState == HandsFreeState.SPEAKING)
        val listening = enabled && (
            isVoiceListening ||
                XyroWakeWordService.currentState == HandsFreeState.AWAKE_COMMAND ||
                (XyroWakeWordService.isRunning && XyroWakeWordService.isAppInForeground && XyroWakeWordService.currentState == HandsFreeState.SLEEPING_WAKE)
            )

        val glowState = when {
            !enabled -> GlowState.OFF
            muted -> GlowState.MUTED
            speaking -> GlowState.SPEAKING
            listening -> GlowState.LISTENING
            else -> GlowState.IDLE
        }

        // Power ON/OFF button
        binding.btnPowerToggle.text = if (enabled) "⏻  ON" else "⏻  OFF"
        binding.btnPowerToggle.setTextColor(
            ContextCompat.getColor(this, if (enabled) R.color.xyro_emerald else R.color.xyro_rose)
        )

        // Mute button look
        binding.btnMuteToggle.text = if (muted) "🔇  Unmute" else "🔊  Mute"
        binding.btnMuteToggle.setTextColor(
            ContextCompat.getColor(this, if (muted) R.color.xyro_rose else R.color.xyro_text_primary)
        )
        binding.btnMuteToggle.alpha = if (enabled) 1.0f else 0.45f

        // Status pill, ambient glow (BLUE=listening, YELLOW=speaking), rim & animated wave ring
        val (statusLabel, dotHex, glowRes, rimRes, waveMode) = when (glowState) {
            GlowState.OFF -> Penta("OFF", "#64748B", R.drawable.glow_idle, R.drawable.rim_idle, WaveMode.OFF)
            GlowState.LISTENING -> Penta("Sun raha hai...", "#38BDF8", R.drawable.glow_listening, R.drawable.rim_listening, WaveMode.LISTENING_BLUE)
            GlowState.SPEAKING -> Penta("Bol raha hai...", "#FACC15", R.drawable.glow_speaking, R.drawable.rim_speaking, WaveMode.SPEAKING_YELLOW)
            GlowState.MUTED -> Penta("Muted", "#F43F5E", R.drawable.glow_muted, R.drawable.rim_muted, WaveMode.MUTED)
            GlowState.IDLE -> {
                val lbl = when {
                    XyroWakeWordService.isRunning && prefs.continuousNoWake -> "ON • Direct Listening"
                    XyroWakeWordService.isRunning -> "ON • Say Hey Xyro once"
                    else -> "Tap to speak"
                }
                Penta(lbl, "#60A5FA", R.drawable.glow_idle, R.drawable.rim_idle, WaveMode.IDLE)
            }
        }

        binding.tvVoiceStatus.text = statusLabel
        binding.statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(dotHex))
        }
        binding.ambientGlow.setBackgroundResource(glowRes)
        binding.modelRim.setBackgroundResource(rimRes)
        binding.voiceWaveRing.mode = waveMode
        binding.btnVoiceOrb.alpha = if (enabled) 1.0f else 0.42f

        glowAnimator?.cancel()
        modelBounceAnimator?.cancel()
        binding.btnVoiceOrb.scaleX = 1.0f
        binding.btnVoiceOrb.scaleY = 1.0f

        when (glowState) {
            GlowState.LISTENING -> {
                glowAnimator = ObjectAnimator.ofPropertyValuesHolder(
                    binding.ambientGlow,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f, 1.18f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.96f, 1.18f),
                    PropertyValuesHolder.ofFloat(View.ALPHA, 0.72f, 1.0f)
                ).apply {
                    duration = 620L
                    repeatCount = ObjectAnimator.INFINITE
                    repeatMode = ObjectAnimator.REVERSE
                    start()
                }
            }
            GlowState.SPEAKING -> {
                glowAnimator = ObjectAnimator.ofPropertyValuesHolder(
                    binding.ambientGlow,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 0.95f, 1.22f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.95f, 1.22f),
                    PropertyValuesHolder.ofFloat(View.ALPHA, 0.78f, 1.0f)
                ).apply {
                    duration = 520L
                    repeatCount = ObjectAnimator.INFINITE
                    repeatMode = ObjectAnimator.REVERSE
                    start()
                }
                modelBounceAnimator = ObjectAnimator.ofPropertyValuesHolder(
                    binding.btnVoiceOrb,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.045f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.045f)
                ).apply {
                    duration = 380L
                    repeatCount = ObjectAnimator.INFINITE
                    repeatMode = ObjectAnimator.REVERSE
                    start()
                }
            }
            GlowState.OFF -> {
                binding.ambientGlow.alpha = 0.0f
            }
            GlowState.MUTED -> {
                binding.ambientGlow.scaleX = 1.0f
                binding.ambientGlow.scaleY = 1.0f
                binding.ambientGlow.alpha = 0.55f
            }
            GlowState.IDLE -> {
                binding.ambientGlow.scaleX = 1.0f
                binding.ambientGlow.scaleY = 1.0f
                binding.ambientGlow.alpha = 0.70f
            }
        }
    }

    private fun switchTab(index: Int) {
        binding.tabAssistant.visibility = if (index == 0) View.VISIBLE else View.GONE
        binding.tabPlanner.visibility = if (index == 1) View.VISIBLE else View.GONE
        binding.tabControls.visibility = if (index == 2) View.VISIBLE else View.GONE
        binding.tabSetup.visibility = if (index == 3) View.VISIBLE else View.GONE

        val active = ContextCompat.getColor(this, R.color.xyro_cyan)
        val inactive = ContextCompat.getColor(this, R.color.xyro_text_muted)
        binding.navAssistant.setTextColor(if (index == 0) active else inactive)
        binding.navPlanner.setTextColor(if (index == 1) active else inactive)
        binding.navControls.setTextColor(if (index == 2) active else inactive)
        binding.navSetup.setTextColor(if (index == 3) active else inactive)

        if (index == 1) renderPlanner()
        if (index == 2) renderControls()
        if (index == 3) {
            renderPermissions()
            renderGuide()
        }
    }

    private fun setupVoiceAndInput() {
        binding.btnVoiceOrb.setOnClickListener {
            if (!prefs.assistantEnabled) {
                Toast.makeText(this, "Xyro is OFF — tap ⏻ ON first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            // Cancel any pending WakeWordService resume so it NEVER steals the mic!
            mainHandler.removeCallbacks(resumeWakeRunnable)

            // Barge-in: if Xyro is speaking, stop talking immediately and listen!
            if (isAssistantSpeaking || XyroWakeWordService.currentState == HandsFreeState.SPEAKING) {
                voice.stopSpeaking()
                XyroWakeWordService.interruptSpeech(this)
                isAssistantSpeaking = false
                refreshVisualState()
            }
            if (isVoiceListening) {
                voice.stopListening()
                return@setOnClickListener
            }
            if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {
                permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                Toast.makeText(this, "Allow Microphone permission to speak", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            XyroWakeWordService.pauseTemporarily(this)
            mainHandler.postDelayed({ voice.startListening() }, 80L)
        }

        binding.btnSendCommand.setOnClickListener { submitTypedCommand() }
        binding.etCommand.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitTypedCommand()
                true
            } else false
        }
    }

    private fun launchSystemVoicePopup() {
        mainHandler.removeCallbacks(resumeWakeRunnable)
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.recognitionLocale)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Xyro (Hindi / English / Hinglish)")
            }
            fallbackSpeechLauncher.launch(intent)
        } catch (t: Throwable) {
            XyroCrashGuard.record(this, "POPUP_MIC", t)
            Toast.makeText(this, "Voice service unavailable. Use ≡ drawer to type.", Toast.LENGTH_SHORT).show()
            scheduleWakeResume(600L)
        }
    }

    private fun submitTypedCommand() {
        val text = binding.etCommand.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        binding.etCommand.setText("")
        handleCommand(text)
    }

    private fun handleCommand(rawInput: String) {
        if (!prefs.assistantEnabled) return
        // Strip leading wake word if user tapped mic and said "Hey Xyro light chalu kar do"
        val wakeCheck = WakeWordMatcher.match(rawInput, prefs.wakePhrase, prefs.strictWakeWord)
        val input = if (wakeCheck.detected && wakeCheck.remainderCommand.isNotBlank()) {
            wakeCheck.remainderCommand
        } else if (wakeCheck.detected && wakeCheck.remainderCommand.isBlank() && !WakeWordMatcher.isMuteCommand(rawInput) && !WakeWordMatcher.isUnmuteCommand(rawInput)) {
            binding.tvVoiceStatus.text = "Haan boliye..."
            if (prefs.speakReplies) {
                voice.speak(
                    if (prefs.recognitionLocale.startsWith("hi")) "Haan boliye" else "Yes, listening",
                    if (prefs.recognitionLocale.startsWith("hi")) com.xyro.assistant.model.LanguageMode.HINGLISH else com.xyro.assistant.model.LanguageMode.ENGLISH
                )
            }
            return
        } else {
            rawInput
        }

        // Respect Mute mode: ignore every command except Unmute!
        if (prefs.assistantMuted && !WakeWordMatcher.isUnmuteCommand(input)) {
            binding.tvVoiceStatus.text = "Muted — say 'unmute Xyro'"
            return
        }

        val (parsed, result) = executor.execute(input)
        updateDrawerReply(parsed, result)

        if (parsed.intent is XyroIntent.MuteAssistant) {
            applyAssistantMute(true)
            if (prefs.speakReplies) voice.speak(result.spokenText, parsed.detectedLanguage)
            return
        }
        if (parsed.intent is XyroIntent.UnmuteAssistant) {
            applyAssistantMute(false)
            if (prefs.speakReplies) voice.speak(result.spokenText, parsed.detectedLanguage)
            return
        }

        if (prefs.speakReplies) {
            voice.speak(result.spokenText, parsed.detectedLanguage)
        }

        // Open exact window/tab when user asks for a task/habit/calendar/device control
        routeTabIfNeeded(result.openTabHint)

        if (result.requiresConfirmation && result.confirmPayload is ConfirmPayload.Call) {
            showCallConfirmDialog(result.confirmPayload.displayName, result.confirmPayload.phoneNumber)
        } else if (result.actionHint == "ACCESSIBILITY") {
            AlertDialog.Builder(this)
                .setTitle("Enable Accessibility")
                .setMessage("Turn on 'Xyro Phone Automation' so Xyro can scroll, tap, close apps, and go back/home by voice.")
                .setPositiveButton("Open Settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                .setNegativeButton("Later", null)
                .show()
        }

        renderHistory()
        renderPlanner()
        renderControls()
    }

    private fun updateDrawerReply(parsed: ParsedCommand, result: ExecutionResult) {
        binding.tvReplyBadge.text = if (result.success) "${result.category} ✓ (${parsed.detectedLanguage.name})" else result.category
        binding.tvReplyBadge.setTextColor(
            ContextCompat.getColor(this, if (result.success) R.color.xyro_cyan else R.color.xyro_amber)
        )
        binding.tvLatestReply.text = result.replyText
    }

    private fun showCallConfirmDialog(displayName: String, phoneNumber: String) {
        AlertDialog.Builder(this)
            .setTitle("Confirm Call")
            .setMessage("Call $displayName ($phoneNumber)?")
            .setPositiveButton("Call") { _, _ -> device.placeCall(phoneNumber) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setupQuickChips() {
        val samples = listOf(
            "light chalu kar do",
            "torch band karo",
            "Wi-Fi kholo",
            "volume 70%",
            "niche scroll karo",
            "mute xyro",
            "unmute xyro",
            "Mummy ko call karo",
            "Taj Mahal ka rasta",
            "battery kitni hai",
            "add habit Walk 30 min"
        )
        binding.chipRow.removeAllViews()
        for (cmd in samples) {
            val chip = TextView(this).apply {
                text = cmd
                setBackgroundResource(R.drawable.bg_chip)
                setTextColor(ContextCompat.getColor(context, R.color.xyro_text_primary))
                textSize = 12f
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener { handleCommand(cmd) }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            binding.chipRow.addView(chip, lp)
        }
    }

    private fun setupPlannerButtons() {
        binding.btnAddHabit.setOnClickListener {
            promptText("New Habit", "e.g. Drink 3L Water") { title ->
                db.addHabit(title)
                renderPlanner()
            }
        }
        binding.btnAddTask.setOnClickListener {
            promptText("New Task", "e.g. Finish project report") { title ->
                db.addTask(title, "Today", "Normal")
                renderPlanner()
            }
        }
        binding.btnAddEvent.setOnClickListener {
            promptText("New Calendar Event", "e.g. Team Meeting 5 PM") { title ->
                db.addEvent(title, "Today")
                renderPlanner()
            }
        }
    }

    private fun promptWakePhrase() {
        val input = EditText(this).apply {
            setText(prefs.wakePhrase)
            hint = "e.g. Hey Xyro, Suno Xyro"
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("Custom Wake Phrase")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val next = input.text.toString().trim()
                if (next.isNotEmpty()) {
                    prefs.wakePhrase = next
                    renderPermissions()
                    refreshVisualState()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptText(title: String, hint: String, onSave: (String) -> Unit) {
        val input = EditText(this).apply {
            this.hint = hint
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val v = input.text.toString().trim()
                if (v.isNotEmpty()) onSave(v)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderAll() {
        renderHistory()
        renderPlanner()
        renderControls()
        renderPermissions()
        renderGuide()
    }

    private fun renderHistory() {
        val items = db.getHistory(12)
        binding.historyContainer.removeAllViews()
        if (items.isEmpty()) {
            binding.historyContainer.addView(makeEmptyText("Your voice & text commands will appear here."))
            return
        }
        for (item in items) {
            val card = makeCardLayout().apply {
                addView(TextView(context).apply {
                    text = "You (${item.language}) • ${timeFmt.format(Date(item.timestampMillis))}"
                    setTextColor(ContextCompat.getColor(context, R.color.xyro_text_muted))
                    textSize = 11f
                })
                addView(TextView(context).apply {
                    text = item.userText
                    setTextColor(ContextCompat.getColor(context, R.color.xyro_cyan))
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, dp(2), 0, dp(4))
                })
                addView(TextView(context).apply {
                    text = item.replyText
                    setTextColor(ContextCompat.getColor(context, R.color.xyro_text_primary))
                    textSize = 13f
                })
            }
            binding.historyContainer.addView(card)
        }
    }

    private fun renderPlanner() {
        binding.habitsContainer.removeAllViews()
        val habits = db.getHabits()
        if (habits.isEmpty()) {
            binding.habitsContainer.addView(makeEmptyText("No habits yet."))
        } else {
            for (h in habits) {
                binding.habitsContainer.addView(
                    makeCardRow(
                        title = "${if (h.completedToday) "☑" else "☐"} ${h.title}",
                        subtitle = "${h.streak}-day streak • Tap to toggle",
                        accentColor = if (h.completedToday) R.color.xyro_emerald else R.color.xyro_text_primary,
                        onClick = { db.toggleHabitDone(h.id); renderPlanner() },
                        onDelete = { db.deleteHabit(h.id); renderPlanner() }
                    )
                )
            }
        }

        binding.tasksContainer.removeAllViews()
        val tasks = db.getTasks()
        if (tasks.isEmpty()) {
            binding.tasksContainer.addView(makeEmptyText("No tasks yet."))
        } else {
            for (t in tasks) {
                binding.tasksContainer.addView(
                    makeCardRow(
                        title = "${if (t.completed) "☑" else "☐"} ${t.title}",
                        subtitle = "${t.dueLabel} • Priority: ${t.priority}",
                        accentColor = if (t.completed) R.color.xyro_text_muted else R.color.xyro_text_primary,
                        onClick = { db.toggleTaskDone(t.id); renderPlanner() },
                        onDelete = { db.deleteTask(t.id); renderPlanner() }
                    )
                )
            }
        }

        binding.eventsContainer.removeAllViews()
        val events = db.getEvents()
        if (events.isEmpty()) {
            binding.eventsContainer.addView(makeEmptyText("No events yet."))
        } else {
            for (e in events) {
                binding.eventsContainer.addView(
                    makeCardRow(
                        title = "📅 ${e.title}",
                        subtitle = e.timeLabel,
                        accentColor = R.color.xyro_amber,
                        onClick = {},
                        onDelete = { db.deleteEvent(e.id); renderPlanner() }
                    )
                )
            }
        }
    }

    private fun renderControls() {
        binding.controlsContainer.removeAllViews()
        val torchText = if (device.isTorchOn()) "Flashlight / Torch: ON (Tap OFF)" else "Flashlight / Torch: OFF (Tap ON)"
        binding.controlsContainer.addView(makeActionRow("🔦 $torchText", "Voice: \"light chalu kar do\"") { handleCommand("torch toggle") })
        binding.controlsContainer.addView(makeActionRow("🔊 Volume Up", "Voice: \"awaaz badhao\"") { handleCommand("volume up") })
        binding.controlsContainer.addView(makeActionRow("🔉 Volume Down", "Voice: \"volume kam karo\"") { handleCommand("volume down") })
        binding.controlsContainer.addView(makeActionRow("🔇 Mute Media", "Voice: \"phone mute karo\"") { handleCommand("mute") })
        binding.controlsContainer.addView(makeActionRow("☀️ Brightness 80%", "Voice: \"brightness 80%\"") { handleCommand("brightness 80%") })
        binding.controlsContainer.addView(makeActionRow("🌙 Do Not Disturb", "Voice: \"dnd chalu karo\"") { handleCommand("dnd toggle") })

        val targets = listOf(
            SettingTarget.WIFI to "📶 Wi-Fi Panel",
            SettingTarget.BLUETOOTH to "ᛒ Bluetooth Settings",
            SettingTarget.MOBILE_DATA to "📡 Mobile Data / Internet",
            SettingTarget.HOTSPOT to "🌐 Hotspot & Tethering",
            SettingTarget.AIRPLANE_MODE to "✈️ Airplane Mode",
            SettingTarget.LOCATION to "📍 Location / GPS",
            SettingTarget.DISPLAY to "🌓 Display & Dark Mode",
            SettingTarget.BATTERY to "🔋 Battery & Power Saver",
            SettingTarget.STORAGE to "💾 Storage",
            SettingTarget.APPS to "📱 Manage Apps",
            SettingTarget.ACCESSIBILITY to "🦾 Accessibility Service",
            SettingTarget.GENERAL to "⚙️ All System Settings"
        )
        for ((target, label) in targets) {
            binding.controlsContainer.addView(makeActionRow(label, "Open ${target.displayEn}") { device.openSetting(target) })
        }
    }

    private fun renderPermissions() {
        binding.permissionsContainer.removeAllViews()
        val micOk = hasPerm(Manifest.permission.RECORD_AUDIO)
        val contactsOk = hasPerm(Manifest.permission.READ_CONTACTS)
        val callOk = hasPerm(Manifest.permission.CALL_PHONE)
        val writeSettingsOk = device.canWriteSettings()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dndOk = nm.isNotificationPolicyAccessGranted
        val accOk = XyroAccessibilityService.isEnabled()
        val overlayOk = Settings.canDrawOverlays(this)

        val permsToAsk = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permsToAsk.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permsToAsk.add(Manifest.permission.BLUETOOTH_CONNECT)
        }

        binding.permissionsContainer.addView(makePermRow("Microphone (Voice & Wake Word)", micOk) {
            permLauncher.launch(permsToAsk.toTypedArray())
        })
        binding.permissionsContainer.addView(makePermRow("Floating Status Bubble (Show over other apps)", overlayOk) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            runCatching { startActivity(intent) }
        })
        binding.permissionsContainer.addView(makePermRow("Contacts (Voice Name Lookup)", contactsOk) {
            permLauncher.launch(permsToAsk.toTypedArray())
        })
        binding.permissionsContainer.addView(makePermRow("Direct Phone Call", callOk) {
            permLauncher.launch(permsToAsk.toTypedArray())
        })
        binding.permissionsContainer.addView(makePermRow("Modify System Settings (Brightness / Rotate)", writeSettingsOk) {
            device.openWriteSettingsPermission()
        })
        binding.permissionsContainer.addView(makePermRow("Do Not Disturb Control", dndOk) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        })
        binding.permissionsContainer.addView(makePermRow("Accessibility Service (Reels / Scroll / Auto-Skip Ads)", accOk) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        binding.permissionsContainer.addView(makeActionRow(
            "⚡ Continuous Mode (No Wake Word): ${if (prefs.continuousNoWake) "ON" else "OFF (Wake Once)"}",
            if (prefs.continuousNoWake) "Once ON, speak directly over any app — no repeated 'Hey Xyro' needed" else "Say 'Hey Xyro' once per session, then speak commands directly"
        ) {
            prefs.continuousNoWake = !prefs.continuousNoWake
            XyroWakeWordService.refreshUi(this)
            renderPermissions()
            refreshVisualState()
        })

        binding.permissionsContainer.addView(makeActionRow(
            "🔕 Silent Mic Restarts (No Tug-Tug Beep): ${if (prefs.silentMicRestarts) "ON" else "OFF"}",
            "Mutes system beep only during mic restart (video/music audio stays ON)"
        ) {
            prefs.silentMicRestarts = !prefs.silentMicRestarts
            renderPermissions()
        })

        binding.permissionsContainer.addView(makeActionRow(
            "⏭️ Auto-Skip Ads (YouTube / IG / FB): ${if (prefs.autoSkipAds) "ON" else "OFF"}",
            "Skips 'Skip Ad' buttons & Sponsored Reels automatically via Accessibility"
        ) {
            prefs.autoSkipAds = !prefs.autoSkipAds
            renderPermissions()
        })

        binding.permissionsContainer.addView(makeActionRow(
            "🎙️ Wake Phrase: \"${prefs.wakePhrase}\"",
            "Only used if Continuous Mode is turned OFF (first-time wake)"
        ) { promptWakePhrase() })

        binding.permissionsContainer.addView(makeActionRow(
            "💬 Glowing Floating Bubble: ${if (prefs.overlayBubbleEnabled) "ON" else "OFF"}",
            "BLUE glow = listening • YELLOW glow = speaking • Long-press to Mute"
        ) {
            prefs.overlayBubbleEnabled = !prefs.overlayBubbleEnabled
            XyroWakeWordService.refreshUi(this)
            renderPermissions()
        })

        binding.permissionsContainer.addView(makeActionRow(
            "🔊 Speak Replies Aloud: ${if (prefs.speakReplies) "ON" else "OFF"}",
            "Hindi / Indian English Text-to-Speech"
        ) {
            prefs.speakReplies = !prefs.speakReplies
            renderPermissions()
        })

        binding.permissionsContainer.addView(makeActionRow(
            "🎤 Test Popup Mic (Safe Fallback)",
            "Opens Android's native speech popup if inline mic has OEM issues"
        ) { launchSystemVoicePopup() })

        binding.permissionsContainer.addView(makeActionRow(
            "📦 Voice Packs (Hindi · English · Hinglish)",
            "$packStatusNote (Tap to refresh status)"
        ) {
            packStatusNote = "Checking installed offline packs..."
            renderPermissions()
            voicePacks.checkAllPacks(voice.getTtsInstance()) { statuses, note ->
                packStatuses = statuses
                packStatusNote = note
                renderPermissions()
            }
        })

        // Live per-language pack download rows (hi-IN + en-IN together power offline Hinglish!)
        val hiPack = packStatuses.firstOrNull { it.localeTag == "hi-IN" }
        val enPack = packStatuses.firstOrNull { it.localeTag == "en-IN" }
        binding.permissionsContainer.addView(makeActionRow(
            "⬇️ Download Hindi (hi-IN) Voice Pack",
            formatPackSubtitle(hiPack)
        ) {
            voicePacks.downloadSttPack(
                "hi-IN",
                onStatus = { st -> packStatusNote = st; Toast.makeText(this, st, Toast.LENGTH_SHORT).show(); renderPermissions() },
                onCompleted = {
                    voicePacks.checkAllPacks(voice.getTtsInstance()) { statuses, note ->
                        packStatuses = statuses; packStatusNote = note; renderPermissions()
                    }
                }
            )
        })

        binding.permissionsContainer.addView(makeActionRow(
            "⬇️ Download English India (en-IN) Voice Pack",
            formatPackSubtitle(enPack)
        ) {
            voicePacks.downloadSttPack(
                "en-IN",
                onStatus = { st -> packStatusNote = st; Toast.makeText(this, st, Toast.LENGTH_SHORT).show(); renderPermissions() },
                onCompleted = {
                    voicePacks.checkAllPacks(voice.getTtsInstance()) { statuses, note ->
                        packStatuses = statuses; packStatusNote = note; renderPermissions()
                    }
                }
            )
        })

        binding.permissionsContainer.addView(makeActionRow(
            "🗣️ Download Speaking Voices (TTS Data)",
            "Hindi + English offline bolne wali awaaz install karein (Hinglish = dono saath)"
        ) {
            voicePacks.openTtsVoicePackInstaller()
        })

        binding.permissionsContainer.addView(makeActionRow(
            "📶 Prefer Offline Speech Mode: ${if (prefs.preferOfflineSpeech) "ON" else "OFF"}",
            if (prefs.preferOfflineSpeech) "Uses downloaded phone packs offline" else "Turn ON after downloading hi-IN & en-IN"
        ) {
            prefs.preferOfflineSpeech = !prefs.preferOfflineSpeech
            renderPermissions()
        })

        binding.permissionsContainer.addView(makeActionRow(
            "🎙️ Select Hindi Voice: ${prefs.preferredTtsVoiceHi.ifBlank { "Auto (Default)" }}",
            "Pick installed Hindi voice on your phone"
        ) { showVoicePickerDialog("hi", "Choose Hindi Voice") })

        binding.permissionsContainer.addView(makeActionRow(
            "🎙️ Select English Voice: ${prefs.preferredTtsVoiceEn.ifBlank { "Auto (Default)" }}",
            "Pick installed English voice on your phone"
        ) { showVoicePickerDialog("en", "Choose English Voice") })

        val curNoise = com.xyro.assistant.core.NoiseFilterLevel.fromName(prefs.noiseFilterLevel)
        binding.permissionsContainer.addView(makeActionRow(
            "🌬️ Noise & Wind Filter: ${curNoise.label}",
            "Tap to switch LOW → MEDIUM → HIGH (blocks wind, fan & background hum)"
        ) {
            val next = when (curNoise) {
                com.xyro.assistant.core.NoiseFilterLevel.LOW -> com.xyro.assistant.core.NoiseFilterLevel.MEDIUM
                com.xyro.assistant.core.NoiseFilterLevel.MEDIUM -> com.xyro.assistant.core.NoiseFilterLevel.HIGH
                com.xyro.assistant.core.NoiseFilterLevel.HIGH -> com.xyro.assistant.core.NoiseFilterLevel.LOW
            }
            prefs.noiseFilterLevel = next.name
            renderPermissions()
        })

        val speedLabel = when {
            prefs.speechRate <= 0.74f -> "0.70x (Very Slow & Clear)"
            prefs.speechRate <= 0.89f -> "0.85x (Clear — Default)"
            prefs.speechRate <= 0.99f -> "0.95x (Natural)"
            else -> "1.05x (Fast)"
        }
        binding.permissionsContainer.addView(makeActionRow(
            "🐢 Voice Speed: $speedLabel",
            "Tap to adjust Xyro speaking speed for maximum clarity"
        ) {
            prefs.speechRate = when {
                prefs.speechRate <= 0.74f -> 0.85f
                prefs.speechRate <= 0.89f -> 0.95f
                prefs.speechRate <= 0.99f -> 1.05f
                else -> 0.70f
            }
            renderPermissions()
        })

        binding.permissionsContainer.addView(makeActionRow(
            "▶️ Test Voices: Hindi · Hinglish · English",
            "Tap to hear Xyro speak right now"
        ) {
            showVoiceTestDialog()
        })

        binding.permissionsContainer.addView(makeActionRow(
            "⚙️ Open Android Offline Speech Settings",
            "Manual download screen for Android 8–12 or Google Speech Services"
        ) {
            voicePacks.openOfflineSpeechSettings()
        })

        binding.permissionsContainer.addView(makeActionRow(
            "👂 Last Heard by Mic",
            prefs.lastHeardDebug
        ) {
            prefs.lastHeardDebug = "Cleared"
            renderPermissions()
        })

        binding.permissionsContainer.addView(makeActionRow(
            "🩺 Last Voice Diagnostic",
            prefs.lastErrorLog
        ) {
            prefs.lastErrorLog = "Cleared"
            renderPermissions()
        })
    }

    private fun formatPackSubtitle(status: VoicePackStatus?): String {
        if (status == null) return "Tap to download offline STT pack (or open Settings)"
        val sttLabel = when (status.sttState) {
            SttPackState.INSTALLED -> "Offline STT: INSTALLED ✓"
            SttPackState.PENDING -> "Offline STT: Downloading..."
            SttPackState.DOWNLOADABLE -> "Offline STT: Ready to download"
            SttPackState.CHECK_IN_SETTINGS -> "Offline STT: Tap to open Settings"
            SttPackState.UNAVAILABLE -> "Offline STT: Unavailable"
        }
        val ttsLabel = when {
            status.ttsOfflineReady -> "TTS: Offline ✓ (${status.ttsVoiceCount})"
            status.ttsInstalled -> "TTS: Online (${status.ttsVoiceCount})"
            else -> "TTS: Download needed"
        }
        return "$sttLabel • $ttsLabel"
    }

    private fun showVoicePickerDialog(localePrefix: String, title: String) {
        val voices = voicePacks.listVoicesFor(voice.getTtsInstance(), localePrefix)
        if (voices.isEmpty()) {
            Toast.makeText(this, "No $localePrefix TTS voices found — tap Download Speaking Voices first.", Toast.LENGTH_LONG).show()
            return
        }
        val labels = arrayOf("Auto (Default)") + voices.map { v ->
            val tag = if (v.isNetworkConnectionRequired) "Online" else "Offline ✓"
            "${v.name} ($tag)"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels) { _, idx ->
                val chosen = if (idx == 0) "" else voices[idx - 1].name
                if (localePrefix == "hi") prefs.preferredTtsVoiceHi = chosen else prefs.preferredTtsVoiceEn = chosen
                renderPermissions()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showVoiceTestDialog() {
        val options = arrayOf(
            "Hindi: नमस्ते! मैं ज़ायरो हूँ।",
            "Hinglish: Namaste! Main Xyro hoon, light chalu kar doon?",
            "English: Hello! I am Xyro, ready to control your phone."
        )
        AlertDialog.Builder(this)
            .setTitle("Test Voice Packs")
            .setItems(options) { _, idx ->
                when (idx) {
                    0 -> voice.speak("नमस्ते! मैं ज़ायरो हूँ। बताइए क्या मदद करूँ?", LanguageMode.HINDI)
                    1 -> voice.speak("Namaste! Main Xyro hoon, boliye kya kaam karoon?", LanguageMode.HINGLISH)
                    2 -> voice.speak("Hello! I am Xyro, ready to control your phone.", LanguageMode.ENGLISH)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun renderGuide() {
        binding.guideContainer.removeAllViews()
        val items = listOf(
            "Read Screen (Jarvis)" to "\"screen par kya dikh raha hai\" · \"read my screen\" · \"screen padho\" · \"ye padho\"",
            "WhatsApp & Messages" to "\"whatsapp pe rahul ko hello bhejo\" · \"ye message rahul ko send kar do\" · \"send message to mom saying call me\"",
            "Smart Alarms & Reminders" to "\"kal subah 7 baje alarm lagao\" · \"sadhe 6 baje jaga dena\" · \"kal 9 baje meeting yaad dila dena\" · \"10 minute baad yaad dila dena\"",
            "Reels & Shorts" to "\"next\" · \"up\" · \"agla reel\" · \"previous\" · \"pichla reel\" · \"like karo\" · \"save reel\" · \"follow karo\" · \"pause\" / \"play\"",
            "Comments & Share" to "\"open comment\" · \"comment dikhao\" · \"close comment\" · \"share to whatsapp\" · \"whatsapp pe share karo\"",
            "Auto-Skip Ads" to "\"skip ad\" · \"ad skip karo\" · \"auto skip on\" · \"auto skip off\" (YouTube, Instagram, Facebook)",
            "Mute / Unmute" to "\"mute xyro\" · \"xyro mute\" · \"unmute xyro\" · \"xyro suno\" (or long-press floating bubble)",
            "Torch / Light" to "\"light chalu kar do\" · \"टॉर्च बंद करो\" · \"flashlight on\"",
            "Volume & Brightness" to "\"awaaz badhao\" · \"volume 50%\" · \"brightness kam karo\"",
            "Apps & Scroll" to "\"YouTube kholo\" · \"google chrome kholo\" · \"niche scroll karo\" · \"tap Send\" · \"home jao\"",
            "Maps & Research" to "\"Taj Mahal ka rasta\" · \"open google and search python\" · \"YouTube pe lofi chalao\""
        )
        for ((cat, examples) in items) {
            binding.guideContainer.addView(makeCardLayout().apply {
                addView(TextView(context).apply {
                    text = cat
                    setTextColor(ContextCompat.getColor(context, R.color.xyro_cyan))
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                })
                addView(TextView(context).apply {
                    text = examples
                    setTextColor(ContextCompat.getColor(context, R.color.xyro_text_secondary))
                    textSize = 12f
                    setPadding(0, dp(3), 0, 0)
                })
            })
        }
    }

    private fun hasPerm(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun makeCardLayout(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_card)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
    }

    private fun makeCardRow(
        title: String,
        subtitle: String,
        accentColor: Int,
        onClick: () -> Unit,
        onDelete: () -> Unit
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundResource(R.drawable.bg_card)
        setPadding(dp(14), dp(12), dp(10), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
        setOnClickListener { onClick() }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = title
                setTextColor(ContextCompat.getColor(context, accentColor))
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
            })
            addView(TextView(context).apply {
                text = subtitle
                setTextColor(ContextCompat.getColor(context, R.color.xyro_text_muted))
                textSize = 11f
                setPadding(0, dp(2), 0, 0)
            })
        })
        addView(TextView(context).apply {
            text = "✕"
            setTextColor(ContextCompat.getColor(context, R.color.xyro_text_muted))
            textSize = 15f
            setPadding(dp(10), dp(4), dp(6), dp(4))
            setOnClickListener { onDelete() }
        })
    }

    private fun makeActionRow(title: String, subtitle: String, onClick: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_card)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
        setOnClickListener { onClick() }
        addView(TextView(context).apply {
            text = title
            setTextColor(ContextCompat.getColor(context, R.color.xyro_text_primary))
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
        })
        addView(TextView(context).apply {
            text = subtitle
            setTextColor(ContextCompat.getColor(context, R.color.xyro_text_muted))
            textSize = 11f
            setPadding(0, dp(2), 0, 0)
        })
    }

    private fun makePermRow(title: String, enabled: Boolean, onEnable: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundResource(R.drawable.bg_card)
        setPadding(dp(14), dp(12), dp(12), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
        addView(TextView(context).apply {
            text = title
            setTextColor(ContextCompat.getColor(context, R.color.xyro_text_primary))
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (enabled) {
            addView(TextView(context).apply {
                text = "ON ✓"
                setTextColor(ContextCompat.getColor(context, R.color.xyro_emerald))
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
            })
        } else {
            addView(Button(context).apply {
                text = "Enable"
                isAllCaps = false
                textSize = 12f
                setBackgroundColor(ContextCompat.getColor(context, R.color.xyro_cyan))
                setTextColor(ContextCompat.getColor(context, R.color.xyro_bg))
                setOnClickListener { onEnable() }
            })
        }
    }

    private fun makeEmptyText(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(ContextCompat.getColor(context, R.color.xyro_text_muted))
        textSize = 12f
        setPadding(0, dp(4), 0, dp(8))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class Penta<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
}
