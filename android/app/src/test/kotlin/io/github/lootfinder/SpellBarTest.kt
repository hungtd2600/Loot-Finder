package io.github.lootfinder

import java.io.File
import java.nio.ByteBuffer
import javax.imageio.ImageIO
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue

class SpellBarTest {
    private val points=listOf(ScriptPoint(707,677),ScriptPoint(767,677))
    private fun frame(dx:Int):ByteBuffer {
        val pixels=ByteBuffer.allocate(1152*720*4)
        for((i,p) in points.withIndex())for(y in -24..24)for(x in -23..23){
            val index=((p.y+y)*1152+p.x+dx+x)*4
            pixels.put(index+i,220.toByte())
            pixels.put(index+2,((x+23)*5).toByte())
        }
        return pixels
    }
    @Test fun followsNewSlotAndKeepsUnmovedBar(){
        val bar=SpellBar(1152,720,points)
        bar.remember(frame(0),4608)
        assertEquals(0,bar.align(frame(0),4608))
        assertEquals(60,bar.align(frame(60),4608))
        assertEquals(60,bar.align(frame(60),4608))
        assertNull(bar.align(ByteBuffer.allocate(4608*720),4608))
    }
    @Test fun randomRewardContentDoesNotDetermineDirectionOrDistance(){
        val random=kotlin.random.Random(72)
        for(dx in listOf(-60,-30,0,30,60)){
            val bar=SpellBar(1152,720,points)
            bar.remember(frame(0),4608)
            val next=frame(dx)
            for(y in 640..714)for(x in 620+dx..677+dx){
                next.putInt((1152*y+x)*4,random.nextInt())
            }
            assertEquals(dx,bar.align(next,4608))
        }
    }
    @Test fun tabletReplay(){
        val dir=File("../../.toolchain")
        fun file(i:Int)=File(dir,"spellQA-"+i.toString().padStart(3,'0')+".jpg")
        assumeTrue(listOf(6,11,14,15,16,23).all{file(it).isFile})
        fun read(n:Int):ByteBuffer {
            val img=ImageIO.read(file(n))
            val pixels=ByteBuffer.allocate(4608*720)
            for(y in 600 until 720)for(x in 500 until 960)
                pixels.putInt((y*1152+x)*4,img.getRGB(x,y) shl 8)
            return pixels
        }
        val frames=listOf(6,11,14,15,16,23).associateWith {read(it)}
        for(start in listOf(6,11))for(end in listOf(14,15,16,23))for(delta in listOf(-8,0,8)){
            val bar=SpellBar(1152,720,points.map {it.copy(x=it.x+delta,y=it.y+delta)})
            bar.remember(frames.getValue(start),4608)
            val dx=bar.align(frames.getValue(end),4608)
            println("frame $start -> $end delta $delta dx=$dx")
            assertTrue(dx!=null && dx in 54..66)
        }
    }
}
