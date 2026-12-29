package com.xyro.assistant.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class WaveMode {
    OFF,
    IDLE,
    LISTENING_BLUE,
    SPEAKING_YELLOW,
    MUTED
}

/**
 * Lightweight 60fps native Canvas ring around the circular avatar model:
 * - LISTENING_BLUE: smooth expanding blue sonar ripples
 * - SPEAKING_YELLOW: animated radial yellow equalizer sound-wave bars
 * - IDLE: soft breathing halo ring
 * - MUTED: calm static rose ring
 * - OFF: hidden
 */
class VoiceWaveRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var mode: WaveMode = WaveMode.IDLE
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var rmsBoost: Float = 0f
    private var phase: Float = 0f
    private var lastFrameMs: Long = 0L

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val dp = resources.displayMetrics.density

    fun setVoiceRms(rmsDb: Float) {
        rmsBoost = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (mode == WaveMode.OFF) return

        val now = System.currentTimeMillis()
        val dt = if (lastFrameMs == 0L) 0.016f else ((now - lastFrameMs).coerceIn(1L, 60L) / 1000f)
        lastFrameMs = now
        phase += dt

        val cx = width / 2f
        val cy = height / 2f
        val baseRadius = (minOf(width, height) / 2f) * 0.72f

        when (mode) {
            WaveMode.SPEAKING_YELLOW -> {
                // 1. Soft expanding golden wave ring
                val ripple = (phase * 1.1f) % 1f
                ripplePaint.color = Color.argb(((1f - ripple) * 140).toInt(), 250, 204, 21)
                ripplePaint.strokeWidth = 2.5f * dp
                canvas.drawCircle(cx, cy, baseRadius + ripple * 40f * dp, ripplePaint)

                // 2. 36 animated radial yellow equalizer bars dancing around the model
                val count = 36
                barPaint.strokeWidth = 4.2f * dp
                for (i in 0 until count) {
                    val angle = (i * 2.0 * PI / count)
                    val wave1 = sin(phase * 9.5 + i * 0.7) * 0.5 + 0.5
                    val wave2 = sin(phase * 5.2 - i * 1.15) * 0.5 + 0.5
                    val amp = (0.28 + 0.72 * (wave1 * 0.65 + wave2 * 0.35)).toFloat()
                    val len = (10f + amp * 30f) * dp

                    val startR = baseRadius + 4f * dp
                    val endR = startR + len
                    val sx = cx + (cos(angle) * startR).toFloat()
                    val sy = cy + (sin(angle) * startR).toFloat()
                    val ex = cx + (cos(angle) * endR).toFloat()
                    val ey = cy + (sin(angle) * endR).toFloat()

                    // Blend gold (#FACC15) -> bright warm cream (#FEF08A)
                    val alpha = (155 + (amp * 100)).toInt().coerceIn(0, 255)
                    barPaint.color = Color.argb(alpha, 250, (195 + amp * 45).toInt().coerceAtMost(255), (25 + amp * 85).toInt().coerceAtMost(255))
                    canvas.drawLine(sx, sy, ex, ey, barPaint)
                }
                postInvalidateOnAnimation()
            }

            WaveMode.LISTENING_BLUE -> {
                // 3 smooth expanding blue radar/sonar ripples reacting to voice RMS
                val speed = 0.75f + rmsBoost * 0.45f
                for (k in 0 until 3) {
                    val t = ((phase * speed) + k / 3f) % 1f
                    val radius = baseRadius + t * (48f + rmsBoost * 18f) * dp
                    val alpha = ((1f - t) * (150 + rmsBoost * 80)).toInt().coerceIn(0, 255)
                    ripplePaint.color = Color.argb(alpha, 56, 189, 248)
                    ripplePaint.strokeWidth = (3.5f - t * 2.0f) * dp
                    canvas.drawCircle(cx, cy, radius, ripplePaint)
                }

                // Subtle rotating blue arc shimmer
                val arcCount = 24
                barPaint.strokeWidth = 3.2f * dp
                for (i in 0 until arcCount) {
                    val angle = (i * 2.0 * PI / arcCount) + phase * 1.4
                    val wave = (sin(phase * 6.0 + i * 0.8) * 0.5 + 0.5).toFloat()
                    val len = (4f + (wave * 10f + rmsBoost * 16f)) * dp
                    val startR = baseRadius + 4f * dp
                    val endR = startR + len
                    barPaint.color = Color.argb((120 + wave * 120).toInt(), 56, 189, 248)
                    canvas.drawLine(
                        cx + (cos(angle) * startR).toFloat(),
                        cy + (sin(angle) * startR).toFloat(),
                        cx + (cos(angle) * endR).toFloat(),
                        cy + (sin(angle) * endR).toFloat(),
                        barPaint
                    )
                }
                rmsBoost = (rmsBoost * 0.92f).coerceAtLeast(0f)
                postInvalidateOnAnimation()
            }

            WaveMode.IDLE -> {
                val breath = (sin(phase * 1.8) * 0.5 + 0.5).toFloat()
                ripplePaint.color = Color.argb((45 + breath * 55).toInt(), 56, 189, 248)
                ripplePaint.strokeWidth = 2f * dp
                canvas.drawCircle(cx, cy, baseRadius + (4f + breath * 10f) * dp, ripplePaint)
                postInvalidateOnAnimation()
            }

            WaveMode.MUTED -> {
                ripplePaint.color = Color.argb(110, 244, 63, 94)
                ripplePaint.strokeWidth = 2.5f * dp
                canvas.drawCircle(cx, cy, baseRadius + 6f * dp, ripplePaint)
            }

            WaveMode.OFF -> Unit
        }
    }
}
