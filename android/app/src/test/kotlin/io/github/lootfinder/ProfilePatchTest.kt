package io.github.lootfinder
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class ProfilePatchTest {
 private fun snapshot()=JSONObject("""{"profileId":"p","width":2304,"height":1440,"baseRevision":"r1","config":{"units":[{"dragMs":1000},{"dragMs":2000}]}}""")
 private fun patch(path:String="/config/units/0/dragMs",before:Any=1000,after:Any=3500)=JSONObject().put("format","loot-profile-patch").put("version",1).put("profileId","p").put("width",2304).put("height",1440).put("baseRevision","r1").put("changes",org.json.JSONArray().put(JSONObject().put("path",path).put("before",before).put("after",after)))
 @Test fun editsOnlyTargetAndLeavesSourceUntouched(){val s=snapshot();val out=ProfilePatch.edit(s,patch());assertEquals(3500,out.getJSONObject("config").getJSONArray("units").getJSONObject(0).getInt("dragMs"));assertEquals(1000,s.getJSONObject("config").getJSONArray("units").getJSONObject(0).getInt("dragMs"));assertEquals(2000,out.getJSONObject("config").getJSONArray("units").getJSONObject(1).getInt("dragMs"))}
 @Test fun rejectsStaleOrCrossProfile(){for(k in listOf("profileId","baseRevision","width")){val p=patch().put(k,if(k=="width")1 else "changed");assertThrows(IllegalArgumentException::class.java){ProfilePatch.edit(snapshot(),p)}}}
 @Test fun rejectsWrongBefore(){assertThrows(IllegalArgumentException::class.java){ProfilePatch.edit(snapshot(),patch(before=999))}}
 @Test fun cannotForgeVerificationOrArbitraryPreference(){for(path in listOf("/config/units/0/confirmed","/config/anchors/0/model","/credential","/../foo"))assertThrows(IllegalArgumentException::class.java){ProfilePatch.edit(snapshot(),patch(path))}}
 @Test fun canonicalObjectComparison(){assertTrue(ProfilePatch.same(JSONObject("""{"a":1,"b":2}"""),JSONObject("""{"b":2,"a":1}""")))}
 @Test fun reorderMustBePermutation(){val p=patch("/config/order",org.json.JSONArray("[0,1]"),org.json.JSONArray("[1,0]"));assertEquals(2000,ProfilePatch.edit(snapshot(),p).getJSONObject("config").getJSONArray("units").getJSONObject(0).getInt("dragMs"));assertThrows(IllegalArgumentException::class.java){ProfilePatch.edit(snapshot(),patch("/config/order",org.json.JSONArray("[0,1]"),org.json.JSONArray("[0,0]")))}}
}
