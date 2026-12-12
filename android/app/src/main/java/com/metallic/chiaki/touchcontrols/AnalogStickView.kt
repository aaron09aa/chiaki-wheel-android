// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.touchcontrols

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.metallic.chiaki.R
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

class AnalogStickView @JvmOverloads constructor(
	context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr)
{
	val radius: Float
	private val handleRadius: Float
	private val drawableBase: Drawable?
	private val drawableHandle: Drawable?

	/**
	 * When true, acts as a hybrid mobile touch-camera pad:
	 * - Swiping responds immediately with velocity boost.
	 * - Keeping your finger held on screen continues turning smoothly at the held offset speed.
	 * - Lifting your finger (or returning to center) stops immediately.
	 */
	var cameraSwipeMode: Boolean = false
		set(value)
		{
			if(field != value)
			{
				field = value
				reset()
			}
		}

	/** Sensitivity multiplier (0.5f..3.0f). Applies to both Touch Camera and Classic Stick modes. */
	var sensitivity: Float = 1.35f
		set(value)
		{
			field = value.coerceIn(0.4f, 3.5f)
		}

	/**
	 * Anti-deadzone boost (0f..0.35f) to overcome PS5/GTA's internal right-stick deadzone
	 * so small thumb movements rotate the camera smoothly instead of crawling until the edge.
	 */
	var antiDeadZone: Float = 0.16f
		set(value)
		{
			field = value.coerceIn(0f, 0.35f)
		}

	var showIdleIndicator: Boolean = false
		set(value)
		{
			field = value
			invalidate()
		}

	var state = Vector(0f, 0f)
		private set(value)
		{
			field = value
			stateChangedCallback?.let { it(field) }
		}

	var stateChangedCallback: ((Vector) -> Unit)? = null
	var deadZone: Float = 0f
		set(value)
		{
			field = value.coerceIn(0f, 0.99f)
			if(!cameraSwipeMode)
				updateStickState(touchTracker.currentPosition)
		}

	private val touchTracker = TouchTracker().also {
		it.positionChangedCallback = this::onTrackedPositionChanged
	}

	private var center: Vector? = null
	private var handlePosition: Vector = Vector(0f, 0f)

	// Hybrid Swipe + Continuous Hold camera state
	private var swipeAnchorPos: Vector? = null
	private var lastSwipePos: Vector? = null
	private var lastSwipeTimeNs: Long = 0L
	private var holdVx: Float = 0f
	private var holdVy: Float = 0f
	private var smoothVx: Float = 0f
	private var smoothVy: Float = 0f
	private var swipeDecayScheduled: Boolean = false

	private val swipeDecayRunnable = object : Runnable {
		override fun run()
		{
			swipeDecayScheduled = false
			if(!cameraSwipeMode || lastSwipePos == null)
				return

			val elapsedMs = (SystemClock.elapsedRealtimeNanos() - lastSwipeTimeNs) / 1_000_000L
			if(elapsedMs > 28L)
			{
				// Decay ONLY the transient flick boost; keep continuous holdVx/holdVy active while finger stays down!
				smoothVx *= 0.45f
				smoothVy *= 0.45f
				if(hypot(smoothVx, smoothVy) < 0.02f)
				{
					smoothVx = 0f
					smoothVy = 0f
					emitHybridCameraState()
					return
				}
				emitHybridCameraState()
				scheduleSwipeDecay()
			}
			else
			{
				scheduleSwipeDecay()
			}
		}
	}

	init
	{
		context.theme.obtainStyledAttributes(attrs, R.styleable.AnalogStickView, 0, 0).apply {
			radius = getDimension(R.styleable.AnalogStickView_radius, 0f)
			handleRadius = getDimension(R.styleable.AnalogStickView_handleRadius, 0f)
			drawableBase = getDrawable(R.styleable.AnalogStickView_drawableBase)
			drawableHandle = getDrawable(R.styleable.AnalogStickView_drawableHandle)
			recycle()
		}
	}

	private fun scheduleSwipeDecay()
	{
		if(!swipeDecayScheduled)
		{
			swipeDecayScheduled = true
			postOnAnimation(swipeDecayRunnable)
		}
	}

	fun reset()
	{
		removeCallbacks(swipeDecayRunnable)
		swipeDecayScheduled = false
		swipeAnchorPos = null
		lastSwipePos = null
		holdVx = 0f
		holdVy = 0f
		smoothVx = 0f
		smoothVy = 0f
		touchTracker.reset()
	}

	override fun onDetachedFromWindow()
	{
		reset()
		super.onDetachedFromWindow()
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)
		if(cameraSwipeMode)
			return

		val drawCenter = center ?: if(showIdleIndicator && width > 0 && height > 0) Vector(width * 0.5f, height * 0.5f) else null
		if(drawCenter != null)
		{
			val circleRadius = radius + handleRadius
			drawableBase?.setBounds(
				(drawCenter.x - circleRadius).toInt(),
				(drawCenter.y - circleRadius).toInt(),
				(drawCenter.x + circleRadius).toInt(),
				(drawCenter.y + circleRadius).toInt()
			)
			drawableBase?.draw(canvas)

			val handleX = drawCenter.x + handlePosition.x * radius
			val handleY = drawCenter.y + handlePosition.y * radius
			drawableHandle?.setBounds(
				(handleX - handleRadius).toInt(),
				(handleY - handleRadius).toInt(),
				(handleX + handleRadius).toInt(),
				(handleY + handleRadius).toInt()
			)
			drawableHandle?.draw(canvas)
		}
	}

	private fun onTrackedPositionChanged(position: Vector?)
	{
		if(cameraSwipeMode)
			updateHybridCameraState(position)
		else
			updateStickState(position)
	}

	private fun updateHybridCameraState(position: Vector?)
	{
		if(position == null)
		{
			removeCallbacks(swipeDecayRunnable)
			swipeDecayScheduled = false
			swipeAnchorPos = null
			lastSwipePos = null
			holdVx = 0f
			holdVy = 0f
			smoothVx = 0f
			smoothVy = 0f
			handlePosition = Vector(0f, 0f)
			state = Vector(0f, 0f)
			return
		}

		val nowNs = SystemClock.elapsedRealtimeNanos()
		val anchor = swipeAnchorPos
		val prev = lastSwipePos
		lastSwipePos = position

		if(anchor == null || prev == null)
		{
			swipeAnchorPos = position
			lastSwipeTimeNs = nowNs
			holdVx = 0f
			holdVy = 0f
			smoothVx = 0f
			smoothVy = 0f
			return
		}

		val density = resources.displayMetrics.density.coerceAtLeast(1f)
		val dtSec = ((nowNs - lastSwipeTimeNs) / 1_000_000_000f).coerceIn(0.004f, 0.050f)
		lastSwipeTimeNs = nowNs

		// 1. Continuous hold component based on displacement from initial touch anchor
		val holdRadiusPx = (if(radius > 0f) radius else 48f * density) * 1.15f / sensitivity
		val rawHoldX = (position.x - anchor.x) / holdRadiusPx
		val rawHoldY = (position.y - anchor.y) / holdRadiusPx
		val holdMag = hypot(rawHoldX, rawHoldY)
		if(holdMag > 1f)
		{
			holdVx = rawHoldX / holdMag
			holdVy = rawHoldY / holdMag
		}
		else
		{
			holdVx = rawHoldX
			holdVy = rawHoldY
		}

		// 2. Instant swipe velocity boost while actively moving finger
		val dxDp = (position.x - prev.x) / density
		val dyDp = (position.y - prev.y) / density
		if(hypot(dxDp, dyDp) >= 0.15f)
		{
			val refDpPerSec = 460f / sensitivity
			val rawVx = (dxDp / dtSec) / refDpPerSec
			val rawVy = (dyDp / dtSec) / refDpPerSec
			val blend = 0.55f
			smoothVx = smoothVx * (1f - blend) + rawVx * blend
			smoothVy = smoothVy * (1f - blend) + rawVy * blend
		}

		emitHybridCameraState()
		scheduleSwipeDecay()
	}

	private fun emitHybridCameraState()
	{
		val combX = holdVx + smoothVx * 0.50f
		val combY = holdVy + smoothVy * 0.50f
		val mag = hypot(combX, combY)
		if(mag <= 0.03f)
		{
			state = Vector(0f, 0f)
			return
		}

		val clampedMag = mag.coerceAtMost(1f)
		val shaped = clampedMag.toDouble().pow(0.82).toFloat()
		val boosted = (antiDeadZone + (1f - antiDeadZone) * shaped).coerceIn(0f, 1f)

		val nx = combX / mag
		val ny = combY / mag
		state = Vector(
			(nx * boosted).coerceIn(-1f, 1f),
			(ny * boosted).coerceIn(-1f, 1f)
		)
	}

	private fun updateStickState(position: Vector?)
	{
		if(radius <= 0f)
			return

		if(position == null)
		{
			center = null
			state = Vector(0f, 0f)
			handlePosition = Vector(0f, 0f)
			invalidate()
			return
		}

		val activeCenter: Vector = this.center ?: position
		this.center = activeCenter

		val dir = position - activeCenter
		val length = dir.length
		val effectiveRadius = (radius / sensitivity).coerceAtLeast(radius * 0.35f)

		if(length > 0f)
		{
			val strength = (length / effectiveRadius).coerceIn(0f, 1f)
			val visualStrength = (length / radius).coerceIn(0f, 1f)
			val dirNormalized = dir / length
			handlePosition = dirNormalized * visualStrength
			val dirBoxNormalized =
				if(abs(dirNormalized.x) > abs(dirNormalized.y))
					dirNormalized / abs(dirNormalized.x)
				else
					dirNormalized / abs(dirNormalized.y)
			val afterDeadZone = ((strength - deadZone) / (1f - deadZone)).coerceIn(0f, 1f)
			val outputStrength = if(afterDeadZone > 0.005f)
			{
				(antiDeadZone + (1f - antiDeadZone) * afterDeadZone).coerceIn(0f, 1f)
			}
			else 0f
			state = dirBoxNormalized * outputStrength
		}
		else
		{
			handlePosition = Vector(0f, 0f)
			state = Vector(0f, 0f)
		}

		invalidate()
	}

	override fun onTouchEvent(event: MotionEvent): Boolean
	{
		if(event.actionMasked == MotionEvent.ACTION_DOWN)
			requestUnbufferedDispatch(event)
		touchTracker.touchEvent(event)
		return true
	}
}
