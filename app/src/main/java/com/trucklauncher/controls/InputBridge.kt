package com.trucklauncher.controls

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Envia o estado do controle para o "lado Windows" por UDP local, 120 vezes por segundo.
 * Na fase 3, uma xinput1_3.dll própria, rodando dentro do Wine, recebe esses pacotes e
 * mostra ao jogo um controle de Xbox (volante = eixo analógico, pedais = gatilhos).
 */
class InputBridge(
    private val state: ControllerState,
    private val port: Int = DEFAULT_PORT,
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({
            DatagramSocket().use { socket ->
                val address = InetAddress.getLoopbackAddress()
                while (running) {
                    val data = state.toPacket()
                    runCatching { socket.send(DatagramPacket(data, data.size, address, port)) }
                    Thread.sleep(8)
                }
            }
        }, "InputBridge").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        thread?.join(100)
        thread = null
    }

    companion object { const val DEFAULT_PORT = 7941 }
}
