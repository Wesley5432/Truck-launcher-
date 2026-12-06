package com.trucklauncher.runtime

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Uma partida: inicia a tela virtual (Xvfb) e depois o jogo (Box64 + Wine),
 * e encerra tudo ao sair. Só existe uma sessão por vez.
 */
object GameSession {

    private var xvfb: Process? = null
    private var game: Process? = null
    var width = 0; private set
    var height = 0; private set
    var runtime: RuntimeManager? = null; private set

    val running get() = game?.isAlive == true

    /** Preenchido quando o jogo fecha sozinho (para avisar na tela do jogo). */
    @Volatile var exitMessage: String? = null; private set

    fun start(
        context: Context, rm: RuntimeManager, gameDir: File, width: Int, height: Int,
        onStatus: (String) -> Unit = {},
    ) {
        val report: (String) -> Unit = { com.trucklauncher.AppLog.write(context, it); onStatus(it) }
        stop(context)
        check(rm.status().ready) { "Ambiente Windows incompleto:\n${rm.status().describe()}" }
        check(File(gameDir, "bin/win_x64/eurotrucks2.exe").isFile) { "Jogo não encontrado em ${gameDir.path}" }
        killLeftovers(context, rm)
        rm.prepare()
        this.width = width; this.height = height; runtime = rm
        try {
            launch(context, rm, gameDir, width, height, report, onStatus)
        } catch (e: Throwable) {
            // Não deixa Xvfb/Wine pela metade rodando: a próxima tentativa começaria travada.
            stop(context)
            killLeftovers(context, rm)
            throw e
        }
    }

    /**
     * Encerra processos de tentativas anteriores (inclusive de quando o app foi fechado
     * à força) e apaga a trava e o socket que o Xvfb deixa para trás.
     */
    fun killLeftovers(context: Context, rm: RuntimeManager) {
        val killed = killChildProcesses()
        if (killed.isNotEmpty()) com.trucklauncher.AppLog.write(context, "Processos encerrados na limpeza: ${killed.joinToString("; ")}")
        Thread.sleep(300)
        val left = killChildProcesses()
        if (left.isNotEmpty()) com.trucklauncher.AppLog.write(context, "Ainda havia processos (encerrados de novo): ${left.joinToString("; ")}")

        // Trava, socket e arquivos auxiliares do PRoot (.l2s.*) deixados pelo Xvfb.
        File(rm.root, "tmp").listFiles()?.filter {
            it.name.startsWith(".X0-lock") || it.name.startsWith(".tX0-lock") || it.name.startsWith(".l2s.")
        }?.forEach { it.delete() }
        File(rm.root, "tmp/.X11-unix/X0").delete()
        rm.framebufferFile.delete()
    }

    /**
     * Encerra todo processo do app que não seja o próprio app: PRoot, Xvfb, Wine, Box64…
     * Matar só o PRoot não basta: os programas dentro dele ficam órfãos e continuam
     * rodando (o Xvfb órfão ocupava a tela virtual). O Android só deixa o app ver e
     * encerrar os próprios processos, então isto nunca atinge outros apps.
     */
    private fun killChildProcesses(): List<String> {
        val me = android.os.Process.myPid()
        val myUid = android.os.Process.myUid()
        val killed = mutableListOf<String>()
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            if (pid == me) return@forEach
            val uid = runCatching {
                File(dir, "status").readLines().first { it.startsWith("Uid:") }.split(Regex("\\s+"))[1].toInt()
            }.getOrNull() ?: return@forEach
            if (uid != myUid) return@forEach
            val cmd = runCatching { File(dir, "cmdline").readText().replace('\u0000', ' ').trim() }.getOrDefault("")
            if (cmd.isEmpty() || cmd.startsWith("com.trucklauncher")) return@forEach   // o próprio app
            runCatching { android.system.Os.kill(pid, android.system.OsConstants.SIGKILL) }
                .onSuccess { killed += "$pid ${cmd.take(60)}" }
        }
        return killed
    }

    private fun launch(
        context: Context, rm: RuntimeManager, gameDir: File, width: Int, height: Int,
        report: (String) -> Unit, onStatus: (String) -> Unit,
    ) {
        report("Iniciando a tela virtual…")
        xvfb = spawn(context, rm, rm.xvfbCommand(width, height), File(rm.logDir, "xvfb.log"))
        // Espera a tela virtual ficar pronta (arquivo do framebuffer criado).
        val deadline = System.currentTimeMillis() + 15_000
        while (!rm.framebufferFile.isFile) {
            check(xvfb?.isAlive == true) { "A tela virtual (Xvfb) fechou. Veja logs/xvfb.log" }
            check(System.currentTimeMillis() < deadline) { "A tela virtual não iniciou em 15 s." }
            Thread.sleep(100)
        }
        Thread.sleep(300) // tempo para o Xvfb abrir o socket

        if (!rm.prefixReady) {
            report("Criando o Windows interno (só na primeira vez, pode levar alguns minutos)…")
            val boot = spawn(context, rm, rm.wineBootCommand(), File(rm.logDir, "wineboot.log"))
            val begin = System.currentTimeMillis()
            var readySince = 0L
            while (true) {
                val elapsed = (System.currentTimeMillis() - begin) / 1000
                if (!boot.isAlive) break
                // O Windows interno pode ficar pronto enquanto algum processo do Wine
                // continua aberto; nesse caso, espera 30 s e segue em frente.
                if (rm.prefixReady) {
                    if (readySince == 0L) readySince = System.currentTimeMillis()
                    if (System.currentTimeMillis() - readySince > 30_000) {
                        com.trucklauncher.AppLog.write(context, "Windows interno pronto; encerrando processos que sobraram do wineboot")
                        runCatching { spawn(context, rm, rm.killWineCommand(), File(rm.logDir, "encerrar.log")).waitFor(30, TimeUnit.SECONDS) }
                        boot.destroy()
                        break
                    }
                }
                check(elapsed < 20 * 60) { "Criação do Windows interno passou de 20 minutos. Veja logs/wineboot.log" }
                if (elapsed % 10 == 0L) {
                    onStatus("Criando o Windows interno (só na primeira vez)…\n" +
                        "Tempo: %d:%02d — pode levar até 15 minutos.".format(elapsed / 60, elapsed % 60))
                }
                Thread.sleep(1000)
            }
            com.trucklauncher.AppLog.write(context, "wineboot terminou em ${(System.currentTimeMillis() - begin) / 1000}s")
            check(rm.prefixReady) { "Falha ao criar o Windows interno. Veja logs/wineboot.log" }
        }
        rm.linkDocuments()
        report("Instalando DXVK…")
        rm.installDxvk()
        report("Abrindo o jogo…")
        val cmd = rm.gameCommand(gameDir)
        com.trucklauncher.AppLog.write(context, "WINEDEBUG=${rm.guestEnvironment()["WINEDEBUG"]}")
        com.trucklauncher.AppLog.write(context, "Comando: ${cmd.joinToString(" ")}")
        val started = System.currentTimeMillis()
        val proc = spawn(context, rm, cmd, File(rm.logDir, "jogo.log"))
        game = proc
        exitMessage = null
        Thread({
            val code = runCatching { proc.waitFor() }.getOrDefault(-1)
            val secs = (System.currentTimeMillis() - started) / 1000
            val msg = "O jogo fechou (código $code) depois de ${secs}s."
            if (game === proc) exitMessage = msg
            com.trucklauncher.AppLog.write(context, msg)
            copyGameLog(context, rm)
        }, "GameWatcher").apply { isDaemon = true; start() }
    }

    /** Copia o game.log.txt do jogo para a pasta de registros do app. */
    fun copyGameLog(context: Context, rm: RuntimeManager) = runCatching {
        if (rm.ets2GameLog.isFile) rm.ets2GameLog.copyTo(File(rm.logDir, "ets2_game.log"), overwrite = true)
    }

    /**
     * Fecha com segurança: primeiro pede ao jogo para sair (dá tempo de salvar),
     * só depois encerra o Wine e a tela virtual.
     */
    fun stop(context: Context) {
        val rm = runtime
        if (xvfb == null && game == null) return
        val g = game
        if (rm != null && g != null) {
            if (g.isAlive) {
                com.trucklauncher.AppLog.write(context, "Pedindo ao jogo para fechar normalmente…")
                runCatching { spawn(context, rm, rm.closeGameCommand(), File(rm.logDir, "fechar.log")).waitFor(20, TimeUnit.SECONDS) }
                if (!g.waitFor(25, TimeUnit.SECONDS)) {
                    com.trucklauncher.AppLog.write(context, "O jogo não fechou em 25 s; encerrando à força.")
                }
            }
            runCatching { spawn(context, rm, rm.killWineCommand(), File(rm.logDir, "encerrar.log")).waitFor(20, TimeUnit.SECONDS) }
        }
        game?.destroy(); xvfb?.destroy()
        game = null; xvfb = null
        killChildProcesses()       // programas que ficaram órfãos dentro do PRoot
    }

    /** Guarda o registro da tentativa anterior como "*.anterior.log" antes de sobrescrever. */
    private fun spawn(context: Context, rm: RuntimeManager, cmd: List<String>, log: File): Process {
        if (log.length() > 0) log.copyTo(File(log.parentFile, log.nameWithoutExtension + ".anterior.log"), overwrite = true)
        return ProcessBuilder(cmd)
            .apply { environment().putAll(rm.hostEnvironment(context)) }
            .redirectErrorStream(true)
            .redirectOutput(log)
            .start()
    }
}
