package com.example.dokuzdakika

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** Kalan süreyi gösteren dairesel ilerleme halkası (Canvas ile çizilir, ek kütüphane yok). */
class RingView(context: Context) : View(context) {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#2A2A2A")
    }

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val rect = RectF()

    /** 0 = süre bitti, 1 = halka tam dolu. */
    var progress: Float = 1f
        set(value) {
            val v = value.coerceIn(0f, 1f)
            if (v != field) {
                field = v
                invalidate()
            }
        }

    var ringColor: Int = Color.parseColor("#26A69A")
        set(value) {
            if (value != field) {
                field = value
                invalidate()
            }
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Her zaman kare kal
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val size = if (h == 0) w else minOf(w, h)
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height).toFloat()
        if (size <= 0f) return
        val stroke = size * 0.06f
        trackPaint.strokeWidth = stroke
        arcPaint.strokeWidth = stroke
        arcPaint.color = ringColor

        val inset = stroke / 2f + 2f
        rect.set(inset, inset, size - inset, size - inset)

        canvas.drawArc(rect, 0f, 360f, false, trackPaint)
        if (progress > 0f) {
            // Saat yönünde, tepeden başlayarak
            canvas.drawArc(rect, -90f, 360f * progress, false, arcPaint)
        }
    }
}
