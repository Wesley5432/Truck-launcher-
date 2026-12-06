package com.trucklauncher.runtime

import android.content.Context
import com.trucklauncher.PerformanceProfile
import java.io.File

/**
 * Cuida do "Windows" dentro do app: Box64 (x86-64 → ARM64), Wine (API do Windows),
 * DXVK (DirectX 11 → Vulkan) e o driver Turnip (Vulkan para Adreno).
 *
 * Esses componentes NÃO são escritos aqui: são projetos open source enormes. O app
 * espera encontrá-los em files/runtime/imagefs (mesma organização do Winlator).
 */
class RuntimeManager(context: Context, private val profile: PerformanceProfile) {

    val root = File(context.filesDir, "runtime/imagefs")
    val box64 = File(root, "usr/bin/box64")
    val wine = File(root, "opt/wine/bin/wine64")
    val glibcLoader = File(root, "usr/lib/ld-linux-aarch64.so.1")
    val logFile = File(context.filesDir, "ultimo_jogo.log")
    val winePrefix = File(root, "home/xuser/.wine")
    val dxvkDir = File(root, "opt/dxvk/x64")
    val dxvkConf = File(context.filesDir, "dxvk.conf")
    val turnipIcd = File(root, "usr/share/vulkan/icd.d/freedreno_icd.aarch64.json")

    data class Status(val box64: Boolean, val wine: Boolean, val dxvk: Boolean, val turnip: Boolean) {
        val ready get() = box64 && wine && dxvk && turnip
        fun describe() = buildString {
            appendLine("Box64: ${mark(box64)}   Wine: ${mark(wine)}")
            append("DXVK: ${mark(dxvk)}   Turnip: ${mark(turnip)}")
        }
        private fun mark(b: Boolean) = if (b) "✔" else "✘ falta"
    }

    fun status() = Status(box64.canExecute(), wine.isFile, dxvkDir.isDirectory, turnipIcd.isFile)

    /** Variáveis de ambiente pensadas para o Snapdragon 8 Elite (Adreno 830). */
    fun environment(): Map<String, String> = baseEnvironment() + profile.box64 + mapOf(
        "DXVK_CONFIG_FILE" to dxvkConf.path,
        "DXVK_HUD" to if (profile.showFps) "fps" else "0",
    )

    private fun baseEnvironment(): Map<String, String> = mapOf(
        "HOME" to File(root, "home/xuser").path,
        "WINEPREFIX" to winePrefix.path,
        "WINEDEBUG" to "-all",
        "WINEDLLOVERRIDES" to "d3d11,dxgi=n,b",          // usar o DXVK no lugar do D3D do Wine
        "DXVK_ASYNC" to "1",                              // menos travadas ao compilar shaders (forks com async)
        "VK_ICD_FILENAMES" to turnipIcd.path,
        "MESA_VK_WSI_PRESENT_MODE" to "mailbox",
        "TU_DEBUG" to "noconform",
        "BOX64_DYNAREC" to "1",
        "BOX64_NOBANNER" to "1",
        "DISPLAY" to ":0",
    )

    /** Comando que abre o jogo. [gameDir] é a pasta onde está bin/win_x64/eurotrucks2.exe. */
    fun launchCommand(gameDir: File): List<String> = listOf(
        // Prende o jogo nos núcleos rápidos: nos núcleos econômicos o Box64 fica muito lento.
        "/system/bin/taskset", profile.cpuMask,
    ) + (
        // O Box64 do pacote usa glibc; o Android usa bionic. O carregador da glibc
        // do próprio pacote abre o Box64 sem precisar de proot/chroot.
        if (glibcLoader.isFile) listOf(glibcLoader.path, "--library-path", File(root, "usr/lib").path)
        else emptyList()
    ) + listOf(
        box64.path, wine.path,
        File(gameDir, "bin/win_x64/eurotrucks2.exe").path,
        "-nointro", "-64bit",
    )

    /**
     * Ainda não abre o jogo de verdade: o Wine precisa de um servidor de janelas
     * (X11) desenhando numa Surface do Android. Essa é a fase 2B (ver README).
     */
    fun launch(gameDir: File): Result<Process> = runCatching {
        val s = status()
        check(s.ready) { "Ambiente Windows incompleto:\n${s.describe()}" }
        dxvkConf.writeText(profile.dxvkConf())
        error("Tela do jogo (servidor X11) ainda não implementada — fase 2B do projeto.")
    }

    /** Será usado pelo launch() quando a fase 2B (servidor X11) existir. */
    @Suppress("unused")
    private fun startProcess(gameDir: File): Process =
        ProcessBuilder(launchCommand(gameDir))
            .directory(File(gameDir, "bin/win_x64"))
            .apply { environment().putAll(this@RuntimeManager.environment()) }
            .redirectErrorStream(true)
            .redirectOutput(logFile)
            .start()
}
