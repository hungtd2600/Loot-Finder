package io.github.lootfinder

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Device binding and command adapter. No server credential or database secret lives here. */
internal object RemoteHub {
    private val lock=Any()
    private val main=Handler(Looper.getMainLooper())
    private var app:Context?=null
    private lateinit var db:RemoteStore
    private lateinit var secrets:RemoteSecrets
    private lateinit var connection:RemoteConnection
    @Volatile private var binding:JSONObject?=null
    private val inFlight=ConcurrentHashMap.newKeySet<String>()
    private var lastSignal=0L
    val status get()=if(::connection.isInitialized)connection.message else "Chưa ghép với web"
    val endpoint get()=binding?.optString("endpoint")?:""
    val deviceName get()=binding?.optString("name")?:Build.MODEL
    fun init(context:Context) {synchronized(lock){
        if(app!=null)return
        app=context.applicationContext;db=RemoteStore(app!!);secrets=RemoteSecrets(app!!)
        connection=RemoteConnection(db,::snapshot,::receive,{value->app?.let {RemoteManual.receive(it,value)}},{app?.let {AppUpdater.synced(it);workspacePoll(it)}})
        binding=secrets.read()?.let {runCatching {JSONObject(it)}.getOrNull()}
        AppUpdater.init(app!!)
        RemotePush.init(app!!)
        db.cleanup()
        binding?.let {connection.start(it.getString("endpoint"),it.getString("credential"))}
    }}
    fun pair(endpoint:String,name:String,code:String,done:(String?)->Unit) {
        connection.submit {
            val error=runCatching {
                require(name.isNotBlank()&&name.length<=100&&code.matches(Regex("[0-9]{8}"))) {"Nhập tên máy và mã ghép 8 chữ số"}
                RemoteTransport(endpoint).use {client->
                    val answer=client.json("POST","/device/pair",JSONObject().put("name",name.trim()).put("model",Build.MODEL).put("code",code))
                    require(answer.getInt("version")==1)
                    val value=JSONObject().put("endpoint",client.base.toString()).put("name",name.trim()).put("id",answer.getString("id")).put("credential",answer.getString("credential"))
                    synchronized(lock){db.newBinding(if(ScriptRunner.current?.isRemotePaused==false)RemoteDesired.RUNNING else RemoteDesired.PAUSED);inFlight.clear()}
                    secrets.save(value.toString());binding=value;RemotePush.init(app!!)
                    connection.start(value.getString("endpoint"),value.getString("credential"))
                }
            }.exceptionOrNull()?.message
            main.post {done(error)}
        }
    }
    fun disconnect(done:()->Unit) {
        val previous=binding;binding=null;connection.disconnect()
        connection.submit {
            previous?.let {runCatching {RemoteTransport(it.getString("endpoint"),it.getString("credential")).use {c->c.json("POST","/device/disconnect",JSONObject())}}}
            secrets.clear();main.post(done)
        }
    }
    fun sendBinary(bytes:ByteArray)=::connection.isInitialized&&connection.sendBinary(bytes)
    fun sendLive(value:JSONObject)=::connection.isInitialized&&connection.sendLive(value)
    private fun workspacePoll(context:Context) {val b=binding?:return;RemoteWorkspace.poll(context){RemoteTransport(b.getString("endpoint"),b.getString("credential"))}}
    fun pushSync(){main.post {if(::connection.isInitialized)connection.wake(reconnectLive=!RemoteManual.active())}}
    fun pushToken(token:String){if(!::connection.isInitialized)return;connection.submit {binding?.let {b->runCatching {RemoteTransport(b.getString("endpoint"),b.getString("credential")).use {it.json("POST","/device/push",JSONObject().put("token",token))}}}}}
    fun paired()=binding!=null
    fun updateFence()=synchronized(lock){if(!::db.isInitialized)"" else db.policy().let {"${it.controlRevision}:${it.localStopAt}:${db.meta("localControlEpoch")?:"0"}"}}
    fun resumeAfterUpdate(expectedFence:String) {main.post {
        if(updateFence()!=expectedFence||desired()!=RemoteDesired.RUNNING)return@post
        runCatching {resume(UUID.randomUUID().toString(),true)}.onFailure {localStop();event("UPDATE",null,"Không tiếp tục được sau cập nhật: ${it.message}")}
    }}
    fun manualRevision()=synchronized(lock){db.policy().controlRevision}
    fun pauseForManual(done:(String?)->Unit) {
        if(!GestureService.connected){done(GestureService.unavailable(app));return}
        localStop(cancelManual=false)
        val runner=ScriptRunner.current
        if(runner==null)done(null)else runner.remotePause {main.post {done(null)}}
    }
    fun noteManualBattle() {
        contextSession().edit().putBoolean("engaged",true).commit()
        ScriptRunner.current?.noteManualBattle()
    }
    fun finishManual(revision:Long,expectedFence:String) {main.post {
        if(manualRevision()!=revision||updateFence()!=expectedFence||desired()!=RemoteDesired.PAUSED)return@post
        if(!snapshot().getBoolean("ready")){event("REMOTE",null,"Đã trả điều khiển; chưa đủ cấu hình để farm");return@post}
        localStart()
        runCatching {resume(UUID.randomUUID().toString(),true)}.onFailure {localStop();event("REMOTE",null,"Không tiếp tục sau điều khiển tay: ${it.message}")}
    }}
    fun desired():RemoteDesired=synchronized(lock){if(::db.isInitialized)db.policy().desired else RemoteDesired.PAUSED}
    fun canRestore():Boolean=synchronized(lock){if(app?.let {AppUpdater.blocksRun(it)}==true)return false;!::db.isInitialized || db.meta("policy")==null || db.policy().desired!=RemoteDesired.PAUSED}
    fun localStart() {synchronized(lock){if(!::db.isInitialized)return;val p=db.policy();p.desired=RemoteDesired.RUNNING;db.savePolicy(p);db.meta("drain")?.let {complete(it,"rejected","Đã bắt đầu lại tại thiết bị")};db.put("drain",null)};signal()}
    fun localStop(cancelManual:Boolean=true) {
        if(cancelManual)RemoteManual.abort()
        app?.let {AppUpdater.onStop(it)}
        synchronized(lock){if(!::db.isInitialized)return;val p=db.policy();p.localStop(connection.serverNow());db.savePolicy(p)
            db.put("localControlEpoch",((db.meta("localControlEpoch")?.toLongOrNull()?:0)+1).toString())
            db.meta("drain")?.let {complete(it,"rejected","Đã dừng tại thiết bị")};db.put("drain",null)
        };signal()
    }
    fun appliedRevision()=if(::db.isInitialized)db.meta("appliedRevision")?.toLongOrNull()?:0 else 0
    fun signal(phaseChanged:Boolean=false) {if(::connection.isInitialized&&binding!=null){val now=android.os.SystemClock.elapsedRealtime();if(now-lastSignal>=if(phaseChanged)5000 else 15000){lastSignal=now;connection.requestSync()}}}
    fun lastSnapshot(value:JSONObject) {if(::db.isInitialized){val old=db.meta("snapshot")?.let {runCatching {JSONObject(it).optString("phase")}.getOrNull()};db.put("snapshot",value.toString());signal(old!=value.optString("phase"))}}
    fun event(phase:String,session:String?,message:String,commandId:String?=null) {
        if(binding==null||!::connection.isInitialized)return
        val value=JSONObject().put("id",UUID.randomUUID().toString()).put("at",System.currentTimeMillis()).put("phase",phase.take(80)).put("sessionId",session?:JSONObject.NULL).put("message",message.take(4000)).put("commandId",commandId?:JSONObject.NULL)
        connection.submit {runCatching {db.event(value)}}
    }
    fun diagnostic(bitmap:Bitmap,reason:String,phase:String,session:String?) {
        if(binding==null)return
        val copy=bitmap.copy(Bitmap.Config.ARGB_8888,false)?:return
        queuePhoto(copy,reason,phase,session,null)
    }
    private fun queuePhoto(bitmap:Bitmap,reason:String,phase:String,session:String?,commandId:String?) {
        val capturedAt=System.currentTimeMillis()
        connection.submit {
            val result=runCatching {
                var image=bitmap
                try {
                    var quality=80
                    var bytes:ByteArray
                    while(true) {
                        bytes=ByteArrayOutputStream().use {out->check(image.compress(Bitmap.CompressFormat.JPEG,quality,out));out.toByteArray()}
                        if(bytes.size<=512*1024)break
                        if(quality>40)quality-=15 else {
                            val smaller=Bitmap.createScaledBitmap(image,(image.width*.8).toInt().coerceAtLeast(1),(image.height*.8).toInt().coerceAtLeast(1),true)
                            if(image!==bitmap)image.recycle();image=smaller
                        }
                    }
                    db.addPhoto(JSONObject().put("id",UUID.randomUUID().toString()).put("capturedAt",capturedAt).put("sessionId",session?:JSONObject.NULL).put("phase",phase.take(80)).put("reason",reason.take(300)),bytes)
                }finally {if(image!==bitmap)image.recycle();bitmap.recycle()}
            }
            commandId?.let {complete(it,if(result.isSuccess)"completed" else "rejected",if(result.isSuccess)"Đã chụp và lưu ảnh chờ đồng bộ" else "Không lưu được ảnh")}
            connection.requestSync()
        }
    }
    fun snapshot():JSONObject {
        val context=requireNotNull(app)
        val session=context.getSharedPreferences("script_session",0)
        val running=ScriptRunner.current
        val saved=if(running!=null)runCatching {JSONObject(db.meta("snapshot")?:"{}")} .getOrDefault(JSONObject()) else JSONObject()
        val profileId=saved.optJSONObject("config")?.optString("profileId")?.takeIf {it.isNotBlank()} ?: BattleProfiles(context).selected
        val cfg=runCatching {ScriptConfig(context,profileId)}.getOrNull()
        val settings=RunSettings(context,profileId)
        val limits=settings.limits
        val missing=(cfg?.missing()?:listOf("Chưa có cấu hình thiết bị")).toMutableList()
        if(!GestureService.connected)missing.add(GestureService.unavailable(app))
        if(Build.VERSION.SDK_INT<30)missing.add("Chụp màn hình tự động cần Android 11 trở lên")
        val configReady=missing.isEmpty()
        if(AppUpdater.blocksRun(context))missing.add("Đang chờ cài hoặc đồng bộ cập nhật APK")
        val screen=WakeActivity.screenState(context)
        if(screen=="MANUAL_UNLOCK_REQUIRED")missing.add("Cần mở khóa thiết bị")
        val profiles=JSONArray(BattleProfiles(context).entries.take(100).map {(id,name)->JSONObject().put("id",id).put("name",name).put("missing",JSONArray(runCatching {ScriptConfig(context,id).missing()}.getOrDefault(listOf("Cấu hình chưa đọc được")).take(100)))})
        val config=saved.optJSONObject("config") ?: JSONObject().put("profileId",profileId).put("gold",limits[0]).put("elixir",limits[1]).put("dark",limits[2]).put("battleLimit",settings.battleLimit)
        return JSONObject().put("version",1).put("sessionId",saved.opt("sessionId")?:session.getString("session_id",null)?:JSONObject.NULL)
            .put("phase",if(running==null||desired()==RemoteDesired.PAUSED)"PAUSED" else saved.optString("phase",session.getString("phase","NAV")?:"NAV"))
            .put("desired",if(running==null)"PAUSED" else desired().name).put("completed",saved.optInt("completed",session.getInt("complete",0))).put("house",saved.optInt("house",session.getInt("house",0)))
            .put("configRevision",appliedRevision()).put("pendingRevision",db.meta("pending")?.let {runCatching {JSONObject(it).getLong("revision")}.getOrNull()}?:0)
            .put("screenState",screen).put("configReady",configReady).put("apkVersion",AppUpdater.version(context)).put("apkVersionCode",AppUpdater.installed(context)).put("updateState",AppUpdater.state(context)).put("updateMessage",AppUpdater.status(context).take(500)).put("capabilities",JSONArray(listOf("diagnostics-v2","profile-patch-v1","live-binary-v1","wake","live","update","gestures-v2","text-v1","workspace-v1","resource-editor-v1"))).put("ready",missing.isEmpty()).put("missing",JSONArray(missing.take(100))).put("profiles",profiles).put("config",config).put("message",ScriptRunner.status.take(2000))
    }
    private fun nullable(o:JSONObject,key:String)=if(o.isNull(key))null else o.optString(key).takeIf {it.isNotEmpty()}
    private fun receive(value:JSONObject) {
        val id=value.optString("id");if(runCatching {UUID.fromString(id)}.isFailure)return
        try {
            val type=value.getString("type");require(type in setOf("START","RESUME","STOP_NOW","STOP_AFTER_BATTLE","CONFIG","PHOTO"))
            val c=RemoteCommandInfo(id,value.getLong("revision"),type,nullable(value,"sessionId"),value.getLong("createdAt"),if(value.isNull("expiresAt"))null else value.getLong("expiresAt"))
            val decision=synchronized(lock){
                val policy=db.policy();val currentSession=nullable(snapshot(),"sessionId")
                val d=policy.inspect(c,currentSession,connection.serverNow())
                if(d==RemoteDecision.ACCEPT){policy.record(c);db.record(value,policy)}
                else if(d!=RemoteDecision.DUPLICATE) {db.record(value,policy);db.finish(id,"rejected","Lệnh không còn hợp lệ: $d")}
                d
            }
            if(decision==RemoteDecision.DUPLICATE) {
                if(db.commandState(id)=="executing"&&id !in inFlight&&db.meta("drain")!=id)complete(id,"rejected","Lượt trước bị gián đoạn; không thực thi lặp")
                return
            }
            if(decision!=RemoteDecision.ACCEPT){connection.requestSync();return}
            if(type in setOf("START","RESUME","STOP_NOW","STOP_AFTER_BATTLE")) {
                db.meta("drain")?.let {old->complete(old,"rejected","Đã thay bằng yêu cầu điều khiển mới")};db.put("drain",null)
            }
            inFlight.add(id)
            if(type in setOf("START","RESUME","STOP_NOW","STOP_AFTER_BATTLE"))RemoteManual.cancel()
            if(type in setOf("STOP_NOW","STOP_AFTER_BATTLE"))AppUpdater.onStop(requireNotNull(app))
            when(type) {
                "CONFIG"->{db.meta("pending")?.let {old->complete(JSONObject(old).getString("id"),"rejected","Đã thay bằng cấu hình mới")};db.put("pending",value.toString());db.finish(id,"received","Chờ áp dụng sau khi về làng");inFlight.remove(id);connection.requestSync()}
                "PHOTO"->{
                    val captured=java.util.concurrent.atomic.AtomicBoolean(false)
                    main.postDelayed({if(captured.compareAndSet(false,true))complete(id,"rejected","Hết 15 giây chờ ảnh chụp")},15000)
                    GestureService.snapshot {image,error->
                        if(!captured.compareAndSet(false,true)){image?.recycle();return@snapshot}
                        if(image==null)complete(id,"rejected",error?:"Không chụp được ảnh") else queuePhoto(image,"Ảnh theo yêu cầu",snapshot().optString("phase"),nullable(snapshot(),"sessionId"),id)
                    }
                }
                "STOP_NOW"->{val runner=ScriptRunner.current;if(runner==null){contextSession().edit().putBoolean("running",false).commit();complete(id,"completed","Đã dừng")}else runner.remotePause {val valid=db.policy().let {it.controlRevision==c.revision&&it.desired==RemoteDesired.PAUSED}&&runner.isRemotePaused;complete(id,if(valid)"completed" else "rejected",if(valid)"Đã dừng thao tác tại máy" else "Đã có yêu cầu mới hơn")}}
                "STOP_AFTER_BATTLE"->{db.put("drain",id);val runner=ScriptRunner.current;if(runner==null){finishDrain()}else runner.remoteDrain {finishDrain()}}
                else->resume(id,type=="RESUME")
            }
        }catch(e:Exception) {
            if(value.optString("type") in setOf("START","RESUME"))synchronized(lock){val p=db.policy();if(p.controlRevision==value.optLong("revision")){p.desired=RemoteDesired.PAUSED;db.savePolicy(p)}}
            if(db.commandState(id)!=null)complete(id,"rejected",e.message?:"Không xử lý được lệnh")
            event("REMOTE",null,"Từ chối lệnh quản trị: ${e.message}")
        }
    }
    private fun contextSession()=requireNotNull(app).getSharedPreferences("script_session",0)
    private fun resume(id:String,resume:Boolean,woken:Boolean=false) {
        val context=requireNotNull(app)
        check(desired()==RemoteDesired.RUNNING){"Đã có yêu cầu dừng mới hơn"}
        val state=snapshot();check(state.getBoolean("ready")) {state.getJSONArray("missing").toString()}
        val revision=db.policy().controlRevision
        val allowed={db.policy().let {it.controlRevision==revision&&it.desired==RemoteDesired.RUNNING}}
        val restarted:(String?)->Unit={error ->
            val valid=allowed()
            if(error!=null&&valid)synchronized(lock){val p=db.policy();if(p.controlRevision==revision){p.desired=RemoteDesired.PAUSED;db.savePolicy(p)}}
            complete(id,if(error==null&&valid)"completed" else "rejected",if(!valid)"Đã có yêu cầu mới hơn" else error?:"Đã buộc dừng game: ${ScriptRunner.status}")
        }
        if(!woken&&WakeActivity.screenState(context)!="AWAKE") {
            fun wake() {WakeActivity.ensure(context,allowed) {error ->
                if(!allowed()){complete(id,"rejected","Đã có yêu cầu mới hơn");return@ensure}
                if(error!=null){restarted(error);return@ensure}
                runCatching {resume(id,resume,true)}.onFailure {restarted(it.message?:"Không tiếp tục được sau khi bật màn hình")}
            }}
            val existing=ScriptRunner.current
            if(existing!=null)existing.remotePause {main.post {wake()}}else wake()
            return
        }
        val runner=ScriptRunner.current
        if(runner!=null){
            if(resume){runner.remoteRestart(allowed,restarted);return}
            check(runner.isRemotePaused){"Dừng phiên hiện tại trước khi tạo phiên mới"}
            val revision=db.policy().controlRevision
            runner.stop("Kết thúc phiên cũ để mở phiên mới",resumable=true) {main.post {
                if(db.policy().controlRevision!=revision){complete(id,"rejected","Đã có yêu cầu mới hơn");return@post}
                runCatching {resume(id,false)}.onFailure {val p=db.policy();p.desired=RemoteDesired.PAUSED;db.savePolicy(p);complete(id,"rejected",it.message?:"Không mở được phiên mới")}
            }};return
        }
        val session=contextSession()
        val profileId=if(resume)session.getString("profile",BattleProfiles(context).selected)!! else BattleProfiles(context).selected
        val cfg=ScriptConfig(context,profileId);check(cfg.missing().isEmpty()) {cfg.missing().joinToString()}
        val settings=RunSettings(context,profileId)
        val count=if(resume)session.getInt("limit",settings.battleLimit) else settings.battleLimit
        val limits=if(resume)session.getString("limits",null)?.split(',')?.map(String::toInt)?.toIntArray()?:settings.limits else settings.limits
        ScriptRunner.start(context,cfg,count,limits,resume&&session.contains("session_id"),restartGame=resume,restartAllowed=allowed,restarted=restarted)
        if(!resume)complete(id,"completed","Đã khởi động controller: ${ScriptRunner.status}")
    }
    private fun complete(id:String,state:String,message:String) {if(!::db.isInitialized)return;if(db.commandState(id)==null){event("REMOTE",null,message);connection.requestSync();return};db.finish(id,state,message);inFlight.remove(id);event("REMOTE",nullable(snapshot(),"sessionId"),"$state: $message",id);connection.requestSync()}
    data class Applied(val script:ScriptConfig?,val settings:RemoteRunConfig?,val error:String?=null)
    fun applyPending():Applied?=synchronized(lock){
        val raw=db.meta("pending") ?: return null
        val value=JSONObject(raw);val id=value.getString("id")
        try {
            val o=value.getJSONObject("config")
            val settings=RemoteRunConfig(o.getString("profileId"),o.getInt("gold"),o.getInt("elixir"),o.getInt("dark"),o.getInt("battleLimit"));require(settings.valid())
            val context=requireNotNull(app);check(BattleProfiles(context).entries.any {it.first==settings.profileId}) {"Hồ sơ đã bị xóa"}
            val cfg=ScriptConfig(context,settings.profileId);check(cfg.missing().isEmpty()) {cfg.missing().joinToString()}
            RunSettings(context,settings.profileId).remember(intArrayOf(settings.gold,settings.elixir,settings.dark),settings.battleLimit)
            BattleProfiles(context).select(settings.profileId)
            db.put("appliedRevision",value.getLong("revision").toString());db.put("pending",null);complete(id,"completed","Đã áp dụng cấu hình")
            Applied(cfg,settings)
        }catch(e:Exception){db.put("pending",null);val policy=db.policy();policy.desired=RemoteDesired.PAUSED;db.savePolicy(policy);complete(id,"rejected",e.message?:"Cấu hình không hợp lệ");Applied(null,null,e.message?:"Cấu hình không hợp lệ")}
    }
    fun finishDrain() {synchronized(lock){val id=db.meta("drain")?:return;val policy=db.policy();if(policy.desired==RemoteDesired.DRAINING){policy.desired=RemoteDesired.PAUSED;db.savePolicy(policy);complete(id,"completed","Đã dừng tại thiết bị; không tìm trận mới")}else complete(id,"rejected","Có yêu cầu điều khiển mới hơn");db.put("drain",null)};signal()}
}
