package io.github.lootfinder
import org.junit.Assert.*
import org.junit.Test
class ScreenPolicyTest {
    @Test fun nonsecureScreenOffAndSwipeCanWake() {
        assertEquals("WAKEABLE",ScreenPolicy.state(false,true,false))
        assertEquals("WAKEABLE",ScreenPolicy.state(true,true,false))
        assertEquals("WAKEABLE",ScreenPolicy.state(false,false,false))
    }
    @Test fun secureLockIsNeverAutomatedButAlreadyUnlockedDeviceCanRun() {
        assertEquals("MANUAL_UNLOCK_REQUIRED",ScreenPolicy.state(false,true,true))
        assertEquals("MANUAL_UNLOCK_REQUIRED",ScreenPolicy.state(true,true,true))
        assertEquals("AWAKE",ScreenPolicy.state(true,false,true))
    }
}
