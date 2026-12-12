package io.github.lootfinder

import java.nio.ByteBuffer

internal object Native {
    const val DIGIT_RECORD = 218
    const val BUTTON_BYTES = 864
    @JvmStatic external fun detectReward(rgba: ByteBuffer, width: Int, height: Int, stride: Int): IntArray?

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




    @JvmStatic external fun readLoot(rgba: ByteBuffer, width: Int, height: Int, stride: Int,
        bounds: IntArray, digits: ByteArray): IntArray?

    @JvmStatic external fun sceneSignature(rgba: ByteBuffer,width: Int,height: Int,stride: Int,bounds: IntArray): ByteArray?
    @JvmStatic external fun compareScenes(before: ByteArray,after: ByteArray): Int
}
