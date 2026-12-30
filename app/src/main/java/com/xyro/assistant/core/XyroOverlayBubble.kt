package com.xyro.assistant.core

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.xyro.assistant.ui.MainActivity
import kotlin.math.abs

/**
 * Draggable floating status pill with live ambient GLOW over other apps:
 * - BLUE pulsing glow when listening ("Sun raha hai...")
 * - YELLOW/GOLD pulsing glow when speaking ("Bol raha hai...")
 * - ROSE static glow when muted
 * Tap opens Xyro; long-press toggles Mute/Unmute instantly right over Reels/YouTube.
 */
class XyroOverlayBubble(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootFrame: FrameLayout? = null
    private var glowView: View? = null
    private var pillContainer: LinearLayout? = null
    private var dotView: View? = null
    private var labelView: TextView? = null
    private var pulseAnim: ObjectAnimator? = null

    fun canDraw(): Boolean = Settings.canDrawOverlays(context)

    fun showOrUpdate(state: HandsFreeState, textOverride: String? = null) {
        mainHandler.post {
            try {
                if (!XyroPrefs(context).overlayBubbleEnabled || !canDraw() || state == HandsFreeState.STOPPED) {
                    hideInternal()
                    return@post
                }
                if (rootFrame == null) {
                    createBubble()
                }
                applyStateVisuals(state, textOverride)
            } catch (t: Throwable) {
                XyroCrashGuard.record(context, "OverlayBubble", t)
            }
        }
    }

    fun hide() {
        mainHandler.post { hideInternal() }
    }

    private fun hideInternal() {
        pulseAnim?.cancel()
        pulseAnim = null
        val view = rootFrame ?: return
        try {
            windowManager.removeView(view)
        } catch (_: Throwable) {
        }
        rootFrame = null
        glowView = null
        pillContainer = null
        dotView = null
        labelView = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createBubble() {
        val dp = context.resources.displayMetrics.density
        val padH = (13 * dp).toInt()
        val padV = (7 * dp).toInt()
        val dotSize = (10 * dp).toInt()
        val haloMargin = (10 * dp).toInt()

        val frame = FrameLayout(context)

        // Outer luminous ambient glow halo behind the pill
        val glow = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(Color.parseColor("#5538BDF8"))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                marginEnd = (7 * dp).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#38BDF8"))
            }
        }

        val label = TextView(context).apply {
            text = "Xyro"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 11f
        }

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(Color.parseColor("#EE0B1120"))
                setStroke((1.8f * dp).toInt(), Color.parseColor("#38BDF8"))
            }
            setPadding(padH, padV, padH, padV)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                setMargins(haloMargin, haloMargin, haloMargin, haloMargin)
            }
            addView(dot)
            addView(label)
        }

        frame.addView(glow)
        frame.addView(pill)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (14 * dp).toInt()
            y = (104 * dp).toInt()
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var downTime = 0L
        var moved = false

        frame.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    downTime = System.currentTimeMillis()
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    params.x = initX + dx
                    params.y = initY + dy
                    runCatching { windowManager.updateViewLayout(frame, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val heldMs = System.currentTimeMillis() - downTime
                    if (!moved) {
                        if (heldMs >= 500L) {
                            // Long press: instant Mute/Unmute right over any app
                            val prefs = XyroPrefs(context)
                            XyroWakeWordService.setMuted(context, !prefs.assistantMuted)
                        } else {
                            val open = Intent(context, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            }
                            runCatching { context.startActivity(open) }
                        }
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(frame, params)
        rootFrame = frame
        glowView = glow
        pillContainer = pill
        dotView = dot
        labelView = label
    }

    private fun applyStateVisuals(state: HandsFreeState, textOverride: String?) {
        val (dotHex, strokeHex, glowHex, label, shouldPulse) = when (state) {
            HandsFreeState.AWAKE_COMMAND -> Penta("#38BDF8", "#2563EB", "#992563EB", "Sun raha hai...", true)
            HandsFreeState.SLEEPING_WAKE -> Penta("#60A5FA", "#38BDF8", "#7038BDF8", "ON • Listening", true)
            HandsFreeState.SPEAKING -> Penta("#FACC15", "#F59E0B", "#AAFACC15", "Bol raha hai...", true)
            HandsFreeState.MUTED -> Penta("#F43F5E", "#F43F5E", "#55F43F5E", "Muted", false)
            HandsFreeState.PAUSED -> Penta("#F59E0B", "#64748B", "#3364748B", "Paused", false)
            HandsFreeState.STOPPED -> Penta("#64748B", "#334155", "#00000000", "Off", false)
        }
        val dp = context.resources.displayMetrics.density
        (dotView?.background as? GradientDrawable)?.setColor(Color.parseColor(dotHex))
        (pillContainer?.background as? GradientDrawable)?.setStroke((1.8f * dp).toInt(), Color.parseColor(strokeHex))
        (glowView?.background as? GradientDrawable)?.setColor(Color.parseColor(glowHex))
        labelView?.text = textOverride ?: label

        pulseAnim?.cancel()
        val gv = glowView ?: return
        if (shouldPulse) {
            pulseAnim = ObjectAnimator.ofPropertyValuesHolder(
                gv,
                PropertyValuesHolder.ofFloat(View.ALPHA, 0.35f, 1.0f),
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f, 1.08f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1.18f)
            ).apply {
                duration = if (state == HandsFreeState.SPEAKING) 480L else 850L
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                start()
            }
        } else {
            gv.alpha = 0.65f
            gv.scaleX = 1.0f
            gv.scaleY = 1.0f
        }
    }

    private data class Penta<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
}
