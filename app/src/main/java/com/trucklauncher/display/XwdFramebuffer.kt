package com.trucklauncher.display

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Tela virtual do Xvfb (opção -fbdir): um arquivo no formato XWD que o Xvfb mantém
 * mapeado na memória e atualiza a cada quadro. O app mapeia o mesmo arquivo, então
 * lê os pixels sem cópia extra.
 *
 * Cabeçalho XWD: inteiros de 32 bits big-endian. Pixels: 32 bits, ordem do
 * processador (little-endian) → bytes B, G, R, X.
 */
class XwdFramebuffer private constructor(
    private val map: MappedByteBuffer,
    val width: Int,
    val height: Int,
    val bytesPerLine: Int,
    private val pixelOffset: Int,
) {
    /** Visão dos pixels a partir do primeiro (sem copiar). */
    fun pixels(): ByteBuffer = map.duplicate().apply { position(pixelOffset) }.slice()

    companion object {
        private const val XWD_COLOR_SIZE = 12

        fun open(file: File): XwdFramebuffer {
            RandomAccessFile(file, "r").use { raf ->
                val map = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length())
                val h = map.duplicate().order(ByteOrder.BIG_ENDIAN)
                val headerSize = h.getInt(0)
                val width = h.getInt(16)
                val height = h.getInt(20)
                val bitsPerPixel = h.getInt(44)
                val bytesPerLine = h.getInt(48)
                val nColors = h.getInt(76)
                require(bitsPerPixel == 32) { "Tela virtual precisa de 32 bits por pixel (veio $bitsPerPixel)." }
                val offset = headerSize + nColors * XWD_COLOR_SIZE
                require(offset + bytesPerLine.toLong() * height <= raf.length()) { "Arquivo da tela incompleto." }
                return XwdFramebuffer(map, width, height, bytesPerLine, offset)
            }
        }
    }
}
