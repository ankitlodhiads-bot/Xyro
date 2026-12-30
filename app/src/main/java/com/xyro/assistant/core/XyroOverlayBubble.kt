package com.xyro.assistant.core

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.xyro.assistant.ui.MainActivity
import kotlin.math.abs

/**
 * Compact draggable floating status pill with tight edge-only ambient GLOW (never full-screen!):
 * - BLUE pulsing glow strictly around the small pill when listening ("Sun raha hai...")
 * - YELLOW/GOLD pulsing glow strictly around the small pill when speaking ("Bol raha hai...")
 * - ROSE static glow when muted
 *
 * Tap opens Xyro; long-press toggles Mute/Unmute instantly right over any app.
 */
class XyroOverlayBubble(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var pillContainer: LinearLayout? = null
    private var outerGlowLayer: GradientDrawable? = null
    private var midGlowLayer: GradientDrawable? = null
    private var innerPillLayer: GradientDrawable? = null
    private var dotView: View? = null
    private var labelView: TextView? = null
    private var pulseAnim: ValueAnimator? = null

    fun canDraw(): Boolean = Settings.canDrawOverlays(context)

    fun showOrUpdate(state: HandsFreeState, textOverride: String? = null) {
        mainHandler.post {
            try {
                if (!XyroPrefs(context).overlayBubbleEnabled || !canDraw() || state == HandsFreeState.STOPPED) {
                    hideInternal()
                    return@post
                }
                if (pillContainer == null) {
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
        val view = pillContainer ?: return
        try {
            windowManager.removeView(view)
        } catch (_: Throwable) {
        }
        pillContainer = null
        outerGlowLayer = null
        midGlowLayer = null
        innerPillLayer = null
        dotView = null
        labelView = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createBubble() {
        val dp = context.resources.displayMetrics.density
        val glowRing = (6 * dp).toInt()
        val midInset = (3 * dp).toInt()
        val innerPadH = (12 * dp).toInt() + glowRing
        val innerPadV = (6 * dp).toInt() + glowRing
        val dotSize = (9 * dp).toInt()

        // Layered pill background: outer glow (0dp) -> mid halo (3dp) -> dark pill + stroke (6dp).
        // Zero MATCH_PARENT views => WindowManager WRAP_CONTENT strictly hugs ONLY this tiny pill!
        val outerGlow = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(Color.parseColor("#4438BDF8"))
        }
        val midGlow = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(Color.parseColor("#8838BDF8"))
        }
        val innerPill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(Color.parseColor("#EE0B1120"))
            setStroke((1.6f * dp).toInt(), Color.parseColor("#38BDF8"))
        }
        val layers = LayerDrawable(arrayOf(outerGlow, midGlow, innerPill)).apply {
            setLayerInset(0, 0, 0, 0, 0)
            setLayerInset(1, midInset, midInset, midInset, midInset)
            setLayerInset(2, glowRing, glowRing, glowRing, glowRing)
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
            maxLines = 1
        }

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = layers
            setPadding(innerPadH, innerPadV, innerPadH, innerPadV)
            addView(dot)
            addView(label)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (14 * dp).toInt()
            y = (96 * dp).toInt()
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var downTime = 0L
        var moved = false

        pill.setOnTouchListener { _, event ->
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
                    runCatching { windowManager.updateViewLayout(pill, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val heldMs = System.currentTimeMillis() - downTime
                    if (!moved) {
                        if (heldMs >= 500L) {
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

        windowManager.addView(pill, params)
        pillContainer = pill
        outerGlowLayer = outerGlow
        midGlowLayer = midGlow
        innerPillLayer = innerPill
        dotView = dot
        labelView = label
    }

    private fun applyStateVisuals(state: HandsFreeState, textOverride: String?) {
        val (dotHex, strokeHex, midGlowHex, outerGlowHex, label, shouldPulse) = when (state) {
            HandsFreeState.AWAKE_COMMAND -> VisualSpec("#38BDF8", "#38BDF8", "#882563EB", "#4438BDF8", "Sun raha hai...", true)
            HandsFreeState.SLEEPING_WAKE -> VisualSpec("#60A5FA", "#38BDF8", "#6638BDF8", "#3338BDF8", "ON • Listening", true)
            HandsFreeState.SPEAKING -> VisualSpec("#FACC15", "#FACC15", "#99F59E0B", "#4DFACC15", "Bol raha hai...", true)
            HandsFreeState.MUTED -> VisualSpec("#F43F5E", "#F43F5E", "#44F43F5E", "#22F43F5E", "Muted", false)
            HandsFreeState.PAUSED -> VisualSpec("#F59E0B", "#64748B", "#3364748B", "#1A64748B", "Paused", false)
            HandsFreeState.STOPPED -> VisualSpec("#64748B", "#334155", "#00000000", "#00000000", "Off", false)
        }
        val dp = context.resources.displayMetrics.density
        (dotView?.background as? GradientDrawable)?.setColor(Color.parseColor(dotHex))
        innerPillLayer?.setStroke((1.6f * dp).toInt(), Color.parseColor(strokeHex))
        midGlowLayer?.setColor(Color.parseColor(midGlowHex))
        outerGlowLayer?.setColor(Color.parseColor(outerGlowHex))
        labelView?.text = textOverride ?: label

        pulseAnim?.cancel()
        val outer = outerGlowLayer ?: return
        val mid = midGlowLayer ?: return
        if (shouldPulse) {
            pulseAnim = ValueAnimator.ofInt(55, 235).apply {
                duration = if (state == HandsFreeState.SPEAKING) 460L else 820L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                addUpdateListener { anim ->
                    val v = anim.animatedValue as Int
                    outer.alpha = v
                    mid.alpha = (95 + (v * 155 / 255)).coerceIn(0, 255)
                }
                start()
            }
        } else {
            outer.alpha = 140
            mid.alpha = 180
        }
    }

    private data class VisualSpec(
        val dotHex: String,
        val strokeHex: String,
        val midGlowHex: String,
        val outerGlowHex: String,
        val label: String,
        val shouldPulse: Boolean
    )
}
