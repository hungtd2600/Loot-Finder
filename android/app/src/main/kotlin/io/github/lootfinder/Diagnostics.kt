package io.github.lootfinder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Evidence is captured from existing automation frames; it never dispatches game input. */
internal object Diagnostics {
    private val worker=Executors.newSingleThreadExecutor {r->Thread({android.os.Process.setThreadPriority(10);r.run()},"LootDiagnostics")}
    private val slots=Semaphore(2)
    private val tails=java.util.concurrent.ConcurrentHashMap<String,Triple<String,Int,Long>>()
    private val events=ArrayDeque<JSONObject>()
    @Synchronized fun event(session:String,house:Int,phase:String,message:String,detail:JSONObject=JSONObject()) {
        events.addLast(JSONObject().put("at",System.currentTimeMillis()).put("sessionId",session).put("house",house).put("phase",phase).put("message",message).put("detail",detail).put("result",if(message.startsWith("Android hoàn tất"))"DISPATCH_COMPLETED" else if(message.contains("bị ngắt"))"INTERRUPTED" else "OBSERVATION").put("evidence","observation-or-dispatch-only"))
        while(events.size>2000)events.removeFirst()
        tails.entries.forEach {(path,t)->if(System.currentTimeMillis()>t.third)tails.remove(path) else if(t.first==session&&t.second==house)worker.execute {val f=File(path,"session.log");if(f.parentFile?.exists()==true)android.util.AtomicFile(f).let {a->val out=a.startWrite();try{out.write(trace(session,house).toByteArray());a.finishWrite(out)}catch(e:Exception){a.failWrite(out)}}}}

    }
    @Synchronized private fun trace(session:String,house:Int)=events.filter {it.optString("sessionId")==session&&it.optInt("house")==house&&it.optLong("at")>=System.currentTimeMillis()-120000}.takeLast(200).joinToString("\n"){it.toString()}
    fun checkpoint(context:Context,bitmap:Bitmap?,session:String,house:Int,phase:String,config:JSONObject,reason:String?=null,frameAt:Long=0):String {
        val at=System.currentTimeMillis();val id=UUID.randomUUID().toString()
        val root=File(context.filesDir,if(reason==null)"workspace/battles/$session-$house" else "workspace/errors/$id")
        val manifest=JSONObject().put("format","loot-diagnostic-v2").put("version",2).put("id",id).put("at",at).put("sessionId",session).put("house",house).put("phase",phase).put("reason",reason?:"Checkpoint $phase").put("effectiveConfig",config).put("frameAt",frameAt).put("frameAgeMs",if(frameAt>0)at-frameAt else -1).put("evidence",if(frameAt<=0)"missing" else if(at-frameAt>5000)"stale" else "recent").put("certainty","observed symptom; cause requires evidence").put("quantityVerified",false).put("reasonCode",DiagnosticRules.code(reason?:"Checkpoint",phase)).put("stepKey","$phase:${config.optInt("unitIndex",-1)}")
        val text=trace(session,house)
        if(reason!=null)tails[root.path]=Triple(session,house,at+30000)
        val acquired=bitmap!=null&&slots.tryAcquire()
        val owned=if(acquired)runCatching {bitmap!!.copy(Bitmap.Config.ARGB_8888,false)}.getOrNull()else null
        if(acquired&&owned==null)slots.release()
        worker.execute {try {
            root.mkdirs();File(root,"failure.json").writeText(manifest.toString());File(root,"session.log").writeText(text)
            val battle=File(context.filesDir,"workspace/battles/$session-$house")
            if(reason!=null&&battle.isDirectory)battle.listFiles()?.filter {it.isFile&&it.extension=="jpg"}?.forEach {it.copyTo(File(root,it.name),true)}
            if(owned!=null){
                val edge=960f/maxOf(owned.width,owned.height);val small=Bitmap.createScaledBitmap(owned,(owned.width*edge).toInt().coerceAtLeast(1),(owned.height*edge).toInt().coerceAtLeast(1),true)
                File(root,"overview-$phase.jpg").outputStream().use {small.compress(Bitmap.CompressFormat.JPEG,60,it)};if(small!==owned)small.recycle()
                if(reason!=null){
                    File(root,"frame.png").outputStream().use {owned.compress(Bitmap.CompressFormat.PNG,100,it)}
                    val areas=config.optJSONObject("resource")?.optJSONArray("areas")
                    val crops=JSONArray()
                    config.optJSONArray("reward")?.let { board ->
                        val scale=minOf(owned.width/1040f,owned.height/650f)
                        repeat(3) { i ->
                            val x=board.getInt(2+4*i);val y=board.getInt(3+4*i)
                            fun box(l:Int,t:Int,r:Int,b:Int)=Rect(x+(scale*l).toInt(),y+(scale*t).toInt(),x+(scale*r).toInt(),y+(scale*b).toInt())
                            saveCrop(root,owned,box(-105,-160,105,160),"reward-$i",crops)
                            saveCrop(root,owned,box(28,-155,104,-65),"thumb-$i",crops)
                        }
                    }
                    if(areas!=null)repeat(minOf(areas.length(),4)){n->val a=areas.getJSONArray(n);saveCrop(root,owned,Rect(a.getInt(0),a.getInt(1),a.getInt(2),a.getInt(3)),"resource-$n",crops);if(n<3)saveCrop(root,owned,Rect(a.getInt(0),a.getInt(1),a.getInt(2)+a.getInt(3)-a.getInt(1),a.getInt(3)),"ocr-$n",crops)}
                    config.optJSONObject("config")?.optJSONArray("anchors")?.let {a->repeat(a.length()){n->val anchor=a.getJSONObject(n);val parts=anchor.getString("region").split(':');if(parts.size==5)runCatching {saveCrop(root,owned,Rect(parts[1].toInt(),parts[2].toInt(),parts[3].toInt(),parts[4].toInt()),"anchor-${anchor.getString("key").replace(Regex("[^A-Za-z0-9_-]"),"_").take(100)}",crops)}}}
                    config.optJSONObject("config")?.optJSONArray("units")?.let {units->val n=config.optInt("unitIndex",-1);if(n in 0 until units.length()){val u=units.getJSONObject(n);val src=u.getJSONArray("source");saveCrop(root,owned,Rect(src.getInt(0)-80,src.getInt(1)-100,src.getInt(0)+80,src.getInt(1)+90),"unit-$n",crops)}}
                    manifest.put("crops",crops);File(root,"failure.json").writeText(manifest.toString())
                }
            }else {manifest.put("imagesMissing",true);File(root,"failure.json").writeText(manifest.toString())}
            prune(context)
        }finally{owned?.recycle();if(owned!=null)slots.release()}}
        return id
    }
    private fun saveCrop(root:File,image:Bitmap,rect:Rect,name:String,rows:JSONArray){if(!rect.intersect(0,0,image.width,image.height)||rect.isEmpty)return;val b=Bitmap.createBitmap(image,rect.left,rect.top,rect.width(),rect.height());try{File(root,"$name.png").outputStream().use {b.compress(Bitmap.CompressFormat.PNG,100,it)}}finally{b.recycle()};rows.put(JSONObject().put("file","$name.png").put("bounds",JSONArray(listOf(rect.left,rect.top,rect.right,rect.bottom))))}
    fun awaitWrites(){val done=java.util.concurrent.CountDownLatch(1);worker.execute {done.countDown()};check(done.await(20,java.util.concurrent.TimeUnit.SECONDS)){"Đang ghi bằng chứng; thử lại"}}
    fun report(context:Context,battleId:String,reason:String):JSONObject {
        awaitWrites();require(Regex("[a-f0-9-]{36}-[0-9]+").matches(battleId));val source=File(context.filesDir,"workspace/battles/$battleId");check(source.isDirectory){"Lượt này không còn bằng chứng; không thay bằng lượt mới"};val id=UUID.randomUUID().toString();val dest=File(context.filesDir,"workspace/errors/$id").apply {mkdirs()};source.listFiles()?.filter {it.isFile}?.forEach {it.copyTo(File(dest,it.name))};val m=JSONObject(File(dest,"failure.json").readText()).put("id",id).put("reason",reason).put("reportedAt",System.currentTimeMillis());File(dest,"failure.json").writeText(m.toString());return m
    }
    fun battles(context:Context)=JSONArray(File(context.filesDir,"workspace/battles").listFiles()?.filter {File(it,"failure.json").exists()}?.sortedByDescending {it.lastModified()}?.take(20)?.map {f->val m=JSONObject(File(f,"failure.json").readText());JSONObject().put("id",f.name).put("at",m.getLong("at")).put("phase",m.getString("phase")).put("profileId",m.getJSONObject("effectiveConfig").optString("profileId"))}?:emptyList<JSONObject>())
    fun export(context:Context,id:String,file:File){awaitWrites();require(runCatching {UUID.fromString(id)}.isSuccess);val root=File(context.filesDir,"workspace/errors/$id");val m=JSONObject(File(root,"failure.json").readText());val cfg=m.optJSONObject("effectiveConfig")?:JSONObject();ZipOutputStream(file.outputStream()).use {z->
        fun put(name:String,bytes:ByteArray){z.putNextEntry(ZipEntry(name));z.write(bytes);z.closeEntry()}
        val patch=JSONObject().put("format","loot-profile-patch").put("version",1).put("sourceIncident",id).put("profileId",cfg.optString("profileId")).put("width",cfg.optInt("width")).put("height",cfg.optInt("height")).put("baseRevision",cfg.optString("baseRevision")).put("changes",JSONArray())
        put("patch-template.json",patch.toString(2).toByteArray())
        if(root.listFiles()?.none {it.extension=="jpg"}==true&&File(root,"frame.png").exists()){android.graphics.BitmapFactory.decodeFile(File(root,"frame.png").path)?.let {b->try{val scale=minOf(1f,960f/maxOf(b.width,b.height));val small=Bitmap.createScaledBitmap(b,(b.width*scale).toInt(),(b.height*scale).toInt(),true);try{File(root,"overview-legacy.jpg").outputStream().use {small.compress(Bitmap.CompressFormat.JPEG,60,it)}}finally{if(small!==b)small.recycle()}}finally{b.recycle()}}}
        put("manifest.json",m.toString(2).toByteArray());put("profile.json",cfg.toString(2).toByteArray());put("summary.txt",("Step: ${m.optString("phase")}\nReason: ${m.optString("reason")}\nEvidence: ${m.optString("evidence","legacy / unknown")}\nProfile: ${cfg.optString("profileId")}\nInspect fields: ${if(m.optString("phase")=="LOOT") "/resource/areas, resource digits via calibration, /config/readTimeout" else if(m.optString("phase") in listOf("SELECT","DEPLOY","SPELL_CAMERA")) "/config/units/${cfg.optInt("unitIndex")}/source,a,b,dragMs,targets; /config/settle" else "/config/anchors points/models, /config/settle; expected state: ${cfg.optString("pending")}"}.\nAndroid gesture completion does NOT verify troop/spell quantity.\nMissing evidence must not be treated as a known cause.\n").toByteArray())
        root.listFiles()?.filter {it.isFile&&it.name !in listOf("frame.png","failure.json")}?.forEach {put(if(it.name=="session.log")"trace.jsonl" else it.name,it.readBytes())}
    }}
    private fun prune(context:Context){val roots=listOf("errors" to 40,"battles" to 20).flatMap {(name,count)->val dirs=File(context.filesDir,"workspace/$name").listFiles()?.sortedByDescending {it.lastModified()}?:emptyList();dirs.drop(count).forEach {it.deleteRecursively()};dirs.take(count)};val images=roots.flatMap {it.listFiles()?.filter {f->f.extension in listOf("png","jpg")}?:emptyList()}.sortedBy {it.lastModified()};var total=images.sumOf {it.length()};for(f in images){if(total<=100L*1024*1024)break;total-=f.length();if(f.delete())runCatching {val m=File(f.parentFile,"failure.json");val o=JSONObject(m.readText());val missing=o.optJSONArray("prunedImages")?:JSONArray();missing.put(f.name);o.put("prunedImages",missing);m.writeText(o.toString())}}}
}
