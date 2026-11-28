package io.github.lootfinder

import android.content.Context
import android.graphics.Rect
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

internal data class Profile(
    val width: Int,
    val height: Int,
    val areas: List<Rect>,
    val button: ByteArray,
    val digits: ByteArray,
) {
    val next: Rect get() = areas[3]
    val missingDigits: List<Int> get() {
        val covered = (digits.indices step Native.DIGIT_RECORD).map { digits[it].toInt() }.toSet()
        return (0..9).filterNot { it in covered }
    }

    fun nativeBounds(): IntArray = areas.flatMap {
        listOf(it.left, it.top, it.width(), it.height())
    }.toIntArray()

    fun write(context: Context) {
        val file = location(context)
        val stream = file.startWrite()
        try {
            val output = DataOutputStream(stream)
            output.writeInt(VERSION)
            output.writeInt(width)
            output.writeInt(height)
            nativeBounds().forEach(output::writeInt)
            output.write(button)
            output.writeInt(digits.size)
            output.write(digits)
            output.flush()
            file.finishWrite(stream)
        } catch (e: IOException) {
            file.failWrite(stream)
            throw e
        }
    }

    companion object {
        private const val VERSION = 1
        private const val MAX_DIGITS_BYTES = Native.DIGIT_RECORD * 120
        private fun location(context: Context) = AtomicFile(File(context.filesDir, "profile.bin"))
        fun read(context: Context): Profile? = try {
            DataInputStream(location(context).openRead()).use { input ->
                require(input.readInt() == VERSION)
                val width = input.readInt()
                val height = input.readInt()
                require(width in 320..8192 && height in 240..8192 && width > height)
                val areas = List(5) {
                    val x = input.readInt()
                    val y = input.readInt()
                    val w = input.readInt()
                    val h = input.readInt()
                    require(x in 0 until width && y in 0 until height)
                    require(w in 1..width - x && h in 1..height - y)
                    Rect(x, y, x + w, y + h)
                }
                val button = ByteArray(Native.BUTTON_BYTES).also { input.readFully(it) }
                val count = input.readInt()
                require(count in 1..MAX_DIGITS_BYTES && count % Native.DIGIT_RECORD == 0)
                val digits = ByteArray(count).also { input.readFully(it) }
                require((digits.indices step Native.DIGIT_RECORD).all { digits[it] in 0..9 })
                Profile(width, height, areas, button, digits)
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
