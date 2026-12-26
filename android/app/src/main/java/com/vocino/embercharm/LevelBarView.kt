package com.vocino.embercharm

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** Thin live level meter: cream fill on a dark track. Level 0..1. */
class LevelBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2A2723.toInt()
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFF6E8.toInt()
    }

    @Volatile
    var level: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            postInvalidate()
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = height / 2f
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, trackPaint)
        val fill = width * level
        if (fill > 1f) {
            canvas.drawRoundRect(0f, 0f, fill, height.toFloat(), radius, radius, fillPaint)
        }
    }
}
