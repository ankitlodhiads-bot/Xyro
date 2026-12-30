package com.xyro.assistant.core

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.xyro.assistant.model.AdjustAction
import com.xyro.assistant.model.ContactMatch
import com.xyro.assistant.model.ResearchSource
import com.xyro.assistant.model.SettingTarget
import com.xyro.assistant.model.ToggleState
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Handles native Android hardware controls, system settings panels, app launching,
 * contact lookup, phone calls, SMS, alarms, timers, maps, and web research.
 */
class DeviceController(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Volatile
    private var torchEnabled: Boolean = false

    private val torchCameraId: String? by lazy {
        try {
            cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: Exception) {
            null
        }
    }

    init {
        try {
            cameraManager.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == torchCameraId) {
                        torchEnabled = enabled
                    }
                }
            }, null)
        } catch (_: Exception) {
            // Safe fallback on emulators / devices without flash
        }
    }

    fun isTorchOn(): Boolean = torchEnabled

    fun setTorch(requested: ToggleState): Pair<Boolean, Boolean> {
        val camId = torchCameraId ?: return false to torchEnabled
        val targetState = when (requested) {
            ToggleState.ON -> true
            ToggleState.OFF -> false
            ToggleState.TOGGLE -> !torchEnabled
        }
        return try {
            cameraManager.setTorchMode(camId, targetState)
            torchEnabled = targetState
            true to targetState
        } catch (_: Exception) {
            false to torchEnabled
        }
    }

    fun adjustVolume(action: AdjustAction, percent: Int?): Pair<Boolean, Int> {
        return try {
            val stream = AudioManager.STREAM_MUSIC
            val max = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)
            val current = audioManager.getStreamVolume(stream)
            val target = when (action) {
                AdjustAction.UP -> (current + (max / 6).coerceAtLeast(1)).coerceAtMost(max)
                AdjustAction.DOWN -> (current - (max / 6).coerceAtLeast(1)).coerceAtLeast(0)
                AdjustAction.MAX -> max
                AdjustAction.MIN, AdjustAction.MUTE -> 0
                AdjustAction.UNMUTE -> if (current == 0) (max * 0.5f).roundToInt() else current
                AdjustAction.SET_PERCENT -> ((percent ?: 50).coerceIn(0, 100) * max / 100f).roundToInt()
            }
            audioManager.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
            val pct = (target * 100f / max).roundToInt()
            true to pct
        } catch (_: Exception) {
            false to 0
        }
    }

    fun canWriteSettings(): Boolean = Settings.System.canWrite(context)

    fun openWriteSettingsPermission() {
        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun adjustBrightness(action: AdjustAction, percent: Int?): Pair<Boolean, Int> {
        if (!canWriteSettings()) {
            return false to -1
        }
        return try {
            val cr = context.contentResolver
            Settings.System.putInt(
                cr,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val current = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
            val target = when (action) {
                AdjustAction.UP -> (current + 45).coerceAtMost(255)
                AdjustAction.DOWN -> (current - 45).coerceAtLeast(10)
                AdjustAction.MAX -> 255
                AdjustAction.MIN, AdjustAction.MUTE -> 15
                AdjustAction.UNMUTE -> 128
                AdjustAction.SET_PERCENT -> ((percent ?: 60).coerceIn(5, 100) * 255 / 100f).roundToInt()
            }
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, target)
            val pct = (target * 100f / 255f).roundToInt()
            true to pct
        } catch (_: Exception) {
            false to -1
        }
    }

    fun setAutoRotate(state: ToggleState): Boolean {
        if (!canWriteSettings()) return false
        return try {
            val current = Settings.System.getInt(
                context.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                0
            ) == 1
            val target = when (state) {
                ToggleState.ON -> true
                ToggleState.OFF -> false
                ToggleState.TOGGLE -> !current
            }
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                if (target) 1 else 0
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    fun setDnd(state: ToggleState): Pair<Boolean, Boolean> {
        if (!notificationManager.isNotificationPolicyAccessGranted) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
            return false to false
        }
        val currentOn = notificationManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        val targetOn = when (state) {
            ToggleState.ON -> true
            ToggleState.OFF -> false
            ToggleState.TOGGLE -> !currentOn
        }
        val filter = if (targetOn) {
            NotificationManager.INTERRUPTION_FILTER_PRIORITY
        } else {
            NotificationManager.INTERRUPTION_FILTER_ALL
        }
        notificationManager.setInterruptionFilter(filter)
        return true to targetOn
    }

    fun openSetting(target: SettingTarget): Boolean {
        val action = when (target) {
            SettingTarget.WIFI -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI
                else Settings.ACTION_WIFI_SETTINGS
            }
            SettingTarget.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
            SettingTarget.MOBILE_DATA -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                else Settings.ACTION_DATA_ROAMING_SETTINGS
            }
            SettingTarget.HOTSPOT -> Settings.ACTION_WIRELESS_SETTINGS
            SettingTarget.AIRPLANE_MODE -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            SettingTarget.LOCATION -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            SettingTarget.BATTERY -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            SettingTarget.DISPLAY -> Settings.ACTION_DISPLAY_SETTINGS
            SettingTarget.SOUND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_VOLUME
                else Settings.ACTION_SOUND_SETTINGS
            }
            SettingTarget.DND -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
            SettingTarget.AUTO_ROTATE -> Settings.ACTION_DISPLAY_SETTINGS
            SettingTarget.STORAGE -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            SettingTarget.APPS -> Settings.ACTION_APPLICATION_SETTINGS
            SettingTarget.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS
                } else {
                    Settings.ACTION_APP_NOTIFICATION_SETTINGS
                }
            }
            SettingTarget.ACCESSIBILITY -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            SettingTarget.SECURITY -> Settings.ACTION_SECURITY_SETTINGS
            SettingTarget.DATE_TIME -> Settings.ACTION_DATE_SETTINGS
            SettingTarget.LANGUAGE -> Settings.ACTION_LOCALE_SETTINGS
            SettingTarget.CAST -> Settings.ACTION_CAST_SETTINGS
            SettingTarget.NFC -> Settings.ACTION_NFC_SETTINGS
            SettingTarget.VPN -> Settings.ACTION_VPN_SETTINGS
            SettingTarget.DEVELOPER -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            SettingTarget.GENERAL -> Settings.ACTION_SETTINGS
        }

        val intent = Intent(action).apply {
            if (action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        }
        return tryStart(intent) || tryStart(Intent(Settings.ACTION_SETTINGS))
    }

    fun getBatteryLevel(): Pair<Int, Boolean> {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        return pct to charging
    }

    fun scheduleReminder(requestCode: Int, title: String, body: String, triggerAtMillis: Long): Boolean {
        return XyroReminderReceiver.schedule(context, requestCode, title, body, triggerAtMillis)
    }

    fun setAlarm(hour24: Int, minute: Int, label: String, daysFromNow: Int = 0): Boolean {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour24)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            if (daysFromNow > 0) {
                val cal = java.util.Calendar.getInstance().apply {
                    add(java.util.Calendar.DAY_OF_YEAR, daysFromNow)
                }
                putExtra(AlarmClock.EXTRA_DAYS, arrayListOf(cal.get(java.util.Calendar.DAY_OF_WEEK)))
            }
        }
        return tryStart(intent)
    }

    fun setTimer(seconds: Int, label: String): Boolean {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        }
        return tryStart(intent)
    }

    fun openApp(appQuery: String): Pair<Boolean, String> {
        val q = appQuery.trim().lowercase(Locale.ROOT)
        val aliasPackages = mapOf(
            "whatsapp" to "com.whatsapp",
            "youtube" to "com.google.android.youtube",
            "instagram" to "com.instagram.android",
            "insta" to "com.instagram.android",
            "facebook" to "com.facebook.katana",
            "fb" to "com.facebook.katana",
            "chrome" to "com.android.chrome",
            "google chrome" to "com.android.chrome",
            "browser" to "com.android.chrome",
            "google" to "com.google.android.googlequicksearchbox",
            "maps" to "com.google.android.apps.maps",
            "google maps" to "com.google.android.apps.maps",
            "map" to "com.google.android.apps.maps",
            "gmail" to "com.google.android.gm",
            "email" to "com.google.android.gm",
            "spotify" to "com.spotify.music",
            "telegram" to "org.telegram.messenger",
            "paytm" to "net.one97.paytm",
            "phonepe" to "com.phonepe.app",
            "gpay" to "com.google.android.apps.nbu.paisa.user",
            "google pay" to "com.google.android.apps.nbu.paisa.user",
            "zomato" to "com.application.zomato",
            "swiggy" to "in.swiggy.android",
            "flipkart" to "com.flipkart.android",
            "amazon" to "in.amazon.mShop.android.shopping",
            "playstore" to "com.android.vending",
            "play store" to "com.android.vending",
            "gallery" to "com.google.android.apps.photos",
            "photos" to "com.google.android.apps.photos",
            "google photos" to "com.google.android.apps.photos",
            "drive" to "com.google.android.apps.docs",
            "google drive" to "com.google.android.apps.docs",
            "google docs" to "com.google.android.apps.docs.editors.docs",
            "google keep" to "com.google.android.keep",
            "google meet" to "com.google.android.apps.tachyon",
            "google calendar" to "com.google.android.calendar",
            "google translate" to "com.google.android.apps.translate",
            "camera" to "com.android.camera",
            "calculator" to "com.google.android.calculator",
            "calendar" to "com.google.android.calendar",
            "clock" to "com.google.android.deskclock",
            "files" to "com.google.android.apps.nbu.files",
            "google files" to "com.google.android.apps.nbu.files",
            "contacts" to "com.google.android.contacts",
            "messages" to "com.google.android.apps.messaging",
            "settings" to "com.android.settings"
        )

        val pm = context.packageManager

        // Special intent for camera / settings / dialer so it works on all OEM ROMs
        when (q) {
            "camera" -> {
                if (tryStart(Intent("android.media.action.STILL_IMAGE_CAMERA"))) {
                    return true to "Camera"
                }
            }
            "phone", "dialer" -> {
                if (tryStart(Intent(Intent.ACTION_DIAL))) {
                    return true to "Phone"
                }
            }
            "settings" -> {
                if (openSetting(SettingTarget.GENERAL)) return true to "Settings"
            }
        }

        // Direct alias lookup
        aliasPackages[q]?.let { pkg ->
            pm.getLaunchIntentForPackage(pkg)?.let { intent ->
                if (tryStart(intent)) return true to q.replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
        }

        // Fuzzy scan across installed launcher apps
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val match = apps.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase(Locale.ROOT)
            label == q
        } ?: apps.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase(Locale.ROOT)
            label.contains(q) || q.contains(label)
        }

        if (match != null) {
            val pkg = match.activityInfo.packageName
            val label = match.loadLabel(pm).toString()
            pm.getLaunchIntentForPackage(pkg)?.let { intent ->
                if (tryStart(intent)) return true to label
            }
        }

        return false to appQuery
    }

    fun findContacts(query: String): List<ContactMatch> {
        val clean = query.trim()
        // If user spoke a raw phone number, return it immediately
        val digitsOnly = clean.replace(Regex("[^0-9+]"), "")
        if (digitsOnly.length >= 6 && digitsOnly.count { it.isDigit() } >= 6) {
            return listOf(ContactMatch(clean, digitsOnly))
        }

        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return emptyList()

        // Expand common Hinglish family aliases
        val terms = mutableListOf(clean.lowercase(Locale.ROOT))
        when (clean.lowercase(Locale.ROOT)) {
            "mummy", "maa", "mata", "ammi" -> terms.addAll(listOf("mom", "mother", "mummy", "maa"))
            "papa", "bapu", "pitaji", "abbu" -> terms.addAll(listOf("dad", "father", "papa"))
            "bhaiya", "bhai" -> terms.addAll(listOf("brother", "bhai", "bhaiya"))
            "didi", "behen" -> terms.addAll(listOf("sister", "didi"))
        }

        val matches = mutableListOf<ContactMatch>()
        val seen = mutableSetOf<String>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )

        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0) ?: continue
                    val number = c.getString(1) ?: continue
                    val lower = name.lowercase(Locale.ROOT)
                    if (terms.any { lower.contains(it) }) {
                        val key = "$name|$number"
                        if (seen.add(key)) {
                            matches.add(ContactMatch(name, number))
                        }
                    }
                    if (matches.size >= 5) break
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return matches
    }

    fun placeCall(phoneNumber: String): Boolean {
        val uri = Uri.parse("tel:${phoneNumber.trim()}")
        val hasCallPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val intent = Intent(if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri)
        return tryStart(intent)
    }

    fun openSms(recipientNumberOrName: String, body: String): Boolean {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(recipientNumberOrName)}")).apply {
            putExtra("sms_body", body)
        }
        return tryStart(intent)
    }

    fun openWhatsAppMessage(phoneNumber: String?, body: String): Boolean {
        val rawDigits = phoneNumber?.replace(Regex("[^0-9+]"), "").orEmpty()
        if (rawDigits.isNotEmpty()) {
            val waNumber = when {
                rawDigits.startsWith("+") -> rawDigits.removePrefix("+")
                rawDigits.length == 10 -> "91$rawDigits"
                else -> rawDigits
            }
            val url = "https://api.whatsapp.com/send?phone=${Uri.encode(waNumber)}&text=${Uri.encode(body)}"
            val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage("com.whatsapp")
            }
            if (tryStart(waIntent) || tryStart(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) {
                return true
            }
        }
        // Fallback: open WhatsApp share picker pre-filled with the message body
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, body)
            setPackage("com.whatsapp")
        }
        return tryStart(shareIntent) || openSms(phoneNumber.orEmpty(), body)
    }

    fun openMaps(destination: String, navigate: Boolean): Boolean {
        val uri = if (navigate) {
            Uri.parse("google.navigation:q=${Uri.encode(destination)}")
        } else {
            Uri.parse("geo:0,0?q=${Uri.encode(destination)}")
        }
        val mapIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.google.android.apps.maps")
        }
        if (tryStart(mapIntent)) return true
        // Fallback to browser Google Maps
        val webUri = Uri.parse("https://www.google.com/maps/search/?api=1&query=${Uri.encode(destination)}")
        return tryStart(Intent(Intent.ACTION_VIEW, webUri))
    }

    fun openUrl(url: String): Boolean = tryStart(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    fun openResearch(query: String, source: ResearchSource): Boolean {
        val url = when (source) {
            ResearchSource.YOUTUBE -> "https://www.youtube.com/results?search_query=${Uri.encode(query)}"
            ResearchSource.WIKIPEDIA -> "https://en.wikipedia.org/wiki/Special:Search?search=${Uri.encode(query)}"
            ResearchSource.GOOGLE -> "https://www.google.com/search?q=${Uri.encode(query)}"
        }
        return openUrl(url)
    }

    private fun tryStart(intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
