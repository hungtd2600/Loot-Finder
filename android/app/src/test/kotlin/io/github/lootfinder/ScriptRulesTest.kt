package io.github.lootfinder

import org.junit.Assert.*
import org.junit.Test

class ScriptRulesTest {
    private fun hero(name: String) = ScriptUnit(name,1,byteArrayOf(),ScriptPoint(10,10),a=ScriptPoint(20,20))
    private fun state(count: Int=1, deployed: Boolean=false) = intArrayOf(count,0,if(deployed) 1 else 0,0,1)
    @Test fun groupRetriesOnlyMissingHeroAfterTwoFrameConfirmation() {
        val batch=DeploymentBatch(listOf(hero("A"),hero("B")),0)
        assertNull(batch.observe(listOf(state(),state()),0))
        assertEquals(4,batch.observe(listOf(state(),state()),400)!!.size)
        batch.sent(1000)
        assertNull(batch.observe(listOf(state(deployed=true),state()),1400))
        assertNull(batch.observe(listOf(state(deployed=true),state()),1800))
        val retry=batch.observe(listOf(state(deployed=true),state()),5000)!!
        assertEquals(listOf("Chọn B trong nhóm","Thả B trong nhóm"),retry.map {it.label})
        batch.sent(5500)
        batch.observe(listOf(state(deployed=true),state(deployed=true)),5900)
        batch.observe(listOf(state(deployed=true),state(deployed=true)),6300)
        assertTrue(batch.done)
    }
    @Test fun groupConfirmsActualStationaryTroopsAndOnlyDeploysShortage() {
        val troop=ScriptUnit("W",0,byteArrayOf(),ScriptPoint(10,10),amount=5,a=ScriptPoint(20,20),b=ScriptPoint(20,20))
        val batch=DeploymentBatch(listOf(troop),0)
        batch.observe(listOf(state(5)),0);batch.observe(listOf(state(5)),400);batch.sent(1000)
        batch.observe(listOf(state(2)),1400)
        assertNull(batch.observe(listOf(state(2)),1800))
        val retry=batch.observe(listOf(state(2)),5000)!!
        assertTrue(retry.last().label.contains("còn thiếu 2"))
        batch.sent(5500);batch.observe(listOf(state(0)),5900);batch.observe(listOf(state(0)),6300)
        assertTrue(batch.done)
        assertTrue(batch.notes.any {it.text.contains("đã dùng=5/5")})
    }
    @Test fun unreadableCountAfterGroupIsNeverTreatedAsSuccessOrBlindlyRetried() {
        val troop=ScriptUnit("W",0,byteArrayOf(),ScriptPoint(10,10),amount=1,a=ScriptPoint(20,20),b=ScriptPoint(20,20))
        val batch=DeploymentBatch(listOf(troop),0)
        batch.observe(listOf(state(1)),0);batch.observe(listOf(state(1)),400);batch.sent(1000)
        assertNull(batch.observe(listOf(null),5000))
        assertTrue(batch.done)
        assertTrue(batch.notes.any {it.error && it.text.contains("Không đọc chắc")})
    }
    @Test fun spellBatchStopsAtPointBoundaryAndResumesPartialConsumption() {
        val p=ScriptPoint(100,200);val q=ScriptPoint(300,200)
        val targets=listOf(ScriptTarget(p,3),ScriptTarget(q,2))
        assertEquals(3,ScriptRules.spellBatch(targets,0,5,5)!!.count)
        assertEquals(1,ScriptRules.spellBatch(targets,2,3,3)!!.count)
        assertEquals(p,ScriptRules.spellBatch(targets,2,3,3)!!.target.point)
        assertEquals(q,ScriptRules.spellBatch(targets,3,2,2)!!.target.point)
        assertEquals(1,ScriptRules.spellBatch(targets,0,1,5)!!.count)
        assertNull(ScriptRules.spellBatch(targets,0,0,5))
    }
    @Test fun deviceSpeedScalesWaitsWithoutRemovingMinimumDelay() {
        assertEquals(650L,ScriptRules.actionDelay(650,100))
        assertEquals(433L,ScriptRules.actionDelay(650,150))
        assertEquals(1300L,ScriptRules.actionDelay(650,50))
        assertEquals(150L,ScriptRules.actionDelay(200,200))
    }
    @Test fun heldDragCountsActualBatchAndRejectsUnreadableOrIncreasedCounts() {
        assertEquals(10,ScriptRules.deployedCount(17,7))
        assertEquals(7,ScriptRules.deployedCount(7,0))
        assertEquals(0,ScriptRules.deployedCount(17,17))
        assertNull(ScriptRules.deployedCount(17,18))
        assertNull(ScriptRules.deployedCount(17,-1))
        assertNull(ScriptRules.deployedCount(-1,0))
    }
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
        assertFalse(point.isLine);assertTrue(DeploymentBatch.eligible(point))
        assertTrue(point.copy(mode="LINE").isLine)
        assertFalse(DeploymentBatch.eligible(point.copy(mode="LINE")))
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
