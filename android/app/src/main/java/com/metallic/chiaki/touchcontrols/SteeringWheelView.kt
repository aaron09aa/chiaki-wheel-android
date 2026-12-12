// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.touchcontrols

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.metallic.chiaki.R
import kotlin.math.*

/**
 * High-refresh multi-turn steering wheel control supporting photorealistic transparent PNG skins
 * (Rally Blue/Alcantara, GT3 Carbon, Classic Wood/Chrome) plus a minimal HUD vector ring,
 * non-linear expo curve, configurable return speed, smart haptics, and unbuffered multi-touch tracking.
 */
class SteeringWheelView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr)
{
	companion object
	{
		const val STYLE_RALLY_BLUE = 0
		const val STYLE_GT3_CARBON = 1
		const val STYLE_CLASSIC_WOOD = 2
		const val STYLE_MINIMAL_HUD = 3

		val STYLE_NAMES = arrayOf(
			"Rally Alcántara Azul",
			"GT3 Fibra Carbono",
			"Clásico Madera & Cromo",
			"HUD Minimalista"
		)
	}

	private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
	private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = Typeface.MONOSPACE
		textAlign = Paint.Align.CENTER
		isFakeBoldText = true
	}
	private val arcRect = RectF()
	private val dstRect = RectF()
	private val haptics = ButtonHaptics(context)

	private var cachedStyle: Int = -1
	private var cachedBitmap: Bitmap? = null

	var angle: Float = 0f
		private set
	private var currentNormalizedOut: Float = 0f

	private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
	private var lastTouchAngle: Float = 0f
	private var centeringAnimator: ValueAnimator? = null
	private var atFullLock: Boolean = false

	var steeringChanged: ((Short) -> Unit)? = null

	var deadZone: Float = 0f
		set(value)
		{
			field = value.coerceIn(0f, 0.45f)
			recomputeOutput()
		}

	/** Exponential linearity curve (0f = purely linear, 0.8f = very smooth around 0° center). */
	var expo: Float = 0.25f
		set(value)
		{
			field = value.coerceIn(0f, 0.85f)
			recomputeOutput()
		}

	var travel: Float = 270f
		set(value)
		{
			field = value.coerceIn(90f, 540f)
			setAngleInternal(angle.coerceIn(-field, field), fromTouch = false)
		}

	/** Auto-center duration in ms. 0 = hold angle (cruise / no auto-return). */
	var returnDurationMs: Long = 260L
		set(value)
		{
			field = value.coerceIn(0L, 1000L)
		}

	var showTelemetryArc: Boolean = true
		set(value)
		{
			field = value
			invalidate()
		}

	var hapticsEnabled: Boolean = true
	var grabAnywhere: Boolean = true

	var wheelStyle: Int = STYLE_RALLY_BLUE
		set(value)
		{
			val clamped = value.coerceIn(0, 3)
			if(field != clamped)
			{
				field = clamped
				ensureBitmapLoaded()
				invalidate()
			}
		}

	init
	{
		ensureBitmapLoaded()
	}

	private fun skinResForStyle(style: Int): Int? = when(style)
	{
		STYLE_RALLY_BLUE -> R.drawable.wheel_skin_rally
		STYLE_GT3_CARBON -> R.drawable.wheel_skin_gt3
		STYLE_CLASSIC_WOOD -> R.drawable.wheel_skin_wood
		else -> null
	}

	private fun ensureBitmapLoaded()
	{
		if(cachedStyle == wheelStyle)
			return
		cachedStyle = wheelStyle
		val resId = skinResForStyle(wheelStyle)
		cachedBitmap = if(resId != null)
		{
			val opts = BitmapFactory.Options().apply {
				inPreferredConfig = Bitmap.Config.ARGB_8888
				inScaled = false
			}
			BitmapFactory.decodeResource(resources, resId, opts)
		}
		else null
	}

	private fun wheelRadius(): Float = min(width, height).toFloat() * 0.41f
	private fun centerX(): Float = width * 0.5f
	private fun centerY(): Float = height * 0.5f

	private fun pointerAngleDeg(x: Float, y: Float): Float =
		Math.toDegrees(atan2((y - centerY()).toDouble(), (x - centerX()).toDouble())).toFloat()

	fun computeOutputForNormalized(normInput: Float): Float
	{
		val clamped = normInput.coerceIn(-1f, 1f)
		val absIn = abs(clamped)
		if(absIn <= deadZone)
			return 0f
		val dz = ((absIn - deadZone) / (1f - deadZone)).coerceIn(0f, 1f)
		val curved = (1f - expo) * dz + expo * (dz * dz * dz)
		return curved.coerceIn(0f, 1f).withSign(clamped)
	}

	private fun recomputeOutput()
	{
		val norm = if(travel > 0f) (angle / travel).coerceIn(-1f, 1f) else 0f
		currentNormalizedOut = computeOutputForNormalized(norm)
		val axisShort = (currentNormalizedOut * Short.MAX_VALUE).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
		steeringChanged?.invoke(axisShort)
		invalidate()
	}

	private fun setAngleInternal(newAngle: Float, fromTouch: Boolean)
	{
		val prevAngle = angle
		val clamped = newAngle.coerceIn(-travel, travel)
		angle = clamped

		if(fromTouch && hapticsEnabled)
		{
			// Subtle center-crossing tick
			if((prevAngle < -1.5f && clamped >= 0f) || (prevAngle > 1.5f && clamped <= 0f))
			{
				haptics.trigger(false)
			}
			// Full-lock bump
			val nowLocked = abs(clamped) >= travel - 0.5f
			if(nowLocked && !atFullLock)
			{
				haptics.trigger(true)
			}
			atFullLock = nowLocked
		}
		else if(!fromTouch)
		{
			atFullLock = false
		}

		recomputeOutput()
	}

	fun reset()
	{
		centeringAnimator?.cancel()
		centeringAnimator = null
		activePointerId = MotionEvent.INVALID_POINTER_ID
		atFullLock = false
		setAngleInternal(0f, fromTouch = false)
	}

	override fun onDetachedFromWindow()
	{
		reset()
		super.onDetachedFromWindow()
	}

	override fun onDraw(canvas: Canvas)
	{
		val cx = centerX()
		val cy = centerY()
		val r = wheelRadius()
		if(r <= 4f)
			return

		ensureBitmapLoaded()

		// 1. Optional outer telemetry arc above wheel
		if(showTelemetryArc)
		{
			val density = resources.displayMetrics.density
			val trackR = r + 5f * density
			arcRect.set(cx - trackR, cy - trackR, cx + trackR, cy + trackR)

			hudPaint.style = Paint.Style.STROKE
			hudPaint.strokeCap = Paint.Cap.ROUND
			hudPaint.strokeWidth = 3.2f * density
			hudPaint.color = 0x38FFFFFF
			canvas.drawArc(arcRect, -150f, 120f, false, hudPaint)

			if(abs(currentNormalizedOut) > 0.008f)
			{
				val nearLock = abs(angle) >= travel * 0.92f
				hudPaint.color = if(nearLock) 0xFFFB7185.toInt() else 0xFF22D3EE.toInt()
				hudPaint.strokeWidth = 4.2f * density
				val sweep = currentNormalizedOut * 60f
				canvas.drawArc(arcRect, -90f, sweep, false, hudPaint)
			}

			// Top center 0° reference dot
			hudPaint.style = Paint.Style.FILL
			hudPaint.color = if(abs(angle) < 2.5f) 0xFF34D399.toInt() else 0x88FFFFFF.toInt()
			canvas.drawCircle(cx, cy - trackR, 2.8f * density, hudPaint)
		}

		// 2. Draw rotated steering wheel (PNG skin or Minimal HUD vector)
		canvas.save()
		canvas.rotate(angle, cx, cy)

		val bmp = cachedBitmap
		if(bmp != null && wheelStyle != STYLE_MINIMAL_HUD)
		{
			// Note: Our 512x512 PNGs have outer wheel radius = 0.46 * 512 = 0.92 * halfSize, axle dead-center at (256, 256)
			val halfSpan = r / 0.92f
			dstRect.set(cx - halfSpan, cy - halfSpan, cx + halfSpan, cy + halfSpan)
			canvas.drawBitmap(bmp, null, dstRect, bitmapPaint)

			// Live OLED screen angle readout inside the GT3 carbon wheel!
			if(wheelStyle == STYLE_GT3_CARBON)
			{
				textPaint.textSize = r * 0.135f
				textPaint.color = 0xFF22D3EE.toInt()
				val degText = "${angle.roundToInt()}°"
				val fm = textPaint.fontMetrics
				val textY = cy - (fm.ascent + fm.descent) * 0.5f
				canvas.drawText(degText, cx, textY, textPaint)
			}
		}
		else
		{
			// Minimalist Glass HUD Vector Wheel
			hudPaint.style = Paint.Style.STROKE
			hudPaint.strokeCap = Paint.Cap.ROUND
			hudPaint.strokeWidth = r * 0.075f
			hudPaint.color = 0x66E2E8F0
			canvas.drawCircle(cx, cy, r, hudPaint)

			hudPaint.strokeWidth = r * 0.042f
			hudPaint.color = 0x8838BDF8.toInt()
			val hubR = r * 0.20f
			canvas.drawLine(cx - r + r * 0.06f, cy, cx - hubR, cy, hudPaint)
			canvas.drawLine(cx + hubR, cy, cx + r - r * 0.06f, cy, hudPaint)
			canvas.drawLine(cx, cy + hubR, cx, cy + r - r * 0.06f, hudPaint)
			canvas.drawCircle(cx, cy, hubR, hudPaint)

			// 12 o'clock glowing cyan indicator
			hudPaint.style = Paint.Style.FILL
			hudPaint.color = 0xFF22D3EE.toInt()
			canvas.drawCircle(cx, cy - r, r * 0.065f, hudPaint)
		}

		canvas.restore()
	}

	override fun onTouchEvent(event: MotionEvent): Boolean
	{
		val r = wheelRadius()
		if(r <= 0f)
			return false

		when(event.actionMasked)
		{
			MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
			{
				if(activePointerId != MotionEvent.INVALID_POINTER_ID)
					return true

				val idx = event.actionIndex
				val x = event.getX(idx)
				val y = event.getY(idx)
				val dist = hypot(x - centerX(), y - centerY())
				val minGrab = if(grabAnywhere) r * 0.10f else r * 0.52f
				val maxGrab = r * 1.28f
				if(dist < minGrab || dist > maxGrab)
					return false

				if(event.actionMasked == MotionEvent.ACTION_DOWN)
					requestUnbufferedDispatch(event)

				centeringAnimator?.cancel()
				centeringAnimator = null
				activePointerId = event.getPointerId(idx)
				lastTouchAngle = pointerAngleDeg(x, y)
				return true
			}

			MotionEvent.ACTION_MOVE ->
			{
				if(activePointerId == MotionEvent.INVALID_POINTER_ID)
					return false
				val idx = event.findPointerIndex(activePointerId)
				if(idx < 0)
					return true

				val nextAngle = pointerAngleDeg(event.getX(idx), event.getY(idx))
				var delta = nextAngle - lastTouchAngle
				if(delta > 180f) delta -= 360f
				if(delta < -180f) delta += 360f
				lastTouchAngle = nextAngle
				setAngleInternal(angle + delta, fromTouch = true)
				return true
			}

			MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
			{
				val idx = event.actionIndex
				if(event.getPointerId(idx) == activePointerId)
				{
					activePointerId = MotionEvent.INVALID_POINTER_ID
					startAutoCenter()
				}
				return true
			}

			MotionEvent.ACTION_CANCEL ->
			{
				if(activePointerId != MotionEvent.INVALID_POINTER_ID)
				{
					activePointerId = MotionEvent.INVALID_POINTER_ID
					startAutoCenter()
				}
				return true
			}
		}
		return true
	}

	private fun startAutoCenter()
	{
		centeringAnimator?.cancel()
		if(returnDurationMs <= 0L || abs(angle) < 0.2f)
		{
			if(returnDurationMs > 0L)
				setAngleInternal(0f, fromTouch = false)
			return
		}
		centeringAnimator = ValueAnimator.ofFloat(angle, 0f).apply {
			duration = returnDurationMs
			interpolator = DecelerateInterpolator(1.8f)
			addUpdateListener { setAngleInternal(it.animatedValue as Float, fromTouch = false) }
			start()
		}
	}
}
