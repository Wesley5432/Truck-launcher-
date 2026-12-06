package com.trucklauncher

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.view.View

/** Tela "Configurações do jogo": resolução, escala 3D, FPS, Box64, núcleos e contador de FPS. */
class SettingsActivity : Activity() {

    private lateinit var settings: GameSettings
    private lateinit var tier: DeviceCheck.Tier
    private lateinit var summary: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = GameSettings(this)
        tier = DeviceCheck.run(this).tier
        build()
    }

    private fun build() {
        val p = PerformanceProfile.resolve(tier, settings)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 64)
            setBackgroundColor(Color.rgb(18, 22, 28))
        }
        col.addView(label("Configurações do jogo", 24f, bold = true))
        col.addView(label("Padrão do aparelho: ${tier.label}"))
        summary = label("").also(col::addView)

        col.addView(label("Resolução da tela", bold = true))
        col.addView(spinner(GameSettings.HEIGHTS.map { "${it}p" }, GameSettings.HEIGHTS.indexOf(p.outputHeight)) {
            settings.outputHeight = GameSettings.HEIGHTS[it]
        })

        col.addView(label("Escala do 3D (menor = mais FPS, imagem mais borrada)", bold = true))
        val scaleText = label("${(p.renderScale * 100).toInt()}%").also(col::addView)
        col.addView(SeekBar(this).apply {
            max = 10                                   // 50% a 100%, de 5 em 5
            progress = (((p.renderScale * 100).toInt() - 50) / 5).coerceIn(0, 10)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    settings.renderScalePercent = 50 + value * 5
                    scaleText.text = "${50 + value * 5}%"
                    refreshSummary()
                }
                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) = Unit
            })
        })

        col.addView(label("Limite de FPS", bold = true))
        col.addView(spinner(GameSettings.FPS_CAPS.map { if (it == 0) "Sem limite" else "$it FPS" },
            GameSettings.FPS_CAPS.indexOf(p.fpsCap).coerceAtLeast(0)) {
            settings.fpsCap = GameSettings.FPS_CAPS[it]
        })

        col.addView(label("Modo do Box64", bold = true))
        val modes = GameSettings.Box64Mode.entries
        col.addView(spinner(modes.map { it.label }, modes.indexOf(settings.box64Mode)) {
            settings.box64Mode = modes[it]
        })

        col.addView(check("Usar todos os núcleos (normalmente pior: só se o jogo ficar travando)", settings.allCores) {
            settings.allCores = it
        })
        col.addView(check("Mostrar contador de FPS", settings.showFps) { settings.showFps = it })
        col.addView(check("Registro detalhado (para diagnóstico; deixa o jogo mais lento)", settings.verboseLog) {
            settings.verboseLog = it
        })

        col.addView(Button(this).apply {
            text = "Restaurar padrão do aparelho"; isAllCaps = false
            setOnClickListener { settings.reset(); build() }
        })
        col.addView(label("As mudanças valem na próxima vez que o jogo abrir. " +
            "Para gravar a resolução no jogo, use \"Aplicar config\" na tela inicial."))

        setContentView(ScrollView(this).apply { addView(col) })
        refreshSummary()
    }

    private fun refreshSummary() {
        summary.text = "Atual: " + PerformanceProfile.resolve(tier, settings).describe()
    }

    private fun label(text: String, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size
        setTextColor(if (bold) Color.rgb(255, 190, 40) else Color.rgb(220, 220, 220))
        if (bold) { setTypeface(typeface, Typeface.BOLD); setPadding(0, 32, 0, 8) }
    }

    private fun spinner(items: List<String>, selected: Int, onPick: (Int) -> Unit) = Spinner(this).apply {
        adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, items)
        setSelection(selected.coerceAtLeast(0), false)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, pos: Int, id: Long) {
                onPick(pos); refreshSummary()
            }
            override fun onNothingSelected(parent: AdapterView<*>) = Unit
        }
    }

    private fun check(text: String, value: Boolean, onChange: (Boolean) -> Unit) = CheckBox(this).apply {
        this.text = text; isChecked = value; setTextColor(Color.rgb(220, 220, 220))
        setOnCheckedChangeListener { _, v -> onChange(v); refreshSummary() }
    }
}
