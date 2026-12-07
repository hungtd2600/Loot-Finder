package io.github.lootfinder

import android.content.Context
import android.graphics.Rect
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

internal data class ResourceProfile(
    val width: Int,
    val height: Int,
    val areas: List<Rect>,
    val button: ByteArray,
    val digits: ByteArray,
    val mainSample: ResourceSample? = null,
    val extraSamples: List<ResourceSample> = emptyList(),
    val legacyDigits: ByteArray = digits,
) {
    val next: Rect get() = areas[3]
    val missingDigits: List<Int> get() {
        val covered = (digits.indices step Native.DIGIT_RECORD).map { digits[it].toInt() }.toSet()
        return (0..9).filterNot { it in covered }
    }

    fun nativeBounds(): IntArray = areas.flatMap {
        listOf(it.left, it.top, it.width(), it.height())
    }.toIntArray()

    fun write(context: Context) = synchronized(AppData.get(context)) {
        val file = location(context, width, height)
        file.baseFile.parentFile!!.mkdirs()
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
            output.writeInt(EDITOR_VERSION)
            output.writeInt(legacyDigits.size)
            output.write(legacyDigits)
            output.writeBoolean(mainSample != null)
            mainSample?.write(output)
            output.writeInt(extraSamples.size)
            extraSamples.forEach { it.write(output) }
            output.flush()
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    companion object {
        private const val VERSION = 1
        private const val EDITOR_VERSION = 1
        private const val MAX_DIGITS_BYTES = Native.DIGIT_RECORD * 120
        private fun location(context: Context, width: Int, height: Int) =
            AtomicFile(File(AppData.get(context).directory, "resources/profile-${width}x${height}.bin"))
        fun read(context: Context, size: android.graphics.Point? = DeviceCalibration.landscape(context)): ResourceProfile? = try {
            requireNotNull(size)
            val scoped = location(context, size.x, size.y)
            val file = if (scoped.baseFile.exists()) scoped else AtomicFile(File(AppData.get(context).directory, "resources/profile.bin"))
            DataInputStream(file.openRead()).use { input ->
                require(input.readInt() == VERSION)
                val width = input.readInt()
                val height = input.readInt()
                require(width == size.x && height == size.y)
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
                require(count in 0..MAX_DIGITS_BYTES && count % Native.DIGIT_RECORD == 0)
                val digits = ByteArray(count).also { input.readFully(it) }
                require((digits.indices step Native.DIGIT_RECORD).all { digits[it] in 0..9 })
                val base = ResourceProfile(width, height, areas, button, digits)
                if (input.available() == 0) base else runCatching {
                    require(input.readInt() == EDITOR_VERSION)
                    val legacy = readDigits(input, MAX_DIGITS_BYTES)
                    val main = if (input.readBoolean()) ResourceSample.read(input, width, height) else null
                    val extras = List(input.readInt().also { require(it in 0..10000) }) {
                        ResourceSample.read(input, width, height)
                    }
                    base.copy(mainSample = main, extraSamples = extras, legacyDigits = legacy)
                }.getOrDefault(base)
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

private fun readDigits(input: DataInputStream, maxBytes: Int): ByteArray {
    val count = input.readInt()
    require(count in 0..maxBytes && count % Native.DIGIT_RECORD == 0)
    return ByteArray(count).also { bytes ->
        input.readFully(bytes)
        require((bytes.indices step Native.DIGIT_RECORD).all { bytes[it] in 0..9 })
    }
}

internal data class ResourceSample(
    val imageId: String,
    val areas: List<Rect>,
    val answers: List<String>,
    val digits: ByteArray,
) {
    fun write(output: DataOutputStream) {
        output.writeUTF(imageId)
        areas.forEach { rect ->
            output.writeInt(rect.left)
            output.writeInt(rect.top)
            output.writeInt(rect.right)
            output.writeInt(rect.bottom)
        }
        answers.forEach(output::writeUTF)
        output.writeInt(digits.size)
        output.write(digits)
    }

    companion object {
        fun read(input: DataInputStream, width: Int, height: Int): ResourceSample {
            val id = input.readUTF().also { require(SampleImages.validId(it)) }
            val imageBounds = Rect(0, 0, width, height)
            val areas = List(5) {
                Rect(input.readInt(), input.readInt(), input.readInt(), input.readInt()).also {
                    require(!it.isEmpty && imageBounds.contains(it))
                }
            }
            val answers = List(3) { input.readUTF() }
            return ResourceSample(id, areas, answers, readDigits(input, 27 * Native.DIGIT_RECORD))
        }
    }
}
