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
        runCatching {
            ProcessBuilder("/system/bin/pkill", "-9", "-f", rm.root.path).start().waitFor(5, TimeUnit.SECONDS)
        }.onFailure { com.trucklauncher.AppLog.write(context, "pkill falhou: ${it.message}") }
        Thread.sleep(300)
        listOf("tmp/.X0-lock", "tmp/.X11-unix/X0").forEach { File(rm.root, it).delete() }
        rm.framebufferFile.delete()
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
        report("Instalando DXVK…")
        rm.installDxvk()
        report("Abrindo o jogo…")
        val cmd = rm.gameCommand(gameDir)
        com.trucklauncher.AppLog.write(context, "Comando: ${cmd.joinToString(" ")}")
        game = spawn(context, rm, cmd, File(rm.logDir, "jogo.log"))
    }

    fun stop(context: Context) {
        val rm = runtime
        if (xvfb == null && game == null) return
        if (rm != null && game != null) {
            runCatching { spawn(context, rm, rm.killWineCommand(), File(rm.logDir, "encerrar.log")).waitFor() }
        }
        game?.destroy(); xvfb?.destroy()
        game = null; xvfb = null
    }

    private fun spawn(context: Context, rm: RuntimeManager, cmd: List<String>, log: File): Process =
        ProcessBuilder(cmd)
            .apply { environment().putAll(rm.hostEnvironment(context)) }
            .redirectErrorStream(true)
            .redirectOutput(log)
            .start()
}
