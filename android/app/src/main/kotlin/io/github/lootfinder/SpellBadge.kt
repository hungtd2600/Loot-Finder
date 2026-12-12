package io.github.lootfinder

import java.nio.ByteBuffer
import kotlin.math.abs

/** Compare just the white marks at the top of the same spell card across
 * a reward interruption. No value is decoded or used to plan the queue. */
internal class SpellBadge private constructor(
    private val marks: IntArray, private val pitch: Int, private val radius: Int
) {
    fun sameAs(other: SpellBadge): Boolean {
        if (pitch != other.pitch || abs(marks.size-other.marks.size)*10 > marks.size) return false
        val pixels = other.marks.toHashSet()
        for (dy in -radius..radius) for (dx in -radius..radius) {
            val offset = dy*pitch+dx
            val overlap = marks.count { pixels.contains(it+offset) }
            if (200*overlap >= 92*(marks.size+other.marks.size)) return true
        }
        return false
    }

    companion object {
        fun read(frame: ByteBuffer, stride: Int, w: Int, h: Int, x: Int): SpellBadge? {
            val left = x-h*25/1000
            val top = h-h*123/1000
            val width = h*78/1000
            val height = h*40/1000
            if (h<400 || left<0 || left+width>w || stride<w*4 || frame.limit()<h*stride) return null
            val mask = BooleanArray(width*height)
            for (i in mask.indices) {
                val base = (top+i/width)*stride+(left+i%width)*4
                mask[i] = (0..2).all { (frame.get(base+it).toInt() and 255) >= 190 }
            }
            // Omit the selection border, particles and fragments of nearby icons.
            val queue = IntArray(mask.size)
            val ink = mutableListOf<Int>()
            var parts = 0
            for (start in mask.indices) {
                if (!mask[start]) continue
                var n = 1
                var head = 0
                mask[start] = false
                queue[0] = start
                var minX = width
                var maxX = 0
                var minY = height
                var maxY = 0
                while (head<n) {
                    val i = queue[head++]
                    val u = i%width
                    val v = i/width
                    minX = minOf(minX,u); maxX = maxOf(maxX,u)
                    minY = minOf(minY,v); maxY = maxOf(maxY,v)
                    for (dy in -1..1) for (dx in -1..1) {
                        if (u+dx !in 0 until width || v+dy !in 0 until height) continue
                        val j = i+dy*width+dx
                        if (mask[j]) { mask[j] = false; queue[n++] = j }
                    }
                }
                if (minX==0 || minY==0 || maxX==width-1 || maxY==height-1) continue
                if (maxY-minY+1 !in h*9/1000..h*19/1000 || maxX-minX+1 !in h*4/1000..h*20/1000) continue
                parts++
                for (i in 0 until n) ink.add(queue[i])
            }
            if (parts !in 2..3) return null
            val pitch = width*2
            val origin = ink.minOf { it/width }*pitch + ink.minOf { it%width }
            return SpellBadge(ink.map { it/width*pitch+it%width-origin }.toIntArray(), pitch, maxOf(1,h/750))
        }
    }
}
