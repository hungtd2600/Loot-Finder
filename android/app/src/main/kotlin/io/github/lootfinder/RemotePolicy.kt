package io.github.lootfinder

/** Pure decision layer. The adapter must commit the journal before sending a gesture. */
internal enum class RemoteDesired { RUNNING, PAUSED, DRAINING }
internal enum class RemoteDecision { ACCEPT, DUPLICATE, EXPIRED, STALE, SESSION_MISMATCH, LOCAL_STOPPED }
internal data class RemoteCommandInfo(val id:String,val revision:Long,val type:String,val sessionId:String?,val createdAt:Long,val expiresAt:Long?)
internal data class RemoteRunConfig(val profileId:String,val gold:Int,val elixir:Int,val dark:Int,val battleLimit:Int) {
    fun valid()=profileId.isNotBlank() && profileId.length<=100 &&
        gold in 0..2_000_000_000 && gold%100000==0 && elixir in 0..2_000_000_000 && elixir%100000==0 &&
        dark in 0..2_000_000_000 && dark%1000==0 && battleLimit in 0..1_000_000
}
internal class RemotePolicy(
    var desired:RemoteDesired=RemoteDesired.PAUSED,
    var controlRevision:Long=0,
    var configRevision:Long=0,
    var localStopAt:Long=0,
    val journal:LinkedHashMap<String,String> = linkedMapOf(),
) {
    private val controls=setOf("START","RESUME","STOP_NOW","STOP_AFTER_BATTLE")
    fun inspect(command:RemoteCommandInfo,sessionId:String?,serverNow:Long):RemoteDecision {
        if(command.id in journal) return RemoteDecision.DUPLICATE
        if(command.expiresAt?.let {serverNow>=it}==true) return RemoteDecision.EXPIRED
        if(command.type in controls && command.revision<=controlRevision || command.type=="CONFIG" && command.revision<=configRevision) return RemoteDecision.STALE
        if(command.type in setOf("START","RESUME")) {
            if(command.createdAt<=localStopAt) return RemoteDecision.LOCAL_STOPPED
            if(command.sessionId!=sessionId) return RemoteDecision.SESSION_MISMATCH
        }
        return RemoteDecision.ACCEPT
    }
    /** Store the resulting state durably before dispatching the accepted action. */
    fun record(command:RemoteCommandInfo) {
        require(command.type in controls || command.type in setOf("CONFIG","PHOTO"))
        journal[command.id]="executing"
        when(command.type) {
            "START","RESUME" -> {controlRevision=command.revision;desired=RemoteDesired.RUNNING}
            "STOP_NOW" -> {controlRevision=command.revision;desired=RemoteDesired.PAUSED}
            "STOP_AFTER_BATTLE" -> {controlRevision=command.revision;desired=RemoteDesired.DRAINING}
            "CONFIG" -> configRevision=command.revision
        }
    }
    fun localStop(serverNow:Long) {desired=RemoteDesired.PAUSED;localStopAt=maxOf(localStopAt,serverNow)}
    fun shouldStopAtVillage(completed:Int,target:Int)=desired!=RemoteDesired.RUNNING || target>0&&completed>=target
    fun finish(id:String,state:String) {
        require(state in setOf("completed","rejected","received"));journal[id]=state
    }
    /** Evict only acknowledged terminal entries; uncertain/executing entries must not be replayed. */
    fun prune(acknowledged:Set<String>,maximum:Int=512) {
        val iterator=journal.entries.iterator()
        while(journal.size>maximum&&iterator.hasNext()) {
            val e=iterator.next();if(e.key in acknowledged&&e.value in setOf("completed","rejected")) iterator.remove()
        }
    }
}
