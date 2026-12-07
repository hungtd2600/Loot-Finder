package io.github.lootfinder

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A dataset is committed by replacing one atomic pointer, including imports. */
internal class AppData private constructor(private val context: Context) {
    private val pointer=AtomicFile(File(context.filesDir,"active-dataset"))
    var directory:File
        private set
    private var document:JSONObject
    init {
        val id=runCatching {pointer.openRead().bufferedReader().use {it.readText()}}.getOrNull()
        val existing=id?.takeIf {runCatching {UUID.fromString(it)}.isSuccess}?.let {File(context.filesDir,"datasets/$it")}
        if(existing!=null && File(existing,"data.json").exists()) {directory=existing;document=JSONObject(File(existing,"data.json").readText())}
        else {directory=File(context.filesDir,"datasets/${UUID.randomUUID()}").apply {mkdirs()};document=LegacyDataImporter.read(context,directory);persist();activate(directory)}
    }
    private fun activate(root:File) {val out=pointer.startWrite();try {out.write(root.name.toByteArray());pointer.finishWrite(out)} catch(e:Exception) {pointer.failWrite(out);throw e}}
    private fun persist() {val file=AtomicFile(File(directory,"data.json"));val out=file.startWrite();try {out.write(document.toString().toByteArray());file.finishWrite(out)} catch(e:Exception) {file.failWrite(out);throw e}}
    @Synchronized fun update(block:(JSONObject)->Unit) {val copy=JSONObject(document.toString());try {block(document.getJSONObject("sections"));persist()} catch(e:Exception) {document=copy;throw e}}
    @Synchronized fun workspaceCommit(resources:Map<String,ByteArray>,block:(JSONObject)->Unit) {
        if(resources.isEmpty()){update(block);return}
        val previousDirectory=directory;val previousDocument=document
        val stage=File(context.filesDir,"datasets/${UUID.randomUUID()}").apply {mkdirs()}
        try {
            previousDirectory.walkTopDown().filter {it.isFile&&ArchiveRules.validPath(it.relativeTo(previousDirectory).invariantSeparatorsPath)&&it.name !in listOf("data.json","manifest.json")}.forEach {source->
                val relative=source.relativeTo(previousDirectory).invariantSeparatorsPath;val target=File(stage,relative);target.parentFile!!.mkdirs()
                if(relative.startsWith("images/"))runCatching {android.system.Os.link(source.path,target.path)}.getOrElse {source.copyTo(target)} else source.copyTo(target)
            }
            resources.forEach {(name,bytes)->require(Regex("profile(-[0-9]+x[0-9]+)?\\.bin").matches(name));File(stage,"resources/$name").apply {parentFile!!.mkdirs();writeBytes(bytes)}}
            directory=stage;document=JSONObject(previousDocument.toString());block(document.getJSONObject("sections"));persist();activate(stage)
        } catch(e:Exception){directory=previousDirectory;document=previousDocument;stage.deleteRecursively();throw e}
    }
    fun section(name:String)=Section(name)
    inner class Section(private val name:String) {
        private fun row()=document.getJSONObject("sections").optJSONObject(name) ?: JSONObject()
        val all:Map<String,Any> get()=synchronized(this@AppData) {row().let {o->o.keys().asSequence().associateWith {o.get(it)}}}
        fun contains(k:String)=synchronized(this@AppData) {row().has(k)}
        fun getString(k:String,default:String?):String?=synchronized(this@AppData) {row().opt(k)?.takeUnless {it==JSONObject.NULL}?.toString() ?: default}
        fun getInt(k:String,default:Int)=synchronized(this@AppData) {row().optInt(k,default)}
        fun getLong(k:String,default:Long)=synchronized(this@AppData) {row().optLong(k,default)}
        fun getBoolean(k:String,default:Boolean)=synchronized(this@AppData) {row().optBoolean(k,default)}
        fun getStringSet(k:String,default:Set<String>):Set<String> = synchronized(this@AppData) {row().optJSONArray(k)?.let {a->(0 until a.length()).map {a.getString(it)}.toSet()} ?: default}
        fun edit()=Editor(name)
    }
    inner class Editor(private val name:String) {
        private val changes=mutableMapOf<String,Any?>()
        fun putString(k:String,v:String?)=apply {changes[k]=v}
        fun putInt(k:String,v:Int)=apply {changes[k]=v}
        fun putLong(k:String,v:Long)=apply {changes[k]=v}
        fun putBoolean(k:String,v:Boolean)=apply {changes[k]=v}
        fun remove(k:String)=apply {changes[k]=null}
        fun commit():Boolean {update {s->val row=s.optJSONObject(name) ?: JSONObject().also {s.put(name,it)};changes.forEach {(k,v)->if(v==null) row.remove(k) else row.put(k,v)}};return true}
        fun apply() {commit()}
    }
    @Synchronized fun snapshotSections()=JSONObject(document.getJSONObject("sections").toString())
    fun export(output:OutputStream,width:Int,height:Int,profileId:String?=null) {
        val snapshot=synchronized(this) {
            val copy=JSONObject(document.toString())
            if(profileId!=null){val sections=copy.getJSONObject("sections");val profiles=sections.getJSONObject("profiles");val entries=JSONArray(profiles.getString("profiles"));val selected=(0 until entries.length()).map {entries.getJSONArray(it)}.single {it.getString(0)==profileId};profiles.put("profiles",JSONArray().put(selected).toString()).put("selected",profileId)
                sections.optJSONObject("configs")?.let {o->o.keys().asSequence().toList().filterNot {it.endsWith(":$profileId")}.forEach {o.remove(it)}}
                sections.optJSONObject("runs")?.let {o->o.keys().asSequence().toList().filterNot {it==profileId}.forEach {o.remove(it)}}
            }
            directory to copy.toString().toByteArray()
        }
        val files=snapshot.first.walkTopDown().filter {it.isFile && ArchiveRules.validPath(it.relativeTo(snapshot.first).invariantSeparatorsPath) && it.name !in listOf("manifest.json","data.json")}.toList()
        val rows=JSONArray();val borrowed=object:java.io.FilterOutputStream(output) {override fun write(bytes:ByteArray,offset:Int,length:Int){out.write(bytes,offset,length)};override fun close() {flush()}}
        ZipOutputStream(borrowed).use {zip->
            zip.setLevel(0)
            fun entry(path:String,input:InputStream) {val digest=MessageDigest.getInstance("SHA-256");var count=0L;zip.putNextEntry(ZipEntry(path));input.use {source->val b=ByteArray(65536);while(true){val n=source.read(b);if(n<0)break;zip.write(b,0,n);digest.update(b,0,n);count+=n}};zip.closeEntry();rows.put(JSONObject().put("path",path).put("size",count).put("sha256",digest.digest().joinToString(""){"%02x".format(it)}))}
            entry("data.json",snapshot.second.inputStream());files.forEach {entry(it.relativeTo(snapshot.first).invariantSeparatorsPath,it.inputStream())}
            zip.putNextEntry(ZipEntry("manifest.json"));zip.write(JSONObject().put("format","loot-finder").put("version",1).put("width",width).put("height",height).put("files",rows).toString().toByteArray());zip.closeEntry()
        }
    }
    @Synchronized fun restore(input:InputStream,width:Int,height:Int):File {
        check(ScriptRunner.current==null && !context.getSharedPreferences("script_session",0).getBoolean("running",false)) {"Bấm Dừng phiên trước khi nhập"}
        val stage=File(context.filesDir,"datasets/${UUID.randomUUID()}").apply {mkdirs()};val names=mutableSetOf<String>();var total=0L
        ZipInputStream(input).use {zip->while(true) {val entry=zip.nextEntry ?: break
            require(!entry.isDirectory && ArchiveRules.validPath(entry.name) && names.add(entry.name) && names.size<=10000) {"Đường dẫn hoặc mục trùng không hợp lệ"}
            val file=File(stage,entry.name);file.parentFile!!.mkdirs();var count=0L
            file.outputStream().use {out->val bytes=ByteArray(65536);while(true) {val n=zip.read(bytes);if(n<0) break;count+=n;total+=n;require(count<=64L*1024*1024 && total<=1024L*1024*1024) {"Gói dữ liệu quá lớn"};out.write(bytes,0,n)}}}}
        val manifest=JSONObject(File(stage,"manifest.json").readText());require(manifest.getString("format")=="loot-finder" && manifest.getInt("version")==1) {"Gói dữ liệu không hỗ trợ"}
        require(manifest.getInt("width")==width && manifest.getInt("height")==height) {"Cần cùng độ phân giải $width × $height"}
        val rows=manifest.getJSONArray("files");val declared=mutableSetOf<String>()
        repeat(rows.length()) {val row=rows.getJSONObject(it);val path=row.getString("path");require(path!="manifest.json" && declared.add(path));val file=File(stage,path);require(path in names && file.length()==row.getLong("size") && hash(file)==row.getString("sha256")) {"Tệp thiếu hoặc sai checksum: $path"}}
        require(declared==names-"manifest.json") {"Danh sách tệp không khớp"}
        val next=JSONObject(File(stage,"data.json").readText());require(next.getInt("version")==2)
        val sections=next.getJSONObject("sections");val profiles=JSONArray(sections.getJSONObject("profiles").getString("profiles"));require(profiles.length()>0)
        val ids=mutableSetOf<String>();repeat(profiles.length()) {val p=profiles.getJSONArray(it);require(p.getString(0).isNotBlank() && ids.add(p.getString(0)) && p.getString(1).isNotBlank())};require(sections.getJSONObject("profiles").getString("selected") in ids)
        sections.optJSONObject("configs")?.let {c->c.keys().forEach {k->val o=JSONObject(c.getString(k));require(o.getInt("version") in 1..2);o.getJSONArray("anchors").let {a->repeat(a.length()) {i->ScriptAnchor.read(a.getJSONObject(i))}};o.getJSONArray("units").let {a->repeat(a.length()) {i->ScriptUnit.read(a.getJSONObject(i))}}}}
        val backup=File(context.filesDir,"backups/${System.currentTimeMillis()}-${UUID.randomUUID()}.zip").apply {parentFile!!.mkdirs()}
        val backupFile=AtomicFile(backup);val out=backupFile.startWrite()
        try {export(out,width,height);backupFile.finishWrite(out)} catch(e:Exception) {backupFile.failWrite(out);throw e}
        activate(stage);directory=stage;document=next;return backup
    }
    private fun hash(file:File):String {val digest=MessageDigest.getInstance("SHA-256");file.inputStream().use {input->val bytes=ByteArray(65536);while(true) {val n=input.read(bytes);if(n<0) break;digest.update(bytes,0,n)}};return digest.digest().joinToString("") {"%02x".format(it)}}
    companion object {private val instances=mutableMapOf<String,AppData>();@Synchronized fun get(context:Context):AppData=instances.getOrPut(context.filesDir.absolutePath) {AppData(context.applicationContext.takeIf {it.filesDir==context.filesDir} ?: context)}}
}
internal object ArchiveRules {
    fun validPath(path:String)=path=="manifest.json" || path=="data.json" || Regex("images/[a-f0-9]{64}\\.png").matches(path) || Regex("resources/profile(-[0-9]+x[0-9]+)?\\.bin").matches(path)
}
/** Compatibility reader only; no old UI or runner is kept. */
internal object LegacyDataImporter {
    fun read(context:Context,root:File):JSONObject {
        fun prefs(name:String):JSONObject {val o=JSONObject();context.getSharedPreferences(name,0).all.forEach {(k,v)->o.put(k,if(v is Set<*>) JSONArray(v.toList()) else v)};return o}
        val sections=JSONObject();val profiles=prefs("battle_profiles");if(!profiles.has("profiles")) profiles.put("profiles","[[\"default\",\"Hồ sơ mặc định\"]]");if(!profiles.has("selected")) profiles.put("selected","default");sections.put("profiles",profiles)
        mapOf("configs" to "scripts_v1","samples" to "script_library","popups" to "script_popups","speed" to "device_action_speed","legacy_search" to "search_settings","legacy_spells" to "spell_settings").forEach {(n,p)->sections.put(n,prefs(p))}
        val runs=JSONObject();val index=JSONArray(profiles.getString("profiles"));val search=prefs("search_settings");val spells=prefs("spell_settings")
        repeat(index.length()) {val id=index.getJSONArray(it).getString(0);val p=if(id=="default") "" else "profile:$id:";runs.put(id,JSONObject().put("limits",JSONArray(List(3) {i->search.optInt(p+"limit_$i",listOf(1000000,1000000,10000)[i])})).put("count",search.optInt(p+"battle_limit",1)).put("speed",spells.optBoolean(p+"use_speed",true)).toString())};sections.put("runs",runs)
        File(context.applicationInfo.dataDir,"shared_prefs").listFiles()?.forEach {f->val n=f.nameWithoutExtension;if(n.startsWith("device_")) sections.put("calibration:"+n.removePrefix("device_"),prefs(n));if(n.startsWith("verified_")) sections.put("verification:"+n.removePrefix("verified_"),prefs(n))}
        val images=File(root,"images").apply {mkdirs()};File(context.filesDir,"sample-images").listFiles()?.filter {it.extension=="png"}?.forEach {it.copyTo(File(images,it.name),true)}
        val resources=File(root,"resources").apply {mkdirs()};context.filesDir.listFiles()?.filter {it.name.matches(Regex("profile(-[0-9]+x[0-9]+)?\\.bin"))}?.forEach {it.copyTo(File(resources,it.name),true)}
        return JSONObject().put("version",2).put("sections",sections)
    }
}
