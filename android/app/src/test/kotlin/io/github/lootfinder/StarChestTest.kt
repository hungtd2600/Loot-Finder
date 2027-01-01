package io.github.lootfinder

import java.io.File
import java.nio.ByteBuffer
import javax.imageio.ImageIO
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class StarChestTest {
    @Test fun onlyContiguousLitSwordsOnTheRightAreActionable(){
        // Synthetic pixels exercise the detector even without private game captures.
        val stride=800*4+16
        val frame=ByteBuffer.allocate(stride*500)
        fun fill(x:IntRange,y:IntRange,rgb:Int){
            for(j in y)for(i in x)frame.putInt(j*stride+i*4,rgb shl 8)
        }
        fun detect()=StarChest.detect(frame,800,500,stride)
        fill(0..799,0..499,0xb97840)
        fill(260..555,190..335,0x6e6c84)
        val swords=listOf(365,414,462)
        fun blade(index:Int,on:Boolean){
            val cx=swords[index]
            fill(cx-8..cx+8,402..418,if(on)0xdef9ff else 0x322313)
        }
        for(i in swords.indices)blade(i,true)
        assertEquals(3,detect()?.remaining)
        blade(1,false)
        assertNull(detect())
        blade(0,false)
        assertEquals(1,detect()?.remaining)
        blade(2,false)
        assertNull(detect())
        fill(360..472,400..435,0x97da59)
        assertNull(detect())
        fill(384..445,411..418,0xffffff)
        assertEquals(0,detect()?.remaining)
    }

    @Test fun swordCardReplay(){
        val dir=File("../../.toolchain/jan2")
        val files=listOf("reward.png","two.png","one.png","end.png","probe-1-result12.jpg",
            "initial.png","probe-1-before.jpg","probe-1-end.jpg")
        assumeTrue(files.all {File(dir,it).isFile})
        for((index,name) in files.withIndex()){
            val img=ImageIO.read(File(dir,name))
            val w=img.width;val h=img.height
            val b=ByteBuffer.allocate(w*h*4)
            for(c in img.getRGB(0,0,w,h,null,0,w))b.putInt(c shl 8)
            val found=StarChest.detect(b,w,h,w*4)
            if(index>=5)assertNull(name,found) else {
                val stage=requireNotNull(found){name}
                assertTrue(name,stage.swordCard)
                assertEquals(name,(3-index).coerceAtLeast(0),stage.remaining)
                assertTrue(name,stage.target.y in if(index<3) 650..750 else 1146..1240)
            }
        }
    }

    @Test fun distinctSwordStagesRequireStableFrames(){
        val c=ChestController()
        val card=screen(3).copy(swordCard=true)
        assertEquals(ChestController.Action.WAIT,c.observe(screen(3),0))
        for(i in 0..3){
            val frame=card.copy(remaining=3-i)
            val t=500L+i*2000L
            assertEquals(ChestController.Action.WAIT,c.observe(frame,t))
            assertEquals(ChestController.Action.TAP,c.observe(frame,t+500))
            assertEquals(ChestController.Action.WAIT,c.observe(frame,t+1000))
        }
    }
    @Test fun treasureResultReplay(){
        val dir=File("../../.toolchain")
        val files=listOf("long50-1798359399681.jpg","long50-1798359332560.jpg","chest-after.png","chest-reward.png")
        assumeTrue(files.all{File(dir,it).isFile})
        for((i,name) in files.withIndex()){
            val img=ImageIO.read(File(dir,name))
            val w=img.width;val h=img.height
            val b=ByteBuffer.allocate(w*h*4)
            for(c in img.getRGB(0,0,w,h,null,0,w))b.putInt(c shl 8)
            val pt=StarChest.resultClaim(b,w,h,w*4)
            if(i<2)assertTrue(name,pt!=null && pt.y in 595..645) else assertNull(name,pt)
        }
    }
    @Test fun treasureHuntReplay(){
        val dir=File("../../.toolchain")
        val ids=listOf("9023805","9031328","9035332","9042709","9049075")
        val files=ids.map { File(dir,"lf50-179835$it.png") }
        assumeTrue(files.all{it.isFile})
        for((i,f) in files.withIndex()){
            val img=ImageIO.read(f)
            val w=img.width;val h=img.height
            val b=ByteBuffer.allocate(w*h*4)
            for(c in img.getRGB(0,0,w,h,null,0,w))b.putInt(c shl 8)
            val found=StarChest.detect(b,w,h,w*4)
            assertEquals(f.name,4-i,found?.remaining)
            assertTrue(found!!.treasure)
        }
    }
    private fun screen(n:Int)=StarChest.Screen(n,ScriptPoint(1152,720))
    @Test fun claimIsSeparateFromTheFourChestTaps() {
        val c=ChestController()
        val claim=screen(4).copy(claim=true)
        val stages=listOf(claim,screen(4),screen(3),screen(2),screen(1),screen(0))
        stages.forEachIndexed { i,stage ->
            assertEquals(ChestController.Action.WAIT,c.observe(stage,i*1500L))
            assertEquals(ChestController.Action.TAP,c.observe(stage,i*1500L+600))
        }
    }

    @Test fun replayStarPayoutBeforeChest(){
        val dir=File("../../.toolchain")
        val originals=listOf("chest-star-claim.png","run3-201443.jpg","run3-201435.jpg","run3-201432.jpg")
        assumeTrue(originals.all{File(dir,it).isFile})
        for((i,file) in originals.withIndex()){
            val img=ImageIO.read(File(dir,file))
            val w=img.width;val h=img.height
            val b=ByteBuffer.allocate(w*h*4)
            for(c in img.getRGB(0,0,w,h,null,0,w))b.putInt(c shl 8)
            val screen=StarChest.detect(b,w,h,w*4)
            if(i>=2)assertNull(file,screen) else {
                assertTrue(file,screen?.claim==true)
                assertTrue(screen!!.target.y in h*76/100..h*81/100)
            }
        }
    }

    @Test fun resumePartialChestAndThenAnother(){
        val c=ChestController()
        var time=10000L
        for(n in listOf(2,1,0,4,3,2,1,0)){
            assertEquals(ChestController.Action.WAIT,c.observe(screen(n),time))
            assertEquals(ChestController.Action.TAP,c.observe(screen(n),time+650))
            assertEquals(ChestController.Action.WAIT,c.observe(screen(n),time+1300))
            time+=1950
        }
        assertEquals(ChestController.Action.WAIT,c.observe(null,time+1000))
        assertEquals(ChestController.Action.CLEAR,c.observe(null,time+2000))
    }

    @Test fun staleFramesNeverCauseATapBurst(){
        val c=ChestController()
        val actions=(0..42).map {c.observe(screen(3),it*500L)}
        assertEquals(2,actions.count {it==ChestController.Action.TAP})
        assertEquals(ChestController.Action.TIMEOUT,actions.last())
        assertEquals(ChestController.Action.CLEAR,ChestController().observe(null,0))
    }

    @Test fun replayTabletChest(){
        val dir=File("../../.toolchain")
        assumeTrue(File(dir,"chest-initial.png").exists())
        val cases=mapOf("initial" to 4,"1" to 3,"2" to 2,"3" to 1,"4" to null,"reward" to 0,"after" to null)
        for((name,expected) in cases) {
            val img=ImageIO.read(File(dir,"chest-$name.png"))
            val w=img.width;val h=img.height
            val b=ByteBuffer.allocate(w*h*4)
            for(c in img.getRGB(0,0,w,h,null,0,w))b.putInt(c shl 8)
            val found=StarChest.detect(b,w,h,w*4)
            println("$name => $found")
            assertEquals(name,expected,found?.remaining)
            if(expected==0)assertTrue(found!!.target.x in 1000..1250 && found.target.y in 1140..1220)
        }
        dir.listFiles()?.filter {it.name.startsWith("reward") && it.extension=="rgba" && it.length()==2304L*1440*4}?.forEach {
            assertNull(it.name,StarChest.detect(ByteBuffer.wrap(it.readBytes()),2304,1440,9216))
        }
    }
}
