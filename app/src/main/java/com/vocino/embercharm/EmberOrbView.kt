package com.vocino.embercharm

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

/** Placeholder Ember: a warm breathing orb until character art lands. */
class EmberOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Mode {
        IDLE, LISTENING, THINKING, SPEAKING, MUTED, WITHDRAWN
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val core = 0xFFFFC890.toInt()
    private val mid = 0xFFB25A1E.toInt()

    var mode: Mode = Mode.IDLE

    /** 0..1 live voice level (mic in LISTENING; TTS swell in SPEAKING). */
    @Volatile
    var voiceLevel: Float = 0f

    private var celebrateAt = 0L
    private val startAt = System.currentTimeMillis()

    /** Celebrate beat: a ~900 ms pop that eases back. */
    fun celebrate() {
        celebrateAt = System.currentTimeMillis()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
        val t = (now - startAt) / 1000f

        val period = when (mode) {
            Mode.IDLE -> 4f
            Mode.LISTENING -> 2.5f
            Mode.THINKING -> 2f
            Mode.SPEAKING -> 3f
            Mode.MUTED, Mode.WITHDRAWN -> 4f
        }
        val phase = t * (Math.PI * 2 / period).toFloat()
        val breath = sin(phase)

        var scale = 1f + 0.02f * breath
        var glow = 0.45f
        var coreColor = core
        var midColor = mid
        var baseAlpha = 255
        when (mode) {
            Mode.LISTENING -> {
                scale += 0.06f // lean in
                glow += 0.25f * voiceLevel
            }
            Mode.THINKING -> {
                scale += 0.01f * sin(phase * 0.5f) // slow pulse
            }
            Mode.SPEAKING -> {
                // SIMULATED cadence until TTS level exists; mic must not
                // drive her voice visuals.
                val swell = 0.5f + 0.5f * sin(t * (Math.PI * 2 / 1.2f).toFloat())
                glow += 0.35f * swell
                scale += 0.03f * swell
            }
            Mode.MUTED -> {
                coreColor = 0xFF8E3B3B.toInt()
                midColor = 0xFF4A1F1F.toInt()
                scale = 1f // still, no breath
            }
            Mode.WITHDRAWN -> {
                scale = 0.94f + 0.01f * breath // smaller, dimmer
                baseAlpha = 170
            }
            Mode.IDLE -> {}
        }
        val sincePop = (now - celebrateAt) / 900f
        if (sincePop in 0f..1f) {
            scale += 0.15f * sin(sincePop * Math.PI.toFloat())
        }

        val cx = width / 2f
        val cy = height / 2f
        val base = 0.5f * minOf(width, height)
        val radius = base * scale
        val stops = floatArrayOf(0f, glow.coerceIn(0.2f, 0.9f), 1f)
        paint.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(coreColor, midColor, 0x000A0908),
            stops,
            Shader.TileMode.CLAMP,
        )
        paint.alpha = if (mode == Mode.THINKING) {
            (225 + 30 * breath).toInt()
        } else {
            baseAlpha
        }
        canvas.drawCircle(cx, cy, radius, paint)
        postInvalidateOnAnimation()
    }
}
