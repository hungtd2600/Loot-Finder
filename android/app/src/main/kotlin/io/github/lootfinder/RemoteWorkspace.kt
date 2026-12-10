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
    internal fun revision(context:Context):String = synchronized(AppData.get(context)) {
        val data=AppData.get(context);val digest=MessageDigest.getInstance("SHA-256");digest.update(data.snapshotSections().toString().toByteArray())
        File(data.directory,"resources").listFiles()?.filter {it.isFile&&it.extension=="bin"}?.sortedBy {it.name}?.forEach {file->digest.update(file.name.toByteArray());file.inputStream().use {input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;digest.update(b,0,n)}}}
        digest.digest().joinToString(""){"%02x".format(it)}
    }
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
        runCatching {android.system.Os.link(frame.path,File(root,"frame.png").path)}.onFailure {runCatching {frame.copyTo(File(root,"frame.png"))}}
        runCatching {java.io.RandomAccessFile(File(context.filesDir,"diagnostics/script/session.log"),"r").use {source->val count=minOf(source.length(),98304L).toInt();source.seek(source.length()-count);val bytes=ByteArray(count);source.readFully(bytes);File(root,"session.log").writeBytes(bytes)}}
        worker.execute {root.parentFile!!.listFiles()?.sortedByDescending {it.lastModified()}?.drop(40)?.forEach {it.deleteRecursively()}}
    }
    private fun execute(context:Context,c:RemoteTransport,job:String,kind:String,v:JSONObject):JSONObject {
        val data=AppData.get(context);val profiles=BattleProfiles(context)
        listOf("previews" to 100,"patch-backups" to 40).forEach {(name,count)->File(context.filesDir,"workspace/$name").listFiles()?.sortedByDescending {it.lastModified()}?.drop(count)?.forEach {it.delete()}}

        if(kind=="REPORT_FAILURE") {
            if(v.optString("battleId")!="current")return Diagnostics.report(context,v.getString("battleId"),v.optString("reason","Người dùng báo lỗi kết quả trong game").take(500))
            val id=v.optString("profileId",profiles.selected);val cfg=editable(context,id);val session=context.getSharedPreferences("script_session",0);val latch=java.util.concurrent.CountDownLatch(1);var image:android.graphics.Bitmap?=null
            GestureService.snapshot {b,_->image=b;latch.countDown()};latch.await(15,java.util.concurrent.TimeUnit.SECONDS)
            val incident=try{Diagnostics.checkpoint(context,image,session.getString("session_id",null)?:java.util.UUID.randomUUID().toString(),session.getInt("house",0),"MANUAL",cfg,"Người dùng yêu cầu chẩn đoán hiện tại; không suy diễn bước farm từ ảnh",if(image!=null)System.currentTimeMillis()else 0)}finally{image?.recycle()};Diagnostics.awaitWrites();return JSONObject().put("id",incident)
        }
        if(kind=="PATCH_PREVIEW") {
            val patch=v.getJSONObject("patch");val snapshot=editable(context,patch.getString("profileId"));val edited=ProfilePatch.apply(snapshot,patch)
            val prepared=JSONObject().put("profileId",snapshot.getString("profileId")).put("baseRevision",snapshot.getString("baseRevision")).put("configs",JSONObject().put("${snapshot.getInt("width")}x${snapshot.getInt("height")}:${snapshot.getString("profileId")}",edited.getJSONObject("config").toString())).put("resource",edited.getJSONObject("resource")).put("run",edited.getJSONObject("run")).put("deviceSections",edited.getJSONObject("deviceSections"))
            val record=JSONObject().put("patch",patch).put("before",snapshot).put("payload",prepared).put("at",System.currentTimeMillis())
            File(context.filesDir,"workspace/previews/$job.json").apply {parentFile!!.mkdirs();writeText(record.toString())}
            return JSONObject().put("previewId",job).put("changes",patch.getJSONArray("changes")).put("baseRevision",snapshot.getString("baseRevision")).put("sharedWarning",patch.getJSONArray("changes").toString().contains("deviceSections")||patch.getJSONArray("changes").toString().contains("resource"))
        }
        if(kind=="PATCH_APPLY") {
            val id=v.getString("previewId");require(runCatching {java.util.UUID.fromString(id)}.isSuccess)
            val record=JSONObject(File(context.filesDir,"workspace/previews/$id.json").readText());require(System.currentTimeMillis()-record.getLong("at")<86400000){"Preview hết hạn"}
            check(!File(context.filesDir,"workspace/pending.json").exists()){"Còn cấu hình chờ áp dụng"}
            ProfilePatch.apply(editable(context,record.getJSONObject("patch").getString("profileId")),record.getJSONObject("patch"))
            File(context.filesDir,"workspace/patch-backups/$id.json").apply {parentFile!!.mkdirs();writeText(record.toString())}
            return execute(context,c,job,"SAVE",record.getJSONObject("payload")).put("patch",record.getJSONObject("patch"))
        }
        if(kind=="THUMBS") {
            val id=v.getString("profileId");require(profiles.entries.any {it.first==id});val result=JSONObject();val rows=data.section("configs").all.filterKeys {it.endsWith(":$id")}
            rows.values.forEach {value->val units=JSONObject(value.toString()).getJSONArray("units");repeat(units.length().coerceAtMost(60)){i->val u=units.getJSONObject(i);val key=u.optString("sampleId",u.getString("name"));if(!result.has(key))runCatching {
                val imageId=u.optString("image");require(SampleImages.validId(imageId));val decoder=android.graphics.BitmapRegionDecoder.newInstance(File(data.directory,"images/$imageId.png").path,false)
                try {val source=u.getJSONArray("source");val x=source.getInt(0);val y=source.getInt(1);val bounds=android.graphics.Rect((x-55).coerceAtLeast(0),(y-70).coerceAtLeast(0),(x+55).coerceAtMost(decoder.width),(y+70).coerceAtMost(decoder.height));require(!bounds.isEmpty)
                    val crop=decoder.decodeRegion(bounds,android.graphics.BitmapFactory.Options());val small=android.graphics.Bitmap.createScaledBitmap(crop,64,80,true)
                    try {val bytes=java.io.ByteArrayOutputStream().use {out->small.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);out.toByteArray()};result.put(key,android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP))}finally{if(small!==crop)small.recycle();crop.recycle()}
                }finally{decoder.recycle()}
            }}}
            return JSONObject().put("thumbnails",result)
        }
        if(kind=="IMPORT_IMAGE") {
            val artifact=v.getString("artifactId");require(runCatching {java.util.UUID.fromString(artifact)}.isSuccess)
            val info=c.json("GET","/device/artifacts/$artifact");val length=info.getLong("bytes");require(length in 1..32L*1024*1024){"Ảnh vượt 32 MiB"}
            val file=File(context.cacheDir,"$job-import.part");val digest=MessageDigest.getInstance("SHA-256")
            try {file.outputStream().use {out->for(part in 0 until ((length+524287)/524288).toInt()){val b=c.downloadPart("/device/artifacts/$artifact/$part");out.write(b);digest.update(b)}}
                require(file.length()==length&&digest.digest().joinToString(""){"%02x".format(it)}==info.getString("sha")){"Checksum ảnh sai"}
                val bounds=android.graphics.BitmapFactory.Options().apply {inJustDecodeBounds=true};android.graphics.BitmapFactory.decodeFile(file.path,bounds);require(bounds.outWidth>0&&bounds.outHeight>0&&bounds.outWidth.toLong()*bounds.outHeight<=24000000){"Kích thước ảnh không hỗ trợ"}
                val image=requireNotNull(android.graphics.BitmapFactory.decodeFile(file.path));val imageId=try{SampleImages(context).save(image)}finally{image.recycle()}
                return execute(context,c,job,"IMAGE",JSONObject().put("imageId",imageId))
            }finally{file.delete()}
        }
        if(kind=="TRAIN_RESOURCES"||kind=="CHECK_RESOURCES") {
            val imageId=v.getString("imageId");require(SampleImages.validId(imageId));val image=requireNotNull(android.graphics.BitmapFactory.decodeFile(File(data.directory,"images/$imageId.png").path))
            try {val buffer=java.nio.ByteBuffer.allocateDirect(image.byteCount);image.copyPixelsToBuffer(buffer);buffer.rewind()
                if(kind=="CHECK_RESOURCES"){val p=ResourceWorkspace.parse(v.getJSONObject("resource"));require(p.width==image.width&&p.height==image.height);val native=Native.readLoot(buffer,image.width,image.height,image.rowBytes,p.nativeBounds(),p.digits)?.toList()?:List(3){-1};val values=FullLootReader().use {it.supplement(image,p,native)};return JSONObject().put("values",JSONArray(values))}
                val o=v.getJSONObject("resource");val areas=ResourceWorkspace.areas(o,image.width,image.height);val answers=v.getJSONArray("answers");require(answers.length()==3);val text=List(3){answers.getString(it).replace(Regex("[ .,]"),"").also {t->require(t.matches(Regex("[0-9]{0,9}")))}}
                var learned=byteArrayOf();for(i in 0..2)if(text[i].isNotEmpty())learned+=requireNotNull(Native.train(buffer,image.width,image.height,image.rowBytes,areas[i].toNativeBounds(),text[i].toByteArray())){"Không tách được số ở vùng ${i+1}"}
                val old=runCatching {ResourceWorkspace.parse(o)}.getOrNull();val combined=(old?.digits?:byteArrayOf())+learned
                val records=(combined.indices step Native.DIGIT_RECORD).map {combined.copyOfRange(it,it+Native.DIGIT_RECORD)}.groupBy {it[0]}.values.flatMap {it.takeLast(8)}.fold(byteArrayOf()){a,b->a+b}
                val button=requireNotNull(Native.buttonModel(buffer,image.width,image.height,image.rowBytes,areas[3].toNativeBounds()))
                return JSONObject().put("resource",ResourceWorkspace.json(ResourceProfile(image.width,image.height,areas,button,records,ResourceSample(imageId,areas,text,learned),old?.extraSamples.orEmpty(),old?.legacyDigits?:byteArrayOf())))
            }finally{image.recycle()}
        }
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
        if(kind=="READ")return JSONObject().put("revision",revision(context)).put("sections",data.snapshotSections()).put("pending",File(context.filesDir,"workspace/pending.json").exists()).put("resource",ResourceProfile.read(context)?.let(ResourceWorkspace::json)).put("images",JSONArray(File(data.directory,"images").listFiles()?.filter {it.isFile&&SampleImages.validId(it.nameWithoutExtension)}?.sortedByDescending {it.lastModified()}?.take(100)?.map {file->JSONObject().put("id",file.nameWithoutExtension).put("at",file.lastModified()).put("bytes",file.length())}?:emptyList<JSONObject>())).put("battles",Diagnostics.battles(context)).put("patchBackups",JSONArray(File(context.filesDir,"workspace/patch-backups").listFiles()?.filter {f->runCatching {val p=JSONObject(f.readText()).getJSONObject("patch").getString("profileId");profiles.entries.any {it.first==p}}.getOrDefault(false)}?.sortedByDescending {it.lastModified()}?.take(40)?.mapNotNull {runCatching {JSONObject(it.readText()).let {r->JSONObject().put("id",it.nameWithoutExtension).put("at",r.getLong("at")).put("patch",r.getJSONObject("patch"))}}.getOrNull()}?:emptyList<JSONObject>())).put("errors",JSONArray(File(context.filesDir,"workspace/errors").listFiles()?.sortedByDescending {it.lastModified()}?.mapNotNull {runCatching {JSONObject(File(it,"failure.json").readText()).let {v->JSONObject().put("id",v.getString("id")).put("at",v.getLong("at")).put("reason",v.getString("reason")).put("phase",v.optString("phase")).put("profileId",v.optJSONObject("effectiveConfig")?.optString("profileId")).put("evidence",v.optString("evidence","legacy")).put("reasonCode",v.optString("reasonCode","LEGACY")).put("bytes",it.listFiles()?.filter {f->f.isFile&&f.name!="frame.png"}?.sumOf {f->f.length()}?:0)}}.getOrNull()}?:emptyList<JSONObject>()))
        if(kind=="EXPORT"||kind=="CAPTURE"||kind=="IMAGE") {
            val finished=File(context.cacheDir,"$job."+if(kind in listOf("CAPTURE","IMAGE"))"png" else "zip")
            val file=if(finished.exists())finished else File(context.cacheDir,finished.name+".part")
            if(!finished.exists()) {
                file.delete()
                if(kind=="IMAGE"&&v.has("errorId")){val id=v.getString("errorId");require(runCatching {java.util.UUID.fromString(id)}.isSuccess);val source=File(context.filesDir,"workspace/errors/$id/frame.png");check(source.exists()){"Ảnh gốc đã hết hạn"};source.copyTo(file)} else if(kind=="IMAGE") {val imageId=v.getString("imageId");require(SampleImages.validId(imageId));File(data.directory,"images/$imageId.png").copyTo(file)} else if(kind=="CAPTURE") {
                    val latch=java.util.concurrent.CountDownLatch(1);var error:String?=null
                    GestureService.snapshot {image,e->try {if(image==null)error=e?:"Không có ảnh" else file.outputStream().use {image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}}finally{image?.recycle();latch.countDown()}}
                    check(latch.await(15,java.util.concurrent.TimeUnit.SECONDS)){"Hết giờ chụp"};check(error==null){error!!}
                } else if(v.has("errorId")) {
                    val errorId=v.getString("errorId");require(runCatching {java.util.UUID.fromString(errorId)}.isSuccess)
                    val error=File(context.filesDir,"workspace/errors/$errorId");check(error.isDirectory){"Dữ liệu lỗi đã hết hạn"}
                    Diagnostics.export(context,errorId,file)
                    require(file.length()<=32L*1024*1024){"Gói lỗi vượt 32 MiB"}
                } else {val size=requireNotNull(DeviceCalibration.landscape(context));file.outputStream().use {data.export(it,size.x,size.y,v.optString("profileId").takeIf {it.isNotBlank()})}}
            }
            if(file!=finished){check(file.renameTo(finished)){"Không hoàn tất tệp cache"};return execute(context,c,job,kind,v)}
            require(file.length() in 1..512L*1024*1024){"Tệp vượt 512 MiB"}
            val digest=MessageDigest.getInstance("SHA-256");file.inputStream().use {input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;digest.update(b,0,n)}}
            val sha=digest.digest().joinToString(""){"%02x".format(it)}
            if(kind=="CAPTURE"){val image=File(data.directory,"images/$sha.png").apply {parentFile!!.mkdirs()};synchronized(data){val current=File(data.directory,"images/$sha.png").apply {parentFile!!.mkdirs()};if(!current.exists()){val a=android.util.AtomicFile(current);val out=a.startWrite();try{file.inputStream().use {it.copyTo(out)};a.finishWrite(out)}catch(e:Exception){a.failWrite(out);throw e}}}}
            val remote=c.json("POST","/device/artifacts",JSONObject().put("id",job).put("name","Loot-Finder-${file.name}").put("bytes",file.length()).put("sha",sha))
            val present=remote.optJSONArray("parts")?.let {p->(0 until p.length()).map {p.getInt(it)}.toSet()}?:emptySet<Int>()
            if(!remote.optBoolean("ready"))file.inputStream().use {input->val b=ByteArray(512*1024);var part=0;while(true){var n=0;while(n<b.size){val read=input.read(b,n,b.size-n);if(read<0)break;n+=read};if(n==0)break;if(part !in present)c.binary("/device/artifacts/$job/$part",b.copyOf(n));part++}}
            c.json("POST","/device/artifacts/$job/ready")
            return JSONObject().put("artifactId",job).put("sha256",sha).put("retentionHours",24).put("bytes",file.length())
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
                data.update {s->require(v.getString("baseRevision")==revision(context)){"Cấu hình đã đổi"};val row=s.getJSONObject("profiles");row.put("profiles",JSONArray((profiles.entries+(next to name)).map {JSONArray(listOf(it.first,it.second))}).toString());s.optJSONObject("configs")?.let {o->o.keys().asSequence().toList().filter {it.endsWith(":$id")}.forEach {key->val cfg=JSONObject(o.getString(key));if(kind=="CREATE")cfg.put("units",JSONArray());o.put(key.removeSuffix(id)+next,cfg.toString())}};s.optJSONObject("runs")?.let {o->o.opt(id)?.let {o.put(next,it)}}}
            } else if(kind=="SAVE") {
                v.optJSONObject("run")?.let {run->val limits=run.getJSONArray("limits");require(limits.length()==3);repeat(3){i->val n=limits.getInt(i);require(n>=0&&n%(if(i==2)1000 else 100000)==0)};require(run.getInt("count") in 0..1000000)}
                v.optJSONObject("resource")?.let {resource->val p=ResourceWorkspace.parse(resource);val size=requireNotNull(DeviceCalibration.landscape(context));require(p.width==size.x&&p.height==size.y)}
                v.optJSONObject("deviceSections")?.let {globals->globals.keys().forEach {key->require(key in listOf("speed","popups","samples","readiness")||key.startsWith("calibration:")||key.startsWith("verification:")){"Phạm vi thiết bị không hợp lệ"};require(globals.get(key) is JSONObject)}}
                val configs=v.getJSONObject("configs");configs.keys().forEach {key->require(key.endsWith(":$id"));val o=JSONObject(configs.getString(key));require(o.getInt("version") in 1..2);o.getJSONArray("anchors").let {a->repeat(a.length()){ScriptAnchor.read(a.getJSONObject(it))}};o.getJSONArray("units").let {a->repeat(a.length()){ScriptUnit.read(a.getJSONObject(it))}}}
                val pending=File(context.filesDir,"workspace/pending.json").apply {parentFile!!.mkdirs()}
                android.util.AtomicFile(pending).let {a->val out=a.startWrite();try{out.write(v.toString().toByteArray());a.finishWrite(out)}catch(e:Exception){a.failWrite(out);throw e}}
                if(ScriptRunner.current==null)applyPending(context)
            } else error("Không hỗ trợ workspace action")
            return JSONObject().put("revision",revision(context)).put("pending",File(context.filesDir,"workspace/pending.json").exists())
        }
    }
    internal fun editable(context:Context,id:String):JSONObject {
        val data=AppData.get(context);require(BattleProfiles(context).entries.any {it.first==id}){"Hồ sơ không tồn tại"};val size=requireNotNull(DeviceCalibration.landscape(context));val key="${size.x}x${size.y}:$id";val cfg=JSONObject(requireNotNull(data.section("configs").getString(key,null)))
        val globals=JSONObject();data.snapshotSections().let {sections->sections.keys().forEach {k->if(k in listOf("speed","popups","readiness","samples")||k.startsWith("calibration:")||k.startsWith("verification:"))globals.put(k,sections.get(k))}}
        val run=RunSettings(context,id)
        return JSONObject().put("profileId",id).put("width",size.x).put("height",size.y).put("baseRevision",revision(context)).put("config",cfg).put("resource",ResourceWorkspace.json(requireNotNull(ResourceProfile.read(context,size)))).put("deviceSections",globals).put("run",JSONObject(data.section("runs").getString(id,null)?:JSONObject().put("limits",JSONArray(run.limits.toList())).put("count",run.battleLimit).put("speed",run.useSpeed).toString()))
    }
    fun applyPending(context:Context):String? = synchronized(AppData.get(context)) {
        val f=File(context.filesDir,"workspace/pending.json");if(!f.exists())return null
        val v=JSONObject(f.readText());if(v.getString("baseRevision")!=revision(context)){f.delete();error("Bản chờ đã xung đột; cần tải lại")}
        val resource=v.optJSONObject("resource")?.let(ResourceWorkspace::parse)
        val files=if(resource==null)emptyMap()else mapOf("profile-${resource.width}x${resource.height}.bin" to ResourceWorkspace.bytes(resource))
        try {AppData.get(context).workspaceCommit(files) {s->val cfg=s.optJSONObject("configs")?:JSONObject().also {s.put("configs",it)};v.getJSONObject("configs").let {o->o.keys().forEach {cfg.put(it,o.get(it))}};v.optJSONObject("run")?.let {s.getJSONObject("runs").put(v.getString("profileId"),it.toString())}
            v.optJSONObject("deviceSections")?.let {o->o.keys().forEach {s.put(it,o.getJSONObject(it))}}
            val current=context.getSharedPreferences("script_session",0).getString("profile",null)
            if(ScriptRunner.current!=null&&current!=null){val missing=ScriptConfig(context,requireNotNull(current)).missing();require(missing.isEmpty()){missing.joinToString()}}
        }}catch(e:Exception){f.delete();RemoteHub.event("WORKSPACE",null,"Từ chối cấu hình chờ: ${e.message}");throw e}
        f.delete();return v.getString("profileId")
    }
}
