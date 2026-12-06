package com.trucklauncher

import com.trucklauncher.DeviceCheck.Tier
import com.trucklauncher.GameSettings.Box64Mode

/**
 * Ajustes de desempenho. O padrão vem do nível do aparelho; a tela
 * "Configurações do jogo" pode mudar qualquer valor.
 *
 * Estratégia para o Snapdragon 865: tela e interface em 720p, mundo 3D em 75%
 * (≈1200x540) esticado para 720p, limite de 30 FPS para manter os quadros
 * constantes e esquentar menos.
 */
data class PerformanceProfile(
    val outputHeight: Int,
    val renderScale: Float,
    val fpsCap: Int,             // 0 = sem limite
    val cpuMask: String,         // máscara hexadecimal do taskset
    val box64Mode: Box64Mode,
    val showFps: Boolean,
    val verboseLog: Boolean = false,
) {
    /** Opções do Box64. Quanto mais "seguro", mais lento. */
    val box64: Map<String, String>
        get() = when (box64Mode) {
            Box64Mode.PERFORMANCE -> mapOf(
                "BOX64_DYNAREC_BIGBLOCK" to "3", "BOX64_DYNAREC_STRONGMEM" to "0",
                "BOX64_DYNAREC_FASTNAN" to "1", "BOX64_DYNAREC_FASTROUND" to "1",
                "BOX64_DYNAREC_SAFEFLAGS" to "0", "BOX64_DYNAREC_CALLRET" to "1",
                "BOX64_DYNAREC_X87DOUBLE" to "1",
            )
            Box64Mode.BALANCED -> mapOf(
                "BOX64_DYNAREC_BIGBLOCK" to "2", "BOX64_DYNAREC_STRONGMEM" to "0",
                "BOX64_DYNAREC_FASTNAN" to "1", "BOX64_DYNAREC_FASTROUND" to "1",
                "BOX64_DYNAREC_SAFEFLAGS" to "1", "BOX64_DYNAREC_CALLRET" to "0",
            )
            Box64Mode.STABILITY -> mapOf(
                "BOX64_DYNAREC_BIGBLOCK" to "1", "BOX64_DYNAREC_STRONGMEM" to "1",
                "BOX64_DYNAREC_FASTNAN" to "0", "BOX64_DYNAREC_FASTROUND" to "0",
                "BOX64_DYNAREC_SAFEFLAGS" to "2", "BOX64_DYNAREC_CALLRET" to "0",
            )
        }

    /** Arquivo de configuração do DXVK (opções documentadas do DXVK 2.x). */
    fun dxvkConf(): String = buildString {
        appendLine("# Gerado pelo TruckLauncher")
        if (fpsCap > 0) appendLine("dxgi.maxFrameRate = $fpsCap")
        appendLine("dxgi.maxFrameLatency = 1")
        appendLine("dxgi.syncInterval = 0")
        appendLine("d3d11.relaxedBarriers = True")
        appendLine("dxvk.numCompilerThreads = 0")
    }

    fun describe() = "tela ${outputHeight}p, 3D em ${(renderScale * 100).toInt()}%, " +
        (if (fpsCap > 0) "limite $fpsCap FPS" else "sem limite de FPS") + ", Box64: ${box64Mode.label}"

    companion object {
        fun defaultFor(tier: Tier): PerformanceProfile = when (tier) {
            // 865/870/888: núcleos 4–7 são os rápidos; 0–3 são os econômicos.
            Tier.LOW -> PerformanceProfile(720, 0.75f, 30, "f0", Box64Mode.PERFORMANCE, true)
            Tier.MEDIUM -> PerformanceProfile(720, 0.85f, 30, "f0", Box64Mode.PERFORMANCE, true)
            Tier.HIGH -> PerformanceProfile(720, 1.0f, 40, "f8", Box64Mode.PERFORMANCE, true)
        }

        fun resolve(tier: Tier, s: GameSettings): PerformanceProfile {
            val d = defaultFor(tier)
            return d.copy(
                outputHeight = s.outputHeight ?: d.outputHeight,
                renderScale = s.renderScalePercent?.let { it / 100f } ?: d.renderScale,
                fpsCap = s.fpsCap ?: d.fpsCap,
                cpuMask = if (s.allCores) "ff" else d.cpuMask,
                box64Mode = s.box64Mode,
                showFps = s.showFps,
                verboseLog = s.verboseLog,
            )
        }
    }
}
