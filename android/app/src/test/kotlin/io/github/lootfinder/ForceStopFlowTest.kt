package io.github.lootfinder

import org.junit.Assert.*
import org.junit.Test

class ForceStopFlowTest {
    @Test fun forceStopRequiresGameDetailsAndDisabledButtonBeforeSuccess() {
        val flow=ForceStopFlow()
        assertEquals(ForceStopFlow.Action.WAIT,flow.observe(false,true,false))
        assertEquals(ForceStopFlow.Action.STOP,flow.observe(true,true,false))
        assertEquals(ForceStopFlow.Action.WAIT,flow.observe(true,true,false))
        assertEquals(ForceStopFlow.Action.CONFIRM,flow.observe(false,null,true))
        // Clicking OK alone does not prove the process was stopped.
        assertEquals(ForceStopFlow.Action.WAIT,flow.observe(false,null,true))
        assertEquals(ForceStopFlow.Action.WAIT,flow.observe(true,true,false))
        assertEquals(ForceStopFlow.Action.DONE,flow.observe(true,false,false))
    }
    @Test fun alreadyStoppedGameSucceedsWithoutTappingOtherSettingsOrDialogs() {
        val flow=ForceStopFlow()
        assertEquals(ForceStopFlow.Action.WAIT,flow.observe(false,false,false))
        assertEquals(ForceStopFlow.Action.WAIT,flow.observe(false,null,true))
        assertEquals(ForceStopFlow.Action.DONE,flow.observe(true,false,false))
    }
    @Test fun noDialogOrUnsupportedSettingsNeverPretendsGameWasStopped() {
        val flow=ForceStopFlow()
        assertEquals(ForceStopFlow.Action.STOP,flow.observe(true,true,false))
        repeat(20) {assertEquals(ForceStopFlow.Action.WAIT,flow.observe(false,null,false))}
        assertEquals(ForceStopFlow.Action.WAIT,flow.observe(true,true,false))
    }
}
