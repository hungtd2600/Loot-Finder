package io.github.lootfinder
import org.junit.Assert.*
import org.junit.Test

class RecoveryFlowTest {
    @Test fun launcherDoesNotBlockCooldownAfterLeavingTool() {
        assertEquals(RecoveryFlow.Capture.WAIT_RECOVERY,RecoveryFlow.capture("RECOVER",false,true,false,1000,121000))
        assertEquals(RecoveryFlow.Capture.OPEN_GAME,RecoveryFlow.capture("RECOVER",false,true,false,121000,121000))
    }
    @Test fun actualToolForegroundStillPausesWhileEditing() {
        assertEquals(RecoveryFlow.Capture.TOOL,RecoveryFlow.capture("RECOVER",true,true,false,130000,121000))
        assertEquals(RecoveryFlow.Capture.OPEN_GAME,RecoveryFlow.capture("RECOVER",false,true,false,130000,121000))
    }
    @Test fun restartKeepsExistingCooldownInsteadOfAddingTwoMinutesAgain() {
        assertEquals(RecoveryFlow.Restored("RECOVER",121000),RecoveryFlow.restore(60000,"RECOVER",121000,false))
        assertEquals(RecoveryFlow.Restored("NAV",220000),RecoveryFlow.restore(130000,"RECOVER",121000,false))
    }
    @Test fun interruptedBattleStillWaitsTwoMinutesButIdleSessionOpensDirectly() {
        assertEquals(RecoveryFlow.Restored("RECOVER",121000),RecoveryFlow.restore(1000,"DEPLOY",0,false))
        assertEquals(RecoveryFlow.Restored("RECOVER",121000),RecoveryFlow.restore(1000,"NAV",0,true))
        assertEquals(RecoveryFlow.Restored("NAV",91000),RecoveryFlow.restore(1000,"NAV",0,false))
    }
    @Test fun ordinaryToolPauseStillWaitsForGameBeforeSendingActions() {
        assertEquals(RecoveryFlow.Capture.WAIT_GAME,RecoveryFlow.capture("DEPLOY",false,true,false,1000,5000))
        assertEquals(RecoveryFlow.Capture.OBSERVE,RecoveryFlow.capture("DEPLOY",false,true,true,1000,5000))
    }
    @Test fun remoteRestartReopensAfterClosingFromIdleScreensWithoutNavigationTimeoutDelay() {
        for(phase in listOf("NAV","LOOT","NEXT","RETURN"))
            assertEquals(1000L,RecoveryFlow.restartUntil(1000,phase,91000,false))
    }
    @Test fun remoteRestartWaitsTwoMinutesIfItInterruptsAnAttack() {
        for(phase in listOf("SELECT","DEPLOY","SPELL_CAMERA","ABILITIES","RESULT"))
            assertEquals(121000L,RecoveryFlow.restartUntil(1000,phase,91000,false))
        assertEquals(121000L,RecoveryFlow.restartUntil(1000,"NAV",91000,true))
    }
    @Test fun repeatedResumeAndServiceReconnectDoNotExtendRestartCooldown() {
        for(phase in listOf("RECOVER","RESTART")) {
            assertEquals(121000L,RecoveryFlow.restartUntil(60000,phase,121000,false))
            assertEquals(130000L,RecoveryFlow.restartUntil(130000,phase,121000,false))
        }
        assertEquals(RecoveryFlow.Restored("RECOVER",121000),RecoveryFlow.restore(60000,"RESTART",121000,false))
    }
}
