package io.github.lootfinder

import java.nio.ByteBuffer

internal object Native {
    const val DIGIT_RECORD = 218
    const val BUTTON_BYTES = 864

    init {
        System.loadLibrary("loot_finder")
    }

    @JvmStatic external fun train(
        rgba: ByteBuffer, width: Int, height: Int, stride: Int, bounds: IntArray, answer: ByteArray
    ): ByteArray?

    @JvmStatic external fun buttonModel(
        rgba: ByteBuffer, width: Int, height: Int, stride: Int, bounds: IntArray
    ): ByteArray?

    @JvmStatic external fun troopBounds(
        rgba: ByteBuffer, width: Int, height: Int, stride: Int, x: Int, y: Int
    ): IntArray?

    @JvmStatic external fun create(
        bounds: IntArray, button: ByteArray, digits: ByteArray, limits: IntArray, troops: ByteArray, heroes: ByteArray
    ): Long

    @JvmStatic external fun defaultHero(index: Int): ByteArray?
    @JvmStatic external fun samePortrait(model: ByteArray, sample: ByteArray, hero: Boolean): Boolean

    @JvmStatic external fun step(
        handle: Long, rgba: ByteBuffer, width: Int, height: Int, stride: Int, timestamp: Long
    ): IntArray?

    @JvmStatic external fun dispose(handle: Long)

    @JvmStatic external fun nextBattle(handle: Long)
}
