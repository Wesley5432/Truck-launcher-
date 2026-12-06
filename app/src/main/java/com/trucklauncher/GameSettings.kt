package com.trucklauncher

import android.content.Context

/**
 * Configurações que o usuário escolhe na tela "Configurações do jogo".
 * Valor null = usar o padrão do perfil do aparelho.
 */
class GameSettings(context: Context) {
    private val prefs = context.getSharedPreferences("game_settings", Context.MODE_PRIVATE)

    enum class Box64Mode(val label: String) {
        PERFORMANCE("Desempenho (mais rápido)"),
        BALANCED("Equilibrado"),
        STABILITY("Estabilidade (se o jogo fechar sozinho)"),
    }

    var outputHeight: Int? by intPref("output_height")
    var renderScalePercent: Int? by intPref("render_scale")
    var fpsCap: Int? by intPref("fps_cap")             // 0 = sem limite
    var allCores: Boolean
        get() = prefs.getBoolean("all_cores", false)
        set(v) = prefs.edit().putBoolean("all_cores", v).apply()
    var showFps: Boolean
        get() = prefs.getBoolean("show_fps", true)
        set(v) = prefs.edit().putBoolean("show_fps", v).apply()
    var box64Mode: Box64Mode
        get() = runCatching { Box64Mode.valueOf(prefs.getString("box64_mode", null)!!) }
            .getOrDefault(Box64Mode.PERFORMANCE)
        set(v) = prefs.edit().putString("box64_mode", v.name).apply()

    fun reset() = prefs.edit().clear().apply()

    private fun intPref(key: String) = object : kotlin.properties.ReadWriteProperty<Any, Int?> {
        override fun getValue(thisRef: Any, property: kotlin.reflect.KProperty<*>): Int? =
            if (prefs.contains(key)) prefs.getInt(key, 0) else null
        override fun setValue(thisRef: Any, property: kotlin.reflect.KProperty<*>, value: Int?) {
            prefs.edit().apply { if (value == null) remove(key) else putInt(key, value) }.apply()
        }
    }

    companion object {
        val HEIGHTS = listOf(540, 630, 720, 900, 1080)
        val FPS_CAPS = listOf(20, 25, 30, 40, 45, 60, 0)
    }
}
