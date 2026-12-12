package io.github.lootfinder
import org.junit.Assert.*
import org.junit.Test
class CoordinateQueueTest {
 private val p=ScriptPoint(10,20)
 private fun u(kind:Int=0)=ScriptUnit("U",kind,byteArrayOf(),p,a=p,b=p)
 @Test fun retriesOnlyTheLastInterruptedSpellOnceEvenAtEnd() {
  val q=CoordinateQueue(listOf(u(),u(2).copy(targets=MutableList(3){ScriptTarget(ScriptPoint(it,30))})))
  q.completed(0,true)
  assertFalse(q.retryInterruptedSpell(q.drops[0]))
  q.completed(1,true);q.completed(2,true)
  assertFalse(q.retryInterruptedSpell(q.drops[1]))
  assertTrue(q.retryInterruptedSpell(q.drops[2]))
  assertEquals(2,q.current!!.ordinal)
  q.completed(3,true)
  assertFalse(q.retryInterruptedSpell(q.drops[2]))
  q.completed(4,true)
  assertTrue(q.retryInterruptedSpell(q.drops[3]))
  q.completed(5,true)
  assertTrue(q.done)
 }
 @Test fun pointUsesConfiguredTapCountWithoutModels() {
  val q=CoordinateQueue(listOf(u().copy(amount=30)));assertEquals(30,q.drops.size)
  repeat(30) {q.completed(it.toLong(),true)};assertTrue(q.done)
 }
 @Test fun lineIsExactlyOneGesture() {
  val q=CoordinateQueue(listOf(u().copy(mode="LINE",b=ScriptPoint(40,50),amount=30)))
  assertEquals(1,q.drops.size);assertNotNull(q.current!!.to)
  q.completed(0,false);assertTrue(q.done)
 }
 @Test fun skillsReserveDeadlineAndZeroIsImmediatelyDue() {
  val q=CoordinateQueue(listOf(u(1).copy(skillMs=2000),u().copy(mode="LINE",b=p)))
  q.completed(100,true);assertEquals(2100L,q.firstSkill()!!.due)
  assertTrue(q.shouldWait(101,3000));assertFalse(q.shouldWait(101,100))
  q.consumeSkill(q.firstSkill()!!);q.completed(2200,true);assertTrue(q.done)
  val zero=CoordinateQueue(listOf(u(1)));zero.completed(50,true);assertEquals(50L,zero.firstSkill()!!.due)
 }
 @Test fun canceledHeroNeverSchedulesSkillAndSpellSkipsOnlyOnePoint() {
  val q=CoordinateQueue(listOf(u(1)));q.completed(0,false);assertTrue(q.done)
  val s=CoordinateQueue(listOf(u(2).copy(targets=MutableList(11) {ScriptTarget(ScriptPoint(it,30))})))
  repeat(3) {s.completed(0,true)};s.completed(0,false)
  assertEquals(5,s.current!!.ordinal);assertEquals(4,s.current!!.point.x)
 }
 @Test fun simultaneousHeroesAreConsumedOnceInDropOrder() {
  val a=u(1).copy(name="A",skillMs=2000);val b=u(1).copy(name="B",skillMs=2000)
  val q=CoordinateQueue(listOf(a,b));q.completed(100,true);q.completed(100,true)
  val first=q.firstSkill()!!;assertEquals("A",first.unit.name);q.consumeSkill(first)
  assertEquals("B",q.firstSkill()!!.unit.name);q.consumeSkill(q.firstSkill()!!);assertTrue(q.done)
 }
 @Test fun emptyArmyDoesNotBlockAndCanceledLineDoesNotReverse() {
  assertTrue(CoordinateQueue(emptyList()).done)
  val line=u().copy(mode="LINE",b=ScriptPoint(70,80));val next=u().copy(name="next")
  val q=CoordinateQueue(listOf(line,next));q.completed(100,false)
  assertEquals("next",q.current!!.unit.name);assertEquals(2,q.drops.size)
 }
 @Test fun pauseShiftsHeroClockWithoutReplayingCompletedDeployment() {
  val hero=u(1).copy(name="hero",skillMs=2000)
  val line=u().copy(name="line",mode="LINE",b=ScriptPoint(70,80))
  val q=CoordinateQueue(listOf(hero,line));q.completed(100,true)
  // Fake monotonic clock: paused at 600, resumed 60 seconds later.
  q.shiftSkills(60000)
  assertEquals(62100L,q.firstSkill()!!.due)
  assertEquals("line",q.current!!.unit.name)
  assertTrue(q.shouldWait(60600,3000))
  val skill=q.firstSkill()!!;q.consumeSkill(skill)
  q.completed(65100,true);assertTrue(q.done)
 }
 @Test fun interruptedLineAdvancesOnceAndNewConnectionDoesNotResendIt() {
  val q=CoordinateQueue(listOf(u().copy(name="line",mode="LINE",b=ScriptPoint(50,50)),u().copy(name="next")))
  q.completed(3500,false)
  val remaining=q.current
  // A network reconnect has no queue operation: the pending step remains identical.
  assertSame(remaining,q.current);assertEquals("next",q.current!!.unit.name)
  q.completed(4000,true);assertTrue(q.done)
 }
}
