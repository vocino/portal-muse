package com.vocino.embercharm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

/**
 * Placeholder Ember: a warm breathing orb until character art lands.
 *
 * Performance contract (measured on the Portal, smooth or bug): the
 * gradient is baked to a bitmap and rebuilt only when colors, size, or
 * glow quantum change; frames blit at 30 fps; MUTED draws once.
 */
class EmberOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Mode {
        IDLE, LISTENING, THINKING, SPEAKING, MUTED, WITHDRAWN
    }

    private val blitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val core = 0xFFFFC890.toInt()
    private val mid = 0xFFB25A1E.toInt()
    private val dst = RectF()

    private var orbBitmap: Bitmap? = null
    private var bakedKey: String = ""

    var mode: Mode = Mode.IDLE

    /** 0..1 live voice level (mic in LISTENING; TTS swell in SPEAKING). */
    @Volatile
    var voiceLevel: Float = 0f

    private var celebrateAt = 0L
    private var reactAt = 0L
    private var tumbleAt = 0L
    private val startAt = System.currentTimeMillis()
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x99FFF6E8.toInt()
    }

    /** Apron placeholder: context warmth until outfit art lands. */
    var apron: Boolean = false

    /** Celebrate beat: a ~900 ms pop that eases back. */
    fun celebrate() {
        celebrateAt = System.currentTimeMillis()
        postInvalidate()
    }

    /** Tap reaction: a small ~600 ms glow pop. */
    fun react() {
        reactAt = System.currentTimeMillis()
        postInvalidate()
    }

    /** Flick tumble: one ~800 ms highlight sweep, eased out. */
    fun tumble() {
        tumbleAt = System.currentTimeMillis()
        postInvalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postInvalidate()
    }

    override fun onDetachedFromWindow() {
        orbBitmap?.recycle()
        orbBitmap = null
        super.onDetachedFromWindow()
    }

    private fun orbBitmap(w: Int, h: Int, coreColor: Int, midColor: Int, glow: Float): Bitmap {
        val key = "$w,$h,$coreColor,$midColor,${(glow * 20).toInt()}"
        val cached = orbBitmap
        if (cached != null && !cached.isRecycled && bakedKey == key) return cached
        cached?.recycle()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // Headroom 1.3x so scale-ups never upscale-blur the bake.
        val radius = 0.5f * minOf(w, h) * 1.3f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w / 2f, h / 2f, radius,
                intArrayOf(coreColor, midColor, 0x000A0908),
                floatArrayOf(0f, glow.coerceIn(0.2f, 0.9f), 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawCircle(w / 2f, h / 2f, radius, paint)
        orbBitmap = bmp
        bakedKey = key
        return bmp
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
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
        val sinceReact = (now - reactAt) / 600f
        if (sinceReact in 0f..1f) {
            val pop = sin(sinceReact * Math.PI.toFloat())
            scale += 0.06f * pop
            glow += 0.2f * pop
        }
        if (apron && mode != Mode.MUTED && mode != Mode.WITHDRAWN) {
            coreColor = 0xFFFF7A2E.toInt()
            midColor = 0xFFC23E12.toInt()
        }

        val bmp = orbBitmap(width, height, coreColor, midColor, glow)
        // The bake has 1.3x headroom; divide back out for true scale.
        val drawScale = scale / 1.3f
        val dw = bmp.width * drawScale
        val dh = bmp.height * drawScale
        dst.set(
            (width - dw) / 2f, (height - dh) / 2f,
            (width + dw) / 2f, (height + dh) / 2f,
        )
        blitPaint.alpha = if (mode == Mode.THINKING) {
            (225 + 30 * breath).toInt()
        } else {
            baseAlpha
        }
        canvas.drawBitmap(bmp, null, dst, blitPaint)

        val sinceTumble = (now - tumbleAt) / 800f
        if (sinceTumble in 0f..1f) {
            val eased = 1f - (1f - sinceTumble) * (1f - sinceTumble) * (1f - sinceTumble)
            val radius = 0.5f * minOf(width, height) * scale
            arcPaint.strokeWidth = radius * 0.28f
            arcPaint.alpha = (150 * (1f - sinceTumble)).toInt()
            val inset = radius * 0.2f
            val cx = width / 2f
            val cy = height / 2f
            canvas.drawArc(
                cx - radius + inset, cy - radius + inset,
                cx + radius - inset, cy + radius - inset,
                -90f + 360f * eased, 70f, false, arcPaint,
            )
        }

        val beatActive = sincePop in 0f..1f || sinceReact in 0f..1f || sinceTumble in 0f..1f
        if (mode != Mode.MUTED || beatActive) {
            postInvalidateDelayed(33) // 30 fps; breathing needs no more
        }
    }
}
