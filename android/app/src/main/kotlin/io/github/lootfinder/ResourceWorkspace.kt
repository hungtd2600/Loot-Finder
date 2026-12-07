package io.github.lootfinder

import android.graphics.Rect
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** Lossless DTO for the currently supported resource calibration format. */
internal object ResourceWorkspace {
    private fun encoded(bytes:ByteArray)=Base64.encodeToString(bytes,Base64.NO_WRAP)
    private fun rects(areas:List<Rect>)=JSONArray(areas.map {JSONArray(listOf(it.left,it.top,it.right,it.bottom))})
    private fun sample(s:ResourceSample)=JSONObject().put("imageId",s.imageId).put("areas",rects(s.areas)).put("answers",JSONArray(s.answers)).put("digits",encoded(s.digits))
    fun json(p:ResourceProfile)=JSONObject().put("width",p.width).put("height",p.height).put("areas",rects(p.areas)).put("button",encoded(p.button)).put("digits",encoded(p.digits)).put("legacyDigits",encoded(p.legacyDigits)).put("mainSample",p.mainSample?.let(::sample)).put("extraSamples",JSONArray(p.extraSamples.map(::sample)))
    private fun digits(o:JSONObject,key:String,max:Int=120):ByteArray {
        val bytes=Base64.decode(o.getString(key),Base64.NO_WRAP);require(bytes.size<=max*Native.DIGIT_RECORD&&bytes.size%Native.DIGIT_RECORD==0)
        require((bytes.indices step Native.DIGIT_RECORD).all {bytes[it] in 0..9});return bytes
    }
    fun areas(o:JSONObject,width:Int,height:Int):List<Rect> {val a=o.getJSONArray("areas");require(a.length()==5);return List(5){i->val r=a.getJSONArray(i);Rect(r.getInt(0),r.getInt(1),r.getInt(2),r.getInt(3)).also {require(!it.isEmpty&&Rect(0,0,width,height).contains(it))}}}
    fun parse(o:JSONObject):ResourceProfile {
        val w=o.getInt("width");val h=o.getInt("height");require(w in 320..8192&&h in 240 until w)
        fun readSample(s:JSONObject):ResourceSample {val id=s.getString("imageId");require(SampleImages.validId(id));val answers=s.getJSONArray("answers");require(answers.length()==3);val text=List(3){answers.getString(it).also {t->require(t.matches(Regex("[0-9]{0,9}")))}};return ResourceSample(id,areas(s,w,h),text,digits(s,"digits",27))}
        val button=Base64.decode(o.getString("button"),Base64.NO_WRAP);require(button.size==Native.BUTTON_BYTES)
        val extras=o.getJSONArray("extraSamples");require(extras.length()<=10000)
        return ResourceProfile(w,h,areas(o,w,h),button,digits(o,"digits"),o.optJSONObject("mainSample")?.let(::readSample),List(extras.length()){readSample(extras.getJSONObject(it))},digits(o,"legacyDigits"))
    }
    fun bytes(p:ResourceProfile):ByteArray=ByteArrayOutputStream().use {stream->DataOutputStream(stream).use {out->
        out.writeInt(1);out.writeInt(p.width);out.writeInt(p.height);p.nativeBounds().forEach(out::writeInt);out.write(p.button);out.writeInt(p.digits.size);out.write(p.digits)
        out.writeInt(1);out.writeInt(p.legacyDigits.size);out.write(p.legacyDigits);out.writeBoolean(p.mainSample!=null);p.mainSample?.write(out);out.writeInt(p.extraSamples.size);p.extraSamples.forEach {it.write(out)}
    };stream.toByteArray()}
}
