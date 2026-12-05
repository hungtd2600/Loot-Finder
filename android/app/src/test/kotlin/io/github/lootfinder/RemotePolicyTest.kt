package io.github.lootfinder
import org.junit.Assert.*
import org.junit.Test

class RemotePolicyTest {
    private fun c(type:String="START",revision:Long=1,session:String?="session",created:Long=10,expires:Long?=120010)=
        RemoteCommandInfo("$type-$revision",revision,type,session,created,expires)
    @Test fun reconnectDoesNotReplayJournaledActionEvenWhenAckWasLost() {
        val p=RemotePolicy();val cmd=c();assertEquals(RemoteDecision.ACCEPT,p.inspect(cmd,"session",20));p.record(cmd)
        val restored=RemotePolicy(p.desired,p.controlRevision,p.configRevision,p.localStopAt,LinkedHashMap(p.journal))
        assertEquals(RemoteDecision.DUPLICATE,restored.inspect(cmd,"session",30));assertEquals("executing",restored.journal[cmd.id])
    }
    @Test fun oldStartExpiresButStopSurvivesLongDisconnect() {
        val p=RemotePolicy();assertEquals(RemoteDecision.EXPIRED,p.inspect(c(),"session",120010))
        val stop=c("STOP_NOW",expires=null);assertEquals(RemoteDecision.ACCEPT,p.inspect(stop,"another-session",9999999));p.record(stop)
        assertEquals(RemoteDesired.PAUSED,p.desired)
    }
    @Test fun staleSessionCannotResumeNewBattleButCanStopDevice() {
        val p=RemotePolicy();assertEquals(RemoteDecision.SESSION_MISMATCH,p.inspect(c("RESUME"),"new-session",20))
        assertEquals(RemoteDecision.ACCEPT,p.inspect(c("STOP_NOW",expires=null),"new-session",20))
    }
    @Test fun latePacketCannotOverrideNewerStop() {
        val p=RemotePolicy();p.record(c("STOP_NOW",9,expires=null))
        assertEquals(RemoteDecision.STALE,p.inspect(c("START",8),"session",20));assertEquals(RemoteDesired.PAUSED,p.desired)
    }
    @Test fun localStopFencesPreviouslyCreatedRemoteStart() {
        val p=RemotePolicy();p.localStop(100)
        assertEquals(RemoteDecision.LOCAL_STOPPED,p.inspect(c(created=50),"session",110))
        assertEquals(RemoteDecision.ACCEPT,p.inspect(c(created=101),"session",110))
    }
    @Test fun drainStopsOnlyWhenCallerReachesVillageAndNewLimitDoesNotResetCount() {
        val p=RemotePolicy(RemoteDesired.RUNNING);assertFalse(p.shouldStopAtVillage(2,0));assertTrue(p.shouldStopAtVillage(3,2))
        p.record(c("STOP_AFTER_BATTLE",expires=null));assertEquals(RemoteDesired.DRAINING,p.desired);assertTrue(p.shouldStopAtVillage(2,0))
    }
    @Test fun resourceStepsAndIntegerBoundsMatchWeb() {
        val v=RemoteRunConfig("default",1000000,600000,10000,0);assertTrue(v.valid())
        assertFalse(v.copy(gold=1475000).valid());assertFalse(v.copy(dark=10500).valid());assertFalse(v.copy(battleLimit=-1).valid())
    }
    @Test fun pruningNeverForgetsUncertainGestureAndPhotosDoNotAdvanceControlRevision() {
        val p=RemotePolicy();val started=c();p.record(started);p.record(c("PHOTO",10));assertEquals(1L,p.controlRevision)
        p.finish("old","completed");p.prune(setOf("old"),1)
        assertTrue(started.id in p.journal);assertFalse("old" in p.journal)
    }
}
