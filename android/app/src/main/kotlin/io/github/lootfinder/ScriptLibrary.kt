package io.github.lootfinder

import android.content.Context
import android.graphics.Point
import org.json.JSONObject

/** Device-scoped sample collection, shared by all local battle profiles. */
internal class ScriptLibrary(context: Context, size: Point) {
    private val store=AppData.get(context).section("samples")
    private val prefix="${size.x}x${size.y}:"
    private fun key(u: ScriptUnit) = prefix+u.sampleId
    init {
        val edit=store.edit()
        store.all.filter {it.key.startsWith(prefix) && it.value is String}.forEach {(old,value)->
            runCatching {ScriptUnit.read(JSONObject(value as String))}.getOrNull()?.let {u->
                if(old!=key(u)) {if(!store.contains(key(u))) edit.putString(key(u),u.json().toString());edit.remove(old)
                    if(store.contains("seen:"+old)) edit.putLong("seen:"+key(u),store.getLong("seen:"+old,0)).remove("seen:"+old)}
            }
        };edit.commit()
    }
    fun save(u: ScriptUnit, onlyIfMissing: Boolean=false) {
        if(onlyIfMissing && store.contains(key(u))) return
        check(store.edit().putString(key(u),u.json().toString()).commit())
    }
    fun entry(u: ScriptUnit): ScriptUnit? = store.getString(key(u),null)?.let {
        runCatching {ScriptUnit.read(JSONObject(it))}.getOrNull()
    }
    fun entries(): List<ScriptUnit> = store.all.entries.filter {it.key.startsWith(prefix) && it.value is String}
        .mapNotNull {runCatching {ScriptUnit.read(JSONObject(it.value as String))}.getOrNull()}
    fun seen(u: ScriptUnit, at: Long) {store.edit().putLong("seen:"+key(u),at).apply()}
    fun lastSeen(u: ScriptUnit)=store.getLong("seen:"+key(u),0)
}
