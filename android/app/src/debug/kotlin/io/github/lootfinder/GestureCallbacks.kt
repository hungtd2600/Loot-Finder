package io.github.lootfinder

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File

internal object GestureCallbacks {
    fun deliver(context: Context,done: (Boolean)->Unit,success: Boolean) {
        val request=File(context.filesDir,"gesture-delay.once")
        if(!request.isFile) {done(success);return}
        val delay=request.readText().trim().toLongOrNull()?.coerceIn(11000,30000) ?: 15000
        request.delete()
        android.util.Log.i("LootScript","Integration test: delaying gesture callback ${delay}ms")
        Handler(Looper.getMainLooper()).postDelayed({done(success)},delay)
    }
}
