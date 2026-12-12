// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.touchcontrols

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * Progressive vertical analog pedal slider (0..255) for L2 (Brake) and R2 (Gas).
 * Supports instant grab-and-slide modulation with frosted glass HUD styling and unbuffered touch dispatch.
 */
class AnalogPedalView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr)
{
	var isBrake: Boolean = false
		set(value)
		{
			field = value
			cachedGradientHeight = -1
			invalidate()
		}

	var topLabel: String = "R2"
		set(value)
		{
			field = value
			invalidate()
		}

	var bottomLabel: String = "GAS"
		set(value)
		{
			field = value
			invalidate()
		}

	var valueChanged: ((UByte) -> Unit)? = null

	private var progress: Float = 0f
	private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID

	private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		style = Paint.Style.STROKE
	}
	private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		textAlign = Paint.Align.CENTER
		isFakeBoldText = true
	}

	private val outerRect = RectF()
	private val clipPath = Path()
	private val fillRect = RectF()
	private var cachedGradientHeight = -1

	fun reset()
	{
		activePointerId = MotionEvent.INVALID_POINTER_ID
		setProgressInternal(0f)
	}

	override fun onDetachedFromWindow()
	{
		reset()
		super.onDetachedFromWindow()
	}

	private fun setProgressInternal(newVal: Float)
	{
		val clamped = newVal.coerceIn(0f, 1f)
		if(progress != clamped)
		{
			progress = clamped
			val byteVal = (clamped * 255f).roundToInt().coerceIn(0, 255).toUByte()
			valueChanged?.invoke(byteVal)
			invalidate()
		}
	}

	private fun ensureGradient()
	{
		if(cachedGradientHeight == height || height <= 0)
			return
		cachedGradientHeight = height
		val colors = if(isBrake)
			intArrayOf(0xCCFB7185.toInt(), 0xDDE11D48.toInt())
		else
			intArrayOf(0xCC22D3EE.toInt(), 0xDD10B981.toInt())
		fillPaint.shader = LinearGradient(
			0f, 0f, 0f, height.toFloat(),
			colors[0], colors[1],
			Shader.TileMode.CLAMP
		)
	}

	override fun onDraw(canvas: Canvas)
	{
		val w = width.toFloat()
		val h = height.toFloat()
		if(w <= 4f || h <= 4f)
			return

		ensureGradient()
		val density = resources.displayMetrics.density
		val corner = 14f * density
		val inset = 1.5f * density
		outerRect.set(inset, inset, w - inset, h - inset)

		// Frosted dark glass body
		bgPaint.color = 0xB80E121C.toInt()
		canvas.drawRoundRect(outerRect, corner, corner, bgPaint)

		// Progressive fill bar clipped to rounded pedal
		if(progress > 0.005f)
		{
			canvas.save()
			clipPath.reset()
			clipPath.addRoundRect(outerRect, corner, corner, Path.Direction.CW)
			canvas.clipPath(clipPath)
			val fillTop = outerRect.bottom - outerRect.height() * progress
			fillRect.set(outerRect.left, fillTop, outerRect.right, outerRect.bottom)
			canvas.drawRect(fillRect, fillPaint)
			canvas.restore()
		}

		// Pedal grip horizontal grooves
		tickPaint.color = 0x26FFFFFF
		tickPaint.strokeWidth = 1.2f * density
		for(i in 1..4)
		{
			val ty = outerRect.top + outerRect.height() * (i / 5f)
			canvas.drawLine(w * 0.24f, ty, w * 0.76f, ty, tickPaint)
		}

		// Glass border (glows when active)
		borderPaint.strokeWidth = 1.4f * density
		borderPaint.color = when
		{
			progress <= 0.02f -> 0x36FFFFFF
			isBrake -> 0xCCFB7185.toInt()
			else -> 0xCC22D3EE.toInt()
		}
		canvas.drawRoundRect(outerRect, corner, corner, borderPaint)

		// Labels: Top (R2/L2), Middle (0-100%), Bottom (GAS/FRENO)
		textPaint.textSize = 11.5f * density
		textPaint.color = if(isBrake) 0xFFFECDD3.toInt() else 0xFFA7F3D0.toInt()
		canvas.drawText(topLabel, w * 0.5f, outerRect.top + 16f * density, textPaint)

		textPaint.textSize = 11f * density
		textPaint.color = 0xEEFFFFFF.toInt()
		val pct = "${(progress * 100f).roundToInt()}%"
		canvas.drawText(pct, w * 0.5f, h * 0.52f, textPaint)

		textPaint.textSize = 9.5f * density
		textPaint.color = 0xAAFFFFFF.toInt()
		canvas.drawText(bottomLabel, w * 0.5f, outerRect.bottom - 8f * density, textPaint)
	}

	private fun updateFromTouchY(y: Float)
	{
		if(height <= 0)
			return
		val pad = height * 0.08f
		val usable = (height - 2f * pad).coerceAtLeast(1f)
		val raw = 1f - ((y - pad) / usable)
		setProgressInternal(raw)
	}

	override fun onTouchEvent(event: MotionEvent): Boolean
	{
		when(event.actionMasked)
		{
			MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
			{
				if(activePointerId != MotionEvent.INVALID_POINTER_ID)
					return true
				if(event.actionMasked == MotionEvent.ACTION_DOWN)
					requestUnbufferedDispatch(event)
				val idx = event.actionIndex
				activePointerId = event.getPointerId(idx)
				updateFromTouchY(event.getY(idx))
				return true
			}
			MotionEvent.ACTION_MOVE ->
			{
				if(activePointerId == MotionEvent.INVALID_POINTER_ID)
					return false
				val idx = event.findPointerIndex(activePointerId)
				if(idx >= 0)
					updateFromTouchY(event.getY(idx))
				return true
			}
			MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
			{
				if(event.getPointerId(event.actionIndex) == activePointerId)
				{
					activePointerId = MotionEvent.INVALID_POINTER_ID
					setProgressInternal(0f)
				}
				return true
			}
			MotionEvent.ACTION_CANCEL ->
			{
				activePointerId = MotionEvent.INVALID_POINTER_ID
				setProgressInternal(0f)
				return true
			}
		}
		return true
	}
}
