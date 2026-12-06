package com.trucklauncher

import android.app.Activity
import android.app.AlertDialog
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.PowerManager
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.trucklauncher.controls.Button
import com.trucklauncher.controls.ControllerState
import com.trucklauncher.controls.SteeringSensor
import com.trucklauncher.controls.TruckControlsView
import com.trucklauncher.display.FramebufferRenderer
import com.trucklauncher.display.X11Input
import com.trucklauncher.display.XKey
import com.trucklauncher.display.XwdFramebuffer
import com.trucklauncher.runtime.GameSession
import java.io.File

/**
 * Tela do jogo: imagem da tela virtual + controles por cima.
 *
 * Até a fase 3 (controle de Xbox virtual), os controles viram teclas padrão do jogo.
 * Volante e pedais analógicos são simulados apertando e soltando a tecla rapidamente
 * (quanto mais inclinado, mais tempo apertada a cada ciclo de 50 ms).
 */
class GameActivity : Activity() {

    private val state = ControllerState()
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: FramebufferRenderer
    private lateinit var controls: TruckControlsView
    private lateinit var steering: SteeringSensor
    private lateinit var status: android.widget.TextView
    private val startedAt = System.currentTimeMillis()
    @Volatile private var framebuffer: XwdFramebuffer? = null
    @Volatile private var input: X11Input? = null
    @Volatile private var running = true

    private val buttonKeys = mapOf(
        Button.HORN to XKey.H, Button.BLINK_LEFT to XKey.LEFT_BRACKET, Button.BLINK_RIGHT to XKey.RIGHT_BRACKET,
        Button.LIGHTS to XKey.L, Button.GEAR_UP to XKey.SHIFT_L, Button.GEAR_DOWN to XKey.CTRL_L,
        Button.HANDBRAKE to XKey.SPACE, Button.CAMERA to XKey.N1, Button.ENGINE to XKey.E, Button.MENU to XKey.ESC,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val power = getSystemService(POWER_SERVICE) as PowerManager
        if (power.isSustainedPerformanceModeSupported) window.setSustainedPerformanceMode(true)

        renderer = FramebufferRenderer { framebuffer }
        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setOnTouchListener { _, e -> mouse(e); true }
        }
        controls = TruckControlsView(this, state).apply { passThrough = true }
        @Suppress("DEPRECATION")
        steering = SteeringSensor(this, { windowManager.defaultDisplay.rotation }) { state.steering = it }
            .apply { load(GameSettings(this@GameActivity)) }

        status = android.widget.TextView(this).apply {
            setTextColor(android.graphics.Color.LTGRAY); textSize = 14f; setPadding(32, 24, 32, 24)
            text = "Aguardando a imagem do jogo… (o primeiro carregamento pode levar alguns minutos)"
        }
        setContentView(FrameLayout(this).apply {
            addView(glView); addView(controls)
            addView(status, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL))
        })
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION

        AppLog.write(this, "Tela do jogo aberta")
        Thread(::connectLoop, "GameConnect").apply { isDaemon = true; start() }
        Thread(::inputLoop, "GameInput").apply { isDaemon = true; start() }
    }

    /** Espera a tela virtual e o servidor X ficarem prontos. */
    private fun connectLoop() {
        val rm = GameSession.runtime ?: return
        var lastError = ""
        fun note(e: Throwable) {
            val msg = "${e.javaClass.simpleName}: ${e.message}"
            if (msg != lastError) { lastError = msg; AppLog.write(this, "Tela do jogo: $msg") }
        }
        while (running && (framebuffer == null || input == null)) {
            if (framebuffer == null) framebuffer = runCatching { XwdFramebuffer.open(rm.framebufferFile) }.onFailure(::note).getOrNull()
            if (input == null) input = runCatching { X11Input.connect(File(rm.root, "tmp/.X11-unix/X0")) }.onFailure(::note).getOrNull()
            Thread.sleep(250)
        }
        if (running) AppLog.write(this, "Tela do jogo conectada: ${framebuffer?.width}x${framebuffer?.height}")
    }

    /** Converte o toque fora dos botões em mouse (toque = clique esquerdo). */
    private fun mouse(e: MotionEvent) {
        val x11 = input ?: return
        val x = ((e.x - renderer.contentLeft) / renderer.contentScale).toInt().coerceIn(0, GameSession.width - 1)
        val y = ((e.y - renderer.contentTop) / renderer.contentScale).toInt().coerceIn(0, GameSession.height - 1)
        runCatching {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x11.moveTo(x, y); x11.button(1, true) }
                MotionEvent.ACTION_MOVE -> x11.moveTo(x, y)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { x11.moveTo(x, y); x11.button(1, false) }
            }
        }
    }

    private fun inputLoop() {
        val cycleMs = 50L
        val held = HashMap<Int, Boolean>()
        fun set(key: Int, down: Boolean) {
            if (held[key] == down) return
            held[key] = down
            runCatching { input?.key(key, down) }
        }
        var cycleStart = System.nanoTime()
        while (running) {
            val phase = ((System.nanoTime() - cycleStart) / 1_000_000L).toFloat() / cycleMs
            if (phase >= 1f) cycleStart = System.nanoTime()
            fun pwm(value: Float) = value > 0.97f || (value > 0.03f && phase < value)
            set(XKey.D, state.steering > 0 && pwm(state.steering))
            set(XKey.A, state.steering < 0 && pwm(-state.steering))
            set(XKey.W, pwm(state.throttle))
            set(XKey.S, pwm(state.brake))
            buttonKeys.forEach { (b, key) -> set(key, state.buttons and b.bit != 0) }
            controls.postInvalidateOnAnimation()
            watchGame()
            Thread.sleep(5)
        }
        held.keys.toList().forEach { set(it, false) }
    }

    private var exitShown = false
    private var lastStatusUpdate = 0L

    /** Mostra há quanto tempo está esperando e avisa se o jogo fechar. */
    private fun watchGame() {
        val now = System.currentTimeMillis()
        if (now - lastStatusUpdate < 1000) return
        lastStatusUpdate = now
        val exit = GameSession.exitMessage
        runOnUiThread {
            if (exit != null && !exitShown) {
                exitShown = true
                status.text = exit
                AlertDialog.Builder(this)
                    .setMessage("$exit\n\nVeja os registros jogo.log e ets2_game.log para saber o motivo.")
                    .setPositiveButton("Ver registros") { _, _ ->
                        startActivity(android.content.Intent(this, LogsActivity::class.java)); finish()
                    }
                    .setNegativeButton("Fechar") { _, _ -> finish() }
                    .setCancelable(false).show()
            } else if (exit == null) {
                val secs = (now - startedAt) / 1000
                val connected = framebuffer != null && input != null
                status.text = (if (connected) "Tela virtual conectada. " else "Conectando à tela virtual… ") +
                    "Jogo aberto há %d:%02d".format(secs / 60, secs % 60)
                if (connected && secs > 600) status.visibility = View.GONE
            }
        }
    }

    override fun onResume() { super.onResume(); glView.onResume(); steering.start() }
    override fun onPause() { steering.stop(); glView.onPause(); super.onPause() }

    @Deprecated("Activity sem AndroidX")
    override fun onBackPressed() {
        AlertDialog.Builder(this)
            .setMessage("Fechar o jogo?\nO app pede ao jogo para sair normalmente (como o botão Sair), " +
                "o que leva alguns segundos. Para garantir, salve pelo menu do jogo antes.")
            .setPositiveButton("Fechar") { _, _ -> finish() }
            .setNegativeButton("Continuar", null)
            .show()
    }

    override fun onDestroy() {
        running = false
        input?.close()
        Thread { GameSession.stop(applicationContext) }.start()
        super.onDestroy()
    }
}
