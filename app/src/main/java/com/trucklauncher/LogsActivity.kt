package com.trucklauncher

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.trucklauncher.runtime.RuntimeManager
import java.io.File
import java.io.RandomAccessFile

/** Mostra os registros (app, tela virtual, Wine, jogo) para copiar ou compartilhar. */
class LogsActivity : Activity() {

    private lateinit var picker: Spinner
    private lateinit var content: TextView
    private var files: List<File> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
            setBackgroundColor(Color.rgb(18, 22, 28))
        }
        col.addView(TextView(this).apply {
            text = "Registros"; textSize = 22f; setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(255, 190, 40))
        })
        picker = Spinner(this).also(col::addView)
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(button("Testar ambiente") { runDiagnostics() })
            addView(button("Atualizar") { reload() })
            addView(button("Copiar tudo") { copyAll() })
            addView(button("Copiar") { copy() })
            addView(button("Compartilhar") { share() })
            addView(button("Apagar") { AppLog.dir(this@LogsActivity).listFiles()?.forEach { it.delete() }; reload() })
        })
        content = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 11f; setTextColor(Color.rgb(210, 210, 210))
            setTextIsSelectable(true)
        }
        col.addView(ScrollView(this).apply {
            addView(HorizontalScrollView(this@LogsActivity).apply { addView(content) })
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(col)
        reload()
    }

    private fun reload() {
        runCatching {
            val tier = DeviceCheck.run(this).tier
            com.trucklauncher.runtime.GameSession.copyGameLog(
                this, RuntimeManager(this, PerformanceProfile.resolve(tier, GameSettings(this))))
        }
        files = AppLog.dir(this).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
        val names = listOf("Resumo do aparelho") + files.map { "${it.name} (${it.length() / 1024} KB)" }
        picker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        picker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>, v: View?, pos: Int, id: Long) {
                content.text = if (pos == 0) summary() else tail(files[pos - 1])
            }
            override fun onNothingSelected(p: AdapterView<*>) = Unit
        }
        content.text = summary()
    }

    private fun runDiagnostics() {
        val tier = DeviceCheck.run(this).tier
        val rm = RuntimeManager(this, PerformanceProfile.resolve(tier, GameSettings(this)))
        content.text = "Iniciando testes…"
        Thread {
            val report = rm.diagnose(applicationContext) { step -> runOnUiThread { content.text = step } }
            File(AppLog.dir(this), "teste.log").writeText(report)
            runOnUiThread {
                reload()
                val i = files.indexOfFirst { it.name == "teste.log" }
                if (i >= 0) picker.setSelection(i + 1)
                content.text = report
            }
        }.start()
    }

    /** Informações que eu preciso para diagnosticar um problema. */
    private fun summary(): String = buildString {
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        appendLine("TruckLauncher $version")
        appendLine(DeviceCheck.run(this@LogsActivity).describe())
        appendLine()
        val tier = DeviceCheck.run(this@LogsActivity).tier
        val rm = RuntimeManager(this@LogsActivity, PerformanceProfile.resolve(tier, GameSettings(this@LogsActivity)))
        appendLine(rm.status().describe())
        val settings = GameSettings(this@LogsActivity)
        appendLine("Perfil: " + PerformanceProfile.resolve(tier, settings).describe())
        appendLine("Registro detalhado: ${if (settings.verboseLog) "ligado" else "desligado"}")
        appendLine("Windows interno criado: ${if (rm.prefixReady) "sim" else "não"}")
        File(rm.root, "etc/trucklauncher/versions.txt").takeIf { it.isFile }?.let { appendLine(it.readText()) }
        appendLine("Registros: ${files.joinToString { it.name }.ifEmpty { "nenhum ainda" }}")
    }

    /** Últimos 64 KB do arquivo (o fim é onde costuma estar o erro). */
    private fun tail(file: File): String = RandomAccessFile(file, "r").use { raf ->
        val size = raf.length()
        val start = maxOf(0L, size - 64 * 1024)
        raf.seek(start)
        val bytes = ByteArray((size - start).toInt()).also { raf.readFully(it) }
        (if (start > 0) "… (mostrando só o final)\n" else "") + String(bytes).ifEmpty { "(vazio)" }
    }

    private fun currentText() = "${picker.selectedItem}\n\n${content.text}"

    private fun copy() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("TruckLauncher", currentText()))
        Toast.makeText(this, "Copiado", Toast.LENGTH_SHORT).show()
    }

    /**
     * Resumo + final de cada registro numa mensagem só (os mais recentes primeiro;
     * registros "*.anterior.log" ficam por último). Cabe numa mensagem de chat.
     */
    private fun copyAll() {
        val ordered = files.sortedBy { if (it.name.contains(".anterior.")) 1 else 0 }
        val text = buildString {
            appendLine(summary())
            for (f in ordered) {
                if (f.length() == 0L) continue
                appendLine("===== ${f.name}")
                val lines = f.readLines()
                    .filterNot { it.contains("Error initializing native libdbus") || it.contains("Error initializing native libcups") }
                // Linhas sobre a Steam e processos criados, de qualquer parte do registro.
                val key = lines.filter { l ->
                    listOf("steam", "CreateProcess", "ShellExecute", "exception").any { l.contains(it, ignoreCase = true) }
                }.distinct().take(40)
                if (key.isNotEmpty()) { appendLine("-- linhas-chave:"); key.forEach { appendLine(it.take(300)) }; appendLine("-- final:") }
                if (lines.size > 40) appendLine("… (${lines.size - 40} linhas antes)")
                lines.takeLast(40).forEach { appendLine(it.take(300)) }
                appendLine()
            }
        }
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("TruckLauncher", text))
        Toast.makeText(this, "Tudo copiado (${text.length / 1024} KB)", Toast.LENGTH_SHORT).show()
    }

    private fun share() = startActivity(Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, currentText()),
        "Enviar registro",
    ))

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { onClick() }
    }
}
