package io.github.lootfinder

internal object ScreenPolicy {
    fun state(interactive:Boolean,locked:Boolean,secure:Boolean):String=when {
        locked&&secure->"MANUAL_UNLOCK_REQUIRED"
        !interactive||locked->"WAKEABLE"
        else->"AWAKE"
    }
}
