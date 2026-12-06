package com.trucklauncher

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Lê as informações do aparelho e diz se ele aguenta o jogo. */
object DeviceCheck {

    /** Nível do aparelho: define a resolução em que o jogo é renderizado. */
    enum class Tier(val label: String) {
        LOW("Mínimo (Snapdragon 865/870/888)"),
        MEDIUM("Médio (Snapdragon 8 Gen 1)"),
        HIGH("Alto (Snapdragon 8 Gen 2 ou mais novo)"),
    }

    /** Códigos de modelo da Qualcomm (Build.SOC_MODEL). Desconhecido → nível mínimo. */
    fun tierFor(socModel: String): Tier = when {
        Regex("SM8(5|6|7|8)\\d\\d").containsMatchIn(socModel) -> Tier.HIGH   // 8 Gen 2, 8 Gen 3, 8 Elite...
        Regex("SM84\\d\\d").containsMatchIn(socModel) -> Tier.MEDIUM          // 8 Gen 1 / 8+ Gen 1
        else -> Tier.LOW                                                       // SM8250 (865/870), SM8350 (888)
    }

    data class Report(
        val model: String,
        val soc: String,
        val ramGb: Double,
        val vulkanLevel1: Boolean,
        val isArm64: Boolean,
        val adreno: Boolean,
        val tier: Tier,
    ) {
        val ok: Boolean get() = isArm64 && vulkanLevel1 && ramGb >= 7.0

        fun describe(): String = buildString {
            appendLine("Aparelho: $model")
            appendLine("Processador: $soc")
            appendLine("RAM: %.1f GB".format(ramGb))
            appendLine("ARM64: ${yes(isArm64)}   Vulkan 1.1+: ${yes(vulkanLevel1)}")
            appendLine("GPU Adreno (driver Turnip): ${yes(adreno)}")
            appendLine("Nível: ${tier.label}")
            append(
                when {
                    !ok -> "⚠ Aparelho abaixo do mínimo (ARM64, Vulkan 1.1 e 8 GB de RAM)."
                    !adreno -> "⚠ Funciona, mas sem Adreno o desempenho tende a ser bem menor."
                    else -> "✔ Aparelho adequado."
                }
            )
        }

        private fun yes(b: Boolean) = if (b) "sim" else "não"
    }

    fun run(context: Context): Report {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val soc = if (Build.VERSION.SDK_INT >= 31) {
            "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}"
        } else {
            Build.HARDWARE
        }
        val pm = context.packageManager
        // Vulkan 1.1 = 0x401000 (codificação usada pelo Android para FEATURE_VULKAN_HARDWARE_VERSION)
        val vulkan11 = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0x401000)
        // Todos os Snapdragon (fabricante "QTI"/"Qualcomm") usam GPU Adreno.
        val adreno = soc.contains("QTI", true) || soc.contains("Qualcomm", true) ||
            Build.HARDWARE.contains("qcom", true)
        return Report(
            model = "${Build.MANUFACTURER} ${Build.MODEL}",
            soc = soc,
            ramGb = mem.totalMem / 1024.0 / 1024.0 / 1024.0,
            vulkanLevel1 = vulkan11,
            isArm64 = Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a"),
            adreno = adreno,
            tier = tierFor(soc),
        )
    }
}
