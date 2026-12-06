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
class RuntimeManager(private val context: Context, private val profile: PerformanceProfile) {

    companion object { const val BOOT_MARKER = ".trucklauncher_boot_ok" }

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
    /**
     * O Windows interno fica FORA da pasta do ambiente: reinstalar o ambiente não o apaga.
     * Dentro do Linux simulado ele aparece em /home/xuser/.wine.
     */
    val winePrefix = File(context.filesDir, "wineprefix")
    private val oldPrefix = guest("/home/xuser/.wine")

    /**
     * "Documentos" do Windows (saves, perfis e config do jogo) ficam no armazenamento do
     * celular: sobrevivem a reinstalar o ambiente e até a desinstalar o app.
     */
    val documentsDir: File by lazy {
        val shared = File(android.os.Environment.getExternalStorageDirectory(), "TruckLauncher/Documentos")
        if (shared.isDirectory || shared.mkdirs()) shared
        else File(context.filesDir, "documentos").apply { mkdirs() }
    }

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
        // Sob o Box64 o Wine se acha em /usr/bin (onde está o box64) e procura as DLLs em
        // /usr/lib/wine. Indicamos o lugar certo (e prepare() cria um atalho por garantia).
        "WINELOADER" to "/opt/wine/bin/wine",
        "WINEDLLPATH" to "/opt/wine/lib/wine",
        // Normal: só erros. Detalhado: DLLs carregadas, processos criados e exceções.
        "WINEDEBUG" to if (profile.verboseLog) "fixme-all,+loaddll,+process,+seh" else "fixme-all",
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
            listOf("-b", "${winePrefix.path}:/home/xuser/.wine", "-b", "${documentsDir.path}:/home/xuser/Documents") +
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
            Triple("Pastas do Wine", command(listOf("/bin/sh", "-c",
                "ls -ld /usr/lib/wine /opt/wine/lib/wine/*; ls /opt/wine/lib/wine/x86_64-windows | grep -c dll")), 20L),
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

    /** Pede ao jogo para fechar normalmente (como clicar no X), sem forçar. */
    fun closeGameCommand() = command(listOf(box64, wine, "taskkill", "/IM", "eurotrucks2.exe"))

    /** Cria/atualiza o "Windows" interno (pasta do prefixo do Wine). */
    fun wineBootCommand() = command(listOf(box64, wine, "wineboot", "-u"))

    /** Registro que o próprio jogo grava dentro do Windows interno. */
    val ets2GameLog get() = File(documentsDir, "Euro Truck Simulator 2/game.log.txt")

    val prefixReady get() = File(winePrefix, "system.reg").isFile

    /** Apaga o Windows interno (os saves ficam em [documentsDir] e não são tocados). */
    fun resetPrefix() = com.trucklauncher.SafeFiles.deleteTree(winePrefix)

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
        // Versões antigas guardavam o Windows interno dentro do ambiente: move para fora.
        if (!winePrefix.exists() && File(oldPrefix, "system.reg").isFile) {
            // Só move (rápido e seguro); se não der, cria um Windows interno novo.
            oldPrefix.renameTo(winePrefix)
        }
        winePrefix.mkdirs()
        guest("/home/xuser/.wine").mkdirs()          // pontos de montagem
        guest("/home/xuser/Documents").mkdirs()
        guest(dxvkConf).apply { parentFile?.mkdirs(); writeText(profile.dxvkConf()) }
        logDir.mkdirs()
        // Sem isto o Wine reclama que não resolve o nome do aparelho.
        guest("/etc/hosts").writeText("127.0.0.1 localhost\n::1 localhost ip6-localhost\n")
        val wineLibLink = guest("/usr/lib/wine").toPath()
        if (!java.nio.file.Files.exists(wineLibLink, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            android.system.Os.symlink("/opt/wine/lib/wine", wineLibLink.toString())
        }
        linkDocuments()
    }

    /**
     * Faz o "Documentos" do usuário do Windows apontar para [documentsDir].
     * Se já existir uma pasta real (prefixo antigo), o conteúdo é copiado antes.
     */
    fun linkDocuments() {
        val docs = File(winePrefix, "drive_c/users/xuser/Documents")
        if (!docs.parentFile!!.isDirectory) return             // prefixo ainda não criado
        val path = docs.toPath()
        if (java.nio.file.Files.isSymbolicLink(path)) {
            if (java.nio.file.Files.readSymbolicLink(path).toString() == "/home/xuser/Documents") return
            docs.delete()
        } else if (docs.isDirectory) {
            // Arquivo que já existe no destino é mantido (nunca sobrescreve um save).
            val copied = runCatching { com.trucklauncher.SafeFiles.copyTree(docs, documentsDir) }
            if (copied.isFailure) return                         // na dúvida, não apaga nada
            com.trucklauncher.SafeFiles.deleteTree(docs)
        }
        android.system.Os.symlink("/home/xuser/Documents", docs.path)
    }

}
