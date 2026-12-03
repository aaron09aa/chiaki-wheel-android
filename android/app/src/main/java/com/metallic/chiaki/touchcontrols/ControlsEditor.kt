// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.touchcontrols

import android.content.SharedPreferences
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.constraintlayout.widget.ConstraintLayout
import com.metallic.chiaki.databinding.FragmentControlsBinding

internal class ControlsEditor(
    private val binding: FragmentControlsBinding,
    private val preferences: SharedPreferences,
    private val resetInput: () -> Unit,
    private val showVideoOptions: () -> Unit
) {
    private val root = binding.root
    private val context = root.context
    private val controls = linkedMapOf(
        "Cruceta" to binding.dpadView, "Volante" to binding.steeringWheelView,
        "Joystick izquierdo" to binding.leftAnalogStickView, "Joystick derecho" to binding.rightAnalogStickView,
        "X" to binding.crossButtonView, "Círculo" to binding.moonButtonView,
        "Triángulo" to binding.pyramidButtonView, "Cuadrado" to binding.boxButtonView,
        "L1" to binding.l1ButtonView, "L2" to binding.l2ButtonView, "L3" to binding.l3ButtonView,
        "R1" to binding.r1ButtonView, "R2" to binding.r2ButtonView, "R3" to binding.r3ButtonView,
        "PS" to binding.psButtonView, "Options" to binding.optionsButtonView,
        "Share" to binding.shareButtonView, "Panel táctil" to binding.touchpadView
    )
    private val editLayer = TextView(context)
    private var selected: View? = null
    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        controls.values.forEach(::restore)
    }

    init {
        editLayer.gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
        editLayer.setPadding(16, 0, 16, 16)
        editLayer.setTextColor(android.graphics.Color.WHITE)
        editLayer.setBackgroundColor(0x44000000)
        editLayer.elevation = 8 * root.resources.displayMetrics.density
        editLayer.visibility = View.GONE
        root.addView(editLayer, ConstraintLayout.LayoutParams(-1, -1))
        root.addOnLayoutChangeListener(layoutListener)
        binding.editControlsButton.setOnClickListener {
            if (selected != null) finishMove() else showMenu(it)
        }
        applyWheelSettings()
        applyRightStickSettings()
    }

    private fun key(view: View, property: String) =
        "control.${root.resources.getResourceEntryName(view.id)}.$property"

    private fun restore(view: View) {
        view.translationX = root.width * preferences.getFloat(key(view, "x"), 0f)
        view.translationY = root.height * preferences.getFloat(key(view, "y"), 0f)
        val scale = preferences.getFloat(key(view, "scale"), 1f)
        view.scaleX = scale
        view.scaleY = scale
    }

    private fun showMenu(anchor: View) {
        PopupMenu(context, anchor).apply {
            val actions = linkedMapOf<String, () -> Unit>(
                "Mover un control" to { chooseControl(::startMove) },
                "Cambiar tamaño" to { chooseControl(::resize) },
                "Ajustar volante" to ::adjustWheel,
                "Zona muerta del joystick derecho" to ::adjustRightStick,
                "Diseño del volante" to ::chooseWheelStyle,
                "Pantalla y resolución" to showVideoOptions,
                "Restaurar controles" to ::confirmReset
            )
            actions.keys.forEach { menu.add(it) }
            setOnMenuItemClickListener { actions.getValue(it.title.toString()).invoke(); true }
            show()
        }
    }

    private fun chooseControl(action: (String, View) -> Unit) {
        val visible = controls.filterValues { it.isShown }.entries.toList()
        AlertDialog.Builder(context).setTitle("Selecciona un control")
            .setItems(visible.map { it.key }.toTypedArray()) { _, index ->
                val entry = visible[index]
                action(entry.key, entry.value)
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun startMove(name: String, view: View) {
        resetInput()
        selected = view
        editLayer.text = "Arrastra para mover: $name"
        editLayer.visibility = View.VISIBLE
        binding.editControlsButton.text = "Listo"
        var lastX = 0f
        var lastY = 0f
        val rootLocation = IntArray(2).also { root.getLocationInWindow(it) }
        val viewLocation = IntArray(2).also { view.getLocationInWindow(it) }
        val originalCenterX = viewLocation[0] - rootLocation[0] - view.translationX + view.width * view.scaleX / 2f
        val originalCenterY = viewLocation[1] - rootLocation[1] - view.translationY + view.height * view.scaleY / 2f
        editLayer.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.x
                    lastY = event.y
                }
                MotionEvent.ACTION_MOVE -> {
                    view.translationX = (view.translationX + event.x - lastX)
                        .coerceIn(-originalCenterX, root.width - originalCenterX)
                    view.translationY = (view.translationY + event.y - lastY)
                        .coerceIn(-originalCenterY, root.height - originalCenterY)
                    lastX = event.x
                    lastY = event.y
                }
            }
            true
        }
    }

    fun finishMove(): Boolean {
        val view = selected ?: return false
        if (root.width > 0 && root.height > 0) {
            preferences.edit()
                .putFloat(key(view, "x"), view.translationX / root.width)
                .putFloat(key(view, "y"), view.translationY / root.height).apply()
        }
        selected = null
        editLayer.setOnTouchListener(null)
        editLayer.visibility = View.GONE
        binding.editControlsButton.setText(com.metallic.chiaki.R.string.wheel_edit_controls)
        return true
    }

    private fun resize(name: String, view: View) {
        val current = (view.scaleX * 100).toInt()
        val panel = sliderPanel()
        addSlider(panel, "Tamaño", 50, 160, current, "%") { size ->
            val scale = size / 100f
            view.scaleX = scale
            view.scaleY = scale
            preferences.edit().putFloat(key(view, "scale"), scale).apply()
        }
        AlertDialog.Builder(context).setTitle(name).setView(panel).setPositiveButton("Listo", null).show()
    }

    private fun adjustWheel() {
        val panel = sliderPanel()
        val preview = SteeringWheelView(context, null)
        val axis = TextView(context).apply { text = "Señal: 0%" }
        preview.steeringChanged = { axis.text = "Señal: ${it.toInt() * 100 / Short.MAX_VALUE}%" }
        fun updatePreview() {
            applyWheelSettings()
            preview.reset()
            preview.deadZone = binding.steeringWheelView.deadZone
            preview.travel = binding.steeringWheelView.travel
            preview.wheelStyle = binding.steeringWheelView.wheelStyle
        }
        addSlider(panel, "Zona muerta", 0, 30, preferences.getInt("dead_zone", 0), "%") {
            preferences.edit().putInt("dead_zone", it).apply()
            updatePreview()
        }
        addSlider(panel, "Giro hasta el máximo por lado", 90, 450, preferences.getInt("travel", 450), "°") {
            preferences.edit().putInt("travel", it).apply()
            updatePreview()
        }
        val previewHeight = (104 * root.resources.displayMetrics.density).toInt()
        panel.addView(preview, LinearLayout.LayoutParams(-1, previewHeight))
        panel.addView(axis)
        updatePreview()
        val scroll = android.widget.ScrollView(context).apply { addView(panel) }
        AlertDialog.Builder(context).setTitle("Ajustar volante").setView(scroll)
            .setPositiveButton("Listo", null).show()
    }

    private fun adjustRightStick() {
        val panel = sliderPanel()
        addSlider(panel, "Zona muerta", 0, 30, preferences.getInt("right_stick_dead_zone", 0), "%") {
            preferences.edit().putInt("right_stick_dead_zone", it).apply()
            applyRightStickSettings()
        }
        AlertDialog.Builder(context).setTitle("Joystick derecho").setView(panel)
            .setPositiveButton("Listo", null).show()
    }

    private fun applyRightStickSettings() {
        binding.rightAnalogStickView.deadZone = preferences.getInt("right_stick_dead_zone", 0) / 100f
    }

    private fun sliderPanel() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val padding = (24 * resources.displayMetrics.density).toInt()
        setPadding(padding, 0, padding, 0)
    }

    private fun addSlider(panel: LinearLayout, title: String, min: Int, max: Int, value: Int,
                          suffix: String, update: (Int) -> Unit) {
        val label = TextView(context).apply { text = "$title: $value$suffix" }
        panel.addView(label)
        panel.addView(SeekBar(context).apply {
            this.max = max - min
            progress = value - min
            contentDescription = title
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    val setting = progress + min
                    label.text = "$title: $setting$suffix"
                    if (fromUser) update(setting)
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        })
    }

    private fun chooseWheelStyle() {
        AlertDialog.Builder(context).setTitle("Diseño del volante")
            .setSingleChoiceItems(arrayOf("Clásico", "Deportivo", "Minimalista"),
                preferences.getInt("style", 0)) { dialog, index ->
                preferences.edit().putInt("style", index).apply()
                applyWheelSettings()
                dialog.dismiss()
            }.setNeutralButton("Opacidad") { _, _ ->
                val panel = sliderPanel()
                addSlider(panel, "Opacidad", 20, 100, preferences.getInt("opacity", 100), "%") {
                    preferences.edit().putInt("opacity", it).apply()
                    binding.steeringWheelView.alpha = it / 100f
                }
                AlertDialog.Builder(context).setTitle("Opacidad del volante").setView(panel)
                    .setPositiveButton("Listo", null).show()
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun applyWheelSettings() = with(binding.steeringWheelView) {
        reset()
        deadZone = preferences.getInt("dead_zone", 0) / 100f
        travel = preferences.getInt("travel", 450).toFloat()
        wheelStyle = preferences.getInt("style", 0)
        alpha = preferences.getInt("opacity", 100) / 100f
    }

    private fun confirmReset() {
        AlertDialog.Builder(context).setTitle("¿Restaurar los controles?")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Restaurar") { _, _ ->
                preferences.edit().clear().apply()
                controls.values.forEach(::restore)
                applyWheelSettings()
                applyRightStickSettings()
            }.show()
    }
}
