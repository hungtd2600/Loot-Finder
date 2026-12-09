package io.github.lootfinder

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.nio.ByteBuffer
import java.util.concurrent.Executors

internal class ManualLease(val id:String,val revision:Long,var expires:Long) {
    var stopFence=""
    var ready=false
    var busy=false
    private var sequence=0
    fun accept(id:String,next:Int,now:Long):Boolean {
        if(this.id!=id||!ready||busy||now>=expires||next!=sequence+1)return false
        sequence=next;busy=true;return true
    }
}

internal data class ManualFrame(val id:String,val at:Long,val width:Int,val height:Int,val game:Boolean,val canStartBattle:Boolean,val focus:String?=null)
internal class ManualFrames {
    private val values=ArrayDeque<ManualFrame>()
    fun clear()=values.clear()
    fun add(frame:ManualFrame) {
        values.removeAll {frame.at-it.at>5000||it.width!=frame.width||it.height!=frame.height||it.game!=frame.game}
        values.addFirst(frame);while(values.size>4)values.removeLast()
    }
    fun get(id:String,now:Long)=values.firstOrNull {it.id==id&&now-it.at in 0..5000}
}

/** Main-thread owner of manual input. Disconnect never means 'resume farming'. */
internal object RemoteManual {
    private val main=Handler(Looper.getMainLooper())
    private val images=Executors.newSingleThreadExecutor {r->Thread({android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);r.run()},"LootLiveImage").apply {isDaemon=true}}
    private var lease:ManualLease?=null
    private var captureBusy=false
    private var captureEpoch=0L
    private val frames=ManualFrames()
    private var width=0
    private var height=0
    private var pixels:ByteBuffer?=null
    private fun now()=SystemClock.elapsedRealtime()
    private fun valid(l:ManualLease)=lease===l&&now()<l.expires&&RemoteHub.manualRevision()==l.revision&&RemoteHub.desired()==RemoteDesired.PAUSED&&(l.stopFence.isEmpty()||l.stopFence==RemoteHub.updateFence())
    fun active()=lease?.let {valid(it)}==true
    fun abort() {main.post {lease?.let {l->send("live.abort"){put("leaseId",l.id)}};cancel()}}
    fun cancel() {lease=null;frames.clear()}
    private fun send(type:String,build:JSONObject.()->Unit={}) {RemoteHub.sendLive(JSONObject().put("type",type).apply(build))}
    fun receive(context:Context,value:JSONObject) {main.post {
        when(value.optString("type")) {
            "live.disconnected","live.cancel"->cancel()
            "live.capture"->capture(context,value.optString("requestId"),value.optBoolean("binary"),value.optBoolean("low"))
            "live.acquire"->{
                val id=value.optString("leaseId");if(runCatching {UUID.fromString(id)}.isFailure)return@post
                cancel();val l=ManualLease(id,RemoteHub.manualRevision(),now()+15000);lease=l
                RemoteHub.pauseForManual {error -> main.post {
                    if(!valid(l))return@post
                    l.stopFence=RemoteHub.updateFence()
                    if(error!=null){send("live.ready"){put("leaseId",id);put("ok",false);put("message",error)};cancel();return@post}
                    WakeActivity.ensure(context,{valid(l)}) {wakeError->
                        if(!valid(l))return@ensure
                        l.ready=wakeError==null
                        send("live.ready"){put("leaseId",id);put("ok",l.ready);put("message",wakeError?:"")}
                        if(wakeError!=null)cancel()
                    }
                }}
                fun check(){if(lease!==l)return;if(!valid(l)){cancel();return};main.postDelayed({check()},1000)};check()
            }
            "live.renew"->{lease?.let {l->if(valid(l)&&l.id==value.optString("leaseId"))l.expires=now()+15000}}
            "live.release"->{val l=lease?:return@post;if(!valid(l)||!l.ready||l.busy||l.id!=value.optString("leaseId"))return@post;cancel();RemoteHub.finishManual(l.revision,l.stopFence)}
            "live.input"->input(context,value)
        }
    }}
    private fun battleState(context:Context,image:Bitmap):Pair<Boolean,Boolean> {
        val config=ScriptConfig(context,context.getSharedPreferences("script_session",0).getString("profile",BattleProfiles(context).selected)!!)
        val buffer=pixels?.takeIf {it.capacity()>=image.byteCount}?:ByteBuffer.allocateDirect(image.byteCount).also {pixels=it}
        buffer.clear();image.copyPixelsToBuffer(buffer);buffer.rewind()
        fun matches(key:String):Boolean {val a=config.anchor(key)?:return false
            return Native.findSample(buffer,image.width,image.height,image.rowBytes,a.region.bounds.toNativeBounds(),IntArray(4),a.model,if(key=="NEXT")1 else 0)!=null}
        val preview=matches("NEXT")&&matches("PREVIEW")
        val active=!preview&&(matches("ACTIVE")||matches("SURRENDER"))
        return active to (active||preview)
    }
    private fun capture(context:Context,requestId:String,binary:Boolean,low:Boolean) {
        if(captureBusy||runCatching {UUID.fromString(requestId)}.isFailure)return
        if(WakeActivity.screenState(context)!="AWAKE") {send("live.error"){put("message","Màn hình đang tắt; cần bật lại trước khi lấy ảnh")};return}
        captureBusy=true
        val epoch=++captureEpoch
        android.util.Log.d("LootLive","Capture $requestId binary=$binary low=$low")
        main.postDelayed({if(captureBusy&&captureEpoch==epoch){captureEpoch++;captureBusy=false;android.util.Log.w("LootLive","Capture timeout $requestId");send("live.error"){put("message","Quá hạn xử lý ảnh; đang thử lại")}}},8000)
        GestureService.snapshot {bitmap,error ->
            if(captureEpoch!=epoch){bitmap?.recycle();return@snapshot}
            if(bitmap==null){captureBusy=false;send("live.error"){put("message",error?:"Không chụp được màn hình")};return@snapshot}
            val id=UUID.randomUUID().toString();val at=now();val game=GestureService.inGame;val w=bitmap.width;val h=bitmap.height
            val focus=if(active())GestureService.focusToken else null
            val inspect=game && active()
            val captureLease=lease
            val power=context.getSystemService(android.os.PowerManager::class.java)
            val limited=power.isPowerSaveMode||(android.os.Build.VERSION.SDK_INT>=29&&power.currentThermalStatus>=android.os.PowerManager.THERMAL_STATUS_MODERATE)
            val reduced=low||limited;val edge=if(reduced)800 else 960
            val scale=minOf(1f,edge.toFloat()/maxOf(w,h));val iw=(w*scale).toInt();val ih=(h*scale).toInt()
            images.execute {
                val battle=if(inspect)runCatching {battleState(context,bitmap)}.getOrDefault(true to true)else false to false
                val result=runCatching {
                    val small=if(scale<1)Bitmap.createScaledBitmap(bitmap,iw,ih,true)else bitmap
                    try {ByteArrayOutputStream().use {out->small.compress(Bitmap.CompressFormat.JPEG,if(reduced)50 else 60,out);out.toByteArray()}}finally{if(small!==bitmap)small.recycle()}
                }
                bitmap.recycle()
                main.post {
                    if(captureEpoch!=epoch)return@post
                    captureBusy=false
                    result.onSuccess {bytes->
                        if(bytes.size>512*1024)return@onSuccess
                        frames.add(ManualFrame(id,at,w,h,game,battle.second,focus));width=w;height=h
                        if(battle.first&&captureLease!=null&&lease===captureLease&&captureLease.ready&&valid(captureLease))RemoteHub.noteManualBattle()
                        if(binary){
                            val header=JSONObject().put("type","live.frame").put("requestId",requestId).put("frameId",id).put("width",w).put("height",h).put("imageWidth",iw).put("imageHeight",ih).put("game",game).put("limited",limited).toString().toByteArray(Charsets.UTF_8)
                            val packet=ByteBuffer.allocate(8+header.size+bytes.size).putInt(0x4c465231).putInt(header.size).put(header).put(bytes).array();val sent=RemoteHub.sendBinary(packet);android.util.Log.d("LootLive","Frame $requestId bytes=${bytes.size} sent=$sent")
                        }else send("live.frame"){put("requestId",requestId);put("frameId",id);put("width",w);put("height",h);put("game",game);put("jpeg",Base64.encodeToString(bytes,Base64.NO_WRAP))}
                    }.onFailure {send("live.error"){put("message","Không xử lý được ảnh")}}
                }
            }
        }
    }
    private fun input(context:Context,v:JSONObject) {
        val l=lease?:return
        val id=v.optString("id");if(runCatching {UUID.fromString(id)}.isFailure)return
        fun ack(ok:Boolean,message:String="") {send("live.ack"){put("leaseId",l.id);put("id",id);put("ok",ok);put("message",message)}}
        val kind=v.optString("kind")
        if(!valid(l)||!l.accept(v.optString("leaseId"),v.optInt("sequence"),now())){ack(false,"Quyền thao tác hết hạn hoặc sai thứ tự");return}
        val frame=frames.get(v.optString("frameId"),now())
        val frameValid=frame!=null&&v.optInt("width")==frame.width&&v.optInt("height")==frame.height&&frame.width==width&&frame.height==height
        if(!frameValid||!GestureService.displayMatches(width,height)||WakeActivity.screenState(context)!="AWAKE") {l.busy=false;ack(false,"Ảnh cũ, màn hình đổi hoặc đang ngoài game");return}
        fun coordinate(name:String,size:Int):Float?=v.optDouble(name).takeIf {it.isFinite()&&it in 0.0..1.0}?.let {(it*(size-1)).toFloat()}
        val acceptedFrame=requireNotNull(frame);val deadline=now()+v.optInt("duration",500).coerceIn(100,10000)+3000L
        val allowed={valid(l)&&l.busy&&now()<deadline&&width==acceptedFrame.width&&height==acceptedFrame.height&&WakeActivity.screenState(context)=="AWAKE"}
        val done:(Boolean)->Unit={ok->main.post {if(lease===l){l.busy=false;ack(ok,if(ok)"Android đã thực hiện thao tác" else "Thao tác bị ngắt")}}}
        when(kind) {
            "close"->{
                // Fresh frame authorizes this fixed package action; the settings flow lasts up to 8s.
                val closeDeadline=now()+9000
                RemoteHub.noteManualBattle()
                GestureService.closeGame({valid(l)&&l.busy&&now()<closeDeadline&&WakeActivity.screenState(context)=="AWAKE"},done)
            }
            "tap","swipe","double","hold","drag","pinch","spread"->{
                val x=coordinate("x",width);val y=coordinate("y",height)
                if(x==null||y==null){l.busy=false;ack(false,"Điểm không hợp lệ");return}
                // A touch in preview may start the attack before another frame arrives.
                if(acceptedFrame.canStartBattle)RemoteHub.noteManualBattle()
                if(kind=="tap")GestureService.tap(x,y,allowed,done)
                else if(kind=="double"||kind=="hold")GestureService.manualGesture(kind,x,y,x,y,v.optInt("duration",650).coerceIn(100,10000),allowed,done)
                else {val tx=coordinate("toX",width);val ty=coordinate("toY",height);val duration=v.optInt("duration")
                    if(tx==null||ty==null||duration !in 100..10000||(kind in listOf("pinch","spread")&&((2*x-tx<0 || 2*x-tx>=width) || (2*y-ty<0 || 2*y-ty>=height)))){l.busy=false;ack(false,"Vuốt không hợp lệ");return}
                    if(kind=="swipe")GestureService.swipe(x,y,tx,ty,duration.coerceAtMost(5000),allowed,done)
                    else GestureService.manualGesture(kind,x,y,tx,ty,duration,allowed,done)}
            }
            "text","insert","enter"->GestureService.text(v.optString("text").take(4000),kind=="insert",kind=="enter",acceptedFrame.focus,allowed,done)
            "recents"->GestureService.systemAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS,allowed,done)
            "notifications"->GestureService.systemAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,allowed,done)
            "settings"->GestureService.systemAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS,allowed,done)
            "lock"->GestureService.systemAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN,allowed,done)
            "power"->GestureService.systemAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG,allowed,done)
            "volumeUp"->GestureService.volume(android.media.AudioManager.ADJUST_RAISE,allowed,done)
            "volumeDown"->GestureService.volume(android.media.AudioManager.ADJUST_LOWER,allowed,done)
            "home"->GestureService.manualHome(allowed,done)
            "back"->GestureService.manualBack(allowed,done)
            "open"->{val intent=context.packageManager.getLaunchIntentForPackage(GestureService.GAME)
                val ok=allowed()&&intent!=null&&runCatching {context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}.isSuccess;done(ok)}
            else->{l.busy=false;ack(false,"Không hỗ trợ thao tác")}
        }
    }
}
