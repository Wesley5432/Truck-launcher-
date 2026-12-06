package com.trucklauncher

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * Apagar e copiar pastas SEM seguir atalhos (links simbólicos).
 *
 * Essencial aqui: o Windows interno tem o atalho "z:" que aponta para "/" (a raiz do
 * celular), e o Linux do ambiente tem atalhos absolutos. As funções do Kotlin
 * (deleteRecursively/copyRecursively) seguem atalhos e poderiam apagar ou copiar
 * arquivos do usuário fora da pasta do app.
 */
object SafeFiles {

    /** Apaga [root] e tudo dentro dele. Atalhos são apagados como atalhos, nunca seguidos. */
    fun deleteTree(root: File) {
        val path = root.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isSymbolicLink(path) || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            Files.deleteIfExists(path); return
        }
        // walkFileTree não segue atalhos por padrão: um atalho para pasta chega como arquivo.
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.deleteIfExists(file); return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                runCatching { Files.deleteIfExists(file) }; return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                runCatching { Files.deleteIfExists(dir) }; return FileVisitResult.CONTINUE
            }
        })
    }

    /**
     * Copia o conteúdo de [src] para dentro de [dst]. Nunca sobrescreve arquivos que já
     * existem no destino e pula atalhos. Retorna quantos arquivos foram copiados.
     */
    fun copyTree(src: File, dst: File): Int {
        var count = 0
        val from = src.toPath()
        val to = dst.toPath()
        Files.walkFileTree(from, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.createDirectories(to.resolve(from.relativize(dir).toString()))
                return FileVisitResult.CONTINUE
            }
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isSymbolicLink || !attrs.isRegularFile) return FileVisitResult.CONTINUE
                val target = to.resolve(from.relativize(file).toString())
                if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    Files.copy(file, target, StandardCopyOption.COPY_ATTRIBUTES); count++
                }
                return FileVisitResult.CONTINUE
            }
        })
        return count
    }
}
