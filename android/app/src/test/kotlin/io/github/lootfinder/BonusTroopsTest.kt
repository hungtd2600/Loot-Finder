package io.github.lootfinder

import java.io.File
import java.nio.ByteBuffer
import javax.imageio.ImageIO
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue

class BonusTroopsTest {
    private val points=listOf(ScriptPoint(261,675),ScriptPoint(321,675))
    @Test fun anotherRewardAfterFirstCardIsSpent(){
        fun frame(dx:Int,active:Int?):ByteBuffer {
            val b=ByteBuffer.allocate(4608*720)
            for(y in 645..705)for(x in -24..24){
                for((i,p) in points.withIndex()){
                    val value=if(i==0) 100 else 33
                    b.putInt(y*4608+(p.x+dx+x)*4,value*0x1010100)
                }
                if(active!=null)b.putInt(y*4608+(active+x)*4,if(y<658)-1 else 0x23baff00)
            }
            return b
        }
        val t=BonusTroops(1152,720,points)
        t.remember(frame(0,null),4608)
        t.reward()
        assertTrue(t.scan(frame(60,261),4608,60))
        assertEquals(261,t.current?.x)
        t.next()
        t.reward()
        assertTrue(t.scan(frame(120,261),4608,120))
        assertEquals(261,t.current?.x)
        t.next()
        assertNull(t.current)
    }
    private fun read(n:Int,prefix:String="spellQA"):ByteBuffer {
        val file=File("../../.toolchain/"+prefix+"-"+n.toString().padStart(3,'0')+".jpg")
        assumeTrue(file.exists())
        val img=ImageIO.read(file)
        val pixels=ByteBuffer.allocate(4608*720)
        for(y in 580 until 720)for(x in 0 until 1152)
            pixels.putInt((y*1152+x)*4,img.getRGB(x,y) shl 8)
        return pixels
    }
    @Test fun realProfileAndNonTroopReward(){
        val actual=listOf(ScriptPoint(266,670),ScriptPoint(325,687))
        val t=BonusTroops(1152,720,actual)
        t.remember(read(9,"bonusQA"),4608)
        t.reward()
        assertTrue(t.scan(read(20,"bonusQA"),4608,null))
        assertNull(t.current)
        t.remember(read(6),4608)
        t.reward()
        assertTrue(t.scan(read(16),4608,null))
        assertTrue(requireNotNull(t.current).x in 250..275)
    }
    @Test fun liveRewardAndExhaustedOriginal(){
        val before=read(6)
        val after=read(16)
        val t=BonusTroops(1152,720,points)
        t.remember(before,4608)
        t.reward()
        assertTrue(t.scan(before,4608,null))
        assertNull(t.current)
        t.reward()
        assertTrue(t.scan(after,4608,null))
        assertEquals(points.first(),t.current)
        assertEquals(BonusTroops.Check.DEPLOY,t.check(after,4608))
        t.dragged()
        assertTrue(t.reversed)
        t.dragged()
        assertFalse(t.reversed)
        assertEquals(BonusTroops.Check.WAIT,t.check(before,4608))
        assertEquals(BonusTroops.Check.DONE,t.check(before,4608))
    }
}
