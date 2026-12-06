package com.trucklauncher.controls

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Estado do "controle virtual" do caminhão. */
class ControllerState {
    @Volatile var steering = 0f   // -1 (esquerda) .. 1 (direita)
    @Volatile var throttle = 0f   // 0 .. 1
    @Volatile var brake = 0f      // 0 .. 1
    @Volatile var buttons = 0     // bits de [Button]

    fun press(b: Button, down: Boolean) {
        buttons = if (down) buttons or b.bit else buttons and b.bit.inv()
    }

    /**
     * Pacote de 20 bytes, little-endian:
     * "TLC1" | steering f32 | throttle f32 | brake f32 | buttons u32
     */
    fun toPacket(): ByteArray = ByteBuffer.allocate(PACKET_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        .put(MAGIC).putFloat(steering).putFloat(throttle).putFloat(brake).putInt(buttons)
        .array()

    companion object {
        const val PACKET_SIZE = 20
        val MAGIC = "TLC1".toByteArray(Charsets.US_ASCII)
    }
}

enum class Button(val label: String) {
    HORN("Buzina"), BLINK_LEFT("◀ Pisca"), BLINK_RIGHT("Pisca ▶"), LIGHTS("Farol"),
    GEAR_UP("Marcha +"), GEAR_DOWN("Marcha −"), HANDBRAKE("Freio de mão"),
    CAMERA("Câmera"), ENGINE("Motor"), MENU("Menu");

    val bit get() = 1 shl ordinal
}
