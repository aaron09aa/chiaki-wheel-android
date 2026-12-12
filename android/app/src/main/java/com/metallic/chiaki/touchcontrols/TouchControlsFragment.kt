// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.touchcontrols

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import com.metallic.chiaki.R
import com.metallic.chiaki.databinding.FragmentControlsBinding
import com.metallic.chiaki.lib.ControllerState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest

abstract class TouchControlsFragment : Fragment()
{
	/** Direct synchronous low-latency callback invoked immediately on MotionEvent stack without coroutine hop. */
	var directControllerStateCallback: ((ControllerState) -> Unit)? = null

	protected var touchpadControllerState = ControllerState()

	protected var ownControllerState = ControllerState()
		set(value)
		{
			val diff = field != value
			field = value
			if(diff)
			{
				_ownControllerStateFlow.value = field
				emitDirectCombinedState()
			}
		}

	protected fun emitDirectCombinedState()
	{
		directControllerStateCallback?.invoke(ownControllerState or touchpadControllerState)
	}

	protected val _ownControllerStateFlow = MutableStateFlow(ControllerState())
	protected val _controllerStateSource = MutableStateFlow<Flow<ControllerState>>(_ownControllerStateFlow)

	@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
	val controllerState: Flow<ControllerState> get() =
		_controllerStateSource.flatMapLatest { it }

	var onScreenControlsEnabled: LiveData<Boolean>? = null
}

class DefaultTouchControlsFragment : TouchControlsFragment()
{
	private var _binding: FragmentControlsBinding? = null
	private val binding get() = _binding!!
	private var wheelMode = true
	private var hudCollapsed = false
	private var controlsEditor: ControlsEditor? = null

	private var buttonL2: UByte = 0U
	private var pedalL2: UByte = 0U
	private var buttonR2: UByte = 0U
	private var pedalR2: UByte = 0U

	private val telemetryHandler = Handler(Looper.getMainLooper())
	private val telemetryTicker = object : Runnable {
		override fun run()
		{
			val b = _binding ?: return
			val editor = controlsEditor
			if(!hudCollapsed && editor?.isTelemetryVisible() == true)
			{
				val host = activity as? StreamHostCallbacks
				if(host != null)
				{
					val (fps, decodeMs) = host.getVideoStats()
					b.telemetryBadge.text = when
					{
						fps > 0 && decodeMs > 0.05f -> String.format("%d FPS • %.1f ms", fps, decodeMs)
						fps > 0 -> "$fps FPS"
						else -> "LIVE"
					}
				}
			}
			telemetryHandler.postDelayed(this, 600L)
		}
	}

	override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
		FragmentControlsBinding.inflate(inflater, container, false).let {
			_binding = it
			it.touchpadView.directStateChangedCallback = { tpState ->
				touchpadControllerState = tpState
				emitDirectCombinedState()
			}
			_controllerStateSource.value =
				combine(_ownControllerStateFlow, it.touchpadView.controllerState) { a, b -> a or b }
			it.root
		}

	private fun syncTriggers()
	{
		val nextL2 = maxOf(buttonL2, pedalL2)
		val nextR2 = maxOf(buttonR2, pedalR2)
		if(ownControllerState.l2State != nextL2 || ownControllerState.r2State != nextR2)
		{
			ownControllerState = ownControllerState.copy().apply {
				l2State = nextL2
				r2State = nextR2
			}
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?)
	{
		super.onViewCreated(view, savedInstanceState)
		binding.dpadView.stateChangeCallback = this::dpadStateChanged
		binding.crossButtonView.buttonPressedCallback = buttonStateChanged(ControllerState.BUTTON_CROSS)
		binding.moonButtonView.buttonPressedCallback = buttonStateChanged(ControllerState.BUTTON_MOON)
		binding.pyramidButtonView.buttonPressedCallback = buttonStateChanged(ControllerState.BUTTON_PYRAMID)
		binding.boxButtonView.buttonPressedCallback = buttonStateChanged(ControllerState.BUTTON_BOX)
		binding.l1ButtonView.buttonPressedCallback = buttonStateChanged(ControllerState.BUTTON_L1)
		binding.r1ButtonView.buttonPressedCallback = buttonStateChanged(ControllerState.BUTTON_R1)
		binding.l3ButtonView.buttonPressedCallback = buttonStateChanged(ControllerState.BUTTON_L3)
		binding.r3ButtonView.buttonPressedCallback = buttonStateChanged(ControllerState.BUTTON_R3)
		binding.optionsButtonView.buttonPressedCallback = buttonStateChanged(ControllerState.BUTTON_OPTIONS)
		binding.shareButtonView.buttonPressedCallback = buttonStateChanged(ControllerState.BUTTON_SHARE)
		binding.psButtonView.buttonPressedCallback = buttonStateChanged(ControllerState.BUTTON_PS)

		binding.l2ButtonView.buttonPressedCallback = { pressed ->
			buttonL2 = if(pressed) 255U else 0U
			syncTriggers()
		}
		binding.r2ButtonView.buttonPressedCallback = { pressed ->
			buttonR2 = if(pressed) 255U else 0U
			syncTriggers()
		}
		binding.brakePedalView.valueChanged = { value ->
			pedalL2 = value
			syncTriggers()
		}
		binding.gasPedalView.valueChanged = { value ->
			pedalR2 = value
			syncTriggers()
		}

		val quantizeStick = { f: Float ->
			(Short.MAX_VALUE * f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
		}

		binding.leftAnalogStickView.stateChangedCallback = {
			if(!wheelMode)
			{
				ownControllerState = ownControllerState.copy().apply {
					leftX = quantizeStick(it.x)
					leftY = quantizeStick(it.y)
				}
			}
		}

		val wheelPrefs = requireContext().getSharedPreferences("wheel_controls", 0)
		wheelMode = wheelPrefs.getBoolean("enabled", true)
		hudCollapsed = wheelPrefs.getBoolean("hud_collapsed", false)

		binding.steeringWheelView.steeringChanged = { axis ->
			if(wheelMode)
			{
				ownControllerState = ownControllerState.copy().apply {
					leftX = axis
					leftY = 0
				}
			}
		}

		fun syncMotionSensorPolicy()
		{
			val controlsVisible = onScreenControlsEnabled?.value != false
			val pausePref = controlsEditor?.isPauseSensorsEnabled() ?: true
			(activity as? StreamHostCallbacks)?.onPauseSensorsChanged(controlsVisible && wheelMode && pausePref)
		}

		fun updateHudCollapsedUI()
		{
			val contentVis = if(hudCollapsed) View.GONE else View.VISIBLE
			binding.steeringModeButton.visibility = contentVis
			binding.visualEditButton.visibility = contentVis
			binding.editControlsButton.visibility = contentVis
			val showTelem = !hudCollapsed && (controlsEditor?.isTelemetryVisible() ?: true)
			binding.telemetryBadge.visibility = if(showTelem) View.VISIBLE else View.GONE
			binding.collapseHudButton.text = if(hudCollapsed) "•••" else "−"
			binding.hudTopBar.alpha = if(hudCollapsed) 0.42f else 0.96f
		}

		fun updateMode()
		{
			binding.steeringWheelView.reset()
			binding.leftAnalogStickView.reset()
			binding.steeringWheelView.visibility = if(wheelMode) View.VISIBLE else View.GONE
			binding.leftAnalogStickView.visibility = if(wheelMode) View.GONE else View.VISIBLE
			binding.steeringModeButton.text = if(wheelMode) "Volante" else "Stick Izq."
			binding.steeringModeButton.setBackgroundResource(
				if(wheelMode) R.drawable.bg_hud_chip_active else R.drawable.bg_hud_chip_idle
			)
			ownControllerState = ownControllerState.copy().apply { leftX = 0; leftY = 0 }
			syncMotionSensorPolicy()
		}

		binding.steeringModeButton.setOnClickListener {
			wheelMode = !wheelMode
			wheelPrefs.edit().putBoolean("enabled", wheelMode).apply()
			updateMode()
		}

		binding.collapseHudButton.setOnClickListener {
			hudCollapsed = !hudCollapsed
			wheelPrefs.edit().putBoolean("hud_collapsed", hudCollapsed).apply()
			updateHudCollapsedUI()
		}

		controlsEditor = ControlsEditor(
			binding = binding,
			preferences = requireContext().getSharedPreferences("wheel_layout", 0),
			resetInput = {
				buttonL2 = 0U
				pedalL2 = 0U
				buttonR2 = 0U
				pedalR2 = 0U
				binding.steeringWheelView.reset()
				binding.leftAnalogStickView.reset()
				binding.rightAnalogStickView.reset()
				binding.gasPedalView.reset()
				binding.brakePedalView.reset()
				ownControllerState = ControllerState()
			},
			hostCallbacks = activity as? StreamHostCallbacks,
			onSettingsApplied = {
				updateHudCollapsedUI()
				syncMotionSensorPolicy()
			}
		)

		updateMode()
		updateHudCollapsedUI()

		requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner,
			object : OnBackPressedCallback(true) {
				override fun handleOnBackPressed()
				{
					if(controlsEditor?.handleBackPressed() == true)
						return
					isEnabled = false
					try
					{
						requireActivity().onBackPressedDispatcher.onBackPressed()
					}
					finally
					{
						isEnabled = true
					}
				}
			})

		binding.rightAnalogStickView.stateChangedCallback = {
			ownControllerState = ownControllerState.copy().apply {
				rightX = quantizeStick(it.x)
				rightY = quantizeStick(it.y)
			}
		}

		onScreenControlsEnabled?.observe(viewLifecycleOwner, Observer { enabled ->
			if(!enabled)
			{
				buttonL2 = 0U
				pedalL2 = 0U
				buttonR2 = 0U
				pedalR2 = 0U
				binding.steeringWheelView.reset()
				binding.gasPedalView.reset()
				binding.brakePedalView.reset()
			}
			view.visibility = if(enabled) View.VISIBLE else View.GONE
			syncMotionSensorPolicy()
		})
	}

	override fun onResume()
	{
		super.onResume()
		telemetryHandler.removeCallbacks(telemetryTicker)
		telemetryHandler.post(telemetryTicker)
	}

	override fun onPause()
	{
		telemetryHandler.removeCallbacks(telemetryTicker)
		super.onPause()
	}

	override fun onDestroyView()
	{
		telemetryHandler.removeCallbacks(telemetryTicker)
		controlsEditor?.handleBackPressed()
		controlsEditor = null
		binding.steeringWheelView.reset()
		binding.gasPedalView.reset()
		binding.brakePedalView.reset()
		_binding = null
		super.onDestroyView()
	}

	private fun dpadStateChanged(direction: DPadView.Direction?)
	{
		ownControllerState = ownControllerState.copy().apply {
			buttons = ((buttons
						and ControllerState.BUTTON_DPAD_LEFT.inv()
						and ControllerState.BUTTON_DPAD_RIGHT.inv()
						and ControllerState.BUTTON_DPAD_UP.inv()
						and ControllerState.BUTTON_DPAD_DOWN.inv())
					or when(direction)
					{
						DPadView.Direction.UP -> ControllerState.BUTTON_DPAD_UP
						DPadView.Direction.DOWN -> ControllerState.BUTTON_DPAD_DOWN
						DPadView.Direction.LEFT -> ControllerState.BUTTON_DPAD_LEFT
						DPadView.Direction.RIGHT -> ControllerState.BUTTON_DPAD_RIGHT
						DPadView.Direction.LEFT_UP -> ControllerState.BUTTON_DPAD_LEFT or ControllerState.BUTTON_DPAD_UP
						DPadView.Direction.LEFT_DOWN -> ControllerState.BUTTON_DPAD_LEFT or ControllerState.BUTTON_DPAD_DOWN
						DPadView.Direction.RIGHT_UP -> ControllerState.BUTTON_DPAD_RIGHT or ControllerState.BUTTON_DPAD_UP
						DPadView.Direction.RIGHT_DOWN -> ControllerState.BUTTON_DPAD_RIGHT or ControllerState.BUTTON_DPAD_DOWN
						null -> 0U
					})
		}
	}

	private fun buttonStateChanged(buttonMask: UInt) = { pressed: Boolean ->
		ownControllerState = ownControllerState.copy().apply {
			buttons =
				if(pressed)
					buttons or buttonMask
				else
					buttons and buttonMask.inv()
		}
	}
}
