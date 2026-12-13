package com.bongiemahn.dualcam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * A simple circular record/stop toggle button, drawn manually so we don't need
 * any extra drawable resources. White ring, red filled circle (idle) that
 * turns into a red rounded square (recording) - the classic camera-app look.
 */
class RecordButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var isRecording: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var onToggle: ((Boolean) -> Unit)? = null

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 8f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.RED
        style = Paint.Style.FILL
    }

    init {
        setOnClickListener {
            isRecording = !isRecording
            onToggle?.invoke(isRecording)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val outerRadius = (minOf(width, height) / 2f) - ringPaint.strokeWidth
        canvas.drawCircle(cx, cy, outerRadius, ringPaint)

        if (isRecording) {
            val half = outerRadius * 0.45f
            canvas.drawRoundRect(
                cx - half, cy - half, cx + half, cy + half,
                12f, 12f, fillPaint
            )
        } else {
            canvas.drawCircle(cx, cy, outerRadius * 0.8f, fillPaint)
        }
    }
}
