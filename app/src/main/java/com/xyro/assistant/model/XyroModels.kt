package com.xyro.assistant.model

enum class LanguageMode {
    ENGLISH,
    HINDI,
    HINGLISH
}

enum class ToggleState {
    ON,
    OFF,
    TOGGLE
}

enum class ScrollDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
    TOP,
    BOTTOM
}

enum class AdjustAction {
    UP,
    DOWN,
    SET_PERCENT,
    MUTE,
    UNMUTE,
    MAX,
    MIN
}

enum class SettingTarget(val displayEn: String, val displayHi: String) {
    WIFI("Wi-Fi", "वाई-फाई"),
    BLUETOOTH("Bluetooth", "ब्लूटूथ"),
    MOBILE_DATA("Mobile Data", "मोबाइल डेटा"),
    HOTSPOT("Hotspot & Tethering", "हॉटस्पॉट"),
    AIRPLANE_MODE("Airplane Mode", "एयरप्लेन मोड"),
    LOCATION("Location / GPS", "लोकेशन"),
    BATTERY("Battery & Power Saver", "बैटरी"),
    DISPLAY("Display & Dark Mode", "डिस्प्ले"),
    SOUND("Sound & Vibration", "साउंड"),
    DND("Do Not Disturb", "डू नॉट डिस्टर्ब"),
    AUTO_ROTATE("Auto-Rotate", "ऑटो रोटेट"),
    STORAGE("Storage", "स्टोरेज"),
    APPS("Apps", "ऐप्स"),
    NOTIFICATIONS("Notifications", "नोटिफिकेशन"),
    ACCESSIBILITY("Accessibility", "एक्सेसिबिलिटी"),
    SECURITY("Security & Privacy", "सिक्योरिटी"),
    DATE_TIME("Date & Time", "तारीख और समय"),
    LANGUAGE("Language", "भाषा"),
    CAST("Cast / Screen Mirror", "कास्ट"),
    NFC("NFC", "एनएफसी"),
    VPN("VPN", "वीपीएन"),
    DEVELOPER("Developer Options", "डेवलपर ऑप्शन"),
    GENERAL("Settings", "सेटिंग्स")
}

enum class ResearchSource {
    GOOGLE,
    YOUTUBE,
    WIKIPEDIA
}

sealed class XyroIntent {
    data class Torch(val state: ToggleState) : XyroIntent()
    data class Volume(val action: AdjustAction, val percent: Int? = null) : XyroIntent()
    data class Brightness(val action: AdjustAction, val percent: Int? = null) : XyroIntent()
    data class OpenSetting(val target: SettingTarget, val requestedState: ToggleState? = null) : XyroIntent()
    data class SetDnd(val state: ToggleState) : XyroIntent()
    data class SetAutoRotate(val state: ToggleState) : XyroIntent()
    data class SetAlarm(val hour24: Int, val minute: Int, val label: String, val daysFromNow: Int = 0) : XyroIntent()
    data class SetTimer(val seconds: Int, val label: String) : XyroIntent()

    data class OpenApp(val appQuery: String) : XyroIntent()
    data object CloseApp : XyroIntent()
    data object GoHome : XyroIntent()
    data object GoBack : XyroIntent()
    data object OpenRecents : XyroIntent()
    data object OpenNotifications : XyroIntent()
    data object OpenQuickSettings : XyroIntent()
    data object LockScreen : XyroIntent()
    data object TakeScreenshot : XyroIntent()
    data object ReadScreen : XyroIntent()
    data class Scroll(val direction: ScrollDirection) : XyroIntent()
    data class TapText(val targetText: String) : XyroIntent()

    data class CallContact(val query: String) : XyroIntent()
    data class SendMessage(val recipient: String, val body: String, val viaWhatsApp: Boolean = false) : XyroIntent()

    data class HabitAdd(val title: String) : XyroIntent()
    data class HabitComplete(val query: String) : XyroIntent()
    data object HabitList : XyroIntent()

    data class TaskAdd(val title: String, val dueLabel: String = "Today", val priority: String = "Normal") : XyroIntent()
    data class TaskComplete(val query: String) : XyroIntent()
    data object TaskList : XyroIntent()

    data class CalendarAdd(val title: String, val timeLabel: String = "Today", val triggerAtMillis: Long? = null) : XyroIntent()
    data object CalendarList : XyroIntent()

    data class MapAction(val destination: String, val navigate: Boolean) : XyroIntent()
    data class WebBrowse(val url: String) : XyroIntent()
    data class WebResearch(val query: String, val source: ResearchSource) : XyroIntent()

    data object ShowTimeDate : XyroIntent()
    data object ShowBattery : XyroIntent()
    data object MuteAssistant : XyroIntent()
    data object UnmuteAssistant : XyroIntent()

    // Reels / Shorts / Feed Controls & Auto-Skip Ads
    data object ReelNext : XyroIntent()
    data object ReelPrevious : XyroIntent()
    data object ReelLike : XyroIntent()
    data class ReelComment(val open: Boolean = true) : XyroIntent()
    data class ReelShare(val targetApp: String? = null) : XyroIntent()
    data object ReelSave : XyroIntent()
    data object ReelFollow : XyroIntent()
    data object MediaPlayPause : XyroIntent()
    data object SkipAdNow : XyroIntent()
    data class SetAutoSkipAds(val enabled: Boolean) : XyroIntent()

    data object Greeting : XyroIntent()
    data object Help : XyroIntent()
    data class Unknown(val rawText: String) : XyroIntent()
}

data class ParsedCommand(
    val rawText: String,
    val normalizedText: String,
    val detectedLanguage: LanguageMode,
    val intent: XyroIntent,
    val confidence: Float
)

data class ExecutionResult(
    val success: Boolean,
    val replyText: String,
    val spokenText: String = replyText,
    val category: String = "SYSTEM",
    val actionHint: String? = null,
    val openTabHint: String? = null,
    val requiresConfirmation: Boolean = false,
    val confirmPayload: ConfirmPayload? = null
)

sealed class ConfirmPayload {
    data class Call(val displayName: String, val phoneNumber: String) : ConfirmPayload()
}

data class HabitItem(
    val id: Long,
    val title: String,
    val streak: Int,
    val completedToday: Boolean
)

data class TaskItem(
    val id: Long,
    val title: String,
    val dueLabel: String,
    val priority: String,
    val completed: Boolean
)

data class CalendarEventItem(
    val id: Long,
    val title: String,
    val timeLabel: String,
    val triggerAtMillis: Long? = null
)

data class CommandHistoryItem(
    val id: Long,
    val userText: String,
    val replyText: String,
    val category: String,
    val language: String,
    val timestampMillis: Long
)

data class ContactMatch(
    val name: String,
    val phoneNumber: String
)
