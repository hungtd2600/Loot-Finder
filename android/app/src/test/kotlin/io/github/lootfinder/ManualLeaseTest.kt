package io.github.lootfinder
import org.junit.Assert.*
import org.junit.Test
class ManualLeaseTest {
    @Test fun requiresPauseAckAndOneOrderedInputAtATime() {
        val l=ManualLease("a",1,15000)
        assertFalse(l.accept("a",1,0));l.ready=true
        assertTrue(l.accept("a",1,0));assertFalse(l.accept("a",2,1))
        l.busy=false;assertFalse(l.accept("a",1,2));assertTrue(l.accept("a",2,2))
    }
    @Test fun expiredOrDifferentLeaseCannotSendGesture() {
        val l=ManualLease("a",1,15000);l.ready=true
        assertFalse(l.accept("b",1,0));assertFalse(l.accept("a",1,15000))
    }
}
