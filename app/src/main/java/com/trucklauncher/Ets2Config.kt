package com.trucklauncher

import java.io.File

/**
 * Edita o config.cfg do jogo (linhas no formato: uset nome "valor").
 * Faz backup antes de mudar e só altera as chaves pedidas; o resto fica igual.
 */
object Ets2Config {

    /**
     * Preset leve para celular. Só inclui chaves que o jogo usa para resolução,
     * tela cheia e vsync. Outras opções gráficas (sombras, escala de resolução
     * etc.) mudam de nome entre versões do jogo: ajuste-as pelo menu do jogo ou
     * adicione aqui depois de conferir os nomes no seu config.cfg.
     */
    fun mobilePreset(width: Int, height: Int): Map<String, String> = mapOf(
        "r_mode_width" to width.toString(),
        "r_mode_height" to height.toString(),
        "r_fullscreen" to "1",
        "r_vsync" to "0",
    )

    /**
     * Escala do 3D. Os nomes variam entre versões do jogo, então estas chaves só são
     * alteradas se já existirem no seu config.cfg (nunca são criadas).
     */
    fun renderScaleKeys(scale: Float): Map<String, String> {
        val v = "%.2f".format(java.util.Locale.US, scale)
        return mapOf("r_scale_x" to v, "r_scale_y" to v)
    }

    /** Caminho padrão dentro do prefixo do Wine. */
    fun defaultLocation(winePrefix: File, user: String = "xuser"): File =
        File(winePrefix, "drive_c/users/$user/Documents/Euro Truck Simulator 2/config.cfg")

    /** [values] são gravadas sempre; [ifPresent] só substituem chaves que já existem. */
    fun apply(
        file: File,
        values: Map<String, String>,
        ifPresent: Map<String, String> = emptyMap(),
    ): Result<Int> = runCatching {
        require(file.isFile) { "config.cfg não encontrado em ${file.path}. Abra o jogo uma vez para ele ser criado." }
        val original = file.readLines()
        File(file.parentFile, "config.cfg.bak").writeText(original.joinToString("\n") + "\n")

        val pending = values.toMutableMap()
        val optional = ifPresent.toMutableMap()
        var changed = 0
        val regex = Regex("""^\s*uset\s+(\S+)\s+"[^"]*"\s*$""")
        val updated = original.map { line ->
            val key = regex.find(line)?.groupValues?.get(1)
            val newValue = key?.let { pending.remove(it) ?: optional.remove(it) }
            if (newValue != null) { changed++; "uset $key \"$newValue\"" } else line
        } + pending.map { (k, v) -> changed++; "uset $k \"$v\"" }

        file.writeText(updated.joinToString("\n") + "\n")
        changed
    }
}
