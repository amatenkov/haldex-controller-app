package com.haldex.controller

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import java.util.Locale

class GraphView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val maxPoints = 100
    private val maxAmps = 1.6f
    private val targetHistory = FloatArray(maxPoints)
    private val actualHistory = FloatArray(maxPoints)
    private var writeIndex = 0

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#252836")
        strokeWidth = 2f
        style = Paint.Style.STROKE
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8A8D9F")
        textSize = 28f
    }

    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        strokeWidth = 4f
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }

    private val actualPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        strokeWidth = 4f
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }

    private val legendTargetPaint = Paint().apply { color = Color.parseColor("#00E5FF") }
    private val legendActualPaint = Paint().apply { color = Color.parseColor("#00E676") }

    private val targetPath = Path()
    private val actualPath = Path()

    fun clear() {
        writeIndex = 0
        invalidate()
    }

    fun addPoints(target: Float, actual: Float) {
        val t = target.coerceIn(0f, maxAmps)
        val a = actual.coerceIn(0f, maxAmps)

        if (writeIndex < maxPoints) {
            targetHistory[writeIndex] = t
            actualHistory[writeIndex] = a
            writeIndex++
        } else {
            System.arraycopy(targetHistory, 1, targetHistory, 0, maxPoints - 1)
            System.arraycopy(actualHistory, 1, actualHistory, 0, maxPoints - 1)
            targetHistory[maxPoints - 1] = t
            actualHistory[maxPoints - 1] = a
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#1B1E2E"))

        val graphWidth = width.toFloat()
        val graphHeight = height.toFloat()
        val paddingLeft = 100f
        val paddingTop = 45f
        val paddingBottom = 30f

        val drawWidth = (graphWidth - paddingLeft).coerceAtLeast(1f)
        val drawHeight = (graphHeight - paddingTop - paddingBottom).coerceAtLeast(1f)

        val gridLines = 4
        for (i in 0..gridLines) {
            val y = paddingTop + (drawHeight / gridLines) * i
            canvas.drawLine(paddingLeft, y, graphWidth, y, gridPaint)

            val amps = maxAmps - (maxAmps / gridLines) * i
            canvas.drawText(String.format(Locale.US, "%.1fA", amps), 10f, y + 10f, textPaint)
        }

        // Легенда
        canvas.drawRect(paddingLeft + 20f, 16f, paddingLeft + 50f, 26f, legendTargetPaint)
        canvas.drawText("ЦЕЛЬ (Tgt_A)", paddingLeft + 65f, 30f, textPaint)

        canvas.drawRect(paddingLeft + 310f, 16f, paddingLeft + 340f, 26f, legendActualPaint)
        canvas.drawText("ФАКТ (Act_A)", paddingLeft + 355f, 30f, textPaint)

        if (writeIndex < 2) return

        targetPath.reset()
        actualPath.reset()

        val stepX = drawWidth / (maxPoints - 1)

        for (i in 0 until writeIndex) {
            val x = paddingLeft + i * stepX

            val targetY = paddingTop + drawHeight - (targetHistory[i] / maxAmps) * drawHeight
            if (i == 0) targetPath.moveTo(x, targetY) else targetPath.lineTo(x, targetY)

            val actualY = paddingTop + drawHeight - (actualHistory[i] / maxAmps) * drawHeight
            if (i == 0) actualPath.moveTo(x, actualY) else actualPath.lineTo(x, actualY)
        }

        canvas.drawPath(targetPath, targetPaint)
        canvas.drawPath(actualPath, actualPaint)
    }
}
