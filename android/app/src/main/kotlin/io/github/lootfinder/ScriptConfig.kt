package io.github.lootfinder

import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

internal data class ScriptPoint(val x: Int, val y: Int) {
    fun json() = JSONArray(listOf(x, y))
    companion object { fun read(a: JSONArray) = ScriptPoint(a.getInt(0), a.getInt(1)) }
}
internal data class ScriptTarget(val point: ScriptPoint, val amount: Int = 1, val delay: Int = 0) {
    fun json() = JSONObject().put("point", point.json()).put("amount", amount).put("delay",delay)
}
internal data class ScriptUnit(
    var name: String, val kind: Int, val model: ByteArray, var source: ScriptPoint,
    var amount: Int = 1, var delay: Int = 650, var a: ScriptPoint? = null,
    var b: ScriptPoint? = null, var image: String? = null,
    val targets: MutableList<ScriptTarget> = mutableListOf(),
    val sources: MutableList<ScriptPoint> = mutableListOf(),
    val sample: SampleRegion? = null,
    var dragMs: Int = 1650,
    var mode: String = if(kind==0 && a!=b) "LINE" else "POINT",
    val sampleId: String = java.util.UUID.nameUUIDFromBytes((kind.toString()+":"+name).toByteArray()).toString(),
    var confirmed: Boolean = true,
    var verifiedImage: String? = null,
) {
    val isLine get()=kind==0 && mode=="LINE"
    fun json() = JSONObject().put("name", name).put("kind", kind)
        .put("model", Base64.encodeToString(model, Base64.NO_WRAP)).put("source", source.json())
        .put("amount", amount).put("delay", delay).put("a", a?.json()).put("b", b?.json())
        .put("image", image).put("targets", JSONArray(targets.map { it.json() }))
        .put("sources", JSONArray(sources.map {it.json()}))
        .put("sample",sample?.encode()).put("dragMs",dragMs).put("mode",mode).put("sampleId",sampleId).put("confirmed",confirmed).put("verifiedImage",verifiedImage)
    companion object {
        fun read(o: JSONObject) = ScriptUnit(o.getString("name"), o.getInt("kind"),
            Base64.decode(o.getString("model"), Base64.NO_WRAP), ScriptPoint.read(o.getJSONArray("source")),
            o.getInt("amount"), o.getInt("delay"), o.optJSONArray("a")?.let(ScriptPoint::read),
            o.optJSONArray("b")?.let(ScriptPoint::read), o.optString("image").takeIf { SampleImages.validId(it) },
            o.getJSONArray("targets").let { rows -> MutableList(rows.length()) { i -> rows.getJSONObject(i).let {
                ScriptTarget(ScriptPoint.read(it.getJSONArray("point")), it.getInt("amount"),it.optInt("delay",0)) } } },
            o.optJSONArray("sources")?.let {rows -> MutableList(rows.length()) {ScriptPoint.read(rows.getJSONArray(it))}} ?: mutableListOf(),
            SampleRegion.decode(o.optString("sample")),o.optInt("dragMs",1650),
            o.optString("mode",if(o.getInt("kind")==0 && o.optJSONArray("a")?.toString()!=o.optJSONArray("b")?.toString()) "LINE" else "POINT"),
            o.optString("sampleId",java.util.UUID.nameUUIDFromBytes((o.getInt("kind").toString()+":"+o.getString("name")).toByteArray()).toString()),
            o.optBoolean("confirmed",true),o.optString("verifiedImage").takeIf {SampleImages.validId(it)})
    }
}
internal data class ScriptAnchor(val key: String, val label: String, val region: SampleRegion,
    val model: ByteArray, var point: ScriptPoint, var confirmed: Boolean = false, var verifiedImage: String? = null) {
    fun json() = JSONObject().put("key", key).put("label", label).put("region", region.encode())
        .put("model", Base64.encodeToString(model, Base64.NO_WRAP)).put("point", point.json()).put("confirmed", confirmed).put("verifiedImage",verifiedImage)
    companion object {
        fun read(a: JSONObject)=ScriptAnchor(a.getString("key"),a.getString("label"),
            requireNotNull(SampleRegion.decode(a.getString("region"))),Base64.decode(a.getString("model"),Base64.NO_WRAP),
            ScriptPoint.read(a.getJSONArray("point")),a.getBoolean("confirmed"),a.optString("verifiedImage").takeIf {SampleImages.validId(it)})
    }
}
internal class ScriptConfig(val context: Context, val profileId: String = BattleProfiles(context).selected) {
    private val store = AppData.get(context).section("configs")
    val size = requireNotNull(DeviceCalibration.landscape(context))
    val key = "${size.x}x${size.y}:$profileId"
    val anchors = mutableListOf<ScriptAnchor>()
    val units = mutableListOf<ScriptUnit>()
    var up = (size.y * .30).toInt()
    var left = (size.x * .40).toInt()
    var down = (size.y * .14).toInt()
    var settle = 2500
    var readTimeout = 15000
    init {
        val saved = store.getString(key, null)
        if (saved == null) migrate() else {
            val o = JSONObject(saved)
            require(o.getInt("version") == 1)
            val rows = o.getJSONArray("anchors")
            repeat(rows.length()) {anchors.add(ScriptAnchor.read(rows.getJSONObject(it)))}
            val army = o.getJSONArray("units")
            repeat(army.length()) { units.add(ScriptUnit.read(army.getJSONObject(it))) }
            up = o.getInt("up"); left = o.getInt("left"); down = o.getInt("down")
            settle = o.getInt("settle"); readTimeout = o.getInt("readTimeout")
        }
        val library=ScriptLibrary(context,size)
        val popups=AppData.get(context).section("popups").getString("${size.x}x${size.y}",null)
        if(popups!=null) {
            val rows=JSONArray(popups)
            repeat(rows.length()) {i -> val a=ScriptAnchor.read(rows.getJSONObject(i));anchors.removeAll {it.key==a.key};anchors.add(a)}
        }
        units.forEachIndexed { i,u ->
            library.save(u,onlyIfMissing=true)
            library.entry(u)?.let {units[i]=u.copy(name=it.name,model=it.model,sample=it.sample ?: u.sample,confirmed=it.confirmed,verifiedImage=it.verifiedImage)}
        }
    }
    private fun migrate() {
        val shared=store.all.entries.firstOrNull {it.key.startsWith("${size.x}x${size.y}:") && it.value is String}?.value as? String
        if(shared!=null) runCatching {JSONObject(shared).getJSONArray("anchors").let {rows->repeat(rows.length()) {anchors.add(ScriptAnchor.read(rows.getJSONObject(it)))}}}
        val device = DeviceCalibration(context, size)
        Marker.entries.filter { it != Marker.CARD }.forEach { marker ->
            if(anchors.any {it.key==marker.name}) return@forEach
            val region = device.region(marker) ?: return@forEach
            val model = device.model(marker) ?: return@forEach
            anchors.add(ScriptAnchor(marker.name, marker.label, region, model,
                ScriptPoint(region.bounds.centerX(), region.bounds.centerY())))
        }
        ResourceProfile.read(context, size)?.takeIf {anchors.none {it.key=="NEXT"}}?.let { p -> p.mainSample?.let {
            anchors.add(ScriptAnchor("NEXT", "Tiếp theo", SampleRegion(it.imageId, p.next), p.button,
                ScriptPoint(p.next.centerX(), p.next.centerY())))
        } }
        val search = LegacyRosterReader(context, profileId)
        fun add(name: String, hero: Boolean) {
            val sample = search.sampleRegion(name, hero)
            val model = search.model(name, hero) ?: ByteArray(0)
            units.add(ScriptUnit(name, if (hero) 1 else if (search.isSiege(name)) 3 else 0,
                model, sample?.let {ScriptPoint(it.bounds.centerX(),it.bounds.centerY())} ?: ScriptPoint(-1,-1),
                amount=if(hero || search.isSiege(name)) 1 else 999,
                image = sample?.imageId,sample=sample))
        }
        (listOf(search.troop) + search.extras).filter { it.isNotBlank() }.distinct().forEach { add(it, false) }
        if (search.heroes) search.selectedHeroes.forEach { add(it, true) }
        val spells=AppData.get(context).section("legacy_spells")
        val region=SampleRegion.decode(spells.getString("totem_sample_region",null))
        val model=runCatching {Base64.decode(spells.getString("totem_sample",""),Base64.NO_WRAP)}.getOrDefault(ByteArray(0))
        val maximum=spells.getInt(BattleProfiles.prefix(profileId)+"totem_maximum",0)
        if(region!=null && maximum>0 && model.size==Native.BUTTON_BYTES) units.add(ScriptUnit("Thần chú vật tổ",2,model,ScriptPoint(region.bounds.centerX(),region.bounds.centerY()),maximum,image=region.imageId,sample=region))
    }
    fun save() {
        check(store.edit().putString(key, JSONObject().put("version", 1)
            .put("anchors", JSONArray(anchors.map { it.json() })).put("units", JSONArray(units.map { it.json() }))
            .put("up", up).put("left", left).put("down", down).put("settle", settle)
            .put("readTimeout", readTimeout).toString()).commit())
        check(AppData.get(context).section("popups").edit()
            .putString("${size.x}x${size.y}",JSONArray(anchors.filter {it.key.startsWith("POPUP_")}.map {it.json()}).toString()).commit())
    }
    fun missing(): List<String> = buildList {
        if(android.os.Build.VERSION.SDK_INT<30) add("Android 11 trở lên cho chụp qua trợ năng")
        if (ResourceProfile.read(context, this@ScriptConfig.size) == null) add("Mẫu tài nguyên")
        else if(!AppData.get(context).section("readiness").getBoolean("resources:${this@ScriptConfig.size.x}x${this@ScriptConfig.size.y}",true)) add("Xác nhận tài nguyên trên ảnh thứ hai")
        for (key in listOf("BATTLE", "FIND", "ATTACK", "PREVIEW", "NEXT", "RETURN", "ACTIVE", "SURRENDER", "COOLDOWN", "SEARCH_ERROR", "ERROR_RETURN")) {
            if (anchors.none { it.key == key && it.confirmed && it.model.size==Native.BUTTON_BYTES && valid(it.point) }) add("Điểm và mẫu ${Marker.entries.firstOrNull {it.name==key}?.label ?: key}")
        }
        if (DeviceCalibration(context, this@ScriptConfig.size).region(Marker.CARD) == null) add("Thanh quân")
        else if(!AppData.get(context).section("readiness").getBoolean("card:${this@ScriptConfig.size.x}x${this@ScriptConfig.size.y}",true)) add("Xác nhận ô thanh quân trên ảnh thứ hai")
        if (units.none { it.kind == 0 }) add("Quân chính")
        anchors.filter {it.key.startsWith("POPUP_") && !it.confirmed}.forEach {add("Điểm và mẫu đóng ${it.label}")}
        if (RunSettings(context,profileId).useSpeed && anchors.none {it.key=="SPEED" && it.confirmed}) add("Điểm và mẫu 1x")
        units.forEach { u ->
            if(!u.confirmed) add("Xác nhận mẫu ${u.name}")
            if(u.sources.any {!valid(it)} || u.sources.distinct().size!=u.sources.size || u.source in u.sources) add("Ô nguồn bổ sung ${u.name}")
            if (u.model.size != Native.BUTTON_BYTES || !valid(u.source)) add("Ô chọn ${u.name}")
            if (u.kind == 2) {
                if (u.targets.isEmpty() || u.targets.any { !valid(it.point) || it.amount !in 1..999 || (it.delay!=0 && it.delay !in 350..10000) }) add("Điểm phép ${u.name}")
            } else if (u.a?.let(::valid) != true || (u.isLine && u.b?.let(::valid) != true)) add("Đường thả ${u.name}")
            if (u.amount !in 1..999 || u.delay !in 350..10000) add("Số lượng/thời gian ${u.name}")
            if (u.isLine && u.dragMs !in 350..10000) add("Thời gian kéo ${u.name}")
        }
        if (up !in 0 until this@ScriptConfig.size.y || left !in 0 until this@ScriptConfig.size.x || down !in 0 until this@ScriptConfig.size.y || settle !in 500..30000 || readTimeout !in 3000..60000) add("Camera/thời gian")
    }
    fun valid(p: ScriptPoint) = p.x in 0 until size.x && p.y in 0 until size.y
    fun anchor(key: String) = anchors.firstOrNull { it.key == key }
}
