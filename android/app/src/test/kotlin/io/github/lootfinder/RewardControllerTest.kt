package io.github.lootfinder
import org.junit.Assert.*
import org.junit.Test
class RewardControllerTest {
    @Test fun bannerBlocksBeforeAnyCardIsReady(){
        val c=RewardController()
        for(t in listOf(0L,500L,1000L)){
            assertEquals(RewardController.Action.WAIT,c.observe(board(-1),t))
            assertTrue(c.blocking)
            assertEquals(0,c.count)
        }
        assertEquals(RewardController.Action.WAIT,c.observe(board(),1500))
        assertEquals(RewardController.Action.TAP,c.observe(board(),1900))
        assertEquals(1,c.count)
    }
    private fun board(mask:Int=7,like:Int=0)=IntArray(14).apply {this[1]=mask;if(like>=0)this[4+4*like]=100}
    @Test fun waitsForConfirmationAndRetriesOnlyOnce(){
        val c=RewardController()
        val r=board()
        assertEquals(RewardController.Action.WAIT,c.observe(r,0))
        assertEquals(RewardController.Action.TAP,c.observe(r,500))
        assertEquals(RewardController.Action.WAIT,c.observe(r,2000))
        assertEquals(RewardController.Action.TAP,c.observe(r,2500))
        assertEquals(RewardController.Action.WAIT,c.observe(r,5000))
        assertEquals(RewardController.Action.RECOVER,c.observe(r,22500))
    }
    @Test fun fallbackNeverTapsFullCard(){
        val c=RewardController()
        val r=board(6,0)
        c.observe(r,0);c.observe(r,600)
        assertEquals(RewardController.Action.TAP,c.observe(r,2000))
        assertEquals(1,c.slot)
    }
    @Test fun allFullChoosesMiddleOnlyAfterStableFrames(){
        val full=RewardController()
        val r=board(0,-1).apply {this[0]=1}
        assertEquals(RewardController.Action.WAIT,full.observe(board(-1),0))
        assertEquals(RewardController.Action.WAIT,full.observe(r,500))
        assertEquals(RewardController.Action.TAP,full.observe(r,1000))
        assertEquals(1,full.slot)
        assertEquals(RewardController.Action.WAIT,full.observe(r,1600))
        assertEquals(RewardController.Action.TAP,full.observe(r,3100))
        assertEquals(1,full.slot)
        assertEquals(RewardController.Action.RECOVER,full.observe(r,23100))
    }
    @Test fun fullMiddleIsSkippedWhenOtherCardsAvailable(){
        val c=RewardController()
        val r=board(5,2)
        c.observe(r,0)
        assertEquals(RewardController.Action.TAP,c.observe(r,600))
        assertEquals(2,c.slot)
    }
    @Test fun threeDistinctBoardsAndNoFourthTap(){
        val c=RewardController()
        for(i in 0..3){
            val t=i*5000L
            c.observe(board(),t)
            assertEquals(if(i==3)RewardController.Action.WAIT else RewardController.Action.TAP,c.observe(board(),t+500))
            assertTrue(c.blocking)
            c.observe(null,t+1000)
            assertEquals(RewardController.Action.CLOSED,c.observe(null,t+1500))
            assertFalse(c.blocking)
        }
    }
    @Test fun newFinalBoardWithoutGap(){
        val c=RewardController()
        c.observe(board(),0);c.observe(board(),500)
        val end=board(6,2).apply {this[0]=1}
        c.observe(end,900)
        assertEquals(RewardController.Action.TAP,c.observe(end,1500))
        assertEquals(2,c.slot)
        assertEquals(2,c.count)
    }
}
