package com.shadowloc

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.cos

/**
 * 悬浮摇杆。输出 (angle, magnitude)：
 *  angle 0 = 正上方（北），顺时针为正，单位弧度
 *  magnitude 0~1，低于死区视为 0
 */
class JoystickView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onMove: ((angle: Float, magnitude: Float) -> Unit)? = null

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = 0x55FFFFFF
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x1AFFFFFF
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF2C5CE6.toInt()
    }
    private val knobEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = 0x99FFFFFF.toInt()
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = 0x40FFFFFF
    }

    private var angle = 0f
    private var magnitude = 0f

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val size = min(measuredWidth, measuredHeight)
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = min(cx, cy) - dp(4f)

        canvas.drawCircle(cx, cy, r, fillPaint)
        canvas.drawCircle(cx, cy, r, ringPaint)
        canvas.drawCircle(cx, cy, r * 0.62f, tickPaint)

        // 四个方向刻度，便于判断正北
        for (i in 0 until 4) {
            val a = Math.toRadians(90.0 * i)
            val x1 = cx + sin(a).toFloat() * r * 0.90f
            val y1 = cy - cos(a).toFloat() * r * 0.90f
            val x2 = cx + sin(a).toFloat() * r
            val y2 = cy - cos(a).toFloat() * r
            canvas.drawLine(x1, y1, x2, y2, tickPaint)
        }

        val knobR = r * 0.28f
        val kx = cx + sin(angle) * r * 0.62f * magnitude
        val ky = cy - cos(angle) * r * 0.62f * magnitude
        canvas.drawCircle(kx, ky, knobR, knobPaint)
        canvas.drawCircle(kx, ky, knobR, knobEdge)

        // 高亮当前方向
        if (magnitude > 0f) {
            val ax = cx + sin(angle) * r * 0.9f
            val ay = cy - cos(angle) * r * 0.9f
            canvas.drawLine(cx, cy, ax, ay, tickPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(cx, cy) - dp(4f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val dx = event.x - cx
                val dy = event.y - cy
                val dist = hypot(dx, dy)
                magnitude = (dist / (r * 0.72f)).coerceIn(0f, 1f)
                if (magnitude < 0.08f) magnitude = 0f
                if (dist > dp(2f)) angle = atan2(dx, -dy)
                onMove?.invoke(angle, magnitude)
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                magnitude = 0f
                onMove?.invoke(angle, 0f)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
