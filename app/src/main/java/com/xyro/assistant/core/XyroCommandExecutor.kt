package com.xyro.assistant.core

import com.xyro.assistant.accessibility.XyroAccessibilityService
import com.xyro.assistant.data.XyroDatabaseHelper
import com.xyro.assistant.model.AdjustAction
import com.xyro.assistant.model.ConfirmPayload
import com.xyro.assistant.model.ExecutionResult
import com.xyro.assistant.model.LanguageMode
import com.xyro.assistant.model.ParsedCommand
import com.xyro.assistant.model.ResearchSource
import com.xyro.assistant.model.ScrollDirection
import com.xyro.assistant.model.ToggleState
import com.xyro.assistant.model.XyroIntent
import com.xyro.assistant.nlu.XyroNluEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Connects offline NLU parsing to real Android device actions, Accessibility automation,
 * and local SQLite productivity storage. Returns natural bilingual replies.
 */
class XyroCommandExecutor(
    private val device: DeviceController,
    private val db: XyroDatabaseHelper,
    private val prefs: XyroPrefs? = null
) {

    fun execute(rawInput: String): Pair<ParsedCommand, ExecutionResult> {
        val parsed = XyroNluEngine.parse(rawInput)
        val hi = parsed.detectedLanguage == LanguageMode.HINDI || parsed.detectedLanguage == LanguageMode.HINGLISH
        val result = dispatch(parsed.intent, hi)
        db.logCommand(
            userText = parsed.rawText,
            replyText = result.replyText,
            category = result.category,
            language = parsed.detectedLanguage.name
        )
        return parsed to result
    }

    private fun dispatch(intent: XyroIntent, hi: Boolean): ExecutionResult {
        return when (intent) {
            is XyroIntent.Torch -> {
                val (ok, on) = device.setTorch(intent.state)
                if (!ok) {
                    ExecutionResult(
                        false,
                        if (hi) "Is device par flashlight available nahi hai." else "Flashlight is not available on this device.",
                        category = "DEVICE"
                    )
                } else {
                    val msg = if (on) {
                        if (hi) "Torch chalu kar di hai." else "Flashlight turned on."
                    } else {
                        if (hi) "Torch band kar di hai." else "Flashlight turned off."
                    }
                    ExecutionResult(true, msg, category = "DEVICE")
                }
            }

            is XyroIntent.Volume -> {
                val (ok, pct) = device.adjustVolume(intent.action, intent.percent)
                val msg = when {
                    !ok -> if (hi) "Volume adjust nahi ho saka." else "Could not adjust volume."
                    intent.action == AdjustAction.MUTE -> if (hi) "Phone mute kar diya hai." else "Media volume muted."
                    else -> if (hi) "Volume ab $pct% par set hai." else "Volume set to $pct%."
                }
                ExecutionResult(ok, msg, category = "DEVICE")
            }

            is XyroIntent.Brightness -> {
                if (!device.canWriteSettings()) {
                    device.openWriteSettingsPermission()
                    return ExecutionResult(
                        false,
                        if (hi) "Brightness badalne ke liye 'Modify system settings' permission enable karein." else "Please grant 'Modify system settings' permission to control brightness.",
                        category = "DEVICE",
                        actionHint = "WRITE_SETTINGS"
                    )
                }
                val (ok, pct) = device.adjustBrightness(intent.action, intent.percent)
                val msg = if (ok) {
                    if (hi) "Brightness ab $pct% par set hai." else "Brightness set to $pct%."
                } else {
                    if (hi) "Brightness update nahi ho saki." else "Could not update brightness."
                }
                ExecutionResult(ok, msg, category = "DEVICE")
            }

            is XyroIntent.SetDnd -> {
                val (ok, enabled) = device.setDnd(intent.state)
                val msg = if (!ok) {
                    if (hi) "DND control ke liye Do Not Disturb access enable karein." else "Please enable Do Not Disturb access for Xyro."
                } else if (enabled) {
                    if (hi) "Do Not Disturb chalu kar diya hai." else "Do Not Disturb enabled."
                } else {
                    if (hi) "Do Not Disturb band kar diya hai." else "Do Not Disturb disabled."
                }
                ExecutionResult(ok, msg, category = "SETTINGS")
            }

            is XyroIntent.SetAutoRotate -> {
                if (!device.canWriteSettings()) {
                    device.openWriteSettingsPermission()
                    return ExecutionResult(
                        false,
                        if (hi) "Auto-rotate ke liye Modify system settings permission allow karein." else "Please allow Modify system settings for auto-rotate.",
                        category = "SETTINGS"
                    )
                }
                val ok = device.setAutoRotate(intent.state)
                ExecutionResult(
                    ok,
                    if (hi) "Auto-rotate update kar diya hai." else "Auto-rotate setting updated.",
                    category = "SETTINGS"
                )
            }

            is XyroIntent.OpenSetting -> {
                val ok = device.openSetting(intent.target)
                val label = if (hi) intent.target.displayHi else intent.target.displayEn
                val suffix = when (intent.requestedState) {
                    ToggleState.ON -> if (hi) " — panel khol diya hai, yahan se ON karein." else " — panel opened so you can turn it ON."
                    ToggleState.OFF -> if (hi) " — panel khol diya hai, yahan se OFF karein." else " — panel opened so you can turn it OFF."
                    else -> if (hi) " settings khol di hain." else " settings opened."
                }
                ExecutionResult(ok, "$label$suffix", category = "SETTINGS")
            }

            is XyroIntent.SetAlarm -> {
                val ok = device.setAlarm(intent.hour24, intent.minute, intent.label, intent.daysFromNow)
                val timeText = String.format(Locale.ROOT, "%02d:%02d", intent.hour24, intent.minute)
                val dayHi = if (intent.daysFromNow > 0) "kal " else ""
                val dayEn = if (intent.daysFromNow > 0) "tomorrow " else ""
                val msg = if (ok) {
                    if (hi) "${dayHi}$timeText baje ka alarm (${intent.label}) set karne ke liye Clock khol diya hai."
                    else "Opening Clock to set ${dayEn}alarm at $timeText (${intent.label})."
                } else {
                    if (hi) "Alarm app nahi mili." else "No alarm app found on this device."
                }
                ExecutionResult(ok, msg, category = "TIME")
            }

            is XyroIntent.SetTimer -> {
                val ok = device.setTimer(intent.seconds, intent.label)
                val msg = if (ok) {
                    if (hi) "${intent.seconds} second ka timer set kar raha hoon." else "Setting a ${intent.seconds}-second timer."
                } else {
                    if (hi) "Timer app nahi mili." else "No timer app found."
                }
                ExecutionResult(ok, msg, category = "TIME")
            }

            is XyroIntent.OpenApp -> {
                val (ok, label) = device.openApp(intent.appQuery)
                val msg = if (ok) {
                    if (hi) "$label khol raha hoon." else "Opening $label."
                } else {
                    if (hi) "'${intent.appQuery}' app phone me nahi mili." else "I couldn't find an app matching '${intent.appQuery}'."
                }
                ExecutionResult(ok, msg, category = "APPS")
            }

            XyroIntent.CloseApp -> runAccessibility(hi) {
                it.goHome()
                ExecutionResult(
                    true,
                    if (hi) "App band karke home screen par aa gaya hoon." else "Closed active app and returned to Home.",
                    category = "AUTOMATION"
                )
            }

            XyroIntent.GoHome -> runAccessibility(hi) {
                val ok = it.goHome()
                ExecutionResult(ok, if (hi) "Home screen par ja raha hoon." else "Going Home.", category = "AUTOMATION")
            }

            XyroIntent.GoBack -> runAccessibility(hi) {
                val ok = it.goBack()
                ExecutionResult(ok, if (hi) "Peeche ja raha hoon." else "Navigating back.", category = "AUTOMATION")
            }

            XyroIntent.OpenRecents -> runAccessibility(hi) {
                val ok = it.openRecents()
                ExecutionResult(ok, if (hi) "Recent apps khol di hain." else "Opened recent apps.", category = "AUTOMATION")
            }

            XyroIntent.OpenNotifications -> runAccessibility(hi) {
                val ok = it.openNotifications()
                ExecutionResult(ok, if (hi) "Notification panel khol diya hai." else "Opened notifications.", category = "AUTOMATION")
            }

            XyroIntent.OpenQuickSettings -> runAccessibility(hi) {
                val ok = it.openQuickSettings()
                ExecutionResult(ok, if (hi) "Quick settings khol di hain." else "Opened quick settings.", category = "AUTOMATION")
            }

            XyroIntent.LockScreen -> runAccessibility(hi) {
                val ok = it.lockScreen()
                ExecutionResult(
                    ok,
                    if (ok) (if (hi) "Screen lock kar di hai." else "Screen locked.")
                    else (if (hi) "Screen lock Android 9+ par supported hai." else "Lock screen requires Android 9+."),
                    category = "AUTOMATION"
                )
            }

            XyroIntent.TakeScreenshot -> runAccessibility(hi) {
                val ok = it.takeScreenshot()
                ExecutionResult(
                    ok,
                    if (ok) (if (hi) "Screenshot le liya hai." else "Screenshot captured.")
                    else (if (hi) "Screenshot Android 9+ par supported hai." else "Screenshot requires Android 9+."),
                    category = "AUTOMATION"
                )
            }

            XyroIntent.ReadScreen -> runAccessibility(hi) {
                val content = it.readScreenText()
                if (content.isBlank()) {
                    ExecutionResult(
                        false,
                        if (hi) "Is screen par padhne layak koi text nahi mila." else "I couldn't find readable text on this screen.",
                        category = "SCREEN"
                    )
                } else {
                    ExecutionResult(
                        true,
                        if (hi) "Screen par ye dikh raha hai: $content" else "On your screen: $content",
                        category = "SCREEN"
                    )
                }
            }

            is XyroIntent.Scroll -> runAccessibility(hi) {
                val ok = it.scroll(intent.direction)
                val dirLabel = when (intent.direction) {
                    ScrollDirection.DOWN -> if (hi) "niche" else "down"
                    ScrollDirection.UP -> if (hi) "upar" else "up"
                    ScrollDirection.LEFT -> if (hi) "baaye" else "left"
                    ScrollDirection.RIGHT -> if (hi) "daaye" else "right"
                    ScrollDirection.TOP -> if (hi) "sabse upar" else "to top"
                    ScrollDirection.BOTTOM -> if (hi) "sabse niche" else "to bottom"
                }
                ExecutionResult(
                    ok,
                    if (ok) (if (hi) "$dirLabel scroll kar diya." else "Scrolled $dirLabel.")
                    else (if (hi) "Is screen par scroll nahi ho sakta." else "Nothing scrollable on this screen."),
                    category = "AUTOMATION"
                )
            }

            is XyroIntent.TapText -> runAccessibility(hi) {
                val ok = it.tapByText(intent.targetText)
                ExecutionResult(
                    ok,
                    if (ok) (if (hi) "'${intent.targetText}' par tap kar diya." else "Tapped '${intent.targetText}'.")
                    else (if (hi) "Screen par '${intent.targetText}' nahi mila." else "Could not find '${intent.targetText}' on screen."),
                    category = "AUTOMATION"
                )
            }

            is XyroIntent.CallContact -> {
                val matches = device.findContacts(intent.query)
                if (matches.isEmpty()) {
                    ExecutionResult(
                        false,
                        if (hi) "'${intent.query}' contact nahi mila. Contacts permission check karein ya number bolein." else "No contact found for '${intent.query}'. Check Contacts permission or say the number.",
                        category = "CALLS"
                    )
                } else {
                    val best = matches.first()
                    ExecutionResult(
                        true,
                        if (hi) "${best.name} (${best.phoneNumber}) ko call lagane ke liye confirm karein." else "Confirm calling ${best.name} (${best.phoneNumber})?",
                        category = "CALLS",
                        requiresConfirmation = true,
                        confirmPayload = ConfirmPayload.Call(best.name, best.phoneNumber)
                    )
                }
            }

            is XyroIntent.SendMessage -> {
                val match = device.findContacts(intent.recipient).firstOrNull()
                val label = match?.name ?: intent.recipient
                val ok = if (intent.viaWhatsApp) {
                    device.openWhatsAppMessage(match?.phoneNumber ?: intent.recipient.takeIf { it.any(Char::isDigit) }, intent.body)
                } else {
                    device.openSms(match?.phoneNumber ?: intent.recipient, intent.body)
                }
                val appLabel = if (intent.viaWhatsApp) "WhatsApp" else if (hi) "message app" else "Messages"
                ExecutionResult(
                    ok,
                    if (hi) "$label ke liye $appLabel khol di hai." else "Opening $appLabel for $label.",
                    category = "CALLS"
                )
            }

            is XyroIntent.HabitAdd -> {
                db.addHabit(intent.title)
                ExecutionResult(
                    true,
                    if (hi) "Nayi habit '${intent.title}' add ho gayi hai!" else "Added habit '${intent.title}'.",
                    category = "HABITS",
                    openTabHint = "PLANNER"
                )
            }

            is XyroIntent.HabitComplete -> {
                val updated = db.completeHabitByQuery(intent.query)
                if (updated != null) {
                    ExecutionResult(
                        true,
                        if (hi) "Shabash! '${updated.title}' complete — streak ab ${updated.streak} din!" else "Nice! Completed '${updated.title}' — ${updated.streak}-day streak!",
                        category = "HABITS",
                        openTabHint = "PLANNER"
                    )
                } else {
                    ExecutionResult(
                        false,
                        if (hi) "Is naam ki koi pending habit nahi mili." else "No pending habit matched '${intent.query}'.",
                        category = "HABITS",
                        openTabHint = "PLANNER"
                    )
                }
            }

            XyroIntent.HabitList -> {
                val habits = db.getHabits()
                val summary = if (habits.isEmpty()) {
                    if (hi) "Abhi koi habit add nahi hai." else "No habits yet."
                } else {
                    habits.joinToString("\n") { h ->
                        val mark = if (h.completedToday) "✓" else "○"
                        "$mark ${h.title} (${h.streak}d streak)"
                    }
                }
                ExecutionResult(true, summary, category = "HABITS", openTabHint = "PLANNER")
            }

            is XyroIntent.TaskAdd -> {
                db.addTask(intent.title, intent.dueLabel, intent.priority)
                ExecutionResult(
                    true,
                    if (hi) "Task '${intent.title}' (${intent.dueLabel}) add kar diya hai." else "Task '${intent.title}' added for ${intent.dueLabel}.",
                    category = "TASKS",
                    openTabHint = "PLANNER"
                )
            }

            is XyroIntent.TaskComplete -> {
                val updated = db.completeTaskByQuery(intent.query)
                if (updated != null) {
                    ExecutionResult(
                        true,
                        if (hi) "Task '${updated.title}' done mark kar diya hai." else "Marked '${updated.title}' complete.",
                        category = "TASKS",
                        openTabHint = "PLANNER"
                    )
                } else {
                    ExecutionResult(
                        false,
                        if (hi) "Koi pending task match nahi hua." else "No pending task matched '${intent.query}'.",
                        category = "TASKS",
                        openTabHint = "PLANNER"
                    )
                }
            }

            XyroIntent.TaskList -> {
                val pending = db.getTasks().filter { !it.completed }
                val summary = if (pending.isEmpty()) {
                    if (hi) "Sab tasks complete hain! Badhiya kaam." else "All tasks are done!"
                } else {
                    pending.joinToString("\n") { "• ${it.title} [${it.dueLabel}]" }
                }
                ExecutionResult(true, summary, category = "TASKS", openTabHint = "PLANNER")
            }

            is XyroIntent.CalendarAdd -> {
                val id = db.addEvent(intent.title, intent.timeLabel, intent.triggerAtMillis)
                val scheduled = intent.triggerAtMillis?.let { ts ->
                    device.scheduleReminder(
                        requestCode = (id and 0x7FFFFFFF).toInt(),
                        title = intent.title,
                        body = if (hi) "Yaad dilaya: ${intent.title} (${intent.timeLabel})" else "Reminder: ${intent.title} (${intent.timeLabel})",
                        triggerAtMillis = ts
                    )
                } ?: false
                val msg = when {
                    scheduled && hi -> "Done! '${intent.title}' (${intent.timeLabel}) ka reminder alarm set kar diya hai."
                    scheduled -> "Done! Reminder set for '${intent.title}' (${intent.timeLabel})."
                    hi -> "Calendar event '${intent.title}' (${intent.timeLabel}) save ho gaya hai."
                    else -> "Saved '${intent.title}' to calendar for ${intent.timeLabel}."
                }
                ExecutionResult(
                    true,
                    msg,
                    category = "CALENDAR",
                    openTabHint = if (scheduled) null else "PLANNER"
                )
            }

            XyroIntent.CalendarList -> {
                val events = db.getEvents()
                val summary = if (events.isEmpty()) {
                    if (hi) "Abhi calendar khaali hai." else "No upcoming events."
                } else {
                    events.joinToString("\n") { "📅 ${it.title} — ${it.timeLabel}" }
                }
                ExecutionResult(true, summary, category = "CALENDAR", openTabHint = "PLANNER")
            }

            is XyroIntent.MapAction -> {
                val ok = device.openMaps(intent.destination, intent.navigate)
                val msg = if (intent.navigate) {
                    if (hi) "${intent.destination} ke liye navigation shuru kar raha hoon." else "Starting navigation to ${intent.destination}."
                } else {
                    if (hi) "Maps par '${intent.destination}' dikha raha hoon." else "Showing '${intent.destination}' on Maps."
                }
                ExecutionResult(ok, msg, category = "MAPS")
            }

            is XyroIntent.WebBrowse -> {
                val ok = device.openUrl(intent.url)
                ExecutionResult(
                    ok,
                    if (hi) "${intent.url} khol raha hoon." else "Opening ${intent.url}.",
                    category = "WEB"
                )
            }

            is XyroIntent.WebResearch -> {
                val ok = device.openResearch(intent.query, intent.source)
                val sourceName = when (intent.source) {
                    ResearchSource.YOUTUBE -> "YouTube"
                    ResearchSource.WIKIPEDIA -> "Wikipedia"
                    ResearchSource.GOOGLE -> "Google"
                }
                val msg = if (hi) {
                    "$sourceName par '${intent.query}' search kar raha hoon."
                } else {
                    "Searching $sourceName for '${intent.query}'."
                }
                ExecutionResult(ok, msg, category = "RESEARCH")
            }

            XyroIntent.ShowTimeDate -> {
                val now = SimpleDateFormat("hh:mm a, EEE dd MMM yyyy", Locale.ROOT).format(Date())
                ExecutionResult(
                    true,
                    if (hi) "Abhi samay hai: $now" else "It's currently $now.",
                    category = "TIME"
                )
            }

            XyroIntent.ShowBattery -> {
                val (pct, charging) = device.getBatteryLevel()
                val status = if (charging) {
                    if (hi) "charging par hai" else "charging"
                } else {
                    if (hi) "battery par hai" else "on battery"
                }
                ExecutionResult(
                    true,
                    if (hi) "Battery $pct% hai aur phone $status." else "Battery is at $pct% ($status).",
                    category = "DEVICE",
                    openTabHint = "CONTROLS"
                )
            }

            XyroIntent.MuteAssistant -> ExecutionResult(
                true,
                if (hi) "Thik hai, main mute ho raha hoon. Jab unmute bologe tabhi sununga." else "Muted. I'll ignore commands until you say 'unmute Xyro'.",
                category = "MUTE",
                actionHint = "MUTE_ASSISTANT"
            )

            XyroIntent.UnmuteAssistant -> ExecutionResult(
                true,
                if (hi) "Wapas aa gaya! Boliye kya madad karoon?" else "I'm listening again! How can I help?",
                category = "UNMUTE",
                actionHint = "UNMUTE_ASSISTANT"
            )

            XyroIntent.ReelNext -> runAccessibility(hi) {
                val ok = it.nextReel()
                ExecutionResult(
                    ok,
                    if (ok) (if (hi) "Agla reel" else "Next") else (if (hi) "Swipe nahi ho saka." else "Could not swipe next."),
                    category = "REELS"
                )
            }

            XyroIntent.ReelPrevious -> runAccessibility(hi) {
                val ok = it.previousReel()
                ExecutionResult(
                    ok,
                    if (ok) (if (hi) "Pichla reel" else "Previous") else (if (hi) "Peeche swipe nahi ho saka." else "Could not swipe previous."),
                    category = "REELS"
                )
            }

            XyroIntent.ReelLike -> runAccessibility(hi) {
                val ok = it.likeCurrentReel()
                ExecutionResult(
                    ok,
                    if (ok) (if (hi) "Like kar diya" else "Liked") else (if (hi) "Like button nahi mila." else "Could not like this."),
                    category = "REELS"
                )
            }

            is XyroIntent.ReelComment -> runAccessibility(hi) {
                val ok = if (intent.open) it.openComments() else it.closeComments()
                val msg = if (intent.open) {
                    if (ok) (if (hi) "Comments khol diye" else "Comments") else (if (hi) "Comment button nahi mila." else "Comment button not found.")
                } else {
                    if (ok) (if (hi) "Comments band" else "Comments closed") else (if (hi) "Back nahi ho saka." else "Could not close comments.")
                }
                ExecutionResult(ok, msg, category = "REELS")
            }

            is XyroIntent.ReelShare -> runAccessibility(hi) {
                val ok = it.shareCurrentReel(intent.targetApp)
                val dest = intent.targetApp?.replaceFirstChar { c -> c.titlecase(Locale.ROOT) }
                val msg = when {
                    !ok -> if (hi) "Share button nahi mila." else "Share button not found."
                    dest != null -> if (hi) "$dest par share khol diya" else "Sharing to $dest"
                    else -> if (hi) "Share khol diya" else "Share menu opened"
                }
                ExecutionResult(ok, msg, category = "REELS")
            }

            XyroIntent.ReelSave -> runAccessibility(hi) {
                val ok = it.saveCurrentReel()
                ExecutionResult(
                    ok,
                    if (ok) (if (hi) "Save kar diya" else "Saved") else (if (hi) "Save button nahi mila." else "Save button not found."),
                    category = "REELS"
                )
            }

            XyroIntent.ReelFollow -> runAccessibility(hi) {
                val ok = it.followOrSubscribe()
                ExecutionResult(
                    ok,
                    if (ok) (if (hi) "Follow kar diya" else "Followed") else (if (hi) "Follow/Subscribe button nahi mila." else "Follow button not found."),
                    category = "REELS"
                )
            }

            XyroIntent.MediaPlayPause -> runAccessibility(hi) {
                val ok = it.playPauseMedia()
                ExecutionResult(
                    ok,
                    if (ok) (if (hi) "Done" else "Done") else (if (hi) "Play/Pause nahi ho saka." else "Could not toggle playback."),
                    category = "REELS"
                )
            }

            XyroIntent.SkipAdNow -> runAccessibility(hi) {
                val ok = it.skipAdNow()
                ExecutionResult(
                    ok,
                    if (ok) (if (hi) "Ad skip kar diya" else "Ad skipped") else (if (hi) "Abhi koi skip karne wala ad nahi mila." else "No skippable ad found right now."),
                    category = "ADS"
                )
            }

            is XyroIntent.SetAutoSkipAds -> {
                prefs?.autoSkipAds = intent.enabled
                val accOn = XyroAccessibilityService.isEnabled()
                val msg = if (intent.enabled) {
                    if (accOn) {
                        if (hi) "Auto-skip ads ON! YouTube, Instagram aur Facebook par ads skip honge."
                        else "Auto-skip ads enabled for YouTube, Instagram, and Facebook."
                    } else {
                        if (hi) "Auto-skip ON kar diya. Ads skip karne ke liye Accessibility Service enable karein."
                        else "Auto-skip enabled. Turn on Xyro Accessibility Service to skip ads automatically."
                    }
                } else {
                    if (hi) "Auto-skip ads band kar diya hai." else "Auto-skip ads turned off."
                }
                ExecutionResult(
                    true,
                    msg,
                    category = "ADS",
                    actionHint = if (intent.enabled && !accOn) "ACCESSIBILITY" else null
                )
            }

            XyroIntent.Greeting -> ExecutionResult(
                true,
                if (hi) "Namaste! Main Xyro hoon. Boliye aaj kya madad karoon? (Jaise: 'light chalu kar do', 'WhatsApp kholo', 'Mummy ko call karo')"
                else "Hey! I'm Xyro — your offline Hindi, English & Hinglish AI agent. Try 'turn on torch', 'open WhatsApp', or 'add habit read 20 min'.",
                category = "CHAT"
            )

            XyroIntent.Help -> ExecutionResult(
                true,
                if (hi) "Main ye kar sakta hoon:\n• Torch: 'light chalu kar do'\n• Settings: 'wifi kholo', 'volume badhao', 'brightness 60%'\n• Apps & Scroll: 'YouTube kholo', 'niche scroll karo', 'home jao'\n• Calls: 'Mummy ko call karo'\n• Planner: 'habit jodo', 'task add karo', 'kal meeting jodo'\n• Maps & Research: 'Taj Mahal ka rasta', 'Python kya hai'"
                else "I can help with:\n• Torch & Controls: 'torch on', 'volume 80%', 'brightness down'\n• Settings: 'open wifi', 'dnd on', 'bluetooth settings'\n• Automation: 'open Instagram', 'scroll down', 'tap send', 'go back'\n• Calls: 'call Mom', 'message Rahul hello'\n• Planner: 'add habit water', 'add task study', 'schedule meeting 5 pm'\n• Maps & Research: 'navigate to Delhi', 'search quantum physics'",
                category = "HELP"
            )

            is XyroIntent.Unknown -> ExecutionResult(
                false,
                if (hi) "'${intent.rawText}' samajh nahi aaya. 'help' bolein ya try karein: 'light chalu kar do', 'wifi kholo', 'niche scroll karo'."
                else "I didn't recognize '${intent.rawText}'. Say 'help' or try 'light chalu kar do', 'open Wi-Fi', or 'add task buy milk'.",
                category = "UNKNOWN"
            )
        }
    }

    private fun runAccessibility(
        hi: Boolean,
        block: (XyroAccessibilityService) -> ExecutionResult
    ): ExecutionResult {
        val svc = XyroAccessibilityService.instance
            ?: return ExecutionResult(
                false,
                if (hi) "App control aur scroll ke liye Settings me Xyro Accessibility Service enable karein."
                else "Enable Xyro Accessibility Service to scroll, tap, close apps, and navigate.",
                category = "AUTOMATION",
                actionHint = "ACCESSIBILITY"
            )
        return block(svc)
    }
}
