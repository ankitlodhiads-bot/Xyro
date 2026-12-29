package com.xyro.assistant.ui

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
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
import com.xyro.assistant.core.XyroCommandExecutor
import com.xyro.assistant.core.XyroPrefs
import com.xyro.assistant.core.XyroVoiceManager
import com.xyro.assistant.core.XyroWakeWordService
import com.xyro.assistant.data.XyroDatabaseHelper
import com.xyro.assistant.databinding.ActivityMainBinding
import com.xyro.assistant.model.ConfirmPayload
import com.xyro.assistant.model.ExecutionResult
import com.xyro.assistant.model.ParsedCommand
import com.xyro.assistant.model.SettingTarget
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class XyroAvatarOption(
    val id: String,
    val label: String,
    val drawableRes: Int,
    val stageBgRes: Int
)

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: XyroPrefs
    private lateinit var db: XyroDatabaseHelper
    private lateinit var device: DeviceController
    private lateinit var executor: XyroCommandExecutor
    private lateinit var voice: XyroVoiceManager

    private var pulseAnimator: ObjectAnimator? = null
    private var idleBreathAnimator: ObjectAnimator? = null
    private var isVoiceListening = false
    private var isFullscreenMode = false
    private val timeFmt = SimpleDateFormat("hh:mm a", Locale.ROOT)

    private val avatars = listOf(
        XyroAvatarOption("bot", "Astra Bot", R.drawable.avatar_bot, R.drawable.bg_stage_bot),
        XyroAvatarOption("core", "Xyro Core", R.drawable.avatar_core, R.drawable.bg_stage_core),
        XyroAvatarOption("fox", "Vayu Fox", R.drawable.avatar_fox, R.drawable.bg_stage_fox),
        XyroAvatarOption("lotus", "Chakra Lotus", R.drawable.avatar_lotus, R.drawable.bg_stage_lotus),
        XyroAvatarOption("astro", "Nova Astro", R.drawable.avatar_astro, R.drawable.bg_stage_astro)
    )

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        renderPermissions()
    }

    private val wakeListener = object : XyroWakeWordService.WakeEventListener {
        override fun onStateChanged(state: HandsFreeState, statusText: String) {
            runOnUiThread { updateHandsFreeUi(state, statusText) }
        }

        override fun onPartial(text: String) {
            runOnUiThread { binding.tvVoiceStatus.text = "Heard: \"$text\"" }
        }

        override fun onRms(rmsDb: Float) {
            runOnUiThread {
                if (XyroWakeWordService.currentState == HandsFreeState.AWAKE_COMMAND) {
                    val scale = (1.0f + (rmsDb.coerceIn(0f, 10f) / 28f)).coerceIn(1.0f, 1.32f)
                    binding.orbHalo.scaleX = scale
                    binding.orbHalo.scaleY = scale
                }
            }
        }

        override fun onCommandExecuted(parsed: ParsedCommand, result: ExecutionResult) {
            runOnUiThread {
                binding.tvReplyBadge.text = if (result.success) "${result.category} ✓" else result.category
                binding.tvReplyBadge.setTextColor(
                    ContextCompat.getColor(this@MainActivity, if (result.success) R.color.xyro_cyan else R.color.xyro_amber)
                )
                binding.tvDetectedLang.text = parsed.detectedLanguage.name
                binding.tvLatestReply.text = result.replyText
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
        executor = XyroCommandExecutor(device, db)
        voice = XyroVoiceManager(
            context = this,
            onListeningChanged = { listening ->
                runOnUiThread {
                    isVoiceListening = listening
                    updateOrbVisual(listening)
                    if (!listening) {
                        XyroWakeWordService.resumeAfterManual(this)
                    }
                }
            },
            onPartialResult = { partial ->
                runOnUiThread { binding.tvVoiceStatus.text = "\"$partial\"" }
            },
            onFinalResult = { text ->
                runOnUiThread {
                    binding.tvVoiceStatus.text = "Heard: \"$text\""
                    handleCommand(text)
                }
            },
            onError = { err ->
                runOnUiThread {
                    binding.tvVoiceStatus.text = err
                    XyroWakeWordService.resumeAfterManual(this)
                }
            },
            onRmsChanged = { rms ->
                if (isVoiceListening) {
                    val scale = (1.0f + (rms.coerceIn(0f, 10f) / 30f)).coerceIn(1.0f, 1.32f)
                    binding.orbHalo.scaleX = scale
                    binding.orbHalo.scaleY = scale
                }
            }
        )
        voice.recognitionLocale = prefs.recognitionLocale

        setupHeaderAndNav()
        setupAvatars()
        setupHandsFreeControls()
        setupVoiceAndInput()
        setupQuickChips()
        setupPlannerButtons()
        startIdleBreathing()
        renderAll()
        handleConfirmCallIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleConfirmCallIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        XyroWakeWordService.listener = wakeListener
        updateHandsFreeUi(
            XyroWakeWordService.currentState,
            if (XyroWakeWordService.isRunning) "Listening for \"${prefs.wakePhrase}\"" else "Say \"${prefs.wakePhrase}\" or \"Suno Xyro\" • Tap to edit"
        )
        renderPermissions()
        renderControls()
    }

    override fun onPause() {
        super.onPause()
        if (XyroWakeWordService.listener === wakeListener) {
            XyroWakeWordService.listener = null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        pulseAnimator?.cancel()
        idleBreathAnimator?.cancel()
        voice.release()
    }

    private fun handleConfirmCallIntent(intent: Intent?) {
        val name = intent?.getStringExtra(XyroWakeWordService.EXTRA_CONFIRM_CALL_NAME) ?: return
        val number = intent.getStringExtra(XyroWakeWordService.EXTRA_CONFIRM_CALL_NUMBER) ?: return
        intent.removeExtra(XyroWakeWordService.EXTRA_CONFIRM_CALL_NAME)
        intent.removeExtra(XyroWakeWordService.EXTRA_CONFIRM_CALL_NUMBER)
        showCallConfirmDialog(name, number)
    }

    private fun setupHeaderAndNav() {
        binding.btnLangToggle.text = if (prefs.recognitionLocale == "hi-IN") "HI / EN" else "EN-IN"
        binding.btnLangToggle.setOnClickListener {
            val next = if (prefs.recognitionLocale == "hi-IN") "en-IN" else "hi-IN"
            prefs.recognitionLocale = next
            voice.recognitionLocale = next
            binding.btnLangToggle.text = if (next == "hi-IN") "HI / EN" else "EN-IN"
            val label = if (next == "hi-IN") "Hindi + Hinglish + English" else "English (India)"
            Toast.makeText(this, "Mic locale: $label", Toast.LENGTH_SHORT).show()
        }

        binding.btnFullscreenToggle.setOnClickListener {
            isFullscreenMode = !isFullscreenMode
            val vis = if (isFullscreenMode) View.GONE else View.VISIBLE
            binding.floatingBottomDock.visibility = vis
            binding.bottomNavBar.visibility = vis
            binding.btnFullscreenToggle.text = if (isFullscreenMode) "⤡" else "⤢"
            if (isFullscreenMode) {
                binding.commandsDrawer.visibility = View.GONE
            }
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
        binding.tvAvatarName.text = selected.label
        binding.rootStage.setBackgroundResource(selected.stageBgRes)

        binding.avatarPickerRow.removeAllViews()
        for (option in avatars) {
            val isSelected = option.id == selected.id
            val holder = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(2), dp(4), dp(2))
                setOnClickListener {
                    prefs.selectedAvatar = option.id
                    setupAvatars()
                }

                addView(ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                    setBackgroundResource(if (isSelected) R.drawable.bg_avatar_selected else R.drawable.bg_avatar_idle)
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(option.drawableRes)
                })
                addView(TextView(context).apply {
                    text = option.label.substringAfter(" ")
                    textSize = 9f
                    setTextColor(
                        ContextCompat.getColor(
                            context,
                            if (isSelected) R.color.xyro_cyan else R.color.xyro_text_muted
                        )
                    )
                    setPadding(0, dp(2), 0, 0)
                })
            }
            binding.avatarPickerRow.addView(holder)
        }
    }

    private fun setupHandsFreeControls() {
        binding.btnHandsFreeToggle.setOnClickListener {
            if (XyroWakeWordService.isRunning) {
                XyroWakeWordService.stop(this)
                updateHandsFreeUi(HandsFreeState.STOPPED, "Say \"${prefs.wakePhrase}\" or \"Suno Xyro\" • Tap to edit")
            } else {
                val micOk = hasPerm(Manifest.permission.RECORD_AUDIO)
                if (!micOk) {
                    val req = mutableListOf(Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        req.add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    permLauncher.launch(req.toTypedArray())
                    Toast.makeText(this, "Grant Microphone permission to enable Hands-Free Mode", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                XyroWakeWordService.start(this)
                updateHandsFreeUi(HandsFreeState.SLEEPING_WAKE, "Listening for \"${prefs.wakePhrase}\"")
            }
        }

        binding.tvHandsFreeSub.setOnClickListener {
            promptWakePhrase()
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
            .setMessage("Xyro also recognizes Hinglish & Hindi variants like \"Suno Xyro\" and \"ज़ायरो\".")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val next = input.text.toString().trim()
                if (next.isNotEmpty()) {
                    prefs.wakePhrase = next
                    updateHandsFreeUi(
                        XyroWakeWordService.currentState,
                        if (XyroWakeWordService.isRunning) "Listening for \"$next\"" else "Say \"$next\" or \"Suno Xyro\" • Tap to edit"
                    )
                    renderPermissions()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateHandsFreeUi(state: HandsFreeState, statusText: String) {
        when (state) {
            HandsFreeState.SLEEPING_WAKE -> {
                binding.tvHandsFreeTitle.text = "Hands-Free: Listening"
                binding.tvHandsFreeTitle.setTextColor(ContextCompat.getColor(this, R.color.xyro_emerald))
                binding.tvHandsFreeSub.text = statusText
                binding.btnHandsFreeToggle.text = "Wake: ON"
                binding.btnHandsFreeToggle.setTextColor(ContextCompat.getColor(this, R.color.xyro_emerald))
                updateOrbVisual(false)
            }
            HandsFreeState.AWAKE_COMMAND -> {
                binding.tvHandsFreeTitle.text = "Hands-Free: AWAKE ✓"
                binding.tvHandsFreeTitle.setTextColor(ContextCompat.getColor(this, R.color.xyro_cyan))
                binding.tvHandsFreeSub.text = statusText
                binding.tvVoiceStatus.text = "Awake — speak your command!"
                binding.btnHandsFreeToggle.text = "AWAKE"
                binding.btnHandsFreeToggle.setTextColor(ContextCompat.getColor(this, R.color.xyro_cyan))
                updateOrbVisual(true)
            }
            HandsFreeState.SPEAKING -> {
                binding.tvHandsFreeTitle.text = "Hands-Free: Speaking..."
                binding.tvHandsFreeTitle.setTextColor(ContextCompat.getColor(this, R.color.xyro_amber))
                binding.tvHandsFreeSub.text = "Mic muted while replying"
                binding.btnHandsFreeToggle.text = "Wake: ON"
            }
            HandsFreeState.PAUSED -> {
                binding.tvHandsFreeTitle.text = "Hands-Free: Paused"
                binding.tvHandsFreeTitle.setTextColor(ContextCompat.getColor(this, R.color.xyro_amber))
                binding.tvHandsFreeSub.text = statusText
                binding.btnHandsFreeToggle.text = "Paused"
            }
            HandsFreeState.STOPPED -> {
                binding.tvHandsFreeTitle.text = "Hands-Free Wake Word: OFF"
                binding.tvHandsFreeTitle.setTextColor(ContextCompat.getColor(this, R.color.xyro_text_muted))
                binding.tvHandsFreeSub.text = "Say \"${prefs.wakePhrase}\" or \"Suno Xyro\" • Tap to edit"
                binding.btnHandsFreeToggle.text = "Wake: OFF"
                binding.btnHandsFreeToggle.setTextColor(ContextCompat.getColor(this, R.color.xyro_cyan))
                if (!isVoiceListening) updateOrbVisual(false)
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
            if (isVoiceListening) {
                voice.stopListening()
                return@setOnClickListener
            }
            if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {
                permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                Toast.makeText(this, "Allow Microphone permission to speak to Xyro", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            XyroWakeWordService.pauseTemporarily(this)
            voice.startListening()
        }

        binding.btnSendCommand.setOnClickListener { submitTypedCommand() }
        binding.etCommand.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitTypedCommand()
                true
            } else false
        }
    }

    private fun submitTypedCommand() {
        val text = binding.etCommand.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        binding.etCommand.setText("")
        handleCommand(text)
    }

    private fun handleCommand(input: String) {
        val (parsed, result) = executor.execute(input)
        binding.tvReplyBadge.text = if (result.success) "${result.category} ✓" else result.category
        binding.tvReplyBadge.setTextColor(
            ContextCompat.getColor(this, if (result.success) R.color.xyro_cyan else R.color.xyro_amber)
        )
        binding.tvDetectedLang.text = parsed.detectedLanguage.name
        binding.tvLatestReply.text = result.replyText
        binding.tvVoiceStatus.text = "Tap avatar & speak anytime"

        if (prefs.speakReplies) {
            voice.speak(result.spokenText, parsed.detectedLanguage)
        }

        if (result.requiresConfirmation && result.confirmPayload is ConfirmPayload.Call) {
            showCallConfirmDialog(result.confirmPayload.displayName, result.confirmPayload.phoneNumber)
        } else if (result.actionHint == "ACCESSIBILITY") {
            AlertDialog.Builder(this)
                .setTitle("Enable Accessibility")
                .setMessage("Turn on 'Xyro Phone Automation' so Xyro can scroll, tap buttons, close apps, and go back/home by voice.")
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
            "Mummy ko call karo",
            "Taj Mahal ka rasta",
            "battery kitni hai",
            "Python kya hai",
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

    private fun startIdleBreathing() {
        idleBreathAnimator?.cancel()
        idleBreathAnimator = ObjectAnimator.ofPropertyValuesHolder(
            binding.orbHaloOuter,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.94f, 1.07f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1.07f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.50f, 0.92f)
        ).apply {
            duration = 2600L
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            start()
        }
    }

    private fun updateOrbVisual(listening: Boolean) {
        pulseAnimator?.cancel()
        if (listening) {
            if (isVoiceListening) {
                binding.tvVoiceStatus.text = "Listening (Hindi / English / Hinglish)..."
            }
            pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
                binding.orbHalo,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.24f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.24f),
                PropertyValuesHolder.ofFloat(View.ALPHA, 0.92f, 0.35f)
            ).apply {
                duration = 700L
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                start()
            }
        } else {
            binding.orbHalo.scaleX = 1.0f
            binding.orbHalo.scaleY = 1.0f
            binding.orbHalo.alpha = 1.0f
        }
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
            binding.habitsContainer.addView(makeEmptyText("No habits yet — say \"add habit read 20 min\"."))
        } else {
            for (h in habits) {
                binding.habitsContainer.addView(
                    makeCardRow(
                        title = "${if (h.completedToday) "☑" else "☐"} ${h.title}",
                        subtitle = "${h.streak}-day streak • Tap to toggle",
                        accentColor = if (h.completedToday) R.color.xyro_emerald else R.color.xyro_text_primary,
                        onClick = {
                            db.toggleHabitDone(h.id)
                            renderPlanner()
                        },
                        onDelete = {
                            db.deleteHabit(h.id)
                            renderPlanner()
                        }
                    )
                )
            }
        }

        binding.tasksContainer.removeAllViews()
        val tasks = db.getTasks()
        if (tasks.isEmpty()) {
            binding.tasksContainer.addView(makeEmptyText("No tasks yet — say \"add task buy milk\"."))
        } else {
            for (t in tasks) {
                binding.tasksContainer.addView(
                    makeCardRow(
                        title = "${if (t.completed) "☑" else "☐"} ${t.title}",
                        subtitle = "${t.dueLabel} • Priority: ${t.priority}",
                        accentColor = if (t.completed) R.color.xyro_text_muted else R.color.xyro_text_primary,
                        onClick = {
                            db.toggleTaskDone(t.id)
                            renderPlanner()
                        },
                        onDelete = {
                            db.deleteTask(t.id)
                            renderPlanner()
                        }
                    )
                )
            }
        }

        binding.eventsContainer.removeAllViews()
        val events = db.getEvents()
        if (events.isEmpty()) {
            binding.eventsContainer.addView(makeEmptyText("No events yet — say \"kal subah 9 baje meeting jodo\"."))
        } else {
            for (e in events) {
                binding.eventsContainer.addView(
                    makeCardRow(
                        title = "📅 ${e.title}",
                        subtitle = e.timeLabel,
                        accentColor = R.color.xyro_amber,
                        onClick = {},
                        onDelete = {
                            db.deleteEvent(e.id)
                            renderPlanner()
                        }
                    )
                )
            }
        }
    }

    private fun renderControls() {
        binding.controlsContainer.removeAllViews()

        val torchText = if (device.isTorchOn()) "Flashlight / Torch: ON (Tap to turn OFF)" else "Flashlight / Torch: OFF (Tap to turn ON)"
        binding.controlsContainer.addView(makeActionRow("🔦 $torchText", "Voice: \"light chalu kar do\"") {
            handleCommand("torch toggle")
        })
        binding.controlsContainer.addView(makeActionRow("🔊 Volume Up", "Voice: \"awaaz badhao\"") {
            handleCommand("volume up")
        })
        binding.controlsContainer.addView(makeActionRow("🔉 Volume Down", "Voice: \"volume kam karo\"") {
            handleCommand("volume down")
        })
        binding.controlsContainer.addView(makeActionRow("🔇 Mute Media", "Voice: \"mute karo\"") {
            handleCommand("mute")
        })
        binding.controlsContainer.addView(makeActionRow("☀️ Brightness 80%", "Voice: \"brightness 80%\"") {
            handleCommand("brightness 80%")
        })
        binding.controlsContainer.addView(makeActionRow("🌙 Do Not Disturb", "Voice: \"dnd chalu karo\"") {
            handleCommand("dnd toggle")
        })

        val settingTargets = listOf(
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

        for ((target, label) in settingTargets) {
            binding.controlsContainer.addView(makeActionRow(label, "Open ${target.displayEn}") {
                device.openSetting(target)
            })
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

        binding.permissionsContainer.addView(makePermRow("Microphone (Voice Input)", micOk) {
            permLauncher.launch(permsToAsk.toTypedArray())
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
        binding.permissionsContainer.addView(makePermRow("Accessibility Service (Scroll / Tap / Close App)", accOk) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        // Voice & Wake Word Settings
        binding.permissionsContainer.addView(makeActionRow(
            "🎙️ Wake Phrase: \"${prefs.wakePhrase}\"",
            "Tap to customize wake word"
        ) { promptWakePhrase() })

        binding.permissionsContainer.addView(makeActionRow(
            "🎯 Strict Wake Matching: ${if (prefs.strictWakeWord) "ON" else "OFF (Recommended)"}",
            if (prefs.strictWakeWord) "Exact phrase only" else "Allows phonetic variants like 'ziro'/'zero'"
        ) {
            prefs.strictWakeWord = !prefs.strictWakeWord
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
            "⬇️ Offline Speech Recognition Packs",
            "Download Hindi/English offline packs in Android Settings"
        ) {
            runCatching { startActivity(Intent("android.settings.VOICE_INPUT_SETTINGS")) }
                .onFailure { device.openSetting(SettingTarget.GENERAL) }
        })
    }

    private fun renderGuide() {
        binding.guideContainer.removeAllViews()
        val items = listOf(
            "Hands-Free Wake" to "\"Hey Xyro light chalu kar do\" · \"Suno Xyro\" · \"सुनो ज़ायरो\"",
            "Torch / Light" to "\"light chalu kar do\" · \"टॉर्च बंद करो\" · \"flashlight on\"",
            "Volume & Brightness" to "\"awaaz badhao\" · \"volume 50%\" · \"brightness kam karo\"",
            "Settings" to "\"Wi-Fi kholo\" · \"bluetooth settings\" · \"dnd chalu karo\"",
            "Apps & Scroll" to "\"YouTube kholo\" · \"niche scroll karo\" · \"tap Send\" · \"home jao\"",
            "Calls & SMS" to "\"Mummy ko call karo\" · \"Rahul ko message bhejo hello\"",
            "Habits / Tasks / Cal" to "\"add habit Yoga\" · \"task jodo buy milk\" · \"kal 9 baje meeting\"",
            "Maps & Research" to "\"Taj Mahal ka rasta\" · \"Python kya hai\" · \"YouTube pe lofi chalao\"",
            "Alarms & Timers" to "\"subah 6 baje alarm lagao\" · \"5 minute ka timer\""
        )
        for ((cat, examples) in items) {
            val card = makeCardLayout().apply {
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
            }
            binding.guideContainer.addView(card)
        }
    }

    private fun hasPerm(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun makeCardLayout(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
    }

    private fun makeCardRow(
        title: String,
        subtitle: String,
        accentColor: Int,
        onClick: () -> Unit,
        onDelete: () -> Unit
    ): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(14), dp(12), dp(10), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { onClick() }

            val col = LinearLayout(context).apply {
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
            }
            addView(col)

            addView(TextView(context).apply {
                text = "✕"
                setTextColor(ContextCompat.getColor(context, R.color.xyro_text_muted))
                textSize = 15f
                setPadding(dp(10), dp(4), dp(6), dp(4))
                setOnClickListener { onDelete() }
            })
        }
    }

    private fun makeActionRow(title: String, subtitle: String, onClick: () -> Unit): View {
        return LinearLayout(this).apply {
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
    }

    private fun makePermRow(title: String, enabled: Boolean, onEnable: () -> Unit): View {
        return LinearLayout(this).apply {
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
    }

    private fun makeEmptyText(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(ContextCompat.getColor(context, R.color.xyro_text_muted))
            textSize = 12f
            setPadding(0, dp(4), 0, dp(8))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
