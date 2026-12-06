package com.trucklauncher.controls

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * Controles na tela: acelerador e freio analógicos (quanto mais alto o dedo, mais forte),
 * botões do caminhão e indicador do volante. Suporta vários dedos ao mesmo tempo.
 */
class TruckControlsView(context: Context, private val state: ControllerState) : View(context) {

    private sealed interface Zone { val rect: RectF }
    private class Pedal(val name: String, val isThrottle: Boolean, override val rect: RectF = RectF()) : Zone
    private class Key(val button: Button, override val rect: RectF = RectF()) : Zone

    private val throttle = Pedal("ACELERAR", true)
    private val brake = Pedal("FREIO", false)
    private val leftKeys = listOf(Button.BLINK_LEFT, Button.BLINK_RIGHT, Button.HORN, Button.LIGHTS, Button.ENGINE)
        .map { Key(it) }
    private val rightKeys = listOf(Button.GEAR_UP, Button.GEAR_DOWN, Button.HANDBRAKE, Button.CAMERA, Button.MENU)
        .map { Key(it) }
    private val zones: List<Zone> = listOf(throttle, brake) + leftKeys + rightKeys
    private val pointerZone = HashMap<Int, Zone>()

    /** Na tela do jogo, toques fora dos botões vão para o jogo. */
    var passThrough = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.argb(160, 255, 255, 255)
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val m = h * 0.04f
        val pedalW = w * 0.13f
        val pedalTop = h * 0.30f
        throttle.rect.set(w - m - pedalW, pedalTop, w - m, h - m)
        brake.rect.set(w - 2 * m - 2 * pedalW, pedalTop + h * 0.15f, w - 2 * m - pedalW, h - m)

        val keyW = w * 0.11f
        val keyH = (h * 0.62f - m * 4) / 5f
        leftKeys.forEachIndexed { i, k ->
            val top = h * 0.30f + i * (keyH + m * 0.5f)
            k.rect.set(m, top, m + keyW, top + keyH)
        }
        rightKeys.forEachIndexed { i, k ->
            val left = m + i * (keyW + m * 0.5f) + w * 0.22f
            k.rect.set(left, m, left + keyW, m + h * 0.13f)
        }
        text.textSize = h * 0.035f
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val hit = zones.firstOrNull { it.rect.contains(e.getX(i), e.getY(i)) }
                // Primeiro dedo fora dos controles: o toque passa para o jogo (mouse).
                if (hit == null && e.actionMasked == MotionEvent.ACTION_DOWN && passThrough) return false
                hit?.let { z ->
                    pointerZone[e.getPointerId(i)] = z
                    if (z is Key) {
                        state.press(z.button, true)
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    }
                    updatePedal(z, e.getY(i))
                }
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                pointerZone[e.getPointerId(i)]?.let { updatePedal(it, e.getY(i)) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> release(e.getPointerId(e.actionIndex))
            MotionEvent.ACTION_CANCEL -> pointerZone.keys.toList().forEach(::release)
        }
        invalidate()
        return true
    }

    private fun updatePedal(z: Zone, y: Float) {
        if (z !is Pedal) return
        // Base do pedal = 15%, topo = 100%: dá para dosar a força.
        val v = (0.15f + 0.85f * (z.rect.bottom - y) / z.rect.height()).coerceIn(0.15f, 1f)
        if (z.isThrottle) state.throttle = v else state.brake = v
    }

    private fun release(pointerId: Int) {
        when (val z = pointerZone.remove(pointerId)) {
            is Key -> state.press(z.button, false)
            is Pedal -> if (z.isThrottle) state.throttle = 0f else state.brake = 0f
            null -> Unit
        }
    }

    var showSteering = true

    override fun onDraw(c: Canvas) {
        drawPedal(c, throttle, state.throttle, Color.rgb(40, 170, 80))
        drawPedal(c, brake, state.brake, Color.rgb(200, 60, 50))
        (leftKeys + rightKeys).forEach { k ->
            val down = state.buttons and k.button.bit != 0
            fill.color = if (down) Color.argb(200, 255, 190, 40) else Color.argb(90, 255, 255, 255)
            c.drawRoundRect(k.rect, 18f, 18f, fill)
            c.drawRoundRect(k.rect, 18f, 18f, stroke)
            c.drawText(k.button.label, k.rect.centerX(), k.rect.centerY() + text.textSize / 3, text)
        }
        if (showSteering) drawSteering(c)
    }

    private fun drawPedal(c: Canvas, p: Pedal, value: Float, color: Int) {
        fill.color = Color.argb(70, 255, 255, 255)
        c.drawRoundRect(p.rect, 22f, 22f, fill)
        if (value > 0f) {
            fill.color = color
            val top = p.rect.bottom - p.rect.height() * value
            c.drawRoundRect(RectF(p.rect.left, top, p.rect.right, p.rect.bottom), 22f, 22f, fill)
        }
        c.drawRoundRect(p.rect, 22f, 22f, stroke)
        c.drawText(p.name, p.rect.centerX(), p.rect.top - text.textSize * 0.6f, text)
    }

    private fun drawSteering(c: Canvas) {
        val cx = width * 0.42f
        val cy = height * 0.62f
        val r = height * 0.22f
        c.drawCircle(cx, cy, r, stroke)
        c.save()
        c.rotate(state.steering * 90f, cx, cy)
        fill.color = Color.rgb(255, 190, 40)
        c.drawRect(cx - 6f, cy - r, cx + 6f, cy - r * 0.6f, fill)
        c.drawLine(cx - r, cy, cx + r, cy, stroke)
        c.restore()
        c.drawText("Volante: %+.0f%%".format(state.steering * 100), cx, cy + r + text.textSize * 1.4f, text)
    }
}
