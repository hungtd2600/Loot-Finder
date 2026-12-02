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

    @JvmStatic external fun findSample(
        rgba: ByteBuffer, width: Int, height: Int, stride: Int,
        bounds: IntArray, cardBounds: IntArray, model: ByteArray, kind: Int,
    ): IntArray?

    @JvmStatic external fun troopBounds(
        rgba: ByteBuffer, width: Int, height: Int, stride: Int, x: Int, y: Int, card: IntArray
    ): IntArray?

    @JvmStatic external fun refineCard(
        rgba: ByteBuffer, width: Int, height: Int, stride: Int, bounds: IntArray,
    ): IntArray?

    @JvmStatic external fun defaultHero(index: Int): ByteArray?
    @JvmStatic external fun samePortrait(model: ByteArray, sample: ByteArray, hero: Boolean): Boolean

    @JvmStatic external fun readLoot(rgba: ByteBuffer, width: Int, height: Int, stride: Int,
        bounds: IntArray, digits: ByteArray): IntArray?

    @JvmStatic external fun readSlot(rgba: ByteBuffer, width: Int, height: Int, stride: Int,
        cardBounds: IntArray, x: Int, model: ByteArray, kind: Int, digits: ByteArray): IntArray?
    @JvmStatic external fun sceneSignature(rgba: ByteBuffer,width: Int,height: Int,stride: Int,bounds: IntArray): ByteArray?
    @JvmStatic external fun compareScenes(before: ByteArray,after: ByteArray): Int
}
