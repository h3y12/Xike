package com.hzy.xike.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 久坐提醒状态机测试。与桌面版 --selftest 的「久坐提醒」一节逐条对应，
 * 保证两端对「手动开始 / 5 分钟后收起 / 下一轮从站立结束起算」的理解一致。
 *
 * 全部用 epoch 毫秒快进，不真的等一小时，也不需要 Robolectric。
 */
class SedentaryReminderTest {

    private val t0 = 1_700_000_000_000L
    private fun min(n: Long) = n * 60_000L

    @Test
    fun defaultIsOffAndNeverPrompts() {
        val r = SedentaryReminder()
        assertEquals(SedentaryPhase.Disabled, r.phase)
        assertFalse(r.enabled)
        assertEquals(SedentaryEvent.None, r.tick(t0 + min(180)))
    }

    @Test
    fun hiddenUntilDueThenPromptAppears() {
        val r = SedentaryReminder()
        r.configure(true, 60, 5, t0)
        assertEquals(SedentaryPhase.Waiting, r.phase)
        assertEquals(min(60), r.waitRemainingMs(t0))
        assertEquals(SedentaryEvent.None, r.tick(t0 + min(59)))
        assertEquals(SedentaryEvent.PromptDue, r.tick(t0 + min(60)))
        // 提示态不会重复弹，也不会自己偷偷开始站立
        assertEquals(SedentaryEvent.None, r.tick(t0 + min(61)))
        assertEquals(SedentaryPhase.Prompt, r.phase)
        assertEquals(0L, r.standRemainingMs(t0 + min(61)))
    }

    @Test
    fun standingStartsOnlyOnUserActionAndAutoDismisses() {
        val r = SedentaryReminder()
        r.configure(true, 60, 5, t0)
        r.tick(t0 + min(60))
        val t1 = t0 + min(60)

        assertTrue(r.startStanding(t1))
        assertEquals(SedentaryPhase.Standing, r.phase)
        assertEquals(t1 + min(5), r.standEndsAt)
        assertEquals(SedentaryEvent.None, r.tick(t1 + min(5) - 1_000L))
        assertEquals(SedentaryEvent.StandFinished, r.tick(t1 + min(5)))

        // 下一轮从「站立结束」起算，不把站的 5 分钟算进久坐
        assertEquals(SedentaryPhase.Waiting, r.phase)
        assertEquals(t1 + min(5) + min(60), r.nextPromptAt)
        assertFalse(r.startStanding(t1 + min(6)))
    }

    @Test
    fun skipRearmsFromSkipMoment() {
        val r = SedentaryReminder()
        r.configure(true, 60, 5, t0)
        r.tick(t0 + min(60))
        assertTrue(r.skip(t0 + min(60)))
        assertEquals(SedentaryPhase.Waiting, r.phase)
        assertEquals(t0 + min(120), r.nextPromptAt)
    }

    @Test
    fun bothDurationsAreConfigurable() {
        val r = SedentaryReminder()
        r.configure(true, 45, 8, t0)
        assertEquals(45, r.intervalMinutes)
        assertEquals(8, r.standMinutes)
        assertEquals(SedentaryEvent.PromptDue, r.tick(t0 + min(45)))
        r.startStanding(t0 + min(45))
        assertEquals(min(8), r.standRemainingMs(t0 + min(45)))
    }

    @Test
    fun editingWhilePromptOrStandingDoesNotDisturbCurrentRound() {
        val r = SedentaryReminder()
        r.configure(true, 45, 8, t0)
        r.tick(t0 + min(45))
        r.startStanding(t0 + min(45))
        r.configure(true, 90, 10, t0 + min(46))

        assertEquals(SedentaryPhase.Standing, r.phase)
        assertEquals(t0 + min(53), r.standEndsAt)
        r.tick(t0 + min(53))
        assertEquals(min(90), r.waitRemainingMs(t0 + min(53)))
        assertEquals(10, r.standMinutes)
    }

    @Test
    fun turningOffStopsEverything() {
        val r = SedentaryReminder()
        r.configure(true, 60, 5, t0)
        r.configure(false, 60, 5, t0 + min(10))
        assertEquals(SedentaryPhase.Disabled, r.phase)
        assertEquals(SedentaryEvent.None, r.tick(t0 + min(300)))
    }

    @Test
    fun sleepOrSuspendedProcessRearmsSilently() {
        val r = SedentaryReminder()
        r.configure(true, 60, 5, t0)
        val woke = t0 + min(120)
        assertEquals(SedentaryEvent.Rearmed, r.tick(woke, t0))
        assertEquals(SedentaryPhase.Waiting, r.phase)
        assertEquals(woke + min(60), r.nextPromptAt)

        // 已经在等人点「开始站立」时睡过：提示留着，不重排
        r.tick(woke + min(60))
        assertEquals(SedentaryPhase.Prompt, r.phase)
        assertEquals(SedentaryEvent.None, r.tick(t0 + min(300), woke + min(60)))
        assertEquals(SedentaryPhase.Prompt, r.phase)
    }

    @Test
    fun standingKeepsItsDeadlineAcrossSuspension() {
        val r = SedentaryReminder()
        r.configure(true, 60, 5, t0)
        val started = t0 + min(60)
        r.tick(started)
        assertTrue(r.startStanding(started))
        assertEquals(SedentaryEvent.None, r.tick(started + min(3), started))
        assertEquals(min(2), r.standRemainingMs(started + min(3)))
        assertEquals(SedentaryEvent.StandFinished, r.tick(started + min(6), started + min(3)))
    }

    @Test
    fun clampsAndClockText() {
        assertEquals(1, SedentaryReminder.clampInterval(-3))
        assertEquals(240, SedentaryReminder.clampInterval(9999))
        assertEquals(1, SedentaryReminder.clampStand(0))
        assertEquals(60, SedentaryReminder.clampStand(999))
        assertEquals("05:00", SedentaryReminder.formatClock(min(5)))
        assertEquals("04:59", SedentaryReminder.formatClock(min(4) + 59_000L))
        assertEquals("1:00:00", SedentaryReminder.formatClock(min(60)))
        assertEquals("00:00", SedentaryReminder.formatClock(-3_000L))
    }
}
