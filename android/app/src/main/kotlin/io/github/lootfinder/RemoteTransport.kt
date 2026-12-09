package io.github.lootfinder

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.json.JSONArray
import java.io.Closeable
import java.util.concurrent.TimeUnit

internal class RemoteHttpError(val code:Int,message:String):Exception(message)

/** Blocking HTTP belongs on the network executor, never the runner or UI thread. */
internal class RemoteTransport(endpoint:String,private val credential:String=""):Closeable {
    val base:HttpUrl=endpoint.toHttpUrl().also {
        require(it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.query==null && it.fragment==null && it.encodedPath=="/") {"Nhập địa chỉ HTTPS gốc của backend Render"}
    }
    private val client=OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS).readTimeout(90,TimeUnit.SECONDS)
        .callTimeout(95,TimeUnit.SECONDS).pingInterval(30,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    @Volatile private var socket:WebSocket?=null
    fun sendBinary(bytes:ByteArray)=socket?.let {if(it.queueSize()>600000)false else it.send(okio.ByteString.of(*bytes))}?:false
    fun sendLive(value:JSONObject)=socket?.send(value.toString())==true
    fun resetLive() {val previous=socket;socket=null;previous?.cancel()}
    private fun request(method:String,path:String,json:JSONObject?=null,binary:ByteArray?=null):Request {
        require(path.startsWith("/")&&!path.startsWith("//"))
        val url=requireNotNull(base.resolve(path));require(url.host==base.host&&url.port==base.port&&url.isHttps)
        val body=when {binary!=null->binary.toRequestBody("image/jpeg".toMediaType());method in listOf("POST","PATCH")->(json?:JSONObject()).toString().toRequestBody("application/json".toMediaType());else->null}
        return Request.Builder().url(url).method(method,body).apply {if(credential.isNotBlank())header("Authorization","Bearer $credential")}.build()
    }
    fun json(method:String,path:String,body:JSONObject?=null):JSONObject = execute(request(method,path,body))
    fun upload(path:String,image:ByteArray):JSONObject=execute(request("POST",path,binary=image))
    fun binary(path:String,bytes:ByteArray):JSONObject=execute(Request.Builder().url(requireNotNull(base.resolve(path))).header("Authorization","Bearer $credential").post(bytes.toRequestBody("application/octet-stream".toMediaType())).build())
    fun downloadPart(path:String):ByteArray {client.newCall(request("GET",path)).execute().use {r->if(!r.isSuccessful)throw RemoteHttpError(r.code,"Không tải được phần ảnh");val bytes=r.body?.bytes()?:error("Tệp trống");require(bytes.size<=512*1024);return bytes}}
    fun events(values:JSONArray):JSONObject=execute(Request.Builder().url(base.newBuilder().encodedPath("/device/events").build())
        .header("Authorization","Bearer $credential").post(values.toString().toRequestBody("application/json".toMediaType())).build())
    private fun execute(request:Request):JSONObject {
        client.newCall(request).execute().use {response->
            val value=runCatching {JSONObject(response.body?.string()?:"{}")}.getOrNull()
            if(!response.isSuccessful) throw RemoteHttpError(response.code,value?.optString("error")?.takeIf {it.isNotBlank()} ?: "Backend chưa sẵn sàng (${response.code})")
            return value ?: throw RemoteHttpError(502,"Backend trả dữ liệu không hợp lệ")
        }
    }
    /** The socket is a wakeup hint. Always fetch the durable queue through /device/sync. */
    fun connect(onSync:()->Unit,onClosed:()->Unit,onLive:(JSONObject)->Unit={}) {
        resetLive()
        val ticket=json("POST","/realtime/ticket",JSONObject().put("role","device")).getString("ticket")
        val url=base.newBuilder().encodedPath("/realtime").addQueryParameter("ticket",ticket).build()
        socket=client.newWebSocket(Request.Builder().url(url).build(),object:WebSocketListener(){
            override fun onOpen(webSocket:WebSocket,response:Response) {onSync()}
            override fun onMessage(webSocket:WebSocket,text:String) {
                if(webSocket!==socket)return
                val value=runCatching {JSONObject(text)}.getOrNull()?:return
                if(value.optString("type")=="sync")onSync() else if(value.optString("type").startsWith("live."))onLive(value)
            }
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?) {if(webSocket===socket)onClosed()}
            override fun onClosed(webSocket:WebSocket,code:Int,reason:String) {if(webSocket===socket)onClosed()}
        })
    }
    override fun close() {socket?.close(1000,"disconnect");socket=null;client.dispatcher.cancelAll();client.connectionPool.evictAll();client.dispatcher.executorService.shutdown()}
}
