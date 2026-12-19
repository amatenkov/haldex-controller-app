package com.haldex.controller

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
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
    private var lastTgt = 0f
    private var lastAct = 0f

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#232B3B")
        strokeWidth = 2f
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f)
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7D889E")
        textSize = 26f
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F1F5F9")
        textSize = 28f
        isFakeBoldText = true
    }

    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        strokeWidth = 4f
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }

    private val actualPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22C55E")
        strokeWidth = 5f
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val legendTargetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#38BDF8") }
    private val legendActualPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#22C55E") }

    private val targetPath = Path()
    private val actualPath = Path()
    private val fillPath = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fillPaint.shader = LinearGradient(
            0f, 45f, 0f, h.toFloat(),
            Color.argb(80, 34, 197, 94),
            Color.argb(0, 34, 197, 94),
            Shader.TileMode.CLAMP
        )
    }

    fun clear() {
        writeIndex = 0
        lastTgt = 0f
        lastAct = 0f
        invalidate()
    }

    fun addPoints(target: Float, actual: Float) {
        lastTgt = target
        lastAct = actual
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
        canvas.drawColor(Color.parseColor("#141923"))

        val graphWidth = width.toFloat()
        val graphHeight = height.toFloat()
        val paddingLeft = 88f
        val paddingRight = 16f
        val paddingTop = 52f
        val paddingBottom = 24f

        val drawWidth = (graphWidth - paddingLeft - paddingRight).coerceAtLeast(1f)
        val drawHeight = (graphHeight - paddingTop - paddingBottom).coerceAtLeast(1f)

        val gridLines = 4
        for (i in 0..gridLines) {
            val y = paddingTop + (drawHeight / gridLines) * i
            canvas.drawLine(paddingLeft, y, graphWidth - paddingRight, y, gridPaint)
            val amps = maxAmps - (maxAmps / gridLines) * i
            canvas.drawText(String.format(Locale.US, "%.1fA", amps), 10f, y + 9f, textPaint)
        }

        // Легенда + живые цифры
        canvas.drawCircle(paddingLeft + 12f, 24f, 7f, legendTargetPaint)
        canvas.drawText(String.format(Locale.US, "Цель %.2fА", lastTgt), paddingLeft + 28f, 33f, valuePaint)

        canvas.drawCircle(paddingLeft + 220f, 24f, 7f, legendActualPaint)
        canvas.drawText(String.format(Locale.US, "Факт %.2fА", lastAct), paddingLeft + 236f, 33f, valuePaint)

        if (writeIndex < 2) return

        targetPath.reset()
        actualPath.reset()
        fillPath.reset()

        val stepX = drawWidth / (maxPoints - 1)
        val bottomY = paddingTop + drawHeight

        for (i in 0 until writeIndex) {
            val x = paddingLeft + i * stepX
            val targetY = bottomY - (targetHistory[i] / maxAmps) * drawHeight
            val actualY = bottomY - (actualHistory[i] / maxAmps) * drawHeight

            if (i == 0) {
                targetPath.moveTo(x, targetY)
                actualPath.moveTo(x, actualY)
                fillPath.moveTo(x, bottomY)
                fillPath.lineTo(x, actualY)
            } else {
                targetPath.lineTo(x, targetY)
                actualPath.lineTo(x, actualY)
                fillPath.lineTo(x, actualY)
            }
        }

        val lastX = paddingLeft + (writeIndex - 1) * stepX
        fillPath.lineTo(lastX, bottomY)
        fillPath.close()

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(targetPath, targetPaint)
        canvas.drawPath(actualPath, actualPaint)
    }
}