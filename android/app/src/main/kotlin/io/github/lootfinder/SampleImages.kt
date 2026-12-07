package io.github.lootfinder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

internal data class SampleRegion(val imageId: String, val bounds: Rect) {
    fun encode(): String = listOf(imageId, bounds.left, bounds.top, bounds.right, bounds.bottom).joinToString(":")

    companion object {
        fun decode(value: String?): SampleRegion? = runCatching {
            val fields = requireNotNull(value).split(':')
            require(fields.size == 5 && SampleImages.validId(fields[0]))
            SampleRegion(fields[0], Rect(fields[1].toInt(), fields[2].toInt(), fields[3].toInt(), fields[4].toInt()))
        }.getOrNull()
    }
}

internal class SampleImages(private val context: Context) {
    private val directory get() = File(AppData.get(context).directory, "images")

    fun save(bitmap: Bitmap): String {
        val data = ByteArrayOutputStream().use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            stream.toByteArray()
        }
        val id = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        synchronized(AppData.get(context)) {
        val file = AtomicFile(file(id))
        if (!file.baseFile.isFile) {
            check(directory.isDirectory || directory.mkdirs())
            val stream = file.startWrite()
            try {
                stream.write(data)
                file.finishWrite(stream)
            } catch (error: Exception) {
                file.failWrite(stream)
                throw error
            }
        }
        }
        return id
    }

    fun open(id: String?): Bitmap? = id?.takeIf(::validId)?.let { BitmapFactory.decodeFile(file(it).path) }

    fun contains(id: String): Boolean = validId(id) && file(id).isFile

    @Suppress("DEPRECATION")
    fun thumbnail(region: SampleRegion?): Bitmap? {
        if (region == null || !validId(region.imageId)) return null
        return runCatching {
            val decoder = BitmapRegionDecoder.newInstance(file(region.imageId).path, false) ?: return null
            try {
                val bounds = region.bounds
                if (bounds.isEmpty || !Rect(0, 0, decoder.width, decoder.height).contains(bounds)) return null
                var sample = 1
                while (maxOf(bounds.width(), bounds.height()) / sample > 256) sample *= 2
                decoder.decodeRegion(bounds, BitmapFactory.Options().apply { inSampleSize = sample })
            } finally {
                decoder.recycle()
            }
        }.getOrNull()
    }

    private fun file(id: String) = File(directory, "$id.png")

    companion object {
        fun validId(id: String) = id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' }
    }
}
