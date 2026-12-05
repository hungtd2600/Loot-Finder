package io.github.lootfinder

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** A device journal, deliberately outside the portable AppData dataset. */
internal class RemoteStore(private val context:Context,databaseName:String="remote-v1.db"):SQLiteOpenHelper(context,databaseName,null,1) {
    init {setWriteAheadLoggingEnabled(true)}
    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY,value TEXT NOT NULL)")
        db.execSQL("CREATE TABLE commands (id TEXT PRIMARY KEY,revision INTEGER NOT NULL,type TEXT NOT NULL,payload TEXT NOT NULL,state TEXT NOT NULL,message TEXT NOT NULL,acked INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE events (id TEXT PRIMARY KEY,at INTEGER NOT NULL,payload TEXT NOT NULL)")
        db.execSQL("CREATE TABLE photos (id TEXT PRIMARY KEY,captured INTEGER NOT NULL,metadata TEXT NOT NULL)")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int)=Unit
    @Synchronized fun meta(key:String):String?=readableDatabase.rawQuery("SELECT value FROM meta WHERE key=?",arrayOf(key)).use {if(it.moveToFirst())it.getString(0)else null}
    @Synchronized fun put(key:String,value:String?) {if(value==null)writableDatabase.delete("meta","key=?",arrayOf(key)) else writableDatabase.insertWithOnConflict("meta",null,ContentValues().apply {put("key",key);put("value",value)},SQLiteDatabase.CONFLICT_REPLACE)}
    @Synchronized fun policy():RemotePolicy {
        val o=runCatching {JSONObject(meta("policy")?:"{}")}.getOrDefault(JSONObject())
        val journal=linkedMapOf<String,String>()
        readableDatabase.rawQuery("SELECT id,state FROM commands ORDER BY revision",null).use {while(it.moveToNext())journal[it.getString(0)]=it.getString(1)}
        return RemotePolicy(runCatching {RemoteDesired.valueOf(o.optString("desired","PAUSED"))}.getOrDefault(RemoteDesired.PAUSED),o.optLong("controlRevision"),o.optLong("configRevision"),o.optLong("localStopAt"),journal)
    }
    @Synchronized fun savePolicy(policy:RemotePolicy) {put("policy",JSONObject().put("desired",policy.desired.name).put("controlRevision",policy.controlRevision).put("configRevision",policy.configRevision).put("localStopAt",policy.localStopAt).toString())}
    @Synchronized fun newBinding(desired:RemoteDesired) {
        val db=writableDatabase;db.beginTransaction()
        try {
            db.delete("commands",null,null);db.delete("events",null,null)
            val ids=mutableListOf<String>();db.rawQuery("SELECT id FROM photos",null).use {while(it.moveToNext())ids.add(it.getString(0))}
            ids.forEach {photoFile(it).delete()};db.delete("photos",null,null)
            for(key in listOf("pending","drain","appliedRevision"))put(key,null)
            savePolicy(RemotePolicy(desired));db.setTransactionSuccessful()
        }finally {db.endTransaction()}
    }
    /** Command and desired state commit together before any corresponding action. */
    @Synchronized fun record(value:JSONObject,policy:RemotePolicy) {
        val db=writableDatabase;db.beginTransaction()
        try {
            db.insertOrThrow("commands",null,ContentValues().apply {put("id",value.getString("id"));put("revision",value.getLong("revision"));put("type",value.getString("type"));put("payload",value.toString());put("state","executing");put("message","");put("acked",0)})
            savePolicy(policy);db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    @Synchronized fun commandState(id:String):String?=readableDatabase.rawQuery("SELECT state FROM commands WHERE id=?",arrayOf(id)).use {if(it.moveToFirst())it.getString(0)else null}
    @Synchronized fun finish(id:String,state:String,message:String) {
        require(state in setOf("received","executing","completed","rejected"))
        writableDatabase.update("commands",ContentValues().apply {put("state",state);put("message",message.take(2000));put("acked",0)},"id=?",arrayOf(id))
    }
    @Synchronized fun acknowledgments():List<JSONObject> {
        val out=mutableListOf<JSONObject>()
        readableDatabase.rawQuery("SELECT id,state,message FROM commands WHERE acked=0 ORDER BY revision LIMIT 100",null).use {while(it.moveToNext())out.add(JSONObject().put("id",it.getString(0)).put("state",it.getString(1)).put("message",it.getString(2)))}
        return out
    }
    @Synchronized fun acknowledged(id:String,state:String) {writableDatabase.update("commands",ContentValues().apply {put("acked",1)},"id=? AND state=?",arrayOf(id,state))}
    @Synchronized fun event(value:JSONObject) {
        writableDatabase.insertWithOnConflict("events",null,ContentValues().apply {put("id",value.getString("id"));put("at",value.getLong("at"));put("payload",value.toString())},SQLiteDatabase.CONFLICT_IGNORE)
        writableDatabase.execSQL("DELETE FROM events WHERE at<? OR id IN (SELECT id FROM events ORDER BY at DESC LIMIT -1 OFFSET 10000)",arrayOf(System.currentTimeMillis()-7*86400000L))
    }
    @Synchronized fun events():JSONArray {
        val out=JSONArray();readableDatabase.rawQuery("SELECT payload FROM events ORDER BY at,id LIMIT 100",null).use {while(it.moveToNext())out.put(JSONObject(it.getString(0)))};return out
    }
    @Synchronized fun acknowledgeEvents(ids:List<String>) {for(id in ids)writableDatabase.delete("events","id=?",arrayOf(id))}
    fun photoFile(id:String):File {UUID.fromString(id);return File(context.filesDir,"remote-photos/$id.jpg").apply {parentFile!!.mkdirs()}}
    @Synchronized fun addPhoto(info:JSONObject,bytes:ByteArray) {
        val id=info.getString("id");photoFile(id).writeBytes(bytes)
        writableDatabase.insertOrThrow("photos",null,ContentValues().apply {put("id",id);put("captured",info.getLong("capturedAt"));put("metadata",info.toString())})
        cleanup()
    }
    @Synchronized fun photos():List<JSONObject> {
        val out=mutableListOf<JSONObject>();readableDatabase.rawQuery("SELECT metadata FROM photos ORDER BY captured LIMIT 5",null).use {while(it.moveToNext())out.add(JSONObject(it.getString(0)))};return out
    }
    @Synchronized fun removePhoto(id:String) {writableDatabase.delete("photos","id=?",arrayOf(id));photoFile(id).delete()}
    @Synchronized fun cleanup() {
        val expired=mutableListOf<String>()
        readableDatabase.rawQuery("SELECT id FROM photos WHERE captured<? OR id IN (SELECT id FROM photos ORDER BY captured DESC LIMIT -1 OFFSET 50)",arrayOf((System.currentTimeMillis()-7*86400000L).toString())).use {while(it.moveToNext())expired.add(it.getString(0))}
        expired.forEach(::removePhoto)
        writableDatabase.execSQL("DELETE FROM commands WHERE acked=1 AND state IN ('completed','rejected') AND id IN (SELECT id FROM commands ORDER BY revision DESC LIMIT -1 OFFSET 512)")
    }
}
