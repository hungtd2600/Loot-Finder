package io.github.lootfinder

import android.content.Context

internal object GestureCallbacks {
    fun deliver(context: Context,done: (Boolean)->Unit,success: Boolean) = done(success)
}
