package com.trucklauncher.display

import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Cliente X11 mínimo (protocolo escrito à mão) que injeta mouse e teclado na tela
 * virtual pela extensão XTEST. É assim que o toque e os botões chegam ao jogo.
 */
class X11Input private constructor(
    private val socket: AutoCloseable,
    private val out: OutputStream,
    private val root: Int,
    private val xtestOpcode: Int,
) : AutoCloseable {

    fun moveTo(x: Int, y: Int) = fake(MOTION, 0, x, y)
    fun button(button: Int, down: Boolean) = fake(if (down) BUTTON_PRESS else BUTTON_RELEASE, button)
    fun key(keycode: Int, down: Boolean) = fake(if (down) KEY_PRESS else KEY_RELEASE, keycode)

    /** XTestFakeInput: 36 bytes (9 unidades de 4). */
    @Synchronized
    private fun fake(type: Int, detail: Int, x: Int = 0, y: Int = 0) {
        val b = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN)
        b.put(xtestOpcode.toByte()).put(2).putShort(9)
        b.put(type.toByte()).put(detail.toByte()).putShort(0)
        b.putInt(0)                      // time: CurrentTime
        b.putInt(if (type == MOTION) root else 0)
        b.putLong(0)
        b.putShort(x.toShort()).putShort(y.toShort())
        b.putLong(0)
        out.write(b.array()); out.flush()
    }

    override fun close() = runCatching { socket.close() }.let { }

    companion object {
        private const val KEY_PRESS = 2
        private const val KEY_RELEASE = 3
        private const val BUTTON_PRESS = 4
        private const val BUTTON_RELEASE = 5
        private const val MOTION = 6

        /** Conecta ao display :0 (socket abstrato do Linux; senão, o arquivo do socket). */
        fun connect(socketFile: File): X11Input {
            val socket = LocalSocket()
            runCatching { socket.connect(LocalSocketAddress("/tmp/.X11-unix/X0", LocalSocketAddress.Namespace.ABSTRACT)) }
                .recoverCatching { socket.connect(LocalSocketAddress(socketFile.path, LocalSocketAddress.Namespace.FILESYSTEM)) }
                .getOrThrow()
            return handshake(socket, socket.inputStream, socket.outputStream)
        }

        /** Protocolo X11 sobre qualquer conexão (separado para poder ser testado fora do Android). */
        fun handshake(socket: AutoCloseable, rawInput: InputStream, out: OutputStream): X11Input {
            val input = DataInputStream(rawInput)

            // Abertura de conexão: little-endian, protocolo 11.0, sem autenticação.
            out.write(ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .put('l'.code.toByte()).put(0).putShort(11).putShort(0).putShort(0).putShort(0).putShort(0).array())
            out.flush()
            val head = readLe(input, 8)
            val status = head.get(0).toInt()
            val extra = readLe(input, (head.getShort(6).toInt() and 0xffff) * 4)
            check(status == 1) { "O servidor X recusou a conexão." }
            val vendorLen = extra.getShort(16).toInt() and 0xffff
            val formats = extra.get(21).toInt() and 0xff
            val screenOffset = 32 + pad4(vendorLen) + 8 * formats
            val root = extra.getInt(screenOffset)

            // QueryExtension("XTEST")
            val name = "XTEST".toByteArray()
            val req = ByteBuffer.allocate(8 + pad4(name.size)).order(ByteOrder.LITTLE_ENDIAN)
            req.put(98).put(0).putShort(((8 + pad4(name.size)) / 4).toShort()).putShort(name.size.toShort()).putShort(0).put(name)
            out.write(req.array()); out.flush()
            val reply = readLe(input, 32)
            check(reply.get(0).toInt() == 1 && reply.get(8).toInt() != 0) { "Extensão XTEST indisponível." }
            val opcode = reply.get(9).toInt() and 0xff

            // Descarta tudo que o servidor mandar depois (erros/eventos), para não travar o socket.
            Thread({ drain(rawInput) }, "X11Drain").apply { isDaemon = true; start() }
            return X11Input(socket, out, root, opcode)
        }

        private fun pad4(n: Int) = (n + 3) and 3.inv()

        private fun readLe(input: DataInputStream, n: Int): ByteBuffer =
            ByteBuffer.wrap(ByteArray(n).also { input.readFully(it) }).order(ByteOrder.LITTLE_ENDIAN)

        private fun drain(input: InputStream) {
            val buf = ByteArray(4096)
            runCatching { while (input.read(buf) >= 0) Unit }
        }
    }
}

/** Códigos de tecla do X11 (teclado padrão "evdev": código Linux + 8). */
object XKey {
    const val ESC = 9; const val N1 = 10; const val N2 = 11; const val E = 26; const val W = 25
    const val LEFT_BRACKET = 34; const val RIGHT_BRACKET = 35; const val ENTER = 36; const val CTRL_L = 37
    const val A = 38; const val S = 39; const val D = 40; const val H = 43; const val L = 46
    const val SHIFT_L = 50; const val SPACE = 65
}
