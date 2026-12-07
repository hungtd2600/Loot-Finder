package io.github.lootfinder

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Workspace traffic never occupies the control/heartbeat executor. */
internal object RemoteWorkspace {
    private val worker=Executors.newSingleThreadExecutor()
    private val busy=AtomicBoolean(false)
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    private fun revision(context:Context)=hash(AppData.get(context).snapshotSections().toString().toByteArray())
    fun poll(context:Context,client:()->RemoteTransport) {
        if(!busy.compareAndSet(false,true))return
        worker.execute {try {client().use {c->
            val jobs=c.json("GET","/device/workspace").getJSONArray("jobs")
            repeat(jobs.length()) {i->val j=jobs.getJSONObject(i);val id=j.getString("id");require(runCatching {java.util.UUID.fromString(id)}.isSuccess)
                val receipt=File(context.filesDir,"workspace/receipts/$id.json").apply {parentFile!!.mkdirs()}
                val response=if(receipt.exists())JSONObject(receipt.readText()) else {
                    val result=runCatching {execute(context,c,id,j.getString("kind"),j.getJSONObject("payload"))}
                    result.exceptionOrNull()?.let {e->if(e is java.io.IOException || e is RemoteHttpError && (e.code>=500 || e.code==429))throw e}
                    JSONObject().put("state",if(result.isSuccess)"completed" else "rejected").put("result",result.getOrNull()?:JSONObject().put("error",result.exceptionOrNull()?.message?:"Workspace failed"))
                        .also {android.util.AtomicFile(receipt).let {a->val out=a.startWrite();try{out.write(it.toString().toByteArray());a.finishWrite(out)}catch(e:Exception){a.failWrite(out);throw e}}}
                }
                c.json("POST","/device/workspace/$id",response)
                File(context.cacheDir,"$id.zip").delete();File(context.cacheDir,"$id.png").delete()
            }
        }}catch(_:Exception){}finally{busy.set(false)}}
    }
    fun recordFailure(context:Context,frame:File,reason:String,session:String,phase:String,effective:JSONObject) {
        val id=java.util.UUID.randomUUID().toString();val root=File(context.filesDir,"workspace/errors/$id").apply {mkdirs()}
        val manifest=JSONObject().put("id",id).put("at",System.currentTimeMillis()).put("sessionId",session).put("phase",phase).put("reason",reason).put("effectiveConfig",effective)
        File(root,"failure.json").writeText(manifest.toString())
        worker.execute {runCatching {frame.copyTo(File(root,"frame.png"));File(context.filesDir,"diagnostics/script/session.log").takeIf {it.exists()}?.copyTo(File(root,"session.log"));root.parentFile!!.listFiles()?.sortedByDescending {it.lastModified()}?.drop(40)?.forEach {it.deleteRecursively()}}}
    }
    private fun execute(context:Context,c:RemoteTransport,job:String,kind:String,v:JSONObject):JSONObject {
        val data=AppData.get(context);val profiles=BattleProfiles(context)
        if(kind=="BUILD_BUTTON"||kind=="CHECK_BUTTON") {
            val imageId=v.getString("imageId");require(SampleImages.validId(imageId))
            val bitmap=requireNotNull(android.graphics.BitmapFactory.decodeFile(File(data.directory,"images/$imageId.png").path))
            try {val buffer=java.nio.ByteBuffer.allocateDirect(bitmap.byteCount);bitmap.copyPixelsToBuffer(buffer);buffer.rewind()
                val a=v.getJSONArray("bounds");val rect=android.graphics.Rect(a.getInt(0),a.getInt(1),a.getInt(2),a.getInt(3));require(rect.left>=0&&rect.top>=0&&rect.right<=bitmap.width&&rect.bottom<=bitmap.height&&rect.width()>0&&rect.height()>0)
                if(kind=="BUILD_BUTTON") {val model=requireNotNull(Native.buttonModel(buffer,bitmap.width,bitmap.height,bitmap.rowBytes,rect.toNativeBounds())){"Khung không tạo được mẫu"};return JSONObject().put("model",android.util.Base64.encodeToString(model,android.util.Base64.NO_WRAP)).put("region",SampleRegion(imageId,rect).encode())}
                val model=android.util.Base64.decode(v.getString("model"),android.util.Base64.NO_WRAP);require(model.size==Native.BUTTON_BYTES)
                val found=Native.findSample(buffer,bitmap.width,bitmap.height,bitmap.rowBytes,rect.toNativeBounds(),IntArray(4),model,v.optInt("kind",0))
                return JSONObject().put("found",found?.let {JSONArray(it.toList())}?:JSONObject.NULL)
            }finally{bitmap.recycle()}
        }
        if(kind=="WAKE") {val fence=RemoteHub.updateFence();val latch=java.util.concurrent.CountDownLatch(1);var error:String?=null
            android.os.Handler(android.os.Looper.getMainLooper()).post {WakeActivity.ensure(context,{RemoteHub.updateFence()==fence}) {e->error=e;latch.countDown()}}
            check(latch.await(15,java.util.concurrent.TimeUnit.SECONDS)){"Hết giờ bật màn hình"};check(error==null){error!!};return JSONObject().put("screen",WakeActivity.screenState(context))
        }
        if(kind=="READ")return JSONObject().put("revision",revision(context)).put("sections",data.snapshotSections()).put("pending",File(context.filesDir,"workspace/pending.json").exists()).put("errors",JSONArray(File(context.filesDir,"workspace/errors").listFiles()?.sortedByDescending {it.lastModified()}?.mapNotNull {runCatching {JSONObject(File(it,"failure.json").readText()).let {v->JSONObject().put("id",v.getString("id")).put("at",v.getLong("at")).put("reason",v.getString("reason"))}}.getOrNull()}?:emptyList<JSONObject>()))
        if(kind=="EXPORT"||kind=="CAPTURE"||kind=="IMAGE") {
            val finished=File(context.cacheDir,"$job."+if(kind in listOf("CAPTURE","IMAGE"))"png" else "zip")
            val file=if(finished.exists())finished else File(context.cacheDir,finished.name+".part")
            if(!finished.exists()) {
                file.delete()
                if(kind=="IMAGE") {val imageId=v.getString("imageId");require(SampleImages.validId(imageId));File(data.directory,"images/$imageId.png").copyTo(file)} else if(kind=="CAPTURE") {
                    val latch=java.util.concurrent.CountDownLatch(1);var error:String?=null
                    GestureService.snapshot {image,e->try {if(image==null)error=e?:"Không có ảnh" else file.outputStream().use {image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}}finally{image?.recycle();latch.countDown()}}
                    check(latch.await(15,java.util.concurrent.TimeUnit.SECONDS)){"Hết giờ chụp"};check(error==null){error!!}
                } else if(v.has("errorId")) {
                    val errorId=v.getString("errorId");require(runCatching {java.util.UUID.fromString(errorId)}.isSuccess)
                    val error=File(context.filesDir,"workspace/errors/$errorId");check(error.isDirectory){"Dữ liệu lỗi đã hết hạn"}
                    java.util.zip.ZipOutputStream(file.outputStream()).use {zip->error.listFiles()?.filter {it.isFile}?.forEach {source->zip.putNextEntry(java.util.zip.ZipEntry(source.name));source.inputStream().use {it.copyTo(zip)};zip.closeEntry()}}
                    require(file.length()<=32L*1024*1024){"Gói lỗi vượt 32 MiB"}
                } else {val size=requireNotNull(DeviceCalibration.landscape(context));file.outputStream().use {data.export(it,size.x,size.y)}}
            }
            if(file!=finished){check(file.renameTo(finished)){"Không hoàn tất tệp cache"};return execute(context,c,job,kind,v)}
            require(file.length() in 1..512L*1024*1024){"Tệp vượt 512 MiB"}
            val digest=MessageDigest.getInstance("SHA-256");file.inputStream().use {input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;digest.update(b,0,n)}}
            val sha=digest.digest().joinToString(""){"%02x".format(it)}
            if(kind=="CAPTURE"){val image=File(data.directory,"images/$sha.png").apply {parentFile!!.mkdirs()};if(!image.exists())file.copyTo(image)}
            val remote=c.json("POST","/device/artifacts",JSONObject().put("id",job).put("name","Loot-Finder-${file.name}").put("bytes",file.length()).put("sha",sha))
            val present=remote.optJSONArray("parts")?.let {p->(0 until p.length()).map {p.getInt(it)}.toSet()}?:emptySet<Int>()
            if(!remote.optBoolean("ready"))file.inputStream().use {input->val b=ByteArray(512*1024);var part=0;while(true){var n=0;while(n<b.size){val read=input.read(b,n,b.size-n);if(read<0)break;n+=read};if(n==0)break;if(part !in present)c.binary("/device/artifacts/$job/$part",b.copyOf(n));part++}}
            c.json("POST","/device/artifacts/$job/ready")
            return JSONObject().put("artifactId",job).put("sha256",sha).put("retentionHours",24)
        }
        synchronized(data) {
            require(v.getString("baseRevision")==revision(context)){"Cấu hình đã đổi; tải lại trước khi lưu"}
            val id=v.optString("profileId",profiles.selected)
            require(profiles.entries.any {it.first==id}){"Hồ sơ không tồn tại"}
            val active=context.getSharedPreferences("script_session",0)
            if(kind=="DELETE") {
                check(!(ScriptRunner.current!=null||active.getBoolean("running",false))||active.getString("profile",null)!=id){"Hồ sơ đang được phiên farm sử dụng"}
                check(!File(context.filesDir,"workspace/pending.json").exists()){"Còn cấu hình chờ áp dụng"}
                require(profiles.entries.size>1){"Cần giữ một hồ sơ"}
                data.update {s->require(v.getString("baseRevision")==revision(context)){"Cấu hình đã đổi"};val row=s.getJSONObject("profiles");row.put("profiles",JSONArray(profiles.entries.filter {it.first!=id}.map {JSONArray(listOf(it.first,it.second))}).toString());if(profiles.selected==id)row.put("selected",profiles.entries.first {it.first!=id}.first);s.optJSONObject("configs")?.let {o->o.keys().asSequence().toList().filter {it.endsWith(":$id")}.forEach {o.remove(it)}};s.optJSONObject("runs")?.remove(id)}
            } else if(kind=="RENAME") {
                val name=v.getString("name").trim();require(name.isNotBlank()&&name.length<=100&&profiles.entries.none {it.first!=id&&it.second==name})
                data.update {s->require(v.getString("baseRevision")==revision(context));s.getJSONObject("profiles").put("profiles",JSONArray(profiles.entries.map {JSONArray(listOf(it.first,if(it.first==id)name else it.second))}).toString())}
            } else if(kind=="CREATE"||kind=="CLONE") {
                val name=v.getString("name").trim();require(name.isNotEmpty()&&name.length<=100&&profiles.entries.none {it.second==name}){"Tên trống hoặc trùng"}
                val next=job
                data.update {s->require(v.getString("baseRevision")==revision(context)){"Cấu hình đã đổi"};val row=s.getJSONObject("profiles");row.put("profiles",JSONArray((profiles.entries+(next to name)).map {JSONArray(listOf(it.first,it.second))}).toString());if(kind=="CLONE"){s.optJSONObject("configs")?.let {o->o.keys().asSequence().toList().filter {it.endsWith(":$id")}.forEach {o.put(it.removeSuffix(id)+next,o.get(it))}};s.optJSONObject("runs")?.let {o->o.opt(id)?.let {o.put(next,it)}}}}
            } else if(kind=="SAVE") {
                v.optJSONObject("run")?.let {run->val limits=run.getJSONArray("limits");require(limits.length()==3);repeat(3){i->val n=limits.getInt(i);require(n>=0&&n%(if(i==2)1000 else 100000)==0)};require(run.getInt("count") in 0..1000000)}
                val configs=v.getJSONObject("configs");configs.keys().forEach {key->require(key.endsWith(":$id"));val o=JSONObject(configs.getString(key));require(o.getInt("version") in 1..2);o.getJSONArray("anchors").let {a->repeat(a.length()){ScriptAnchor.read(a.getJSONObject(it))}};o.getJSONArray("units").let {a->repeat(a.length()){ScriptUnit.read(a.getJSONObject(it))}}}
                val pending=File(context.filesDir,"workspace/pending.json").apply {parentFile!!.mkdirs()}
                android.util.AtomicFile(pending).let {a->val out=a.startWrite();try{out.write(v.toString().toByteArray());a.finishWrite(out)}catch(e:Exception){a.failWrite(out);throw e}}
                if(ScriptRunner.current==null)applyPending(context)
            } else error("Không hỗ trợ workspace action")
            return JSONObject().put("revision",revision(context)).put("pending",File(context.filesDir,"workspace/pending.json").exists())
        }
    }
    fun applyPending(context:Context):String? = synchronized(AppData.get(context)) {
        val f=File(context.filesDir,"workspace/pending.json");if(!f.exists())return null
        val v=JSONObject(f.readText());if(v.getString("baseRevision")!=revision(context)){f.delete();error("Bản chờ đã xung đột; cần tải lại")}
        try {AppData.get(context).update {s->check(v.getString("baseRevision")==revision(context));val cfg=s.optJSONObject("configs")?:JSONObject().also {s.put("configs",it)};v.getJSONObject("configs").let {o->o.keys().forEach {cfg.put(it,o.get(it))}};v.optJSONObject("run")?.let {s.getJSONObject("runs").put(v.getString("profileId"),it.toString())}
            val current=context.getSharedPreferences("script_session",0).getString("profile",null)
            if(ScriptRunner.current!=null&&current==v.getString("profileId")){val missing=ScriptConfig(context,requireNotNull(current)).missing();require(missing.isEmpty()){missing.joinToString()}}
        }}catch(e:Exception){f.delete();RemoteHub.event("WORKSPACE",null,"Từ chối cấu hình chờ: ${e.message}");throw e}
        f.delete();return v.getString("profileId")
    }
}
