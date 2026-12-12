package io.github.lootfinder
internal data class CoordinateDrop(val unit:ScriptUnit,val point:ScriptPoint,val to:ScriptPoint?=null,val ordinal:Int=1)
internal data class DueSkill(val unit:ScriptUnit,val due:Long)
internal class CoordinateQueue(units:List<ScriptUnit>) {
    val drops=units.flatMap {u->when {
        u.kind==2 -> u.targets.mapIndexed {i,t->CoordinateDrop(u,t.point,ordinal=i+1)}
        u.isLine -> listOf(CoordinateDrop(u,requireNotNull(u.a),requireNotNull(u.b)))
        else -> List(if(u.kind==0) u.amount else 1) {CoordinateDrop(u,requireNotNull(u.a),ordinal=it+1)}
    }}
    var cursor=0;private set
    private var retried=-1
    fun retryInterruptedSpell(drop:CoordinateDrop):Boolean {
        val last=cursor-1
        if(drop.unit.kind!=2 || last<=retried || drops.getOrNull(last)!==drop)return false
        retried=last
        cursor=last
        return true
    }
    private val skills=mutableListOf<DueSkill>()
    val current get()=drops.getOrNull(cursor)
    val done get()=current==null && skills.isEmpty()
    fun firstSkill()=skills.minByOrNull {it.due}
    fun shouldWait(now:Long,cost:Long)=firstSkill()?.let {it.due<=now+cost} ?: false
    fun completed(now:Long,success:Boolean) {
        val d=current ?: return
        if(success && d.unit.kind==1) skills.add(DueSkill(d.unit,now+d.unit.skillMs))
        cursor++
    }
    fun consumeSkill(skill:DueSkill) {skills.remove(skill)}
    fun shiftSkills(milliseconds:Long) {for(i in skills.indices)skills[i]=skills[i].copy(due=skills[i].due+milliseconds)}
}
