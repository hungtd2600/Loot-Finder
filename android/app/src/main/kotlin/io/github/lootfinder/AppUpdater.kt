package io.github.lootfinder

import android.app.Activity
import android.app.PendingIntent
import android.content.*
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Signed, user-confirmed in-place update; never mixes download traffic with device credentials. */
internal object AppUpdater {
    private const val METADATA="https://loot-finder-control-hungtd2600.vercel.app/api/releases/latest"
    private val main=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor {r->Thread(r,"LootUpdater").apply {isDaemon=true}}
    private val client=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).connectTimeout(20,TimeUnit.SECONDS).readTimeout(30,TimeUnit.SECONDS).callTimeout(180,TimeUnit.SECONDS).build()
    @Volatile private var context:Context?=null
    @Volatile private var generation=0L
    @Volatile private var call:okhttp3.Call?=null
    private fun prefs(c:Context)=c.getSharedPreferences("app_update",0)
    private fun apk(c:Context)=File(c.cacheDir,"verified-update.apk")
    fun state(c:Context)=prefs(c).getString("state","IDLE")!!
    fun status(c:Context)=prefs(c).getString("message","Chọn Kiểm tra cập nhật để tìm bản mới.")!!
    fun installed(c:Context)=c.packageManager.getPackageInfo(c.packageName,0).longVersionCode
    fun version(c:Context)=c.packageManager.getPackageInfo(c.packageName,0).versionName?:""
    fun blocksRun(c:Context)=state(c) in setOf("WAIT_VILLAGE","AWAIT_PERMISSION","INSTALLING","AWAIT_CONFIRM","WAIT_SYNC")
    private fun set(c:Context,state:String,message:String) {prefs(c).edit().putString("state",state).putString("message",message).commit();RemoteHub.signal(true)}
    fun init(c:Context) {
        if(context!=null)return
        context=c.applicationContext
        when(state(c)) {
            "CHECKING","DOWNLOADING"->set(c,"FAILED","Tải/kiểm tra bị gián đoạn. Có thể thử lại; bản đang cài vẫn giữ nguyên.")
            "INSTALLING","AWAIT_CONFIRM","WAIT_SYNC"->{
                reconcile(c)
                if(state(c) !in setOf("WAIT_SYNC","DONE"))fail(c,"Cài đặt bị gián đoạn. Phiên giữ dừng; kiểm tra lại bản mới để thử lại.")
            }
            "WAIT_VILLAGE","AWAIT_PERMISSION"->fail(c,"Yêu cầu cập nhật bị gián đoạn trước khi cài; phiên giữ dừng, hãy kiểm tra lại.")
        }
    }
    private fun release(c:Context):UpdateRelease {
        val v=JSONObject(requireNotNull(prefs(c).getString("release",null)){"Chưa có thông tin bản mới"})
        return UpdateRelease(v.getLong("versionCode"),v.getString("version"),v.getString("url"),v.getLong("bytes"),v.getString("sha256"),v.getInt("minSdk"),v.getString("abi"),v.getString("packageName"))
    }
    fun latest(c:Context)=runCatching {release(c).version}.getOrDefault("Chưa kiểm tra")
    fun check(c:Context) {
        init(c);if(blocksRun(c)||state(c) in setOf("CHECKING","DOWNLOADING"))return
        val token=++generation;set(c,"CHECKING","Đang kiểm tra bản phát hành…")
        io.execute {runCatching {
            val request=client.newCall(Request.Builder().url(METADATA).build());call=request
            val v=request.execute().use {r->
                check(r.isSuccessful){"Không lấy được thông tin phiên bản (${r.code})"}
                val body=requireNotNull(r.body);require(body.contentLength()<=32768)
                val source=body.source();source.request(32769)
                require(source.buffer.size<=32768){"Thông tin phiên bản quá lớn"}
                JSONObject(source.readUtf8())
            }
            val candidate=UpdateRelease(v.getLong("versionCode"),v.getString("version"),v.getString("url"),v.getLong("bytes"),v.getString("sha256"),v.getInt("minSdk"),v.getString("abi"),v.getString("packageName"))
            if(token!=generation)return@execute
            prefs(c).edit().putString("release",v.toString()).commit()
            if(candidate.versionCode<=installed(c))set(c,"CURRENT","Đang dùng phiên bản mới nhất: ${version(c)}")
            else {candidate.validate(installed(c),Build.VERSION.SDK_INT,Build.SUPPORTED_ABIS.toList());set(c,"AVAILABLE","Có bản mới ${candidate.version}. Tải APK để cập nhật giữ dữ liệu.")}
        }.onFailure {if(token==generation)set(c,"FAILED","Không kiểm tra được: ${it.message}")} }
    }
    fun download(c:Context) {
        if(blocksRun(c)||state(c) in setOf("CHECKING","DOWNLOADING"))return
        val token=++generation;set(c,"DOWNLOADING","Đang tải APK…")
        io.execute {val part=File(c.cacheDir,"update.apk.part");runCatching {
            val r=release(c);r.validate(installed(c),Build.VERSION.SDK_INT,Build.SUPPORTED_ABIS.toList())
            require(c.cacheDir.usableSpace>r.bytes*2+5_000_000){"Không đủ bộ nhớ trống"}
            var url=r.url;var finished=false
            repeat(6) {
                if(finished)return@repeat
                require(token==generation){"Đã hủy"}
                val request=client.newCall(Request.Builder().url(url).build());call=request
                request.execute().use {response->
                    if(response.code in listOf(301,302,303,307,308)) {
                        val next=requireNotNull(response.request.url.resolve(requireNotNull(response.header("Location"))))
                        require(UpdatePolicy.validRedirect(next.host,next.isHttps)&&next.username.isEmpty()&&next.password.isEmpty()){"Chuyển hướng APK không hợp lệ"}
                        url=next.toString()
                    }else {
                        check(response.isSuccessful){"Không tải được APK (${response.code})"}
                        val body=requireNotNull(response.body);require(body.contentLength()<=r.bytes){"File APK quá lớn"}
                        var count=0L;var progress=-1
                        part.outputStream().use {out->body.byteStream().use {input->val bytes=ByteArray(65536);while(true){
                            require(token==generation){"Đã hủy"};val n=input.read(bytes);if(n<0)break;count+=n;require(count<=r.bytes){"File APK quá lớn"};out.write(bytes,0,n)
                            val percent=(count*100/r.bytes).toInt();if(percent!=progress){progress=percent;set(c,"DOWNLOADING","Đang tải APK: $percent%")}
                        }}}
                        require(count==r.bytes){"APK tải chưa đủ"};verify(c,part,r);require(token==generation){"Đã hủy"}
                        part.copyTo(apk(c),overwrite=true);part.delete();finished=true
                    }
                }
            }
            require(finished){"Quá nhiều chuyển hướng tải APK"}
            set(c,"VERIFIED","Đã kiểm tra APK ${r.version}. Có thể chờ về làng và cài cập nhật.")
        }.onFailure {part.delete();if(token==generation)set(c,"FAILED","Không tải được: ${it.message}")} }
    }
    private fun verify(c:Context,file:File,r:UpdateRelease) {
        r.validate(installed(c),Build.VERSION.SDK_INT,Build.SUPPORTED_ABIS.toList())
        require(file.length()==r.bytes){"Sai kích thước APK"}
        val digest=MessageDigest.getInstance("SHA-256");file.inputStream().use {input->val buffer=ByteArray(65536);while(true){val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n)}}
        require(digest.digest().joinToString(""){"%02x".format(it)}==r.sha256){"Checksum APK không khớp"}
        val archive=requireNotNull(c.packageManager.getPackageArchiveInfo(file.absolutePath,PackageManager.GET_SIGNING_CERTIFICATES)){"APK không hợp lệ"}
        val current=c.packageManager.getPackageInfo(c.packageName,PackageManager.GET_SIGNING_CERTIFICATES)
        require(archive.packageName==c.packageName&&archive.longVersionCode==r.versionCode){"Sai ứng dụng/phiên bản APK"}
        val old=current.signingInfo?.apkContentsSigners?.map {it.toCharsString()}?.toSet()
        val next=archive.signingInfo?.apkContentsSigners?.map {it.toCharsString()}?.toSet()
        require(!old.isNullOrEmpty()&&old==next){"Chữ ký APK không khớp bản đang cài"}
    }
    fun requestInstall(c:Context) {
        if(state(c)!="VERIFIED")return
        if(RemoteManual.active()){set(c,"VERIFIED","Hãy kết thúc Điều khiển tay trước khi cài. APK đã tải vẫn được giữ.");return}
        val wasRunning=ScriptRunner.current?.isRemotePaused==false&&RemoteHub.desired()==RemoteDesired.RUNNING
        prefs(c).edit().putBoolean("wasRunning",wasRunning).putString("fence",RemoteHub.updateFence()).putLong("target",release(c).versionCode).commit()
        if(wasRunning){set(c,"WAIT_VILLAGE","Đã lên lịch cập nhật: chờ hết trận và về làng.");ScriptRunner.current?.prepareForUpdate()}
        else {set(c,"AWAIT_PERMISSION","Chuẩn bị cài cập nhật…");ScriptRunner.current?.remotePause {};install(c)}
    }
    fun atVillage():Boolean {
        val c=context?:return false;if(state(c)!="WAIT_VILLAGE")return false
        set(c,"AWAIT_PERMISSION","Đã về làng; chuẩn bị cài cập nhật.")
        val runner=ScriptRunner.current
        if(runner==null)main.post {install(c)}else runner.remotePause {main.post {install(c)}}
        return true
    }
    fun continuePermission(c:Context) {if(state(c)=="AWAIT_PERMISSION"){if(c.packageManager.canRequestPackageInstalls())install(c)else fail(c,"Chưa được cho phép cài ứng dụng từ Loot Finder")}}
    private fun launch(c:Context,intent:Intent) {intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);if(GestureService.connected)GestureService.openSystemActivity(intent)else c.startActivity(intent)}
    private fun install(c:Context) {
        if(state(c)!="AWAIT_PERMISSION")return
        if(!c.packageManager.canRequestPackageInstalls()) {
            set(c,"AWAIT_PERMISSION","Cần cho phép Loot Finder cài ứng dụng. Bật quyền rồi quay lại màn Cập nhật.")
            runCatching {launch(c,Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:${c.packageName}")))}.onFailure {fail(c,"Không mở được quyền cài đặt: ${it.message}")};return
        }
        set(c,"INSTALLING","Đang chuẩn bị trình cài đặt Android…")
        io.execute {var created=-1;var committed=false;runCatching {
            val r=release(c);verify(c,apk(c),r)
            val installer=c.packageManager.packageInstaller
            val params=PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(c.packageName);setSize(r.bytes)
                if(Build.VERSION.SDK_INT>=31)setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
            val id=installer.createSession(params);created=id;prefs(c).edit().putInt("installerSession",id).commit()
            installer.openSession(id).use {session->
                session.openWrite("base.apk",0,r.bytes).use {out->apk(c).inputStream().use {it.copyTo(out)};session.fsync(out)}
                val result=Intent(c,UpdateStatusReceiver::class.java).setAction("io.github.lootfinder.UPDATE_RESULT")
                val flags=PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                session.commit(PendingIntent.getBroadcast(c,id,result,flags).intentSender)
                committed=true
            }
        }.onFailure {if(created>=0&&!committed)runCatching {c.packageManager.packageInstaller.abandonSession(created)};fail(c,"Không cài được bản mới: ${it.message}")} }
    }
    fun installResult(c:Context,value:Intent) {
        init(c)
        if(value.getIntExtra(PackageInstaller.EXTRA_SESSION_ID,-1)!=prefs(c).getInt("installerSession",-2))return
        when(value.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION->{
                set(c,"AWAIT_CONFIRM","Chờ bạn xác nhận Cập nhật trên Android.")
                val intent=value.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if(intent==null)fail(c,"Không nhận được màn xác nhận cài")else runCatching {launch(c,intent)}.onFailure {fail(c,"Cần mở trình cài đặt: ${it.message}")}
            }
            PackageInstaller.STATUS_SUCCESS->reconcile(c)
            else->fail(c,"Cài đặt bị hủy hoặc thất bại. Bản cũ và dữ liệu vẫn được giữ.")
        }
    }
    fun reconcile(c:Context) {
        val target=prefs(c).getLong("target",0)
        if(target>0&&installed(c)==target){
            if(RemoteHub.paired())set(c,"WAIT_SYNC","Đã cập nhật ${version(c)}; chờ đồng bộ lệnh trên web.")
            else {set(c,"DONE","Đã cập nhật. Máy chưa ghép web; bấm Bắt đầu tìm để chạy phiên tại máy.");RemoteHub.localStop()}
        }
    }
    fun synced(c:Context) {
        if(state(c)!="WAIT_SYNC"||!GestureService.connected)return
        val p=prefs(c);val resume=UpdatePolicy.shouldResume(p.getBoolean("wasRunning",false),p.getString("fence",null)==RemoteHub.updateFence(),RemoteHub.desired()==RemoteDesired.RUNNING,installed(c),p.getLong("target",0))
        set(c,"DONE",if(resume)"Đã cập nhật, kết nối web và tiếp tục phiên." else "Đã cập nhật và kết nối web; phiên giữ dừng.")
        if(resume)RemoteHub.resumeAfterUpdate(p.getString("fence","")!!)
    }
    fun onStop(c:Context) {
        prefs(c).edit().putBoolean("wasRunning",false).commit()
        if(state(c) in setOf("WAIT_VILLAGE","AWAIT_PERMISSION"))set(c,"FAILED","Đã dừng yêu cầu cập nhật trước khi cài; có thể tải/kiểm tra lại.")
    }
    private fun fail(c:Context,message:String){set(c,"FAILED",message);RemoteHub.localStop();ScriptRunner.current?.remotePause {}}
    fun cancel(c:Context) {if(state(c) in setOf("INSTALLING","AWAIT_CONFIRM","WAIT_SYNC"))return;++generation;call?.cancel();set(c,"FAILED","Đã hủy cập nhật; bản đang cài vẫn được giữ.");RemoteHub.localStop();ScriptRunner.current?.remotePause {}}
}

class UpdateStatusReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {RemoteHub.init(context);AppUpdater.installResult(context,intent)}
}
