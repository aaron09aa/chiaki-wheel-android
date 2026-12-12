// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.touchcontrols

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.widget.SwitchCompat
import androidx.constraintlayout.widget.ConstraintLayout
import com.metallic.chiaki.R
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.databinding.FragmentControlsBinding
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

internal interface StreamHostCallbacks
{
	fun onLowLatencyChanged(enabled: Boolean)
	fun onPauseSensorsChanged(paused: Boolean)
	fun onHighRefreshChanged(enabled: Boolean)
	fun getDisplayModeIndex(): Int
	fun setDisplayModeIndex(index: Int)
	fun getVideoStats(): Pair<Int, Float>
}

internal class ControlsEditor(
	private val binding: FragmentControlsBinding,
	private val preferences: SharedPreferences,
	private val resetInput: () -> Unit,
	private val hostCallbacks: StreamHostCallbacks?,
	private val onSettingsApplied: () -> Unit
)
{
	companion object
	{
		const val TRIGGER_MODE_PEDALS = 0
		const val TRIGGER_MODE_BUTTONS = 1
		const val TRIGGER_MODE_BOTH = 2
	}

	private val root: ConstraintLayout = binding.root
	private val context: Context = root.context
	private val density: Float = context.resources.displayMetrics.density

	private data class EditableTarget(
		val name: String,
		val primaryView: View,
		val groupViews: List<View> = listOf(primaryView)
	)

	private val faceGroup = listOf(
		binding.crossButtonView,
		binding.moonButtonView,
		binding.pyramidButtonView,
		binding.boxButtonView
	)

	private val editableTargets = listOf(
		EditableTarget("Volante", binding.steeringWheelView),
		EditableTarget("Pedal Gas (R2)", binding.gasPedalView),
		EditableTarget("Pedal Freno (L2)", binding.brakePedalView),
		EditableTarget("Cruceta", binding.dpadView),
		EditableTarget("Botones Acción (✕○□△)", binding.crossButtonView, faceGroup),
		EditableTarget("Botón L1", binding.l1ButtonView),
		EditableTarget("Botón R1", binding.r1ButtonView),
		EditableTarget("Botón L2", binding.l2ButtonView),
		EditableTarget("Botón R2", binding.r2ButtonView),
		EditableTarget("Botón L3", binding.l3ButtonView),
		EditableTarget("Botón R3", binding.r3ButtonView),
		EditableTarget("Panel táctil", binding.touchpadView),
		EditableTarget("Botón PS", binding.psButtonView),
		EditableTarget("Options", binding.optionsButtonView),
		EditableTarget("Share", binding.shareButtonView)
	)

	private val originalControlViews: List<View> = listOf(
		binding.dpadView,
		binding.crossButtonView,
		binding.moonButtonView,
		binding.pyramidButtonView,
		binding.boxButtonView,
		binding.l1ButtonView,
		binding.r1ButtonView,
		binding.l2ButtonView,
		binding.r2ButtonView,
		binding.l3ButtonView,
		binding.r3ButtonView,
		binding.psButtonView,
		binding.optionsButtonView,
		binding.shareButtonView,
		binding.touchpadView,
		binding.leftAnalogStickView,
		binding.rightAnalogStickView
	)

	private val allManagedViews: List<View> = (
		editableTargets.flatMap { it.groupViews } +
			listOf(binding.leftAnalogStickView, binding.rightAnalogStickView)
	).distinct()

	private var visualEditActive = false
	private var selectedTarget: EditableTarget? = null

	private val visualOverlay = VisualEditOverlayView(context)
	private val editToolbar = buildEditToolbar()
	private var toolbarTitleText: TextView? = null
	private var toolbarScaleSeek: SeekBar? = null
	private var toolbarScaleLabel: TextView? = null
	private var toolbarAlphaSeek: SeekBar? = null
	private var toolbarAlphaLabel: TextView? = null
	private var suppressToolbarCallbacks = false

	private val modalBackdrop = FrameLayout(context)
	private var curvePreviewView: CurvePreviewView? = null

	private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
		restoreAllTransforms()
	}

	init
	{
		binding.gasPedalView.isBrake = false
		binding.gasPedalView.topLabel = "R2"
		binding.gasPedalView.bottomLabel = "GAS"

		binding.brakePedalView.isBrake = true
		binding.brakePedalView.topLabel = "L2"
		binding.brakePedalView.bottomLabel = "FRENO"

		visualOverlay.visibility = View.GONE
		root.addView(visualOverlay, ConstraintLayout.LayoutParams(
			ConstraintLayout.LayoutParams.MATCH_PARENT,
			ConstraintLayout.LayoutParams.MATCH_PARENT
		))

		editToolbar.visibility = View.GONE
		val toolbarLp = ConstraintLayout.LayoutParams(
			ConstraintLayout.LayoutParams.WRAP_CONTENT,
			ConstraintLayout.LayoutParams.WRAP_CONTENT
		).apply {
			topToBottom = binding.hudTopBar.id
			startToStart = ConstraintLayout.LayoutParams.PARENT_ID
			endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
			topMargin = dp(6)
		}
		editToolbar.translationZ = dp(24).toFloat()
		root.addView(editToolbar, toolbarLp)

		setupModalOverlay()
		root.addOnLayoutChangeListener(layoutListener)

		binding.visualEditButton.setOnClickListener {
			if(modalBackdrop.visibility == View.VISIBLE)
				closeModal()
			setVisualEditMode(!visualEditActive)
		}

		binding.editControlsButton.setOnClickListener {
			if(visualEditActive)
				setVisualEditMode(false)
			if(modalBackdrop.visibility == View.VISIBLE)
				closeModal()
			else
				openModal()
		}

		applyAllSettings()
	}

	private fun dp(value: Int): Int = (value * density).roundToInt()
	private fun dpF(value: Float): Float = value * density

	private fun key(view: View, prop: String): String =
		"control.${root.resources.getResourceEntryName(view.id)}.$prop"

	fun restoreAllTransforms()
	{
		if(root.width <= 0 || root.height <= 0)
			return
		val globalButtonsAlpha = preferences.getInt("buttons_opacity", 58) / 100f
		for(view in allManagedViews)
		{
			view.translationX = root.width * preferences.getFloat(key(view, "x"), 0f)
			view.translationY = root.height * preferences.getFloat(key(view, "y"), 0f)
			val scale = preferences.getFloat(key(view, "scale"), 1f)
			view.scaleX = scale
			view.scaleY = scale
			if(view !== binding.steeringWheelView)
			{
				val defaultAlpha = if(view in originalControlViews) globalButtonsAlpha else 1f
				view.alpha = preferences.getFloat(key(view, "alpha"), defaultAlpha)
			}
		}
	}

	private fun saveViewTransform(view: View)
	{
		if(root.width <= 0 || root.height <= 0)
			return
		preferences.edit()
			.putFloat(key(view, "x"), view.translationX / root.width)
			.putFloat(key(view, "y"), view.translationY / root.height)
			.putFloat(key(view, "scale"), view.scaleX)
			.apply()
	}

	fun isTriggerPedalsVisible(): Boolean
	{
		val mode = preferences.getInt("trigger_mode", TRIGGER_MODE_PEDALS)
		return mode == TRIGGER_MODE_PEDALS || mode == TRIGGER_MODE_BOTH
	}

	fun isTriggerButtonsVisible(): Boolean
	{
		val mode = preferences.getInt("trigger_mode", TRIGGER_MODE_PEDALS)
		return mode == TRIGGER_MODE_BUTTONS || mode == TRIGGER_MODE_BOTH
	}

	fun isTelemetryVisible(): Boolean = preferences.getBoolean("show_telemetry", true)
	fun isPauseSensorsEnabled(): Boolean = preferences.getBoolean("pause_sensors_wheel", true)
	fun isLowLatencyVideoEnabled(): Boolean = preferences.getBoolean("low_latency_video", true)
	fun isHighRefreshEnabled(): Boolean = preferences.getBoolean("high_refresh_120hz", true)

	fun applyAllSettings()
	{
		with(binding.steeringWheelView) {
			deadZone = preferences.getInt("dead_zone", 0) / 100f
			expo = preferences.getInt("expo", 25) / 100f
			travel = preferences.getInt("travel", 270).toFloat()
			returnDurationMs = preferences.getInt("return_ms", 260).toLong()
			wheelStyle = preferences.getInt("style", SteeringWheelView.STYLE_RALLY_BLUE)
			alpha = preferences.getInt("opacity", 92) / 100f
			showTelemetryArc = preferences.getBoolean("telemetry_arc", true)
			grabAnywhere = preferences.getBoolean("grab_anywhere", true)
			hapticsEnabled = preferences.getBoolean("wheel_haptics", true)
		}

		binding.rightAnalogStickView.cameraSwipeMode = preferences.getInt("right_stick_mode", 0) == 0
		binding.rightAnalogStickView.sensitivity = preferences.getInt("right_stick_sens", 135) / 100f
		binding.rightAnalogStickView.antiDeadZone = preferences.getInt("right_stick_anti_dz", 16) / 100f
		binding.rightAnalogStickView.deadZone = preferences.getInt("right_stick_dead_zone", 0) / 100f
		// Left stick always stays classic analog stick with neutral 1.0x sensitivity
		binding.leftAnalogStickView.cameraSwipeMode = false
		binding.leftAnalogStickView.sensitivity = 1.0f
		binding.leftAnalogStickView.antiDeadZone = 0f

		val globalButtonsAlpha = preferences.getInt("buttons_opacity", 58) / 100f
		for(v in originalControlViews)
		{
			v.alpha = preferences.getFloat(key(v, "alpha"), globalButtonsAlpha)
		}

		val showPedals = isTriggerPedalsVisible()
		val showButtons = isTriggerButtonsVisible()
		binding.gasPedalView.visibility = if(showPedals) View.VISIBLE else View.GONE
		binding.brakePedalView.visibility = if(showPedals) View.VISIBLE else View.GONE
		binding.l2ButtonView.visibility = if(showButtons) View.VISIBLE else View.GONE
		binding.r2ButtonView.visibility = if(showButtons) View.VISIBLE else View.GONE
		if(!showPedals)
		{
			binding.gasPedalView.reset()
			binding.brakePedalView.reset()
		}

		binding.telemetryBadge.visibility = if(isTelemetryVisible()) View.VISIBLE else View.GONE

		hostCallbacks?.onLowLatencyChanged(isLowLatencyVideoEnabled())
		hostCallbacks?.onHighRefreshChanged(isHighRefreshEnabled())
		onSettingsApplied()
		curvePreviewView?.invalidate()
	}

	/** Handles Android Back button: closes visual editor or settings modal before exiting stream. */
	fun handleBackPressed(): Boolean
	{
		if(visualEditActive)
		{
			setVisualEditMode(false)
			return true
		}
		if(modalBackdrop.visibility == View.VISIBLE)
		{
			closeModal()
			return true
		}
		return false
	}

	// =========================================================================
	// DIRECT VISUAL DRAG & SCALE HUD EDITOR ("MOVER HUD")
	// =========================================================================
	private fun setVisualEditMode(active: Boolean)
	{
		if(visualEditActive == active)
			return
		visualEditActive = active
		resetInput()

		binding.visualEditButton.setBackgroundResource(
			if(active) R.drawable.bg_hud_chip_active else R.drawable.bg_hud_chip_idle
		)
		binding.visualEditButton.text = if(active) "Editando" else "Mover HUD"

		visualOverlay.visibility = if(active) View.VISIBLE else View.GONE
		editToolbar.visibility = if(active) View.VISIBLE else View.GONE

		if(active)
		{
			val firstVisible = editableTargets.firstOrNull { it.primaryView.isShown } ?: editableTargets.first()
			selectEditableTarget(firstVisible)
			visualOverlay.invalidate()
		}
		else
		{
			selectedTarget = null
		}
	}

	private fun selectEditableTarget(target: EditableTarget)
	{
		selectedTarget = target
		suppressToolbarCallbacks = true
		toolbarTitleText?.text = target.name
		val scalePct = (target.primaryView.scaleX * 100f).roundToInt().coerceIn(50, 175)
		toolbarScaleSeek?.progress = scalePct - 50
		toolbarScaleLabel?.text = "$scalePct%"

		val currentAlphaPct = if(target.primaryView === binding.steeringWheelView)
			preferences.getInt("opacity", 92)
		else
			(target.primaryView.alpha * 100f).roundToInt().coerceIn(20, 100)
		toolbarAlphaSeek?.progress = currentAlphaPct - 20
		toolbarAlphaLabel?.text = "$currentAlphaPct%"
		suppressToolbarCallbacks = false
		visualOverlay.invalidate()
	}

	private fun buildEditToolbar(): View
	{
		val bar = LinearLayout(context).apply {
			orientation = LinearLayout.HORIZONTAL
			gravity = Gravity.CENTER_VERTICAL
			background = roundedGlassDrawable(0xDE0B0F1A.toInt(), 0x4022D3EE, 14f)
			setPadding(dp(12), dp(7), dp(12), dp(7))
		}

		val title = TextView(context).apply {
			text = "Volante"
			setTextColor(0xFF67E8F9.toInt())
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
			typeface = Typeface.DEFAULT_BOLD
		}
		toolbarTitleText = title
		bar.addView(title)

		val sizeCaption = TextView(context).apply {
			text = "  Tamaño:"
			setTextColor(0xCCFFFFFF.toInt())
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
		}
		bar.addView(sizeCaption)

		val sizeVal = TextView(context).apply {
			text = "100%"
			setTextColor(Color.WHITE)
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
			typeface = Typeface.MONOSPACE
			minWidth = dp(38)
			gravity = Gravity.END
		}
		toolbarScaleLabel = sizeVal

		val sizeSeek = SeekBar(context).apply {
			max = 125 // 50%..175%
			progress = 50
			thumbTintList = ColorStateList.valueOf(0xFF22D3EE.toInt())
			progressTintList = ColorStateList.valueOf(0xFF22D3EE.toInt())
			layoutParams = LinearLayout.LayoutParams(dp(105), ViewGroup.LayoutParams.WRAP_CONTENT)
			setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
				override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean)
				{
					val pct = progress + 50
					sizeVal.text = "$pct%"
					if(!suppressToolbarCallbacks && fromUser)
					{
						val target = selectedTarget ?: return
						val sc = pct / 100f
						for(v in target.groupViews)
						{
							v.scaleX = sc
							v.scaleY = sc
							saveViewTransform(v)
						}
						visualOverlay.invalidate()
					}
				}
				override fun onStartTrackingTouch(seekBar: SeekBar?) {}
				override fun onStopTrackingTouch(seekBar: SeekBar?) {}
			})
		}
		toolbarScaleSeek = sizeSeek
		bar.addView(sizeSeek)
		bar.addView(sizeVal)

		val alphaCaption = TextView(context).apply {
			text = "  Opacidad:"
			setTextColor(0xCCFFFFFF.toInt())
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
		}
		bar.addView(alphaCaption)

		val alphaVal = TextView(context).apply {
			text = "100%"
			setTextColor(Color.WHITE)
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
			typeface = Typeface.MONOSPACE
			minWidth = dp(38)
			gravity = Gravity.END
		}
		toolbarAlphaLabel = alphaVal

		val alphaSeek = SeekBar(context).apply {
			max = 80 // 20%..100%
			progress = 80
			thumbTintList = ColorStateList.valueOf(0xFF38BDF8.toInt())
			progressTintList = ColorStateList.valueOf(0xFF38BDF8.toInt())
			layoutParams = LinearLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT)
			setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
				override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean)
				{
					val pct = progress + 20
					alphaVal.text = "$pct%"
					if(!suppressToolbarCallbacks && fromUser)
					{
						val target = selectedTarget ?: return
						if(target.primaryView === binding.steeringWheelView)
						{
							preferences.edit().putInt("opacity", pct).apply()
							binding.steeringWheelView.alpha = pct / 100f
						}
						else
						{
							val a = pct / 100f
							for(v in target.groupViews)
							{
								v.alpha = a
								preferences.edit().putFloat(key(v, "alpha"), a).apply()
							}
						}
					}
				}
				override fun onStartTrackingTouch(seekBar: SeekBar?) {}
				override fun onStopTrackingTouch(seekBar: SeekBar?) {}
			})
		}
		toolbarAlphaSeek = alphaSeek
		bar.addView(alphaSeek)
		bar.addView(alphaVal)

		val resetBtn = makeActionChip("Restaurar", accent = false) {
			resetPositionsOnly()
		}.apply {
			layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)).apply {
				marginStart = dp(10)
			}
		}
		bar.addView(resetBtn)

		val doneBtn = makeActionChip("Listo", accent = true) {
			setVisualEditMode(false)
		}.apply {
			layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)).apply {
				marginStart = dp(6)
			}
		}
		bar.addView(doneBtn)

		return bar
	}

	private fun resetPositionsOnly()
	{
		val ed = preferences.edit()
		for(v in allManagedViews)
		{
			ed.remove(key(v, "x"))
			ed.remove(key(v, "y"))
			ed.remove(key(v, "scale"))
			ed.remove(key(v, "alpha"))
			v.translationX = 0f
			v.translationY = 0f
			v.scaleX = 1f
			v.scaleY = 1f
			if(v !== binding.steeringWheelView)
				v.alpha = 1f
		}
		ed.apply()
		selectedTarget?.let { selectEditableTarget(it) }
		visualOverlay.invalidate()
	}

	private inner class VisualEditOverlayView(ctx: Context) : View(ctx)
	{
		private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			style = Paint.Style.STROKE
			strokeWidth = dpF(1.5f)
			pathEffect = DashPathEffect(floatArrayOf(dpF(6f), dpF(4f)), 0f)
		}
		private val selectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			style = Paint.Style.STROKE
			strokeWidth = dpF(2.4f)
			color = 0xFF22D3EE.toInt()
		}
		private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			style = Paint.Style.FILL
			color = 0x1A22D3EE
		}
		private val tmpRect = RectF()
		private val rootLoc = IntArray(2)
		private val viewLoc = IntArray(2)

		private var draggingTarget: EditableTarget? = null
		private var lastX = 0f
		private var lastY = 0f

		private fun computeTargetBounds(target: EditableTarget, outRect: RectF): Boolean
		{
			val visibleViews = target.groupViews.filter { it.isShown && it.width > 0 && it.height > 0 }
			if(visibleViews.isEmpty())
				return false
			root.getLocationInWindow(rootLoc)
			var minL = Float.MAX_VALUE
			var minT = Float.MAX_VALUE
			var maxR = -Float.MAX_VALUE
			var maxB = -Float.MAX_VALUE
			for(v in visibleViews)
			{
				v.getLocationInWindow(viewLoc)
				val l = (viewLoc[0] - rootLoc[0]).toFloat()
				val t = (viewLoc[1] - rootLoc[1]).toFloat()
				val r = l + v.width * v.scaleX
				val b = t + v.height * v.scaleY
				if(l < minL) minL = l
				if(t < minT) minT = t
				if(r > maxR) maxR = r
				if(b > maxB) maxB = b
			}
			outRect.set(minL, minT, maxR, maxB)
			return true
		}

		override fun onDraw(canvas: Canvas)
		{
			canvas.drawColor(0x30000000)
			val corner = dpF(12f)
			for(target in editableTargets)
			{
				if(!computeTargetBounds(target, tmpRect))
					continue
				if(target === selectedTarget)
				{
					canvas.drawRoundRect(tmpRect, corner, corner, fillPaint)
					canvas.drawRoundRect(tmpRect, corner, corner, selectedPaint)
				}
				else
				{
					boxPaint.color = 0x7794A3B8
					canvas.drawRoundRect(tmpRect, corner, corner, boxPaint)
				}
			}
		}

		override fun onTouchEvent(event: MotionEvent): Boolean
		{
			when(event.actionMasked)
			{
				MotionEvent.ACTION_DOWN ->
				{
					val x = event.x
					val y = event.y
					var best: EditableTarget? = null
					var bestDist = Float.MAX_VALUE
					for(target in editableTargets)
					{
						if(!computeTargetBounds(target, tmpRect))
							continue
						val padded = RectF(tmpRect).apply { inset(-dpF(10f), -dpF(10f)) }
						if(padded.contains(x, y))
						{
							val d = hypot(x - padded.centerX(), y - padded.centerY())
							if(d < bestDist)
							{
								bestDist = d
								best = target
							}
						}
					}
					val picked = best ?: selectedTarget
					if(picked != null)
					{
						selectEditableTarget(picked)
						draggingTarget = picked
						lastX = x
						lastY = y
					}
					return true
				}
				MotionEvent.ACTION_MOVE ->
				{
					val target = draggingTarget ?: return true
					val dx = event.x - lastX
					val dy = event.y - lastY
					lastX = event.x
					lastY = event.y
					for(v in target.groupViews)
					{
						v.translationX += dx
						v.translationY += dy
					}
					invalidate()
					return true
				}
				MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
				{
					draggingTarget?.groupViews?.forEach { saveViewTransform(it) }
					draggingTarget = null
					return true
				}
			}
			return true
		}
	}

	// =========================================================================
	// MODERN TRANSLUCENT GAMING SETTINGS MODAL
	// =========================================================================
	private fun openModal()
	{
		resetInput()
		rebuildModalCard()
		modalBackdrop.visibility = View.VISIBLE
		binding.editControlsButton.setBackgroundResource(R.drawable.bg_hud_chip_active)
	}

	private fun closeModal()
	{
		modalBackdrop.visibility = View.GONE
		binding.editControlsButton.setBackgroundResource(R.drawable.bg_hud_chip_idle)
	}

	private fun setupModalOverlay()
	{
		modalBackdrop.visibility = View.GONE
		modalBackdrop.translationZ = dp(28).toFloat()
		modalBackdrop.setBackgroundColor(0x28000000)
		modalBackdrop.setOnClickListener { closeModal() }
		root.addView(modalBackdrop, ConstraintLayout.LayoutParams(
			ConstraintLayout.LayoutParams.MATCH_PARENT,
			ConstraintLayout.LayoutParams.MATCH_PARENT
		))
	}

	private fun rebuildModalCard()
	{
		modalBackdrop.removeAllViews()

		val cardWidth = minOf(dp(380), (context.resources.displayMetrics.widthPixels * 0.56f).roundToInt().coerceAtLeast(dp(310)))
		val card = LinearLayout(context).apply {
			orientation = LinearLayout.VERTICAL
			background = roundedGlassDrawable(0xE80B101B.toInt(), 0x38FFFFFF, 18f)
			isClickable = true
			isFocusable = true
		}
		val cardLp = FrameLayout.LayoutParams(cardWidth, FrameLayout.LayoutParams.MATCH_PARENT).apply {
			gravity = Gravity.END
			topMargin = dp(48)
			bottomMargin = dp(10)
			marginEnd = dp(12)
		}

		// Header
		val header = LinearLayout(context).apply {
			orientation = LinearLayout.HORIZONTAL
			gravity = Gravity.CENTER_VERTICAL
			setPadding(dp(16), dp(12), dp(12), dp(10))
		}
		val dot = View(context).apply {
			background = roundedGlassDrawable(0xFF22D3EE.toInt(), 0x00000000, 99f)
			layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
		}
		header.addView(dot)
		val headerTitle = TextView(context).apply {
			text = "Chiaki Wheel Pro"
			setTextColor(Color.WHITE)
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
			typeface = Typeface.DEFAULT_BOLD
			layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
		}
		header.addView(headerTitle)
		val closeBtn = TextView(context).apply {
			text = "✕"
			gravity = Gravity.CENTER
			setTextColor(0xFFE2E8F0.toInt())
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
			background = roundedGlassDrawable(0x22FFFFFF, 0x20FFFFFF, 99f)
			layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
			setOnClickListener { closeModal() }
		}
		header.addView(closeBtn)
		card.addView(header)
		card.addView(dividerView())

		// Tabs strip
		val tabBar = LinearLayout(context).apply {
			orientation = LinearLayout.HORIZONTAL
			setPadding(dp(12), dp(8), dp(12), dp(8))
		}
		val tabNames = listOf("Volante", "Pedales / Curva", "Latencia / Video")
		val tabButtons = mutableListOf<TextView>()
		val panes = listOf(buildWheelTab(), buildPedalsCurveTab(), buildLatencyVideoTab())

		val scrollContainer = ScrollView(context).apply {
			isFillViewport = true
			layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
		}
		val paneHost = FrameLayout(context).apply {
			setPadding(dp(14), dp(6), dp(14), dp(14))
		}
		panes.forEachIndexed { i, pane ->
			pane.visibility = if(i == 0) View.VISIBLE else View.GONE
			paneHost.addView(pane)
		}
		scrollContainer.addView(paneHost)

		fun selectTab(index: Int)
		{
			tabButtons.forEachIndexed { i, btn ->
				val active = i == index
				btn.background = roundedGlassDrawable(
					if(active) 0x3806B6D4 else 0x12FFFFFF,
					if(active) 0x9922D3EE.toInt() else 0x1EFFFFFF,
					10f
				)
				btn.setTextColor(if(active) 0xFF67E8F9.toInt() else 0xB8FFFFFF.toInt())
			}
			panes.forEachIndexed { i, p ->
				p.visibility = if(i == index) View.VISIBLE else View.GONE
			}
			curvePreviewView?.invalidate()
		}

		tabNames.forEachIndexed { idx, label ->
			val tabBtn = TextView(context).apply {
				text = label
				gravity = Gravity.CENTER
				setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
				typeface = Typeface.DEFAULT_BOLD
				setPadding(dp(8), dp(7), dp(8), dp(7))
				layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
					if(idx > 0) marginStart = dp(6)
				}
				setOnClickListener { selectTab(idx) }
			}
			tabButtons.add(tabBtn)
			tabBar.addView(tabBtn)
		}
		selectTab(0)

		card.addView(tabBar)
		card.addView(scrollContainer)
		modalBackdrop.addView(card, cardLp)
	}

	private fun buildWheelTab(): View
	{
		val col = verticalColumn()
		col.addView(sectionLabel("Diseño del volante (PNG & HUD)"))

		val grid = LinearLayout(context).apply {
			orientation = LinearLayout.VERTICAL
		}
		val skinIcons = intArrayOf(
			R.drawable.wheel_skin_rally,
			R.drawable.wheel_skin_gt3,
			R.drawable.wheel_skin_wood,
			0
		)
		val skinShortNames = arrayOf(
			"Rally Azul",
			"GT3 Carbono",
			"Clásico Madera",
			"HUD Minimal"
		)
		val styleCards = mutableListOf<LinearLayout>()

		fun refreshStyleCards()
		{
			val current = preferences.getInt("style", SteeringWheelView.STYLE_RALLY_BLUE)
			styleCards.forEachIndexed { idx, cardView ->
				val active = idx == current
				cardView.background = roundedGlassDrawable(
					if(active) 0x3606B6D4 else 0x16FFFFFF,
					if(active) 0xFF22D3EE.toInt() else 0x26FFFFFF,
					12f
				)
			}
		}

		for(rowIdx in 0..1)
		{
			val row = LinearLayout(context).apply {
				orientation = LinearLayout.HORIZONTAL
				layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
					bottomMargin = dp(6)
				}
			}
			for(colIdx in 0..1)
			{
				val styleIdx = rowIdx * 2 + colIdx
				val itemCard = LinearLayout(context).apply {
					orientation = LinearLayout.HORIZONTAL
					gravity = Gravity.CENTER_VERTICAL
					setPadding(dp(8), dp(7), dp(8), dp(7))
					layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
						if(colIdx == 1) marginStart = dp(6)
					}
					setOnClickListener {
						preferences.edit().putInt("style", styleIdx).apply()
						applyAllSettings()
						refreshStyleCards()
					}
				}
				if(skinIcons[styleIdx] != 0)
				{
					val iv = ImageView(context).apply {
						setImageResource(skinIcons[styleIdx])
						scaleType = ImageView.ScaleType.FIT_CENTER
						layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(8) }
					}
					itemCard.addView(iv)
				}
				else
				{
					val miniRing = View(context).apply {
						background = roundedGlassDrawable(0x1838BDF8, 0xFF22D3EE.toInt(), 99f)
						layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
							marginStart = dp(2)
							marginEnd = dp(10)
						}
					}
					itemCard.addView(miniRing)
				}
				val tv = TextView(context).apply {
					text = skinShortNames[styleIdx]
					setTextColor(Color.WHITE)
					setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
					typeface = Typeface.DEFAULT_BOLD
				}
				itemCard.addView(tv)
				styleCards.add(itemCard)
				row.addView(itemCard)
			}
			grid.addView(row)
		}
		refreshStyleCards()
		col.addView(grid)

		addModernSlider(
			col,
			title = "Grados máximos por lado",
			min = 90,
			max = 450,
			value = preferences.getInt("travel", 270),
			formatter = { "${it}°" }
		) {
			preferences.edit().putInt("travel", it).apply()
			applyAllSettings()
		}

		addModernSlider(
			col,
			title = "Velocidad de autocentrado",
			min = 0,
			max = 650,
			value = preferences.getInt("return_ms", 260),
			formatter = { if(it == 0) "Mantener" else "$it ms" }
		) {
			preferences.edit().putInt("return_ms", it).apply()
			applyAllSettings()
		}

		addModernSlider(
			col,
			title = "Opacidad del volante",
			min = 20,
			max = 100,
			value = preferences.getInt("opacity", 92),
			formatter = { "$it%" }
		) {
			preferences.edit().putInt("opacity", it).apply()
			applyAllSettings()
		}

		addModernSwitch(col, "Arco superior de telemetría", preferences.getBoolean("telemetry_arc", true)) {
			preferences.edit().putBoolean("telemetry_arc", it).apply()
			applyAllSettings()
		}

		addModernSwitch(col, "Agarre amplio (interior y aro)", preferences.getBoolean("grab_anywhere", true)) {
			preferences.edit().putBoolean("grab_anywhere", it).apply()
			applyAllSettings()
		}

		val resetAllBtn = makeActionChip("Restaurar todos los controles por defecto", accent = false) {
			preferences.edit().clear().apply()
			restoreAllTransforms()
			applyAllSettings()
			rebuildModalCard()
		}.apply {
			layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)).apply {
				topMargin = dp(10)
			}
		}
		col.addView(resetAllBtn)

		return col
	}

	private fun buildPedalsCurveTab(): View
	{
		val col = verticalColumn()

		col.addView(sectionLabel("Gatillos L2 / R2 (Freno y Acelerador)"))
		addSegmentedSelector(
			col,
			options = listOf("Pedales Analógicos", "Botones Normales", "Ambos"),
			selectedIndex = preferences.getInt("trigger_mode", TRIGGER_MODE_PEDALS)
		) { idx ->
			preferences.edit().putInt("trigger_mode", idx).apply()
			applyAllSettings()
		}

		addModernSlider(
			col,
			title = "Opacidad botones originales (✕○□△, L/R, D-Pad)",
			min = 15,
			max = 100,
			value = preferences.getInt("buttons_opacity", 58),
			formatter = { "$it%" }
		) { pct ->
			val ed = preferences.edit().putInt("buttons_opacity", pct)
			for(v in originalControlViews)
			{
				ed.remove(key(v, "alpha"))
				v.alpha = pct / 100f
			}
			ed.apply()
		}

		addModernSlider(
			col,
			title = "Curva Exponencial (Suavidad al centro)",
			min = 0,
			max = 80,
			value = preferences.getInt("expo", 25),
			formatter = { "$it%" }
		) {
			preferences.edit().putInt("expo", it).apply()
			applyAllSettings()
		}

		val preview = CurvePreviewView(context).apply {
			layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)).apply {
				topMargin = dp(4)
				bottomMargin = dp(8)
			}
		}
		curvePreviewView = preview
		col.addView(preview)

		addModernSlider(
			col,
			title = "Zona muerta del volante",
			min = 0,
			max = 30,
			value = preferences.getInt("dead_zone", 0),
			formatter = { "$it%" }
		) {
			preferences.edit().putInt("dead_zone", it).apply()
			applyAllSettings()
		}

		col.addView(sectionLabel("Cámara / Joystick Derecho"))
		addSegmentedSelector(
			col,
			options = listOf("Deslizar (Cámara Móvil)", "Stick Clásico"),
			selectedIndex = preferences.getInt("right_stick_mode", 0)
		) { idx ->
			preferences.edit().putInt("right_stick_mode", idx).apply()
			applyAllSettings()
		}

		addModernSlider(
			col,
			title = "Sensibilidad Cámara / Stick Derecho",
			min = 50,
			max = 300,
			value = preferences.getInt("right_stick_sens", 135),
			formatter = { String.format("%.2fx", it / 100f) }
		) {
			preferences.edit().putInt("right_stick_sens", it).apply()
			applyAllSettings()
		}

		addModernSlider(
			col,
			title = "Compensar zona muerta del juego (Anti-DZ)",
			min = 0,
			max = 32,
			value = preferences.getInt("right_stick_anti_dz", 16),
			formatter = { "$it%" }
		) {
			preferences.edit().putInt("right_stick_anti_dz", it).apply()
			applyAllSettings()
		}

		addModernSlider(
			col,
			title = "Zona muerta Joystick Derecho (Stick Clásico)",
			min = 0,
			max = 30,
			value = preferences.getInt("right_stick_dead_zone", 0),
			formatter = { "$it%" }
		) {
			preferences.edit().putInt("right_stick_dead_zone", it).apply()
			applyAllSettings()
		}

		addModernSwitch(col, "Háptica al cruzar 0° y en topes de giro", preferences.getBoolean("wheel_haptics", true)) {
			preferences.edit().putBoolean("wheel_haptics", it).apply()
			applyAllSettings()
		}

		return col
	}

	private fun buildLatencyVideoTab(): View
	{
		val col = verticalColumn()

		val infoBanner = TextView(context).apply {
			text = "Motor Ultra Low-Latency: Decodificación directa sin buffer de frames + despacho táctil síncrono JNI."
			setTextColor(0xFFA7F3D0.toInt())
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
			background = roundedGlassDrawable(0x2410B981, 0x5534D399, 12f)
			setPadding(dp(10), dp(8), dp(10), dp(8))
			layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
				bottomMargin = dp(8)
			}
		}
		col.addView(infoBanner)

		addModernSwitch(col, "Decodificador Hardware Low-Latency", isLowLatencyVideoEnabled()) {
			preferences.edit().putBoolean("low_latency_video", it).apply()
			applyAllSettings()
		}

		addModernSwitch(col, "Pausar giroscopio/sensores al conducir", isPauseSensorsEnabled()) {
			preferences.edit().putBoolean("pause_sensors_wheel", it).apply()
			applyAllSettings()
		}

		addModernSwitch(col, "Forzar pantalla a 120 Hz / Máx. refresco", isHighRefreshEnabled()) {
			preferences.edit().putBoolean("high_refresh_120hz", it).apply()
			applyAllSettings()
		}

		addModernSwitch(col, "Mostrar telemetría FPS / ms en vivo", isTelemetryVisible()) {
			preferences.edit().putBoolean("show_telemetry", it).apply()
			applyAllSettings()
		}

		col.addView(sectionLabel("Modo de pantalla (en vivo)"))
		addSegmentedSelector(
			col,
			options = listOf("Ajustar", "Llenar (Zoom)", "Estirar"),
			selectedIndex = hostCallbacks?.getDisplayModeIndex() ?: 0
		) { idx ->
			hostCallbacks?.setDisplayModeIndex(idx)
		}

		val appPrefs = Preferences(context)
		val resolutions = Preferences.Resolution.values()
		col.addView(sectionLabel("Resolución próxima conexión"))
		addSegmentedSelector(
			col,
			options = resolutions.map { it.value },
			selectedIndex = resolutions.indexOf(appPrefs.resolution).coerceAtLeast(0)
		) { idx ->
			appPrefs.resolution = resolutions[idx]
		}

		return col
	}

	// =========================================================================
	// MODERN UI BUILDING BLOCKS
	// =========================================================================
	private inner class CurvePreviewView(ctx: Context) : View(ctx)
	{
		private val bg = roundedGlassDrawable(0x66050811, 0x24FFFFFF, 10f)
		private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			style = Paint.Style.STROKE
			strokeWidth = dpF(1f)
			color = 0x24FFFFFF
		}
		private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			style = Paint.Style.STROKE
			strokeWidth = dpF(2.4f)
			color = 0xFF22D3EE.toInt()
		}
		private val path = Path()

		init
		{
			background = bg
		}

		override fun onDraw(canvas: Canvas)
		{
			val w = width.toFloat()
			val h = height.toFloat()
			if(w <= 8f || h <= 8f)
				return
			val pad = dpF(6f)
			canvas.drawLine(pad, h - pad, w - pad, pad, gridPaint)

			path.reset()
			val steps = 40
			for(i in 0..steps)
			{
				val norm = i.toFloat() / steps.toFloat()
				val out = binding.steeringWheelView.computeOutputForNormalized(norm)
				val x = pad + norm * (w - 2f * pad)
				val y = (h - pad) - out * (h - 2f * pad)
				if(i == 0) path.moveTo(x, y) else path.lineTo(x, y)
			}
			canvas.drawPath(path, curvePaint)
		}
	}

	private fun verticalColumn() = LinearLayout(context).apply {
		orientation = LinearLayout.VERTICAL
		layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
	}

	private fun dividerView() = View(context).apply {
		setBackgroundColor(0x22FFFFFF)
		layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
	}

	private fun sectionLabel(textStr: String) = TextView(context).apply {
		text = textStr
		setTextColor(0xB8E2E8F0.toInt())
		setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
		typeface = Typeface.DEFAULT_BOLD
		setPadding(0, dp(6), 0, dp(5))
	}

	private fun addModernSlider(
		parent: LinearLayout,
		title: String,
		min: Int,
		max: Int,
		value: Int,
		formatter: (Int) -> String,
		onUpdate: (Int) -> Unit
	)
	{
		val topRow = LinearLayout(context).apply {
			orientation = LinearLayout.HORIZONTAL
			setPadding(0, dp(6), 0, dp(2))
		}
		val titleTv = TextView(context).apply {
			text = title
			setTextColor(0xDDE2E8F0.toInt())
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
			layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
		}
		val valTv = TextView(context).apply {
			text = formatter(value)
			setTextColor(0xFF67E8F9.toInt())
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
			typeface = Typeface.MONOSPACE
		}
		topRow.addView(titleTv)
		topRow.addView(valTv)
		parent.addView(topRow)

		val seek = SeekBar(context).apply {
			this.max = max(1, max - min)
			progress = (value - min).coerceIn(0, max - min)
			thumbTintList = ColorStateList.valueOf(0xFF22D3EE.toInt())
			progressTintList = ColorStateList.valueOf(0xFF22D3EE.toInt())
			progressBackgroundTintList = ColorStateList.valueOf(0x38FFFFFF)
			setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
				override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean)
				{
					val actual = progress + min
					valTv.text = formatter(actual)
					if(fromUser)
						onUpdate(actual)
				}
				override fun onStartTrackingTouch(bar: SeekBar) {}
				override fun onStopTrackingTouch(bar: SeekBar) {}
			})
		}
		parent.addView(seek)
	}

	private fun addModernSwitch(
		parent: LinearLayout,
		title: String,
		checked: Boolean,
		onToggle: (Boolean) -> Unit
	)
	{
		val sw = SwitchCompat(context).apply {
			text = title
			isChecked = checked
			setTextColor(0xEEE2E8F0.toInt())
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
			setPadding(0, dp(6), 0, dp(6))
			thumbTintList = ColorStateList(
				arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
				intArrayOf(0xFF22D3EE.toInt(), 0xFF94A3B8.toInt())
			)
			trackTintList = ColorStateList(
				arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
				intArrayOf(0x6606B6D4, 0x38FFFFFF)
			)
			setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
		}
		parent.addView(sw)
	}

	private fun addSegmentedSelector(
		parent: LinearLayout,
		options: List<String>,
		selectedIndex: Int,
		onSelect: (Int) -> Unit
	)
	{
		val row = LinearLayout(context).apply {
			orientation = LinearLayout.HORIZONTAL
			layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
				bottomMargin = dp(6)
			}
		}
		val chips = mutableListOf<TextView>()
		fun refresh(sel: Int)
		{
			chips.forEachIndexed { idx, tv ->
				val active = idx == sel
				tv.background = roundedGlassDrawable(
					if(active) 0x3806B6D4 else 0x14FFFFFF,
					if(active) 0xFF22D3EE.toInt() else 0x26FFFFFF,
					10f
				)
				tv.setTextColor(if(active) 0xFF67E8F9.toInt() else 0xCCFFFFFF.toInt())
			}
		}
		options.forEachIndexed { idx, label ->
			val chip = TextView(context).apply {
				text = label
				gravity = Gravity.CENTER
				setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
				typeface = Typeface.DEFAULT_BOLD
				setPadding(dp(6), dp(7), dp(6), dp(7))
				layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
					if(idx > 0) marginStart = dp(5)
				}
				setOnClickListener {
					refresh(idx)
					onSelect(idx)
				}
			}
			chips.add(chip)
			row.addView(chip)
		}
		refresh(selectedIndex)
		parent.addView(row)
	}

	private fun makeActionChip(label: String, accent: Boolean, onClick: () -> Unit) = TextView(context).apply {
		text = label
		gravity = Gravity.CENTER
		setPadding(dp(12), dp(4), dp(12), dp(4))
		setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
		typeface = Typeface.DEFAULT_BOLD
		setTextColor(if(accent) 0xFF04131D.toInt() else 0xFFE2E8F0.toInt())
		background = roundedGlassDrawable(
			if(accent) 0xFF22D3EE.toInt() else 0x24FFFFFF,
			if(accent) 0xFF67E8F9.toInt() else 0x36FFFFFF,
			10f
		)
		setOnClickListener { onClick() }
	}

	private fun roundedGlassDrawable(fillColor: Int, strokeColor: Int, radiusDp: Float) = GradientDrawable().apply {
		shape = GradientDrawable.RECTANGLE
		cornerRadius = dpF(radiusDp)
		setColor(fillColor)
		if(strokeColor != 0)
			setStroke(max(1, dp(1)), strokeColor)
	}
}
