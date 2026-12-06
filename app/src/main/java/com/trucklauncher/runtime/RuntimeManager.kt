package com.trucklauncher.runtime

import android.content.Context
import com.trucklauncher.PerformanceProfile
import java.io.File

/**
 * Cuida do "Windows" dentro do app: Box64 (x86-64 → ARM64), Wine (API do Windows),
 * DXVK (DirectX 11 → Vulkan), Turnip (Vulkan para Adreno) e Xvfb (tela virtual).
 *
 * Tudo roda dentro do PRoot, que faz a pasta imagefs parecer a raiz "/" de um Linux
 * ARM64. Assim os programas encontram /usr, /tmp etc. sem precisar de root.
 * O PRoot custa um pouco de desempenho; tirá-lo é uma otimização da fase 3.
 */
class RuntimeManager(context: Context, private val profile: PerformanceProfile) {

    val root = File(context.filesDir, "runtime/imagefs")
    val logDir = File(context.filesDir, "logs")

    // Binários do Android (bionic), fora da raiz simulada.
    private val androidDir = File(root, "android")
    val proot = File(androidDir, "proot")
    private val prootLoader = File(androidDir, "loader")

    // Caminhos dentro da raiz simulada ("guest").
    private fun guest(path: String) = File(root, path.removePrefix("/"))
    private val box64 = "/usr/bin/box64"
    private val wine = "/opt/wine/bin/wine64"
    private val wineserver = "/opt/wine/bin/wineserver"
    private val xvfb = "/usr/bin/Xvfb"
    private val turnipIcd = "/usr/share/vulkan/icd.d/freedreno_icd.aarch64.json"
    private val dxvkConf = "/etc/trucklauncher/dxvk.conf"
    val framebufferDir = "/tmp/fb"
    val winePrefix = guest("/home/xuser/.wine")

    /** Arquivo da tela virtual, lido pelo app para desenhar na tela do celular. */
    val framebufferFile get() = File(guest(framebufferDir), "Xvfb_screen0")

    data class Status(
        val proot: Boolean, val box64: Boolean, val wine: Boolean,
        val dxvk: Boolean, val turnip: Boolean, val xvfb: Boolean,
    ) {
        val ready get() = proot && box64 && wine && dxvk && turnip && xvfb
        fun describe() = buildString {
            appendLine("PRoot: ${mark(proot)}   Box64: ${mark(box64)}   Wine: ${mark(wine)}")
            append("DXVK: ${mark(dxvk)}   Turnip: ${mark(turnip)}   Xvfb: ${mark(xvfb)}")
        }
        private fun mark(b: Boolean) = if (b) "✔" else "✘"
    }

    fun status() = Status(
        proot = proot.isFile,
        box64 = guest(box64).isFile,
        wine = guest(wine).isFile,
        dxvk = guest("/opt/dxvk/x64/d3d11.dll").isFile,
        turnip = guest(turnipIcd).isFile,
        xvfb = guest(xvfb).isFile,
    )

    /** Variáveis dentro do Linux simulado. */
    fun guestEnvironment(): Map<String, String> = mapOf(
        "HOME" to "/home/xuser",
        "USER" to "xuser",
        "PATH" to "/opt/wine/bin:/usr/local/bin:/usr/bin:/bin",
        "TMPDIR" to "/tmp",
        "DISPLAY" to ":0",
        "WINEPREFIX" to "/home/xuser/.wine",
        "WINEDEBUG" to "-all",
        "WINEDLLOVERRIDES" to "d3d11,dxgi=n,b;winemenubuilder.exe=d",
        "WINEESYNC" to "0",
        "DXVK_CONFIG_FILE" to dxvkConf,
        "DXVK_HUD" to if (profile.showFps) "fps" else "0",
        "DXVK_LOG_LEVEL" to "none",
        "VK_ICD_FILENAMES" to turnipIcd,
        "TU_DEBUG" to "noconform",
        // A tela virtual não tem DRI3: o Mesa copia cada quadro pela CPU.
        "MESA_VK_WSI_DEBUG" to "sw",
        "MESA_VK_WSI_PRESENT_MODE" to "immediate",
        "BOX64_DYNAREC" to "1",
        "BOX64_NOBANNER" to "1",
        "BOX64_LOG" to "0",
    ) + profile.box64

    /** Monta o comando: taskset → proot → env → programa. */
    fun command(guestArgs: List<String>, workDir: String = "/", extraBinds: List<Pair<String, String>> = emptyList()): List<String> {
        val binds = listOf("/dev", "/proc", "/sys", "/storage", "/sdcard", "/system", "/vendor", "/apex")
            .filter { File(it).exists() }
            .flatMap { listOf("-b", it) } +
            extraBinds.flatMap { (host, g) -> listOf("-b", "$host:$g") }
        val env = guestEnvironment().map { (k, v) -> "$k=$v" }
        return listOf("/system/bin/taskset", profile.cpuMask, proot.path, "--kill-on-exit", "--link2symlink",
            "-r", root.path) + binds + listOf("-w", workDir, "/usr/bin/env", "-i") + env + guestArgs
    }

    /** Ambiente do processo do PRoot (lado Android). */
    fun hostEnvironment(context: Context): Map<String, String> = mapOf(
        "PROOT_LOADER" to prootLoader.path,
        "PROOT_TMP_DIR" to File(context.cacheDir, "proot").apply { mkdirs() }.path,
        "LD_LIBRARY_PATH" to androidDir.path,
    )

    fun xvfbCommand(width: Int, height: Int) = command(listOf(
        xvfb, ":0", "-screen", "0", "${width}x${height}x24", "-fbdir", framebufferDir,
        "-ac", "-nolisten", "tcp", "+extension", "XTEST", "-dpi", "96",
    ))

    fun gameCommand(gameDir: File) = command(
        listOf(box64, wine, "/game/bin/win_x64/eurotrucks2.exe", "-nointro", "-64bit"),
        workDir = "/game/bin/win_x64",
        extraBinds = listOf(gameDir.path to "/game"),
    )

    fun killWineCommand() = command(listOf(box64, wineserver, "-k"))

    /** Cria/atualiza o "Windows" interno (pasta do prefixo do Wine). */
    fun wineBootCommand() = command(listOf(box64, wine, "wineboot", "-u"))

    val prefixReady get() = File(winePrefix, "system.reg").isFile

    /** Copia as DLLs do DXVK para o system32 do prefixo (DirectX 11 → Vulkan). */
    fun installDxvk() {
        val system32 = File(winePrefix, "drive_c/windows/system32")
        check(system32.isDirectory) { "Prefixo do Wine sem system32." }
        listOf("d3d11.dll", "dxgi.dll", "d3d10core.dll").forEach { name ->
            val src = File(guest("/opt/dxvk/x64"), name)
            val dst = File(system32, name)
            if (src.isFile && (dst.length() != src.length() || java.nio.file.Files.isSymbolicLink(dst.toPath()))) {
                dst.delete(); src.copyTo(dst)
            }
        }
    }

    /** Prepara pastas e arquivos de configuração antes de abrir o jogo. */
    fun prepare() {
        listOf("/tmp", framebufferDir, "/tmp/.X11-unix").forEach { guest(it).apply { mkdirs(); setWritable(true, false) } }
        guest(dxvkConf).apply { parentFile?.mkdirs(); writeText(profile.dxvkConf()) }
        logDir.mkdirs()
    }
}
