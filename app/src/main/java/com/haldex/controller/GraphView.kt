package com.haldex.controller

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import java.util.Locale

class GraphView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val maxPoints = 120
    private val maxAmps = 1.6f
    private val targetHistory = FloatArray(maxPoints)
    private val actualHistory = FloatArray(maxPoints)
    private var writeIndex = 0
    private var lastTgt = 0f
    private var lastAct = 0f

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#232934")
        strokeWidth = 1.5f
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f)
    }

    private val axisTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6E7787")
        textSize = 24f
        typeface = android.graphics.Typeface.MONOSPACE
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E5E9F0")
        textSize = 26f
        typeface = android.graphics.Typeface.MONOSPACE
        isFakeBoldText = true
    }

    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }

    private val actualPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22C55E")
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(30, 34, 197, 94)
        style = Paint.Style.FILL
    }

    private val targetPath = Path()
    private val actualPath = Path()
    private val fillPath = Path()

    private val sqTgtPaint = Paint().apply { color = Color.parseColor("#38BDF8") }
    private val sqActPaint = Paint().apply { color = Color.parseColor("#22C55E") }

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
        canvas.drawColor(Color.parseColor("#12161D"))

        val w = width.toFloat()
        val h = height.toFloat()
        val padL = 78f
        val padR = 12f
        val padT = 48f
        val padB = 20f

        val drawW = (w - padL - padR).coerceAtLeast(1f)
        val drawH = (h - padT - padB).coerceAtLeast(1f)
        val bottomY = padT + drawH

        val gridLines = 4
        for (i in 0..gridLines) {
            val y = padT + (drawH / gridLines) * i
            canvas.drawLine(padL, y, w - padR, y, gridPaint)
            val amps = maxAmps - (maxAmps / gridLines) * i
            canvas.drawText(String.format(Locale.US, "%.1f", amps), 14f, y + 8f, axisTextPaint)
        }

        // Компактная легенда
        canvas.drawRect(padL, 14f, padL + 16f, 30f, sqTgtPaint)
        canvas.drawText(String.format(Locale.US, "TGT %.2fA", lastTgt), padL + 24f, 31f, valuePaint)

        canvas.drawRect(padL + 215f, 14f, padL + 231f, 30f, sqActPaint)
        canvas.drawText(String.format(Locale.US, "ACT %.2fA", lastAct), padL + 239f, 31f, valuePaint)

        if (writeIndex < 2) return

        targetPath.reset()
        actualPath.reset()
        fillPath.reset()

        val stepX = drawW / (maxPoints - 1)
        for (i in 0 until writeIndex) {
            val x = padL + i * stepX
            val ty = bottomY - (targetHistory[i] / maxAmps) * drawH
            val ay = bottomY - (actualHistory[i] / maxAmps) * drawH

            if (i == 0) {
                targetPath.moveTo(x, ty)
                actualPath.moveTo(x, ay)
                fillPath.moveTo(x, bottomY)
                fillPath.lineTo(x, ay)
            } else {
                targetPath.lineTo(x, ty)
                actualPath.lineTo(x, ay)
                fillPath.lineTo(x, ay)
            }
        }
        fillPath.lineTo(padL + (writeIndex - 1) * stepX, bottomY)
        fillPath.close()

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(targetPath, targetPaint)
        canvas.drawPath(actualPath, actualPaint)
    }
}