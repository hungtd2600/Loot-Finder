package io.github.lootfinder

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/** Track the original row, independently of which troops the event awards. */
internal class BonusTroops(private val w:Int, private val h:Int, points:List<ScriptPoint>) {
    private val originals=points.sortedBy {it.x}.distinctBy {it.x}.take(2)
    private val first=originals.first()
    private val pitch=originals.getOrNull(1)?.let {it.x-first.x}
        ?.takeIf {it in h/15..h/10} ?: h/12
    private val marker=SpellBar(w,h,originals)
    private val slots=mutableListOf<ScriptPoint>()
    private var previousDx=0
    private var addedSlots=0
    private var existingLeft=false
    private var pending=false
    var reversed=false
        private set
    var passes=0
        private set
    private var emptyFrames=0
    private var uncertain=0
    val current get()=slots.firstOrNull()
    val needsScan get()=pending

    fun remember(frame:ByteBuffer,stride:Int) {
        marker.remember(frame,stride)
        existingLeft=state(frame,stride,first.copy(x=first.x-pitch))==State.READY
    }

    fun reward(){pending=true}
    fun scan(frame:ByteBuffer,stride:Int,spellDx:Int?):Boolean {
        val measured=marker.align(frame,stride) ?: spellDx ?: return false
        // Flat grey cards can tie over several pixels. Prefer the centre
        // of a half-slot step only when it agrees with the measured shift.
        val nearest=((measured*2f/pitch).roundToInt()*pitch/2f).roundToInt()
        val dx=if(abs(measured-nearest)<=pitch/8)nearest else measured
        val delta=dx-previousDx
        if(abs(delta)>pitch*3/2)return false
        // Spent reward cards may stay grey in the bar. Keep their physical
        // positions separate from the queue of troops still available.
        fun slot(n:Int)=first.copy(x=first.x+dx-pitch*n)
        val inserted=delta>pitch/3
        val outerReady=state(frame,stride,slot(addedSlots+1))==State.READY
        val count=if(inserted || (outerReady && !existingLeft))addedSlots+1 else addedSlots
        val available=(1..count).map(::slot).filter {state(frame,stride,it)==State.READY}
        if(inserted && available.isEmpty())return false
        addedSlots=count
        slots.clear()
        slots.addAll(available)
        reset()
        previousDx=dx
        pending=false
        return true
    }
    fun skipScan(){pending=false;slots.clear();reset()}
    private fun reset(){passes=0;reversed=false;emptyFrames=0;uncertain=0}
    fun next(){if(slots.isNotEmpty())slots.removeAt(0);reset()}
    fun dragged(){passes++;reversed=!reversed}
    enum class State { READY, EMPTY, UNKNOWN }
    fun state(frame:ByteBuffer,stride:Int,p:ScriptPoint):State {
        val x=p.x
        val y=h-pitch*3/4
        if(x-pitch/2<0 || x+pitch/2>=w || y-pitch*2/3<0)return State.UNKNOWN
        var colored=0
        var bright=0
        var white=0
        var n=0
        for(j in -10..10)for(i in -8..8){
            val index=(y+j*pitch/20)*stride+(x+i*pitch/20)*4
            val r=frame.get(index).toInt() and 255
            val g=frame.get(index+1).toInt() and 255
            val b=frame.get(index+2).toInt() and 255
            val lo=minOf(r,g,b)
            val hi=maxOf(r,g,b)
            if(hi-lo>38 && hi>106)colored++
            if(hi>118)bright++
            if(j<=-5 && i>=0 && lo>175)white++
            n++
        }
        return when {
            colored<n/14 && bright<n/3 -> State.EMPTY
            colored>n/8 && bright>n/3 && white>=2 -> State.READY
            else -> State.UNKNOWN
        }
    }
    enum class Check { DEPLOY, WAIT, DONE, SKIP }
    fun check(frame:ByteBuffer,stride:Int):Check {
        val p=current ?: return Check.DONE
        when(state(frame,stride,p)){
            State.EMPTY -> return if(++emptyFrames>=2) Check.DONE else Check.WAIT
            State.UNKNOWN -> {emptyFrames=0;return if(++uncertain>=4) Check.SKIP else Check.WAIT}
            State.READY -> {emptyFrames=0;uncertain=0}
        }
        return if(passes>=24)Check.SKIP else Check.DEPLOY
    }
}
