package io.github.lootfinder

/** Cooldown is wall-clock time, independent of whether the game is in front. */
internal object RecoveryFlow {
    data class Restored(val phase:String,val until:Long)
    enum class Capture { TOOL, WAIT_RECOVERY, OPEN_GAME, WAIT_GAME, OBSERVE }
    fun restore(now:Long,phase:String?,until:Long,engaged:Boolean):Restored {
        if(phase in setOf("RECOVER","RESTART"))return if(until>now)Restored("RECOVER",minOf(until,now+120000)) else Restored("NAV",now+90000)
        val battle=engaged||phase in setOf("SELECT","DEPLOY","VERIFY","ABILITIES","GROUP_READ","GROUP_SEND","GROUP_VERIFY","SPELL_CAMERA","RESULT")
        return if(battle)Restored("RECOVER",now+120000) else Restored("NAV",now+90000)
    }
    /** Force-stop first; only an interrupted battle or an existing cooldown delays reopening. */
    fun restartUntil(now:Long,phase:String,until:Long,engaged:Boolean):Long {
        if(phase in setOf("RECOVER","RESTART"))return until.coerceIn(now,now+120000)
        return if(restore(now,phase,until,engaged).phase=="RECOVER")now+120000 else now
    }
    fun capture(phase:String,inTool:Boolean,toolPaused:Boolean,inGame:Boolean,now:Long,until:Long):Capture=when {
        inTool->Capture.TOOL
        phase=="RECOVER"->if(now>=until)Capture.OPEN_GAME else Capture.WAIT_RECOVERY
        toolPaused&&!inGame->Capture.WAIT_GAME
        else->Capture.OBSERVE
    }
}
