package com.xyro.assistant.core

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
import android.widget.LinearLayout
import android.widget.TextView
import com.xyro.assistant.ui.MainActivity
import kotlin.math.abs

/**
 * Draggable floating status pill shown over other apps (when "Display over other apps"
 * permission is granted) so you can always tell whether Xyro is Listening, Speaking,
 * Muted, or Stopped.
 */
class XyroOverlayBubble(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootView: LinearLayout? = null
    private var dotView: View? = null
    private var labelView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    fun canDraw(): Boolean = Settings.canDrawOverlays(context)

    fun showOrUpdate(state: HandsFreeState, textOverride: String? = null) {
        mainHandler.post {
            try {
                if (!XyroPrefs(context).overlayBubbleEnabled || !canDraw()) {
                    hideInternal()
                    return@post
                }
                if (state == HandsFreeState.STOPPED) {
                    hideInternal()
                    return@post
                }
                if (rootView == null) {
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
        val view = rootView ?: return
        try {
            windowManager.removeView(view)
        } catch (_: Throwable) {
        }
        rootView = null
        dotView = null
        labelView = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createBubble() {
        val dp = context.resources.displayMetrics.density
        val padH = (12 * dp).toInt()
        val padV = (7 * dp).toInt()
        val dotSize = (10 * dp).toInt()

        val pillBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(Color.parseColor("#E60B1120"))
            setStroke((1.2f * dp).toInt(), Color.parseColor("#5538BDF8"))
        }

        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                marginEnd = (7 * dp).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#22D3EE"))
            }
        }

        val label = TextView(context).apply {
            text = "Xyro"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 11f
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg
            setPadding(padH, padV, padH, padV)
            addView(dot)
            addView(label)
        }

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
            x = (16 * dp).toInt()
            y = (110 * dp).toInt()
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    params.x = initX + dx
                    params.y = initY + dy
                    runCatching { windowManager.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val open = Intent(context, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                        runCatching { context.startActivity(open) }
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(container, params)
        rootView = container
        dotView = dot
        labelView = label
        layoutParams = params
    }

    private fun applyStateVisuals(state: HandsFreeState, textOverride: String?) {
        val (dotHex, strokeHex, label) = when (state) {
            HandsFreeState.AWAKE_COMMAND -> Triple("#10B981", "#22D3EE", "Sun raha hai...")
            HandsFreeState.SPEAKING -> Triple("#F59E0B", "#C084FC", "Bol raha hai...")
            HandsFreeState.MUTED -> Triple("#F43F5E", "#F43F5E", "Muted")
            HandsFreeState.SLEEPING_WAKE -> Triple("#22D3EE", "#38BDF8", "Ready • Hey Xyro")
            HandsFreeState.PAUSED -> Triple("#F59E0B", "#64748B", "Paused")
            HandsFreeState.STOPPED -> Triple("#64748B", "#334155", "Off")
        }
        val dp = context.resources.displayMetrics.density
        (dotView?.background as? GradientDrawable)?.setColor(Color.parseColor(dotHex))
        (rootView?.background as? GradientDrawable)?.setStroke((1.4f * dp).toInt(), Color.parseColor(strokeHex))
        labelView?.text = textOverride ?: label
    }
}
