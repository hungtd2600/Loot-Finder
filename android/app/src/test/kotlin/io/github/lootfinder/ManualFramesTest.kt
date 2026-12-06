package io.github.lootfinder
import org.junit.Assert.*
import org.junit.Test
class ManualFramesTest {
    @Test fun imageRefreshDoesNotInvalidateFreshPointerDownFrame() {
        val frames=ManualFrames()
        frames.add(ManualFrame("pressed",1000,2304,1440,true,false))
        frames.add(ManualFrame("refresh",3000,2304,1440,true,false))
        assertNotNull(frames.get("pressed",4500))
        assertNull(frames.get("pressed",6001))
        frames.add(ManualFrame("rotated",5000,1440,2304,true,false))
        assertNull(frames.get("refresh",5000))
    }
    @Test fun leavingGameClearsPreviouslyTouchableFramesAndHistoryIsBounded() {
        val frames=ManualFrames();repeat(5){frames.add(ManualFrame("$it",it.toLong(),2304,1440,true,false))}
        assertNull(frames.get("0",5));assertNotNull(frames.get("1",5))
        frames.add(ManualFrame("home",6,2304,1440,false,false));assertNull(frames.get("4",6))
        frames.clear();assertNull(frames.get("home",7))
    }
}
