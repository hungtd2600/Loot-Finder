package io.github.lootfinder

import org.junit.Assert.*
import org.junit.Test

class ScriptRulesTest {
    @Test fun fullValuesRespectThresholdAndEquality() {
        val limits=intArrayOf(1400000,1200000,10000)
        assertTrue(ScriptRules.qualifies(listOf(1475000,1280001,10500),limits))
        assertTrue(ScriptRules.qualifies(limits.toList(),limits))
        assertFalse(ScriptRules.qualifies(listOf(1399999,1280001,10500),limits))
        assertFalse(ScriptRules.qualifies(listOf(1475000,-1,10500),limits))
    }
    @Test fun shortagesUsePointOrderAndPartialPointRemainder() {
        val a=ScriptPoint(400,500);val b=ScriptPoint(700,800);val c=ScriptPoint(900,1000)
        val targets=listOf(ScriptTarget(a,2),ScriptTarget(b,1),ScriptTarget(c,1))
        assertEquals(listOf(a,a,b),(0 until 3).map {ScriptRules.spellPoint(targets,it)})
        assertEquals(a,ScriptRules.spellPoint(targets,1))
        assertEquals(c,ScriptRules.spellPoint(targets,3))
        assertNull(ScriptRules.spellPoint(targets,4))
    }
    @Test fun ocrOnlyAcceptsCompleteNumericRows() {
        assertEquals(2187548,FullLootReader.parse("2 187 548"))
        assertEquals(1475000,FullLootReader.parse("1.475.000"))
        assertNull(FullLootReader.parse("1O 000"))
        assertNull(FullLootReader.parse("1475k"))
        assertNull(FullLootReader.parse(""))
    }
    @Test fun explicitPointModeNeverUsesABEvenIfOldEndpointRemains() {
        val point=ScriptUnit("D",0,byteArrayOf(),ScriptPoint(1,1),a=ScriptPoint(2,2),b=ScriptPoint(3,3),mode="POINT")
        assertFalse(point.isLine)
        assertTrue(point.copy(mode="LINE").isLine)
    }
    @Test fun legacyPlacementMigratesByKindAndEndpoints() {
        val a=ScriptPoint(2,2);val b=ScriptPoint(3,3)
        assertTrue(ScriptUnit("D",0,byteArrayOf(),a,a=a,b=b).isLine)
        assertFalse(ScriptUnit("W",0,byteArrayOf(),a,a=a,b=a).isLine)
        assertFalse(ScriptUnit("H",1,byteArrayOf(),a,a=a,b=b).isLine)
        assertFalse(ScriptUnit("S",3,byteArrayOf(),a,a=a,b=b).isLine)
    }
    @Test fun archiveRejectsTraversalAndUnknownFiles() {
        listOf("../data.json","/data.json","images/../data.json","images\\bad.png","data.json/evil","shared_prefs/a.xml","images/abc.png").forEach {assertFalse(it,ArchiveRules.validPath(it))}
        listOf("manifest.json","data.json","resources/profile-2304x1440.bin","images/"+"a".repeat(64)+".png").forEach {assertTrue(it,ArchiveRules.validPath(it))}
    }
}
