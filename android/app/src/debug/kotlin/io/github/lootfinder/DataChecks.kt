package io.github.lootfinder
import android.content.Context
import android.content.ContextWrapper
import org.json.JSONObject
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
/** Opt-in debug data integration checks, isolated from the user's active dataset. */
internal object DataChecks {
    fun run(context:Context) {
        val request=File(context.filesDir,"data-check.request");if(!request.exists()) return;request.delete()
        val result=runCatching {
            val root=File(context.filesDir,"diagnostics/data-check-${System.currentTimeMillis()}").apply {mkdirs()}
            val isolated=object:ContextWrapper(context) {override fun getFilesDir()=root;override fun getApplicationContext():Context=this}
            val data=AppData.get(isolated)
            data.update {s->s.put("configs",JSONObject());s.put("readiness",JSONObject().put("confirmed",true));s.put("profiles",JSONObject().put("profiles","[[\"default\",\"Test\"]]").put("selected","default"))}
            val id="a".repeat(64);File(data.directory,"images/$id.png").apply {parentFile!!.mkdirs();writeBytes(byteArrayOf(1,2,3))}
            fun archive()=ByteArrayOutputStream().also {data.export(it,2304,1440)}.toByteArray()
            val good=archive();val before=data.directory
            val backup=data.restore(good.inputStream(),2304,1440)
            check(data.directory!=before && backup.length()>0 && data.section("readiness").getBoolean("confirmed",false))
            check(File(data.directory,"images/$id.png").readBytes().contentEquals(byteArrayOf(1,2,3)))
            var rejected=0
            fun reject(bytes:ByteArray,w:Int=2304) {val active=data.directory;check(runCatching {data.restore(bytes.inputStream(),w,1440)}.isFailure);check(data.directory==active);rejected++}
            reject(good,2400)
            fun rewrite(change:(String,ByteArray)->ByteArray)=ByteArrayOutputStream().also {out->ZipOutputStream(out).use {dst->ZipInputStream(good.inputStream()).use {src->while(true) {val e=src.nextEntry ?: break;val bytes=src.readBytes();dst.putNextEntry(ZipEntry(e.name));dst.write(change(e.name,bytes));dst.closeEntry()}}}}.toByteArray()
            reject(rewrite {name,bytes->if(name=="data.json") bytes+32.toByte() else bytes})
            val traversal=ByteArrayOutputStream().also {out->ZipOutputStream(out).use {it.putNextEntry(ZipEntry("../data.json"));it.write(1);it.closeEntry()}}.toByteArray();reject(traversal)
            data.section("configs").edit().putString("2304x1440:default","{broken").commit();val malformed=archive()
            data.section("configs").edit().remove("2304x1440:default").commit();reject(malformed)
            val profiles=BattleProfiles(isolated);data.section("configs").edit().putString("2304x1440:default",JSONObject().put("marker","original").toString()).commit()
            profiles.duplicate("Clone");check(profiles.entries.size==2)
            val cloned=profiles.selected;data.section("configs").edit().putString("2304x1440:$cloned","changed").commit()
            check(JSONObject(data.section("configs").getString("2304x1440:default",null)!!).getString("marker")=="original")
            profiles.rename("Renamed");check(profiles.entries.any {it.second=="Renamed"});profiles.delete();check(profiles.entries.size==1)
            "PASS roundtrip+backup+confirmed+image; rejected=$rejected (resolution/checksum/traversal/schema); clone isolated, rename/delete"
        }
        File(context.filesDir,"data-check.result").writeText(result.getOrElse {"FAIL ${it.stackTraceToString()}"})
    }
}
