package io.github.lootfinder

import android.content.Context
import android.content.ContextWrapper
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Opt-in, isolated on-device durability checks. Sends no network request or gesture. */
internal object RemoteChecks {
    fun run(context:Context) {
        val request=File(context.filesDir,"remote-check.request");if(!request.exists())return;request.delete()
        val result=runCatching {
            val name="remote-check-${UUID.randomUUID()}"
            val root=File(context.cacheDir,name).apply {mkdirs()}
            val isolated=object:ContextWrapper(context){override fun getFilesDir()=root}
            val dbName="$name.db"
            val id=UUID.randomUUID().toString()
            val command=JSONObject().put("id",id).put("revision",1).put("type","START")
            val policy=RemotePolicy();policy.record(RemoteCommandInfo(id,1,"START",null,1,100))
            RemoteStore(isolated,dbName).use {db->db.record(command,policy);db.put("pending","durable-config")}
            RemoteStore(isolated,dbName).use {db->
                check(db.policy().inspect(RemoteCommandInfo(id,1,"START",null,1,100),null,2)==RemoteDecision.DUPLICATE)
                check(db.meta("pending")=="durable-config"&&db.policy().desired==RemoteDesired.RUNNING)
                db.finish(id,"completed","Done");db.acknowledged(id,"executing")
                check(db.acknowledgments().single().getString("state")=="completed")
                db.acknowledged(id,"completed");check(db.acknowledgments().isEmpty())
                val event=JSONObject().put("id",UUID.randomUUID().toString()).put("at",System.currentTimeMillis())
                db.event(event);db.event(event);check(db.events().length()==1)
                db.acknowledgeEvents(listOf(event.getString("id")));check(db.events().length()==0)
                repeat(53) {n->db.addPhoto(JSONObject().put("id",UUID.randomUUID().toString()).put("capturedAt",System.currentTimeMillis()+n),byteArrayOf(1,2,3))}
                check(File(root,"remote-photos").listFiles()!!.size==50)
                db.addPhoto(JSONObject().put("id",UUID.randomUUID().toString()).put("capturedAt",System.currentTimeMillis()-8*86400000L),byteArrayOf(1))
                check(File(root,"remote-photos").listFiles()!!.size==50)
                db.newBinding(RemoteDesired.PAUSED)
                check(db.policy().journal.isEmpty()&&db.policy().controlRevision==0L&&db.policy().desired==RemoteDesired.PAUSED)
                check(db.meta("pending")==null&&db.photos().isEmpty()&&File(root,"remote-photos").listFiles()!!.isEmpty())
            }
            context.deleteDatabase(dbName)
            val secrets=RemoteSecrets(context,name);val secret="test-only-${UUID.randomUUID()}"
            secrets.save(secret)
            check(RemoteSecrets(context,name).read()==secret)
            check(!context.getSharedPreferences(name,0).getString("binding","")!!.contains(secret))
            context.getSharedPreferences(name,0).edit().putString("binding","corrupted").commit()
            check(secrets.read()==null);secrets.clear();context.deleteSharedPreferences(name)
            // This unique test root is owned solely by this invocation.
            root.deleteRecursively()
            "PASS durable journal/no replay; pending config; ack race; events dedupe; photos 50/7d; Keystore encryption/corruption fail-closed. No network or gestures."
        }
        File(context.filesDir,"remote-check.result").writeText(result.getOrElse {"FAIL ${it.stackTraceToString()}"})
    }
}
