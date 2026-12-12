package io.github.lootfinder

import java.nio.ByteBuffer
import kotlin.math.abs

/** Compare the same spell icons before and after a reward, without reading counts. */
internal class SpellBar(private val width:Int, private val height:Int, private val points:List<ScriptPoint>) {
    private val step = (height/240).coerceAtLeast(1)
    private val samples = points.flatMap { p ->
        (-6..6).flatMap { y -> (-6..6).map { x ->
            ScriptPoint(p.x+x*step,p.y+y*step)
        }}
    }.filter { it.x in 0 until width && it.y in 0 until height }
    private val reference = IntArray(samples.size*3)
    private var ready=false
    var offset=0
        private set

    fun remember(frame:ByteBuffer,stride:Int) {
        if(samples.isEmpty())return
        for((i,p) in samples.withIndex()){
            if(p.x+offset !in 0 until width)return
            val base=p.y*stride+(p.x+offset)*4
            for(c in 0..2)reference[i*3+c]=frame.get(base+c).toInt() and 255
        }
        ready=true
    }

    fun align(frame:ByteBuffer,stride:Int):Int? {
        if(!ready)return null
        // A reward can insert one card or recenter the row by half a card.
        fun error(dx:Int,dy:Int):Int {
            var sum=0L
            for((i,p) in samples.withIndex()){
                val x=p.x+dx
                val y=p.y+dy
                if(x !in 0 until width || y !in 0 until height)return 256
                val base=y*stride+x*4
                for(c in 0..2)sum+=abs((frame.get(base+c).toInt() and 255)-reference[i*3+c])
            }
            return (sum/reference.size).toInt()
        }
        fun score(x:Int)=(-4..4).minOf {error(x,it*step)}
        val original=score(offset)
        if(original<=12)return offset
        val radius=height/8
        val scores=(-radius..radius step step).associateWith {score(offset+it)}
        val best=scores.minBy {it.value}
        if(abs(best.key)<height/40 && best.value<=38)return offset
        val alternate=scores.filterKeys {abs(it-best.key)>height/32}.values.minOrNull() ?: 256
        if(best.value>38 || best.value+8>alternate || best.value+10>original)return null
        offset+=best.key
        return offset
    }
}
