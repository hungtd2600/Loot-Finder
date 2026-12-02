package io.github.lootfinder
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
internal class BattleProfiles(context:Context) {
    private val data=AppData.get(context)
    private val index=data.section("profiles")
    val entries get():List<Pair<String,String>> {val a=JSONArray(index.getString("profiles","[[\"default\",\"Hồ sơ mặc định\"]]"));return List(a.length()) {a.getJSONArray(it).let {r->r.getString(0) to r.getString(1)}}}
    val selected get()=index.getString("selected","default")!!
    fun select(id:String) {require(entries.any {it.first==id});index.edit().putString("selected",id).commit()}
    private fun valid(name:String) {require(name.isNotBlank() && entries.none {it.second==name.trim()}) {"Tên trống hoặc đã tồn tại"}}
    fun create(name:String,duplicate:Boolean=false):String {
        valid(name);val id=UUID.randomUUID().toString();val source=selected
        val names=JSONArray((entries+(id to name.trim())).map {JSONArray(listOf(it.first,it.second))})
        data.update {s->
            if(duplicate) {
                val c=s.optJSONObject("configs") ?: JSONObject().also {s.put("configs",it)}
                c.keys().asSequence().toList().filter {it.endsWith(":$source")}.forEach {k->c.put(k.removeSuffix(source)+id,c.get(k).toString())}
                s.getJSONObject("runs").opt(source)?.let {s.getJSONObject("runs").put(id,it.toString())}
            }
            s.getJSONObject("profiles").put("profiles",names.toString()).put("selected",id)
        };return id
    }
    fun duplicate(name:String)=create(name,true)
    fun rename(name:String) {if(entries.first {it.first==selected}.second==name.trim()) return;valid(name);index.edit().putString("profiles",JSONArray(entries.map {JSONArray(listOf(it.first,if(it.first==selected) name.trim() else it.second))}).toString()).commit()}
    fun delete() {require(entries.size>1) {"Cần giữ ít nhất một hồ sơ"};val id=selected;val rest=entries.filter {it.first!=id}
        data.update {s->s.getJSONObject("profiles").put("profiles",JSONArray(rest.map {JSONArray(listOf(it.first,it.second))}).toString()).put("selected",rest.first().first)
            s.optJSONObject("configs")?.let {c->c.keys().asSequence().toList().filter {it.endsWith(":$id")}.forEach {c.remove(it)}};s.optJSONObject("runs")?.remove(id)}
    }
    companion object {fun prefix(id:String)=if(id=="default") "" else "profile:$id:"}
}
