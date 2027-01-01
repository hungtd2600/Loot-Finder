package io.github.lootfinder

import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** The four tokens below the chest turn dark from left to right. The
 * background and tokens remain independent of the item or chest rarity. */
internal object StarChest {
    // On treasure days the results screen replaces Return with a wider
    // green claim button. Verify both the loot stack and the two-line label.
    fun resultClaim(pixels:ByteBuffer,w:Int,h:Int,stride:Int):ScriptPoint? {
        if(w<h || h<400)return null
        val scale=minOf(w/660f,h/412.5f)
        fun x(a:Int)=(w/2f+(a-330)*scale).roundToInt()
        fun y(a:Int)=(h/2f+(a-206)*scale).roundToInt()
        fun color(a:Int,b:Int,test:(Int,Int,Int)->Boolean):Boolean{
            val i=y(b)*stride+x(a)*4
            return test(pixels.get(i).toInt() and 255,pixels.get(i+1).toInt() and 255,pixels.get(i+2).toInt() and 255)
        }
        fun green(a:Int,b:Int)=color(a,b){r,g,blue->g>165 && g-r>20 && g-blue>70}
        for(cy in 330..376 step 2){
            if(!green(387,cy) || !green(385,cy-12) || !green(385,cy+12) ||
                !green(293,cy+13) || green(405,cy) || green(255,cy))continue
            fun letters(dy:Int)=(298..360 step 2).sumOf { a->
                (dy-3..dy+3 step 2).count {b->color(a,cy+b){r,g,v->r>219&&g>219&&v>203}}
            }
            if(letters(-6)<9 || letters(5)<7)continue
            for(cx in 344..382 step 2)for(top in 164..212 step 2){
                if(color(cx,top){r,g,b->r>200&&g>130&&b<100} &&
                    color(cx,top+27){r,g,b->r>120&&b>140&&g<130} &&
                    color(cx,top+54){r,g,b->r<105&&g<95&&b<125})
                    return ScriptPoint(x(330),y(cy))
            }
        }
        return null
    }
    data class Screen(val remaining:Int, val target:ScriptPoint, val claim:Boolean=false,
                      val treasure:Boolean=false, val swordCard:Boolean=false)
    // Event cards sit on vertical wooden planks. The card and prize can change
    // colour, so count the bright blades below the plinth, not the illustration.
    private fun swordCard(pixels:ByteBuffer,w:Int,h:Int,stride:Int):Screen? {
        val scale=minOf(w/800f,h/500f)
        fun x(a:Int)=(w/2f+(a-400)*scale).roundToInt()
        fun y(b:Int)=(h/2f+(b-250)*scale).roundToInt()
        fun color(a:Int,b:Int,test:(Int,Int,Int)->Boolean):Boolean {
            val i=y(b)*stride+x(a)*4
            return test(pixels.get(i).toInt() and 255,pixels.get(i+1).toInt() and 255,pixels.get(i+2).toInt() and 255)
        }
        fun wood(a:Int,b:Int)=color(a,b){r,g,v->r>54 && r-g in 4..108 && g-v in 10..120}
        if(!wood(210,220) || !wood(205,350) || !wood(680,295) || !wood(650,398))return null
        fun green(a:Int,b:Int)=color(a,b){r,g,v->g>160 && g-r>21 && g-v>60}
        // The green Continue button is below the prize, never the small
        // green "New" badge attached to the bottom of a prize card.
        for(cy in 400..450 step 2){
            if(!green(369,cy) || !green(462,cy) || !green(369,cy-11) || !green(462,cy+11) ||
                green(340,cy) || green(493,cy))continue
            val letters=(385..446 step 2).sumOf {a->(cy-7..cy+7 step 2).count {b->
                color(a,b){r,g,v->r>222 && g>222 && v>216}
            }}
            if(letters>=25 && color(735,410){r,g,v->r>80 && g>54 && v<70 && r>g})
                return Screen(0,ScriptPoint(x(415),y(cy)),swordCard=true)
        }
        fun rim(a:Int,b:Int)=color(a,b){r,g,v->v>=g && v>75 && v-r in -8..95}
        if(!rim(281,255) || !rim(540,280))return null
        var remaining=0
        for(cx in intArrayOf(365,414,462)){
            var silver=0
            var dark=0
            for(offset in -5..5)for(dx in -2..2){
                val a=cx+dx-offset*3/4
                val b=410+offset
                if(color(a,b){r,g,v->r>140 && g>160 && v>175 && v>=r})silver++
                if(color(a,b){r,g,v->r<85 && g<75 && v<65})dark++
            }
            if(silver>=28)remaining++ else if(dark<30 || remaining>0)return null
        }
        return if(remaining>0)Screen(remaining,ScriptPoint(x(412),y(245)),swordCard=true) else null
    }
    private val hammers=intArrayOf(446,491,538,584)
    private val stars=intArrayOf(301,411,521,630,740)
    private val tokens=intArrayOf(446,491,538,583)
    private val scales=floatArrayOf(1f,0.98f,1.02f,0.96f,1.04f,0.94f,1.06f)
    fun detect(pixels:ByteBuffer,w:Int,h:Int,stride:Int):Screen? {
        if(w<h || h<300)return null
        swordCard(pixels,w,h,stride)?.let {return it}
        val base=minOf(w/1040f,h/650f)
        for(factor in scales) {
            val scale=base*factor
            fun x(a:Int)=(w/2f+(a-520)*scale).roundToInt()
            fun y(b:Int)=(h/2f+(b-325)*scale).roundToInt()
            fun rgb(a:Int,b:Int):Int {
                val at=y(b)*stride+x(a)*4
                return ((pixels.get(at).toInt() and 255) shl 16) or
                    ((pixels.get(at+1).toInt() and 255) shl 8) or (pixels.get(at+2).toInt() and 255)
            }
            fun wood(a:Int,b:Int):Boolean {
                val c=rgb(a,b)
                val r=c shr 16; val g=(c shr 8) and 255; val blue=c and 255
                return r>110 && r-g in 25..115 && g-blue in 23..123
            }
            fun green(a:Int,b:Int):Boolean {
                val c=rgb(a,b)
                val r=c shr 16;val g=(c shr 8) and 255;val blue=c and 255
                return g>167 && g-r>24 && g-blue>60
            }
            // Before the chest there can be a separate five-star payout
            // modal. Require five distinct stars, the gold panel and button.
            fun white(a:Int,b:Int):Boolean {
                val c=rgb(a,b)
                return c shr 16>225 && (c and 255)>215 && (c shr 8 and 255)>225
            }
            // Treasure hunt: lit window, dark plinth and four silver hammers.
            if(white(514,112)){
                if(green(475,538) && green(587,555) && green(580,535) &&
                    wood(369,545) && wood(676,545) &&
                    (480..575 step 2).count {white(it,546)}>5)
                    return Screen(0,ScriptPoint(x(528),y(548)),treasure=true)
                if(rgb(369,545) shr 16<90 && rgb(676,545) shr 16<90){
                    var count=0
                    var validHammers=true
                    for(cx in hammers){
                        var silver=0
                        var dark=0
                        for(i in -5..5 step 2)for(j in -4..4 step 2){
                            val c=rgb(cx+i,515+j)
                            if((c and 255)>145 && (c shr 8 and 255)>145 && c shr 16>135)silver++
                            if(c shr 16<62 && (c and 255)<55)dark++
                        }
                        if(silver>=18)count++ else if(dark<18 || count>0)validHammers=false
                    }
                    if(validHammers && count>0)return Screen(count,ScriptPoint(w/2,h/2),treasure=true)
                }
            }
            if(green(450,491) && green(585,491) && green(475,535) && green(586,535)
                && wood(399,515) && wood(650,510)
                && stars.all { white(it,210) && white(it-12,205) && white(it+12,205) && !white(it+54,210) }
                && (510..570 step 2).count {white(it,510)}>=5) {
                return Screen(4,ScriptPoint(x(540),y(512)),claim=true)
            }
            if(!wood(375,385) || !wood(676,389))continue
            // The result is a separate scene. Match the platter, green
            // button edges and white lettering, never the reward item.
            if(wood(318,366) && wood(705,358)) {
                for(cy in 496..583 step 3) {
                    if(!green(450,cy+16) || !green(565,cy+16) ||
                        !green(440,cy-16) || !green(576,cy-16))continue
                    if(green(407,cy) || green(614,cy))continue
                    var lettering=0
                    for(i in 462..556 step 3)for(j in -8..8 step 2){
                        if(white(i,cy+j))lettering++
                    }
                    if(lettering>=32)return Screen(0,ScriptPoint(x(510),y(cy)))
                }
            }
            // Purple bowl at the right and pancake topping at the left.
            val bowl=rgb(946,288)
            val jam=rgb(150,387)
            if((bowl and 255)<95 || (bowl and 255)-(bowl shr 8 and 255)<30 ||
                (jam shr 16)-(jam shr 8 and 255)<35 || (jam and 255)<40)continue
            var available=0
            var valid=true
            for(cx in tokens){
                var gold=0
                var dark=0
                for(i in -4..4 step 2)for(j in -4..4 step 2){
                    val c=rgb(cx+i,524+j)
                    val r=c shr 16;val g=(c shr 8) and 255
                    if(r>120 && g>78 && g-(c and 255)>40)gold++
                    if(r<68 && g<55)dark++
                }
                if(gold>=17)available++
                else if(dark<17 || available>0){valid=false;break}
            }
            if(valid && available>0)return Screen(available,ScriptPoint(w/2,h/2))
        }
        return null
    }
}

internal class ChestController {
    enum class Action { CLEAR, WAIT, TAP, TIMEOUT }
    private var previous=-1
    private var previousCard=false
    private var lastTap=-1
    private var sentAt=0L
    private var attempts=0
    private var start=-1L
    private var absent=0
    val active get()=start>=0
    fun observe(screen:StarChest.Screen?,now:Long):Action {
        if(screen==null){
            previous=-1
            if(!active)return Action.CLEAR
            if(now-sentAt<2200 || ++absent<2)return Action.WAIT
            start=-1;lastTap=-1;attempts=0
            return Action.CLEAR
        }
        val stage=if(screen.claim)5 else screen.remaining
        absent=0
        if(!active){start=now;sentAt=now}
        if(now-start>=20000)return Action.TIMEOUT
        val stable=previous==stage && previousCard==screen.swordCard
        previous=stage
        previousCard=screen.swordCard
        if(!stable)return Action.WAIT
        if(lastTap==stage){
            if(attempts>=2 || now-sentAt<2500)return Action.WAIT
        }else{
            if(lastTap>0 && stage>lastTap)return Action.WAIT
            attempts=0
            start=now
        }
        lastTap=stage;sentAt=now;attempts++
        return Action.TAP
    }
}
