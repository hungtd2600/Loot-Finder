package io.github.lootfinder

internal class RewardController {
    enum class Action { CLEAR, WAIT, TAP, CLOSED, RECOVER }
    var count=0
        private set
    var slot=-1
        private set
    var attempts=0
        private set
    var started=-1L
        private set
    val blocking get()=started>=0
    private var previous:IntArray?=null
    private var baseline:IntArray?=null
    private var absent=0
    private var tappedAt=0L
    var confirmed=false
        private set
    private fun suggested(r:IntArray)=(0..2).singleOrNull {
        r[1] and (1 shl it)!=0 && r[4+4*it]>=81
    }
    private fun changed(a:IntArray,b:IntArray):Boolean = a[0]!=b[0] ||
        (0..2).count { Integer.bitCount(a[5+4*it] xor b[5+4*it])>=6 }>=2

    fun observe(r:IntArray?,now:Long):Action {
        if(r==null) {
            if(!blocking)return Action.CLEAR
            previous=null
            if(++absent<2)return Action.WAIT
            started=-1;confirmed=false;baseline=null;attempts=0;slot=-1
            return Action.CLOSED
        }
        absent=0
        if(!blocking)started=now
        val prior=previous
        previous=r
        if(now-(if(attempts>0)tappedAt else started)>=20000)return Action.RECOVER
        if(r[1]<0)return Action.WAIT
        if(prior==null || changed(prior,r) || prior[1]!=r[1])return Action.WAIT
        if(confirmed && attempts>0 && changed(requireNotNull(baseline),r)) {
            confirmed=false;attempts=0;slot=-1;started=now
        }
        if(!confirmed){confirmed=true;count++;baseline=r}
        if(count>3 || attempts>=2 || attempts==1 && now-tappedAt<2000)return Action.WAIT
        // Only a complete board with all three full flags has a zero mask.
        val allFull=r[1]==0
        val like=suggested(r)
        if(like!=suggested(prior))return Action.WAIT
        if(attempts==0){
            slot=if(allFull) 1 else like ?: if(now-started>=2000)(0..2).firstOrNull {r[1] and (1 shl it)!=0} ?: -1 else -1
        }
        if(allFull && slot!=1 || !allFull && (slot<0 || r[1] and (1 shl slot)==0 || like!=null && like!=slot))return Action.WAIT
        attempts++;tappedAt=now
        return Action.TAP
    }
}
