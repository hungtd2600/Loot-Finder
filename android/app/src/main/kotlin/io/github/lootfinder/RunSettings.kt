package io.github.lootfinder
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal class RunSettings(context:Context,private val id:String=BattleProfiles(context).selected) {
    private val store=AppData.get(context).section("runs")
    private fun value()=JSONObject(store.getString(id,"{}")!!)
    val limits get()=value().optJSONArray("limits")?.let {a->IntArray(3) {a.getInt(it)}} ?: intArrayOf(1000000,1000000,10000)
    val battleLimit get()=value().optInt("count",1)
    val useSpeed get()=value().optBoolean("speed",true)
    fun remember(limits:IntArray,count:Int) {store.edit().putString(id,value().put("limits",JSONArray(limits.toList())).put("count",count).toString()).commit()}
    fun saveSpeed(enabled:Boolean) {store.edit().putString(id,value().put("speed",enabled).toString()).commit()}
    companion object {val resourceNames=listOf("Vàng","Tiên dược","Dầu đen")}
}
