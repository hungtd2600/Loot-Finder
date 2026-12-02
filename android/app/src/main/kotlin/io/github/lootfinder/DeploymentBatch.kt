package io.github.lootfinder

internal data class BatchAction(val point: ScriptPoint, val label: String, val delay: Int,
    val to: ScriptPoint? = null, val dragMs: Int = 0)
internal data class BatchNote(val text: String, val unit: ScriptUnit, val error: Boolean = false)

/** Read all sources, send a bounded sequence, then confirm every member on two frames.
 * A retry contains only members whose consumption has not yet been confirmed. */
internal class DeploymentBatch(val units: List<ScriptUnit>, now: Long) {
    private class Member(val unit: ScriptUnit) {
        var before = -1
        var goal = 1
        var used = 0
        var ready = false
        var complete = false
        var settled = false
        var noProgress = 0
        var previous: Int? = null
        var frames = 0
        fun stable(value: Int?): Boolean {
            frames=if(value!=null && value==previous) frames+1 else if(value==null) 0 else 1
            previous=value
            return frames>=2
        }
        fun clearEvidence() {previous=null;frames=0;settled=false}
    }
    private val members=units.map(::Member)
    private var stage="READ"
    private var deadline=now+8000
    val notes=mutableListOf<BatchNote>()
    val done get()=stage=="DONE"
    val reading get()=stage=="READ"
    fun defer(milliseconds: Long) {deadline+=milliseconds}

    fun sent(now: Long) {
        check(stage=="SEND")
        stage="VERIFY";deadline=now+4000
        members.filter {!it.complete}.forEach {it.clearEvidence()}
    }
    private fun skip(m: Member, reason: String) {
        m.ready=true;m.complete=true;m.settled=true
        notes.add(BatchNote(reason,m.unit,true))
    }
    fun observe(states: List<IntArray?>, now: Long): List<BatchAction>? {
        check(states.size==members.size)
        if(stage=="SEND" || done) return null
        members.forEachIndexed {i,m ->
            if(m.complete || (stage=="VERIFY" && m.settled)) return@forEachIndexed
            val state=states[i]
            val counted=m.unit.kind==0
            val valid=state!=null && state.size>=5
            val value=if(!valid) null else if(counted) state!![0].takeIf {it>=0 && state[4]==1}
                else if(stage=="READ" && state!![4]!=1) null
                else if(state!![1]==1 || state[2]==1) 1 else if(state[4]==1) 0 else null
            val stable=m.stable(value)
            if(stage=="READ") {
                if(stable) {
                    m.ready=true
                    if(counted) {
                        m.before=requireNotNull(value);m.goal=minOf(m.before,m.unit.amount)
                        m.complete=m.goal==0
                    } else if(value==1) {
                        m.complete=true;notes.add(BatchNote("${m.unit.name}: ô đã triển khai hoặc không còn sẵn trước nhóm",m.unit))
                    }
                } else if(now>=deadline) skip(m,"Không đọc ổn định ô ${m.unit.name} trước nhóm")
            } else {
                val dropped=if(counted && value!=null) ScriptRules.deployedCount(m.before,value) else null
                // Give a partial counter time to finish animating before adding any shortage.
                if(counted && stable && dropped!=null && dropped>0 && m.used+dropped<m.goal && now<deadline) return@forEachIndexed
                if(stable && ((counted && dropped!=null && dropped>0) || (!counted && value==1))) {
                    if(counted) {
                        m.used+=requireNotNull(dropped)
                        notes.add(BatchNote("Nhóm ${m.unit.name}: trước=${m.before} còn=$value lượt này=$dropped đã dùng=${m.used}/${m.goal}",m.unit))
                        m.before=requireNotNull(value);m.complete=m.used>=m.goal || value==0
                        if(m.used>m.goal) notes.add(BatchNote("${m.unit.name}: đã dùng vượt mục tiêu ${m.used-m.goal}",m.unit,true))
                    } else {m.complete=true;notes.add(BatchNote("Đã xác nhận nhóm: ${m.unit.name} xuống sân trên 2 ảnh",m.unit))}
                    m.noProgress=0;m.settled=true
                } else if(now>=deadline) {
                    if(!stable || value==null || (counted && dropped==null)) skip(m,"Không đọc chắc sau nhóm ${m.unit.name}: trước=${m.before} sau=$value")
                    else {
                        m.noProgress++;m.settled=true
                        if(m.noProgress>=2) skip(m,"${m.unit.name}: hai lượt nhóm không xác nhận được tiến độ")
                        else notes.add(BatchNote("Nhóm còn thiếu ${m.unit.name}; chỉ thử lại ô này",m.unit))
                    }
                }
            }
        }
        if(stage=="READ" && members.any {!it.ready}) return null
        if(stage=="VERIFY" && members.any {!it.complete && !it.settled}) return null
        val pending=members.filter {!it.complete}
        if(pending.isEmpty()) {stage="DONE";return null}
        stage="SEND"
        return pending.flatMap {m ->
            val u=m.unit;val target=requireNotNull(u.a)
            listOf(BatchAction(u.source,"Chọn ${u.name} trong nhóm",u.delay),
                if(u.kind==0 && m.goal-m.used>1) BatchAction(target,"Giữ thả ${u.name} còn thiếu ${m.goal-m.used}",u.delay,target,u.dragMs)
                else BatchAction(target,"Thả ${u.name} trong nhóm",u.delay))
        }
    }
    companion object {
        fun eligible(u: ScriptUnit) = u.kind==1 || u.kind==3 || (u.kind==0 && u.a!=null && !u.isLine)
    }
}
