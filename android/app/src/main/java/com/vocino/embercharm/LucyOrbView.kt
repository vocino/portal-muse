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
 * Lucy presence: her portrait in a neon rim over a breathing fallback.
 *
 * Performance contract (measured on the Portal, smooth or bug): the
 * gradient is baked to a bitmap and rebuilt only when colors, size, or
 * glow quantum change; frames blit at 30 fps; MUTED draws once.
 */
class LucyOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Mode {
        IDLE, LISTENING, THINKING, SPEAKING, MUTED, WITHDRAWN
    }

    private val blitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    // Ice-cyan core over deep teal,
    // with a neon rim (cyan, magenta sweep) drawn over the gradient.
    private val core = 0xFFD9F7FF.toInt()
    private val mid = 0xFF0B4A5E.toInt()
    private val dst = RectF()

    private var orbBitmap: Bitmap? = null
    private var bakedKey: String = ""

    /** Lucy's portrait for the presence; the gradient is the fallback. */
    private val faceBitmap: Bitmap? by lazy {
        try {
            android.graphics.BitmapFactory.decodeResource(resources, R.drawable.lucy_face)
        } catch (e: Exception) {
            null
        }
    }
    private val facePath = android.graphics.Path()

    var mode: Mode = Mode.IDLE

    /** 0..1 live voice level (mic in LISTENING; TTS swell in SPEAKING). */
    @Volatile
    var voiceLevel: Float = 0f

    private var celebrateAt = 0L
    private var reactAt = 0L
    private var tumbleAt = 0L
    private var blinkAt = 0L
    private var glanceAt = 0L
    private var wakeAt = 0L
    private var settleAt = 0L
    private var puzzledAt = 0L
    private val startAt = System.currentTimeMillis()
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x99FFF6E8.toInt()
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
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

    /** Forced blink for the lab; natural blinks run on their own clock. */
    fun blink() {
        blinkAt = System.currentTimeMillis()
        postInvalidate()
    }

    /**
     * Glance at the card stage: a ~700 ms lean toward center screen.
     * Fired whenever a card mounts — she looks at what she just put up.
     */
    fun glance() {
        glanceAt = System.currentTimeMillis()
        postInvalidate()
    }

    /**
     * Wake beat: a ~600 ms lean-in overshoot on top of the sustained
     * listening lean. She perks up at her name, then settles into
     * listening. Fired once per entry into LISTENING.
     */
    fun wake() {
        wakeAt = System.currentTimeMillis()
        postInvalidate()
    }

    /**
     * Settle beat: a ~700 ms soft shrink-and-dim, the inverse of
     * celebrate. Fired when the user declines something she asked —
     * "okay, I won't" lands instead of cheering.
     */
    fun settle() {
        settleAt = System.currentTimeMillis()
        postInvalidate()
    }

    /**
     * Puzzled beat: a ~900 ms uneven double-swell with a slight
     * side-to-side wobble — a head tilt-tilt. Fired once per entry
     * into ERROR, before she rests withdrawn.
     */
    fun puzzled() {
        puzzledAt = System.currentTimeMillis()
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
        var shiftX = 0f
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
                // Searching sway: she turns it over, ~6 s side to side.
                // Small at six feet — restlessness, not pacing.
                shiftX += width * 0.015f * sin(t * (Math.PI * 2 / 6.1f).toFloat())
            }
            Mode.SPEAKING -> {
                // SIMULATED cadence until TTS level exists; mic must not
                // drive her voice visuals. Phrase-shaped, not metronomic:
                // a 1.2 s syllable swell under a ~5 s phrase envelope, so
                // she speaks in bursts with breaths between. The TTS level
                // replaces this whole block when it lands.
                val syllable = 0.5f + 0.5f * sin(t * (Math.PI * 2 / 1.2f).toFloat())
                val phrase = 0.5f + 0.5f * sin(t * (Math.PI * 2 / 5.1f).toFloat() + 1.3f)
                val envelope = phrase * phrase * (3f - 2f * phrase) // smoothstep: dwell low
                val swell = syllable * (0.25f + 0.75f * envelope)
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
        // Blink: a ~180 ms brightness dip on the gradient fallback.
        // She blinks at rest, while thinking, and while speaking —
        // never mid-listen (attending), muted (still), or withdrawn
        // (asleep, dim already). Alpha-only at blit: the baked gradient
        // is untouched, so a blink costs no rebake. Gated off the
        // portrait: on a photo the same dip reads as a light flicker,
        // not a blink, cycling every BLINK_PERIOD_S on the home screen.
        val faceForBlink = faceBitmap
        var blinkDip = 0f
        if (faceForBlink == null &&
            (mode == Mode.IDLE || mode == Mode.THINKING || mode == Mode.SPEAKING)) {
            val cycle = t % BLINK_PERIOD_S
            if (cycle < BLINK_LEN_S) {
                blinkDip = maxOf(blinkDip, sin((cycle / BLINK_LEN_S * Math.PI).toFloat()))
            }
            val forced = (now - blinkAt) / 1000f
            if (forced in 0f..BLINK_LEN_S) {
                blinkDip = maxOf(blinkDip, sin((forced / BLINK_LEN_S * Math.PI).toFloat()))
            }
        }
        // Glance: lean toward the card stage (right of the rail) with a
        // small brightening, then settle back. Skipped withdrawn — asleep
        // or blocked, she is not following cards.
        val sinceGlance = (now - glanceAt) / 700f
        if (sinceGlance in 0f..1f && mode != Mode.WITHDRAWN) {
            val lean = sin(sinceGlance * Math.PI.toFloat())
            shiftX = width * 0.055f * lean
            glow += 0.12f * lean
        }
        // Wake beat: meaningful only while listening; a stale wakeAt
        // from an earlier listen must not pop other modes.
        val sinceWake = (now - wakeAt) / 600f
        if (sinceWake in 0f..1f && mode == Mode.LISTENING) {
            val perk = sin(sinceWake * Math.PI.toFloat())
            scale += 0.08f * perk
            glow += 0.15f * perk
        }
        var settleDip = 0f
        val sinceSettle = (now - settleAt) / 700f
        if (sinceSettle in 0f..1f) {
            settleDip = sin(sinceSettle * Math.PI.toFloat())
            scale -= 0.08f * settleDip
        }
        // Puzzled: two swells, the second smaller — tilt, then tilt
        // again quizzically — plus a slight lateral wobble. Uneven on
        // purpose: symmetry would read as a chime, not a question.
        val sincePuzzled = (now - puzzledAt) / 900f
        if (sincePuzzled in 0f..1f) {
            val first = sin((sincePuzzled / 0.55f).coerceIn(0f, 1f) * Math.PI.toFloat())
            val second = if (sincePuzzled > 0.45f) {
                sin(((sincePuzzled - 0.45f) / 0.55f) * Math.PI.toFloat()) * 0.6f
            } else {
                0f
            }
            val tilt = maxOf(first, second)
            scale += 0.05f * tilt
            glow += 0.15f * tilt
            shiftX += width * 0.02f * sin(sincePuzzled * Math.PI.toFloat() * 2f)
        }
        if (apron && mode != Mode.MUTED && mode != Mode.WITHDRAWN) {
            coreColor = 0xFFFFD9EC.toInt()
            midColor = 0xFF6E0B3A.toInt()
        }

        val bmp = orbBitmap(width, height, coreColor, midColor, glow)
        // The bake has 1.3x headroom; divide back out for true scale.
        val drawScale = scale / 1.3f
        val dw = bmp.width * drawScale
        val dh = bmp.height * drawScale
        dst.set(
            (width - dw) / 2f + shiftX, (height - dh) / 2f,
            (width + dw) / 2f + shiftX, (height + dh) / 2f,
        )
        val alpha = if (mode == Mode.THINKING) 225 + 30 * breath else baseAlpha.toFloat()
        blitPaint.alpha = (alpha * (1f - 0.45f * blinkDip) * (1f - 0.3f * settleDip)).toInt().coerceIn(0, 255)
        val face = faceForBlink
        if (face != null) {
            // Her face, circle-clipped to the orb; breathing and leans
            // ride on dst/alpha, same as the gradient did. Blinks do
            // not: the brightness dip stays on the fallback (see above).
            facePath.reset()
            facePath.addCircle(dst.centerX(), dst.centerY(), dst.width() * 0.485f,
                android.graphics.Path.Direction.CW)
            canvas.save()
            canvas.clipPath(facePath)
            canvas.drawBitmap(face, null, dst, blitPaint)
            canvas.restore()
            if (mode == Mode.MUTED) {
                rimPaint.style = Paint.Style.FILL
                rimPaint.color = 0xFF8E3B3B.toInt()
                rimPaint.alpha = 70
                canvas.drawCircle(dst.centerX(), dst.centerY(), dst.width() * 0.485f, rimPaint)
                rimPaint.style = Paint.Style.STROKE
            }
        } else {
            canvas.drawBitmap(bmp, null, dst, blitPaint)
        }

        // Neon rim: a cyan ring at her edge, with a magenta sweep that
        // travels slowly while she is present. Muted stays red and still.
        val rimCx = dst.centerX()
        val rimCy = dst.centerY()
        val rimR = dst.width() * 0.485f
        rimPaint.strokeWidth = rimR * 0.045f
        rimPaint.color = if (mode == Mode.MUTED) 0xFFDE7B7B.toInt() else 0xFF38E8FF.toInt()
        rimPaint.alpha = (blitPaint.alpha * (0.55f + 0.35f * glow)).toInt().coerceIn(0, 255)
        canvas.drawCircle(rimCx, rimCy, rimR, rimPaint)
        if (mode != Mode.MUTED && mode != Mode.WITHDRAWN) {
            rimPaint.color = 0xFFFF3E9A.toInt()
            rimPaint.alpha = (blitPaint.alpha * 0.8f).toInt().coerceIn(0, 255)
            val sweepStart = (t * 24f) % 360f // one slow lap per 15 s
            canvas.drawArc(
                rimCx - rimR, rimCy - rimR, rimCx + rimR, rimCy + rimR,
                sweepStart, 64f, false, rimPaint,
            )
        }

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

        val beatActive = sincePop in 0f..1f || sinceReact in 0f..1f || sinceTumble in 0f..1f ||
            sinceGlance in 0f..1f || sinceSettle in 0f..1f || sincePuzzled in 0f..1f
        if (mode != Mode.MUTED || beatActive) {
            postInvalidateDelayed(33) // 30 fps; breathing needs no more
        }
    }

    companion object {
        private const val BLINK_PERIOD_S = 4.6f
        private const val BLINK_LEN_S = 0.18f
    }
}
