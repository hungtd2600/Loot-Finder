package io.github.lootfinder

internal object ScriptRules {
    data class SpellBatch(val target: ScriptTarget, val count: Int)
    fun spellBatch(targets: List<ScriptTarget>, used: Int, available: Int, remaining: Int): SpellBatch? {
        if(used<0 || available<=0 || remaining<=0) return null
        var offset=used
        for(target in targets) {
            if(offset<target.amount) return SpellBatch(target,minOf(target.amount-offset,available,remaining,3))
            offset-=target.amount
        }
        return null
    }
    fun actionDelay(milliseconds: Int, percent: Int): Long {
        require(milliseconds>=0 && percent in 50..200)
        return (milliseconds.toLong()*100/percent).coerceAtLeast(150)
    }
    fun deployedCount(before: Int, after: Int): Int? =
        if(before < 0 || after !in 0..before) null else before-after
    fun qualifies(values: List<Int>, limits: IntArray) = values.size==3 && limits.size==3 &&
        values.zip(limits.toList()).all { (value,limit) -> value>=0 && value>=limit }
    fun spellPoint(targets: List<ScriptTarget>, used: Int): ScriptPoint? {
        return spellTarget(targets,used)?.point
    }
    fun spellTarget(targets: List<ScriptTarget>, used: Int): ScriptTarget? {
        if(used<0) return null
        var remaining=used
        for(target in targets) {
            if(remaining<target.amount) return target
            remaining-=target.amount
        }
        return null
    }
}
