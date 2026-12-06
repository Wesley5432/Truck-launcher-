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
        "WINEDEBUG" to "fixme-all",          // só erros do Wine (fixme é ruído)
        "WINEDLLOVERRIDES" to "d3d11,dxgi=n,b;winemenubuilder.exe=d",
        "WINEESYNC" to "0",
        "DXVK_CONFIG_FILE" to dxvkConf,
        "DXVK_HUD" to if (profile.showFps) "fps" else "0",
        "DXVK_LOG_LEVEL" to "warn",
        "DXVK_LOG_PATH" to "none",          // DXVK escreve no jogo.log, não em arquivos soltos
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
    /**
     * [fakeRoot]: o PRoot finge que o programa é root e intercepta setuid/setgid.
     * O Android proíbe essas chamadas em apps; o Xvfb as usa ao preparar o teclado.
     */
    fun command(
        guestArgs: List<String>,
        workDir: String = "/",
        extraBinds: List<Pair<String, String>> = emptyList(),
        fakeRoot: Boolean = false,
    ): List<String> {
        val binds = listOf("/dev", "/proc", "/sys", "/storage", "/sdcard", "/system", "/vendor", "/apex")
            .filter { File(it).exists() }
            .flatMap { listOf("-b", it) } +
            extraBinds.flatMap { (host, g) -> listOf("-b", "$host:$g") }
        val env = guestEnvironment().map { (k, v) -> "$k=$v" }
        return listOf("/system/bin/taskset", profile.cpuMask, proot.path, "--kill-on-exit", "--link2symlink") +
            (if (fakeRoot) listOf("-0") else emptyList()) + listOf("-r", root.path) + binds + listOf("-w", workDir, "/usr/bin/env", "-i") + env + guestArgs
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
        "-xkbdir", "/usr/share/X11/xkb",
        // Sem arquivo de trava: o PRoot cria travas com arquivos auxiliares que
        // sobravam e impediam a próxima abertura. O app já garante um Xvfb por vez.
        "-nolock",
    ), fakeRoot = true)

    /**
     * Testa cada peça do ambiente separadamente (sem abrir o jogo) e devolve o relatório.
     * Cada teste tem tempo-limite para nunca travar o app.
     */
    fun diagnose(context: Context, onStep: (String) -> Unit = {}): String {
        prepare()
        val tests = listOf(
            Triple("Linux dentro do PRoot", command(listOf("/bin/sh", "-c",
                "id; uname -m; echo \"página de memória: $(getconf PAGESIZE) bytes\"; ls -ld /tmp /tmp/.X11-unix /var/lib/xkb; command -v xkbcomp")), 20L),
            Triple("Root falso (-0) e setuid", command(listOf("/bin/sh", "-c",
                "id -u; /usr/bin/xkbcomp -version"), fakeRoot = true), 20L),
            Triple("Teclado do Xvfb (xkbcomp)", command(listOf("/bin/sh", "-c",
                "echo 'xkb_keymap { xkb_keycodes { include \"evdev\" }; xkb_types { include \"complete\" };" +
                " xkb_compat { include \"complete\" }; xkb_symbols { include \"pc+us\" }; };'" +
                " | /usr/bin/xkbcomp -w 0 -xkm - /tmp/teste.xkm && ls -l /tmp/teste.xkm"), fakeRoot = true), 30L),
            Triple("Box64", command(listOf(box64, "--version")), 20L),
            Triple("Wine (via Box64)", command(listOf(box64, wine, "--version")), 120L),
            Triple("GPU (Turnip)", command(listOf("/bin/sh", "-c",
                "cat $turnipIcd; ls -l /dev/kgsl-3d0")), 20L),
        )
        return buildString {
            for ((name, cmd, timeout) in tests) {
                onStep("Testando: $name…")
                appendLine("=== $name")
                appendLine(runCatching {
                    val out = File(logDir, "teste_tmp.log")
                    val p = ProcessBuilder(cmd).apply { environment().putAll(hostEnvironment(context)) }
                        .redirectErrorStream(true).redirectOutput(out).start()
                    val finished = p.waitFor(timeout, java.util.concurrent.TimeUnit.SECONDS)
                    if (!finished) p.destroyForcibly()
                    val text = out.readText().takeLast(4000).trim()
                    out.delete()
                    when {
                        !finished -> "✘ não terminou em ${timeout}s\n$text"
                        p.exitValue() == 0 -> "✔ ok\n$text"
                        else -> "✘ código ${p.exitValue()}\n$text"
                    }
                }.getOrElse { "✘ ${it.javaClass.simpleName}: ${it.message}" })
                appendLine()
            }
        }
    }

    fun gameCommand(gameDir: File) = command(
        listOf(box64, wine, "/game/bin/win_x64/eurotrucks2.exe", "-nointro", "-64bit"),
        workDir = "/game/bin/win_x64",
        extraBinds = listOf(gameDir.path to "/game"),
    )

    fun killWineCommand() = command(listOf(box64, wineserver, "-k"))

    /** Cria/atualiza o "Windows" interno (pasta do prefixo do Wine). */
    fun wineBootCommand() = command(listOf(box64, wine, "wineboot", "-u"))

    /** Registro que o próprio jogo grava dentro do Windows interno. */
    val ets2GameLog get() = File(winePrefix, "drive_c/users/xuser/Documents/Euro Truck Simulator 2/game.log.txt")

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
