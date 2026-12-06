package com.trucklauncher.controls

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sign

/**
 * Volante por inclinação: gira o celular como um volante (em modo paisagem).
 * Usa a direção da gravidade na tela, então funciona mesmo com o celular inclinado
 * para trás. O ângulo vira um valor de -1 a 1.
 */
class SteeringSensor(
    context: Context,
    private val displayRotation: () -> Int,
    private val onSteer: (Float) -> Unit,
) : SensorEventListener {

    var maxAngleDeg = 35f       // inclinação que dá o volante todo virado
    var deadZoneDeg = 2f        // zona morta no centro
    var smoothing = 0.25f       // 0 = sem filtro, perto de 1 = muito suave
    var inverted = false
    var centerOffsetDeg = 0f    // calibrado por calibrate()

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var lastRawDeg = 0f
    private var filtered = 0f

    val available get() = sensor != null

    fun start() { sensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) } }
    fun stop() = sensorManager.unregisterListener(this)

    fun load(s: com.trucklauncher.GameSettings) {
        maxAngleDeg = s.steeringMaxAngle; inverted = s.steeringInverted; centerOffsetDeg = s.steeringCenter
    }

    fun save(s: com.trucklauncher.GameSettings) {
        s.steeringMaxAngle = maxAngleDeg; s.steeringInverted = inverted; s.steeringCenter = centerOffsetDeg
    }

    /** Define a posição atual como "volante reto". */
    fun calibrate() { centerOffsetDeg = lastRawDeg }

    override fun onSensorChanged(event: SensorEvent) {
        val gx = event.values[0]
        val gy = event.values[1]
        // Em paisagem, o eixo X do aparelho aponta para cima (rotação 90) ou para baixo (270).
        val deg = when (displayRotation()) {
            Surface.ROTATION_270 -> Math.toDegrees(atan2(-gy, -gx).toDouble())
            else -> Math.toDegrees(atan2(gy, gx).toDouble())
        }.toFloat()
        lastRawDeg = deg

        var angle = deg - centerOffsetDeg
        angle = if (abs(angle) < deadZoneDeg) 0f else angle - deadZoneDeg * sign(angle)
        var value = (angle / (maxAngleDeg - deadZoneDeg)).coerceIn(-1f, 1f)
        if (inverted) value = -value

        filtered += (value - filtered) * (1f - smoothing)
        onSteer(filtered)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
