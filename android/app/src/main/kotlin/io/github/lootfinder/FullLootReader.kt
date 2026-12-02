package io.github.lootfinder

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executor

/** Bundled offline OCR only fills unread rows; every result still needs frame consensus. */
internal class FullLootReader : AutoCloseable {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var initialized = false
    fun supplement(bitmap: Bitmap, profile: ResourceProfile, native: List<Int>): List<Int> {
        if(native.all {it>=0}) return native
        initialized=true
        return native.mapIndexed { i, value ->
            if(value>=0) value else {
                val r=profile.areas[i]
                val w=(r.width()+r.height()).coerceAtMost(bitmap.width-r.left)
                val crop=Bitmap.createBitmap(bitmap,r.left,r.top,w,r.height())
                val task=recognizer.process(InputImage.fromBitmap(crop,0))
                task.addOnCompleteListener(Executor { it.run() }) {crop.recycle()}
                runCatching { parse(Tasks.await(task,1200,TimeUnit.MILLISECONDS).text) }.getOrNull() ?: -1
            }
        }
    }
    override fun close() {if(initialized) recognizer.close()}
    companion object {
        fun parse(text: String): Int? {
            val compact=text.replace(Regex("[\\s.,]"),"")
            return compact.takeIf {it.matches(Regex("0|[1-9][0-9]{0,8}"))}?.toIntOrNull()
        }
    }
}
