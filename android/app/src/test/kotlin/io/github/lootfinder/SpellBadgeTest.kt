package io.github.lootfinder

import java.io.File
import java.nio.ByteBuffer
import javax.imageio.ImageIO
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class SpellBadgeTest {
    @Test fun onlySameMarksOnTheSameCardCanRetry() {
        fun read(dx:Int,dy:Int,second:Int):SpellBadge? {
            val frame=ByteBuffer.allocate(1440*900*4)
            for(x in 892..917) for(y in 804..815) {
                if(x<901 || x in 906 until 906+second)
                    frame.putInt(((y+dy)*1440+x+dx)*4,-1)
            }
            return SpellBadge.read(frame,5760,1440,900,889+dx)
        }
        val before=requireNotNull(read(0,-5,9))
        assertTrue(before.sameAs(requireNotNull(read(75,0,9))))
        assertFalse(before.sameAs(requireNotNull(read(75,0,5))))
        assertNull(read(0,0,0))
    }

    @Test fun compareTabletFrames() {
        fun read(id:Int,x:Int=889):SpellBadge {
            val file=File("../../.toolchain/run3-$id.jpg")
            assumeTrue(file.isFile)
            val img=ImageIO.read(file)
            val pixels=ByteBuffer.allocate(1440*900*4)
            for(y in 775..845) for(i in 800..1040)
                pixels.putInt((y*1440+i)*4,img.getRGB(i,y) shl 8)
            return requireNotNull(SpellBadge.read(pixels,5760,1440,900,x)){"Frame $id / $x"}
        }
        val marks=listOf(201125,201329,201333,201133,201137,201141).map {read(it)}
        for((i,a) in marks.withIndex())for((j,b) in marks.withIndex())assertEquals("$i/$j",i==j,a.sameAs(b))
        assertTrue(read(201125,962).sameAs(read(201333,962)))
        assertTrue(read(201141).sameAs(read(201153)))
        // Two separate battles show the selected Totem card at ×7.
        assertTrue(read(201329).sameAs(read(201555)))
        assertFalse(read(201329).sameAs(read(201333)))
    }
}
