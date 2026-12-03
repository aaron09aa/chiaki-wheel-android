// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.touchcontrols

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/** Multi-turn steering control which reports the horizontal left-stick axis. */
class SteeringWheelView(context: Context, attrs: android.util.AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var angle = 0f
    private var lastTouchAngle = 0f
    private var tracking = false
    private var centering: ValueAnimator? = null
    var steeringChanged: ((Short) -> Unit)? = null
    var deadZone = 0f
    var travel = 450f
    var wheelStyle = 0
        set(value) {
            field = value
            invalidate()
        }

    private fun radius() = min(width, height).toFloat() * .38f
    private fun centerX() = width / 2f
    private fun centerY() = height / 2f
    private fun touchAngle(event: MotionEvent) = Math.toDegrees(
        atan2((event.y - centerY()).toDouble(), (event.x - centerX()).toDouble())
    ).toFloat()

    private fun setAngle(value: Float) {
        angle = value.coerceIn(-travel, travel)
        val normalized = angle / travel
        val magnitude = ((abs(normalized) - deadZone) / (1f - deadZone)).coerceIn(0f, 1f)
        steeringChanged?.invoke((Math.copySign(magnitude, normalized) * Short.MAX_VALUE).toInt().toShort())
        invalidate()
    }

    fun reset() {
        centering?.cancel()
        centering = null
        tracking = false
        setAngle(0f)
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = centerX()
        val cy = centerY()
        val r = radius()
        if (r <= 0f) return
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * if (wheelStyle == 2) .08f else .15f
        paint.color = if (wheelStyle == 1) 0xEEFF795B.toInt() else 0xDDFFFFFF.toInt()
        canvas.drawCircle(cx, cy, r, paint)
        canvas.save()
        canvas.rotate(angle, cx, cy)
        paint.strokeWidth = r * .12f
        val spokes = when (wheelStyle) {
            1 -> listOf(0, 90, 180)
            2 -> listOf(0, 180)
            else -> listOf(-90, 30, 150)
        }
        for (direction in spokes) {
            val radians = Math.toRadians(direction.toDouble())
            canvas.drawLine(cx, cy,
                cx + kotlin.math.cos(radians).toFloat() * r * .85f,
                cy + kotlin.math.sin(radians).toFloat() * r * .85f, paint)
        }
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy, r * .23f, paint)
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.pointerCount > 1) return true
        val distance = hypot(event.x - centerX(), event.y - centerY())
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (distance < radius() * .2f || distance > radius() * 1.25f) return false
                centering?.cancel()
                tracking = true
                lastTouchAngle = touchAngle(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return true
                val next = touchAngle(event)
                var delta = next - lastTouchAngle
                if (delta > 180f) delta -= 360f
                if (delta < -180f) delta += 360f
                lastTouchAngle = next
                setAngle(angle + delta)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracking = false
                centering?.cancel()
                centering = ValueAnimator.ofFloat(angle, 0f).apply {
                    duration = 420
                    addUpdateListener { setAngle(it.animatedValue as Float) }
                    start()
                }
                return true
            }
        }
        return true
    }
}
