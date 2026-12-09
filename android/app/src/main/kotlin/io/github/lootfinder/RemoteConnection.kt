package io.github.lootfinder

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** All I/O stays off the game worker. A lost connection never stops local automation. */
internal class RemoteConnection(private val store:RemoteStore,private val snapshot:()->JSONObject,private val received:(JSONObject)->Unit,private val live:(JSONObject)->Unit={},private val onSynced:()->Unit={}):Closeable {
    private val io=Executors.newSingleThreadScheduledExecutor {r->Thread(r,"LootRemoteIO").apply {isDaemon=true}}
    private val main=Handler(Looper.getMainLooper())
    private val queued=AtomicBoolean(false)
    @Volatile var message="Chưa ghép với web"
        private set
    @Volatile private var enabled=false
    @Volatile private var transport:RemoteTransport?=null
    private var loop:ScheduledFuture<*>?=null
    @Volatile private var socketReady=false
    private var retryAt=0L
    private var failures=0
    @Volatile private var serverAt=0L
    @Volatile private var syncedAt=0L
    fun serverNow():Long=if(syncedAt==0L)System.currentTimeMillis() else serverAt+android.os.SystemClock.elapsedRealtime()-syncedAt
    fun start(endpoint:String,credential:String) {
        io.execute {
            transport?.close();transport=RemoteTransport(endpoint,credential);enabled=true;socketReady=false;failures=0;retryAt=0
            loop?.cancel(false);loop=io.scheduleWithFixedDelay({sync()},0,30,TimeUnit.SECONDS)
        }
    }
    fun requestSync() {
        if(!enabled||!queued.compareAndSet(false,true))return
        io.execute {queued.set(false);sync()}
    }
    /** A high-priority FCM hint must not wait behind the normal reconnect backoff. */
    fun wake(reconnectLive:Boolean) {
        if(!enabled)return
        io.execute {
            if(!enabled)return@execute
            retryAt=0
            if(reconnectLive){transport?.resetLive();socketReady=false;main.post {live(JSONObject().put("type","live.disconnected"))}}
            android.util.Log.i("LootRemote","FCM wake reconnect; renewLive=$reconnectLive")
            sync()
        }
    }
    fun sendBinary(bytes:ByteArray)=enabled&&transport?.sendBinary(bytes)==true
    fun sendLive(value:JSONObject)=enabled&&transport?.sendLive(value)==true
    fun submit(run:()->Unit) {io.execute(run)}
    private fun sync() {
        if(!enabled||System.currentTimeMillis()<retryAt)return
        val client=transport ?: return
        try {
            for(ack in store.acknowledgments()) {
                val id=ack.getString("id");val state=ack.getString("state")
                val response=try {client.json("POST","/device/commands/$id/ack",JSONObject().put("state",state).put("message",ack.getString("message")))}
                    catch(e:RemoteHttpError){if(e.code==404){store.acknowledged(id,state);continue}else throw e}
                if(response.optString("state") in setOf("expired","superseded"))store.finish(id,"rejected","Lệnh đã hết hiệu lực trên server")
                store.acknowledged(id,if(response.optString("state") in setOf("expired","superseded"))"rejected" else state)
            }
            val value=client.json("POST","/device/sync",snapshot())
            require(value.getInt("version")==1) {"Phiên bản giao thức không tương thích"}
            serverAt=value.getLong("serverTime");syncedAt=android.os.SystemClock.elapsedRealtime()
            val commands=value.getJSONArray("commands")
            repeat(commands.length()) {i->val command=commands.getJSONObject(i);main.post {if(enabled)received(command)}}
            main.post {if(enabled&&transport===client)onSynced()}
            val events=store.events()
            if(events.length()>0) {
                // The event endpoint accepts an array. Wrap-free JSON is sent below.
                val accepted=client.events(events).getJSONArray("accepted")
                store.acknowledgeEvents(List(accepted.length()) {accepted.getString(it)})
            }
            for(info in store.photos()) {
                val id=info.getString("id");val file=store.photoFile(id)
                if(!file.exists()){store.removePhoto(id);continue}
                val url=client.base.newBuilder().encodedPath("/device/photos").apply {
                    for(key in listOf("id","capturedAt","sessionId","phase","reason"))addQueryParameter(key,info.optString(key).takeUnless {it=="null"}?:"")
                }.build()
                val path=url.encodedPath+"?"+url.encodedQuery
                try {client.upload(path,file.readBytes());store.removePhoto(id)}
                catch(e:RemoteHttpError){if(e.code==400||e.code==409)store.removePhoto(id) else throw e}
            }
            if(!socketReady) {
                socketReady=true
                try {client.connect({requestSync()},{if(transport===client){socketReady=false;main.post {live(JSONObject().put("type","live.disconnected"))}}},{value->main.post {if(enabled&&transport===client)live(value)}})}
                catch(e:Exception){socketReady=false;throw e}
            }
            store.cleanup()
            failures=0;retryAt=0;message="Đã kết nối web"
        }catch(e:Exception) {
            failures++;val delay=minOf(30000L,1000L shl minOf(failures,5));retryAt=System.currentTimeMillis()+delay
            message=when(e){is RemoteHttpError->if(e.code==401)"Kết nối đã bị thu hồi; cần ghép lại" else e.message?:"Backend chưa sẵn sàng";else->"Mất kết nối quản trị; sẽ tự kết nối lại"}
            if(e is RemoteHttpError&&e.code==401){enabled=false;transport?.close();socketReady=false}
        }
    }
    fun disconnect() {enabled=false;transport?.close();io.execute {loop?.cancel(false);loop=null;transport=null;socketReady=false;message="Đã ngắt kết nối quản trị"}}
    override fun close() {enabled=false;loop?.cancel(false);transport?.close();io.shutdownNow()}
}
