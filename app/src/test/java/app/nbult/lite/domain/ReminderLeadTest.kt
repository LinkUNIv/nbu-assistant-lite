package app.nbult.lite.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 课前提醒排哪几档。
 *
 * 0.39.6 起两档各配各的值，不再"第二档取一半"。这里钉住三条容易出错的规则：
 * 关掉第二档只排一条、两档相等或更大时不排第二条（否则同一分钟连响），越界值会被夹住。
 */
class ReminderLeadTest {

    @Test
    fun `默认 30 与 15 各排一条`() {
        assertEquals(
            listOf(30, 15),
            ReminderPlanner.leadsToSchedule(
                firstMinutes = ReminderPlanner.DEFAULT_LEAD_MINUTES,
                secondEnabled = true,
                secondMinutes = ReminderPlanner.DEFAULT_SECOND_MINUTES
            )
        )
    }

    @Test
    fun `关掉再提醒一次就只排第一档`() {
        assertEquals(
            listOf(30),
            ReminderPlanner.leadsToSchedule(firstMinutes = 30, secondEnabled = false, secondMinutes = 15)
        )
    }

    @Test
    fun `第二档必须严格早于第一档`() {
        // 相等 → 同一分钟连响两次；更大 → 变成"第一档之前还有一档"，都不该排
        assertEquals(listOf(30), ReminderPlanner.leadsToSchedule(30, true, 30))
        assertEquals(listOf(30), ReminderPlanner.leadsToSchedule(30, true, 45))
        assertEquals(listOf(10, 5), ReminderPlanner.leadsToSchedule(10, true, 5))
    }

    @Test
    fun `越界值被夹到合法范围`() {
        assertEquals(5 * 60_000L, ReminderPlanner.leadMillis(0))
        assertEquals(60 * 60_000L, ReminderPlanner.leadMillis(999))
        assertEquals(30 * 60_000L, ReminderPlanner.leadMillis(30))
    }
}
