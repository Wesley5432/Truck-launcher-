package com.trucklauncher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.trucklauncher.controls.ControlsActivity
import com.trucklauncher.runtime.GameSession
import com.trucklauncher.runtime.RuntimeInstaller
import com.trucklauncher.runtime.RuntimeManager
import java.io.File

class MainActivity : Activity() {

    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val tier by lazy { DeviceCheck.run(this).tier }
    private val settings by lazy { GameSettings(this) }
    private val profile get() = PerformanceProfile.resolve(tier, settings)
    private val runtime get() = RuntimeManager(this, profile)
    @Volatile private var installing = false

    private lateinit var deviceText: TextView
    private lateinit var storageText: TextView
    private lateinit var gameText: TextView
    private lateinit var runtimeText: TextView
    private lateinit var gamePath: EditText
    private lateinit var profileText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 64)
            setBackgroundColor(Color.rgb(18, 22, 28))
        }

        val version = packageManager.getPackageInfo(packageName, 0).versionName
        column.addView(title("TruckLauncher", 26f))
        column.addView(body("Versão $version"))
        column.addView(body("Roda a sua cópia de PC do jogo no celular via Box64 + Wine + DXVK."))

        column.addView(title("1. Aparelho"))
        deviceText = body("").also(column::addView)

        column.addView(title("2. Acesso aos arquivos"))
        storageText = body("").also(column::addView)
        column.addView(action("Permitir acesso a todos os arquivos") { requestStorage() })

        column.addView(title("3. Pasta do jogo"))
        column.addView(body("Copie a pasta do jogo do PC (ex.: steamapps/common/Euro Truck Simulator 2) para o celular e informe o caminho:"))
        gamePath = EditText(this).apply {
            setText(prefs.getString(KEY_GAME, DEFAULT_GAME_DIR))
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }.also(column::addView)
        gameText = body("").also(column::addView)
        column.addView(action("Verificar pasta") {
            prefs.edit().putString(KEY_GAME, gamePath.text.toString().trim()).apply()
            refresh()
        })

        column.addView(title("4. Ambiente Windows"))
        runtimeText = body("").also(column::addView)
        column.addView(action("Instalar ambiente Windows (arquivo .tar.xz)") { pickRuntimePackage() })
        column.addView(action("Recriar Windows interno") { confirmResetPrefix() })

        column.addView(title("5. Ajustes e controles"))
        profileText = body("").also(column::addView)
        column.addView(action("Configurações do jogo") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        column.addView(action("Aplicar config leve no config.cfg") { applyPreset() })
        column.addView(action("Testar controles (volante por inclinação)") {
            startActivity(Intent(this, ControlsActivity::class.java))
        })

        column.addView(title("6. Jogar"))
        column.addView(action("▶ Iniciar jogo") { launchGame() })
        column.addView(action("Ver registros (para diagnóstico)") { openLogs() })

        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        deviceText.text = DeviceCheck.run(this).describe()
        storageText.text = if (hasStorage()) "✔ Permitido" else "✘ Ainda não permitido"
        val dir = File(gamePath.text.toString().trim())
        gameText.text = when {
            !hasStorage() -> "Permita o acesso aos arquivos primeiro."
            File(dir, GAME_EXE).isFile -> "✔ Jogo encontrado."
            dir.isDirectory -> "✘ Pasta existe, mas não tem $GAME_EXE"
            else -> "✘ Pasta não encontrada."
        }
        if (!installing) {
            runtimeText.text = runtime.status().describe() +
                "\nSaves e perfis do jogo: ${runtime.documentsDir.path}"
        }
        profileText.text = "Perfil: " + profile.describe()
    }

    private fun hasStorage(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun requestStorage() {
        if (Build.VERSION.SDK_INT >= 30) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
            runCatching { startActivity(intent) }
                .onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        } else {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    private fun applyPreset() {
        val (width, height) = gameResolution()
        val file = Ets2Config.defaultLocation(runtime.documentsDir)
        val result = Ets2Config.apply(
            file,
            Ets2Config.mobilePreset(width, height),
            ifPresent = Ets2Config.renderScaleKeys(profile.renderScale),
        )
        val scale = (profile.renderScale * 100).toInt()
        message(result.fold(
            { "Aplicado ($it ajustes): tela ${width}x$height.\n\n" +
                "No menu Opções → Gráficos, confira:\n" +
                "• Escala de resolução: $scale%\n• Sombras, SSAO, MSAA e reflexos: desligados\n" +
                "• Distância de visão e densidade de tráfego: mínimas\n\n" +
                "Backup salvo como config.cfg.bak." },
            { it.message ?: "Erro desconhecido." },
        ))
    }

    private fun pickRuntimePackage() {
        if (installing) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_RUNTIME)
    }

    @Deprecated("API de Activity sem AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQUEST_RUNTIME || resultCode != RESULT_OK || uri == null) return
        installing = true
        val rm = runtime
        val target = rm.root
        Thread {
            // Processos de tentativas anteriores seguram arquivos do ambiente antigo.
            GameSession.stop(applicationContext)
            GameSession.killLeftovers(applicationContext, rm)
            val result = runCatching { contentResolver.openInputStream(uri)!! }.mapCatching { input ->
                input.use {
                    RuntimeInstaller(target).install(it) { bytes, name ->
                        runOnUiThread { runtimeText.text = "Instalando… %.0f MB lidos\n%s".format(bytes / 1e6, name) }
                    }.getOrThrow()
                }
            }
            result.exceptionOrNull()?.let { AppLog.write(this, "Falha na instalação: ${it.stackTraceToString()}") }
            runOnUiThread {
                installing = false
                refresh()
                message(result.fold({ "Ambiente instalado ($it arquivos)." }, { "Falha na instalação: ${it.message}" }))
            }
        }.start()
    }

    /** Resolução do jogo no formato da tela do celular (20:9 em 720p → 1600x720). */
    private fun gameResolution(): Pair<Int, Int> {
        val m = resources.displayMetrics
        val longSide = maxOf(m.widthPixels, m.heightPixels)
        val shortSide = minOf(m.widthPixels, m.heightPixels)
        val height = profile.outputHeight
        return (longSide.toFloat() / shortSide * height).toInt() / 2 * 2 to height
    }

    private fun launchGame() {
        val gameDir = File(gamePath.text.toString().trim())
        val (width, height) = gameResolution()
        val rm = runtime
        val wait = AlertDialog.Builder(this).setMessage("Abrindo a tela virtual e o jogo…\n" +
            "Na primeira vez o Wine cria o \"Windows\" interno e pode levar alguns minutos.")
            .setCancelable(false)
            // Abre os registros por cima; a abertura continua rodando por trás.
            .setNeutralButton("Ver registros") { _, _ -> openLogs() }
            .show()
        Thread {
            val result = runCatching {
                GameSession.start(applicationContext, rm, gameDir, width, height) { status ->
                    runOnUiThread { wait.setMessage(status) }
                }
            }
            runOnUiThread {
                wait.dismiss()
                result.onSuccess { startActivity(Intent(this, GameActivity::class.java)) }
                    .onFailure {
                        AppLog.write(this, "Falha ao iniciar: ${it.stackTraceToString()}")
                        AlertDialog.Builder(this).setMessage(it.message ?: "Erro ao iniciar.")
                            .setPositiveButton("Ver registros") { _, _ -> openLogs() }
                            .setNegativeButton("OK", null).show()
                    }
            }
        }.start()
    }

    private fun confirmResetPrefix() {
        AlertDialog.Builder(this)
            .setMessage("Apagar e recriar o Windows interno na próxima vez que o jogo abrir?\n\n" +
                "Use se ele ficou incompleto ou com erro. Seus saves e perfis em " +
                "${runtime.documentsDir.path} NÃO são apagados.")
            .setPositiveButton("Recriar") { _, _ ->
                val rm = runtime
                Thread {
                    GameSession.stop(applicationContext)
                    GameSession.killLeftovers(applicationContext, rm)
                    val r = runCatching { rm.resetPrefix() }
                    AppLog.write(this, "Windows interno apagado: ${r.exceptionOrNull()?.message ?: "ok"}")
                    runOnUiThread { refresh(); message(r.fold({ "Pronto. Ele será recriado ao tocar em Iniciar jogo." }, { "Erro: ${it.message}" })) }
                }.start()
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun openLogs() = startActivity(Intent(this, LogsActivity::class.java))

    private fun message(text: String) =
        AlertDialog.Builder(this).setMessage(text).setPositiveButton("OK", null).show()

    private fun title(text: String, size: Float = 19f) = TextView(this).apply {
        this.text = text; textSize = size; setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.rgb(255, 190, 40)); setPadding(0, 40, 0, 12)
    }

    private fun body(text: String) = TextView(this).apply {
        this.text = text; textSize = 15f; setTextColor(Color.rgb(220, 220, 220))
    }

    private fun action(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { onClick() }
        textAlignment = View.TEXT_ALIGNMENT_CENTER
    }

    companion object {
        private const val KEY_GAME = "game_dir"
        private const val REQUEST_RUNTIME = 10
        private const val GAME_EXE = "bin/win_x64/eurotrucks2.exe"
        private val DEFAULT_GAME_DIR = "/storage/emulated/0/Games/Euro Truck Simulator 2"
    }
}
