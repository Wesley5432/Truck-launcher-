package com.trucklauncher.runtime

import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream

/**
 * Instala o pacote do ambiente Windows (.tar.xz) dentro do app.
 * Mantém permissões de execução e links simbólicos, que o Wine e o Box64 precisam.
 *
 * Organização esperada do pacote (raiz do .tar.xz = imagefs):
 *   usr/bin/box64
 *   usr/lib/ld-linux-aarch64.so.1 (+ bibliotecas glibc ARM64)
 *   opt/wine/bin/wine64 (+ lib/wine)
 *   opt/dxvk/x64/{d3d11,dxgi}.dll
 *   usr/share/vulkan/icd.d/freedreno_icd.aarch64.json (+ libvulkan_freedreno.so)
 */
class RuntimeInstaller(private val target: File) {

    /** [onProgress] recebe os bytes compactados lidos até agora. */
    fun install(input: InputStream, onProgress: (Long, String) -> Unit): Result<Int> = runCatching {
        val temp = File(target.parentFile, target.name + ".new")
        com.trucklauncher.SafeFiles.deleteTree(temp)
        temp.mkdirs()
        val base = temp.canonicalPath + File.separator
        var files = 0
        val counting = CountingStream(BufferedInputStream(input, 1 shl 16))

        TarArchiveInputStream(XZCompressorInputStream(counting)).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val out = File(temp, entry.name)
                // Proteção contra pacotes maliciosos que tentam escrever fora da pasta.
                require((out.canonicalPath + if (entry.isDirectory) File.separator else "").startsWith(base) ||
                    out.canonicalPath + File.separator == base) { "Caminho inválido no pacote: ${entry.name}" }
                when {
                    entry.isDirectory -> out.mkdirs()
                    entry.isSymbolicLink -> {
                        out.parentFile?.mkdirs()
                        out.delete()
                        Os.symlink(entry.linkName, out.path)
                    }
                    entry.isLink -> {
                        out.parentFile?.mkdirs()
                        File(temp, entry.linkName).copyTo(out, overwrite = true)
                    }
                    else -> {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { tar.copyTo(it, 1 shl 16) }
                    }
                }
                if (!entry.isSymbolicLink) Os.chmod(out.path, entry.mode and 0x1ff or 0x180) // dono sempre lê/escreve
                files++
                if (files % 200 == 0) onProgress(counting.count, entry.name)
            }
        }
        // Só troca o ambiente antigo depois que o novo foi extraído inteiro.
        com.trucklauncher.SafeFiles.deleteTree(target)
        check(temp.renameTo(target)) { "Não foi possível finalizar a instalação." }
        onProgress(counting.count, "Concluído")
        files
    }

    private class CountingStream(private val inner: InputStream) : InputStream() {
        var count = 0L; private set
        override fun read(): Int = inner.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            inner.read(b, off, len).also { if (it > 0) count += it }
        override fun close() = inner.close()
    }
}
