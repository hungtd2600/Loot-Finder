package io.github.lootfinder

import android.content.Context
import android.graphics.Point

/** Deployment pacing belongs to this device, independently of the battle profile. */
internal class DeviceActionSpeed(context: Context, size: Point) {
    private val store=AppData.get(context).section("speed")
    private val key="${size.x}x${size.y}"
    val percent get()=store.getInt(key,100).coerceIn(50,200)
    fun save(percent: Int) {
        require(percent in 50..200)
        check(store.edit().putInt(key,percent).commit())
    }
}
