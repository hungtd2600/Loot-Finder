package io.github.lootfinder

import org.json.JSONObject
import org.json.JSONArray

/** Declarative, revision-bound edits only; no arbitrary preference or filesystem writes. */
internal object ProfilePatch {
    fun same(a:Any?,b:Any?):Boolean=normal(a)==normal(b)
    private fun normal(v:Any?):String=when(v){is JSONObject->v.keys().asSequence().toList().sorted().joinToString(prefix="{",postfix="}"){JSONObject.quote(it)+":"+normal(v.get(it))};is JSONArray->(0 until v.length()).joinToString(prefix="[",postfix="]"){normal(v.get(it))};else->JSONArray().put(v).toString().let {it.substring(1,it.length-1)}}
    fun apply(snapshot:JSONObject,patch:JSONObject):JSONObject = edit(snapshot,patch).also {validate(it)}
    internal fun edit(snapshot:JSONObject,patch:JSONObject):JSONObject {
        require(patch.getString("format")=="loot-profile-patch"&&patch.getInt("version")==1){"Định dạng bản sửa không hỗ trợ"}
        for(k in listOf("profileId","width","height","baseRevision"))require(same(snapshot.get(k),patch.get(k))){"Sai hồ sơ, màn hình hoặc phiên bản; tải lại cấu hình và tạo preview mới"}
        val out=JSONObject(snapshot.toString());val changes=patch.getJSONArray("changes");require(changes.length() in 1..100)
        val seen=mutableSetOf<String>()
        repeat(changes.length()){i->val c=changes.getJSONObject(i);val path=c.getString("path");require(seen.add(path)){"Trường thay đổi bị trùng"}
            require(Regex("/config/(up|left|down|settle|readTimeout|order)|/config/anchors/[0-9]+/point|/config/units/[0-9]+/(source|sources|a|b|amount|delay|dragMs|skillMs|mode|name)|/config/units/[0-9]+/targets/[0-9]+/(point|delay)|/resource/areas|/run/(limits|count|speed)|/deviceSections/speed/[0-9]+x[0-9]+").matches(path)){"Không cho sửa trường $path; mẫu ảnh phải qua công cụ lấy/kiểm tra mẫu"}
            fun integers(v:Any?){when(v){is Number->require(v.toDouble().isFinite()&&v.toDouble()%1.0==0.0){"Tham số phải là số nguyên"};is JSONArray->repeat(v.length()){integers(v.get(it))};is JSONObject->v.keys().forEach {integers(v.get(it))}}};integers(c.get("after"))
            val parts=path.drop(1).split('/');var node:Any=out
            for(p in parts.dropLast(1))node=if(node is JSONObject)node.get(p)else (node as JSONArray).get(p.toInt())
            val key=parts.last()
            if(path=="/config/order"){val cfg=out.getJSONObject("config");val units=cfg.getJSONArray("units");val before=JSONArray((0 until units.length()).toList());require(same(before,c.get("before")));val order=c.getJSONArray("after");val indices=(0 until order.length()).map {order.getInt(it)};require(indices.sorted()==(0 until units.length()).toList());cfg.put("units",JSONArray(indices.map {units.get(it)}))}
            else {val old=if(node is JSONObject)node.get(key)else (node as JSONArray).get(key.toInt());require(same(old,c.get("before"))){"Giá trị đã đổi tại $path"};if(node is JSONObject)node.put(key,c.get("after"))else (node as JSONArray).put(key.toInt(),c.get("after"))}
        }
        return out
    }
    private fun validate(out:JSONObject) {
        val w=out.getInt("width");val h=out.getInt("height");val cfg=out.getJSONObject("config")
        fun point(p:ScriptPoint?)=p!=null&&p.x in 0 until w&&p.y in 0 until h
        require(cfg.getInt("up") in 0 until h&&cfg.getInt("left") in 0 until w&&cfg.getInt("down") in 0 until h&&cfg.getInt("settle") in 500..30000&&cfg.getInt("readTimeout") in 3000..60000){"Camera/thời gian không hợp lệ"}
        val units=cfg.getJSONArray("units");repeat(units.length()){val u=ScriptUnit.read(units.getJSONObject(it));require(u.name.isNotBlank()&&u.name.length<=100&&u.mode in listOf("LINE","POINT")&&u.sources.distinct().size==u.sources.size&&u.source !in u.sources&&point(u.source)&&u.sources.all {point(it)}&&u.amount in 1..999&&u.delay in 350..10000&&u.skillMs in 0..60000);if(u.kind==2)require(u.targets.size==u.amount&&u.targets.all {point(it.point)})else require(point(u.a)&&(!u.isLine||point(u.b)&&u.dragMs in 350..10000))}
        cfg.getJSONArray("anchors").let {a->repeat(a.length()){require(point(ScriptAnchor.read(a.getJSONObject(it)).point))}}
        ResourceWorkspace.parse(out.getJSONObject("resource"));val run=out.getJSONObject("run");val limits=run.getJSONArray("limits");require(limits.length()==3);repeat(3){require(limits.getInt(it)>=0&&limits.getInt(it)%(if(it==2)1000 else 100000)==0)};require(run.getInt("count") in 0..1000000)
        out.optJSONObject("deviceSections")?.optJSONObject("speed")?.let {o->o.keys().forEach {require(o.getInt(it) in 50..200)}}
    }
}
