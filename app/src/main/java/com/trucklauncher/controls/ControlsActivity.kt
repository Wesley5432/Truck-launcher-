package com.trucklauncher.controls

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button as UiButton
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Tela para testar e calibrar os controles. Depois vira a camada por cima do jogo. */
class ControlsActivity : Activity() {

    private val state = ControllerState()
    private lateinit var steering: SteeringSensor
    private lateinit var bridge: InputBridge
    private lateinit var controls: TruckControlsView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controls = TruckControlsView(this, state).apply { setBackgroundColor(Color.rgb(25, 30, 38)) }
        @Suppress("DEPRECATION")
        steering = SteeringSensor(this, { windowManager.defaultDisplay.rotation }) { value ->
            state.steering = value
            controls.postInvalidateOnAnimation()
        }
        bridge = InputBridge(state)
        val settings = com.trucklauncher.GameSettings(this)
        steering.load(settings)

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(button("Centralizar volante") { steering.calibrate(); steering.save(settings) })
            addView(button("Inverter") { steering.inverted = !steering.inverted; steering.save(settings) })
            addView(button("Sensib. −") { steering.maxAngleDeg = (steering.maxAngleDeg + 5f).coerceAtMost(60f); steering.save(settings); toast() })
            addView(button("Sensib. +") { steering.maxAngleDeg = (steering.maxAngleDeg - 5f).coerceAtLeast(15f); steering.save(settings); toast() })
        }
        val info = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            text = if (steering.available) "Gire o celular como um volante." else "Sem sensor de inclinação neste aparelho."
        }
        setContentView(FrameLayout(this).apply {
            addView(controls)
            addView(LinearLayout(this@ControlsActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24, 24, 24, 24)
                addView(info); addView(toolbar)
            }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        })
        // Tela sempre ligada e, onde o aparelho suporta, desempenho constante
        // (evita picos que esquentam o celular e depois derrubam o FPS).
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val power = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (power.isSustainedPerformanceModeSupported) window.setSustainedPerformanceMode(true)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
    }

    private fun button(label: String, onClick: () -> Unit) = UiButton(this).apply {
        text = label; isAllCaps = false; setOnClickListener { onClick() }
    }

    private fun toast() = android.widget.Toast.makeText(
        this, "Ângulo máximo: %.0f°".format(steering.maxAngleDeg), android.widget.Toast.LENGTH_SHORT
    ).show()

    override fun onResume() { super.onResume(); steering.start(); bridge.start() }
    override fun onPause() { steering.stop(); bridge.stop(); super.onPause() }
}
