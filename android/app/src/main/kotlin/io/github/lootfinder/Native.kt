package io.github.lootfinder

import java.nio.ByteBuffer

internal object Native {
    const val DIGIT_RECORD = 218
    const val BUTTON_BYTES = 864
    val limits = intArrayOf(1_000_000, 1_000_000, 10_000)

    init {
        System.loadLibrary("loot_finder")
    }

    @JvmStatic external fun train(
        rgba: ByteBuffer, width: Int, height: Int, stride: Int, bounds: IntArray, answer: ByteArray
    ): ByteArray?

    @JvmStatic external fun buttonModel(
        rgba: ByteBuffer, width: Int, height: Int, stride: Int, bounds: IntArray
    ): ByteArray?

    @JvmStatic external fun create(bounds: IntArray, button: ByteArray, digits: ByteArray, limits: IntArray): Long

    @JvmStatic external fun step(
        handle: Long, rgba: ByteBuffer, width: Int, height: Int, stride: Int, timestamp: Long
    ): IntArray?

    @JvmStatic external fun dispose(handle: Long)
}
