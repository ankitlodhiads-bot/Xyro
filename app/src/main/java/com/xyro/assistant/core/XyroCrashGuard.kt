package com.xyro.assistant.core

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Safe error logger so voice/audio issues on specific OEM phones are captured
 * instead of silently disappearing or crashing the app.
 */
object XyroCrashGuard {
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

    fun record(context: Context, tag: String, error: Throwable) {
        runCatching {
            val prefs = XyroPrefs(context)
            val stamp = fmt.format(Date())
            val msg = "[$stamp] $tag: ${error.javaClass.simpleName}: ${error.message ?: "no message"}"
            prefs.lastErrorLog = msg
        }
    }

    fun recordMessage(context: Context, tag: String, message: String) {
        runCatching {
            val prefs = XyroPrefs(context)
            val stamp = fmt.format(Date())
            prefs.lastErrorLog = "[$stamp] $tag: $message"
        }
    }
}
