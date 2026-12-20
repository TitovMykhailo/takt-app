package app.takt.logic

import app.takt.Fixtures.event
import app.takt.Fixtures.today
import app.takt.domain.time.Days
import kotlin.test.Test
import kotlin.test.assertEquals

class TikTest {
    @Test
    fun bestStreakRemembersTheLongestRun() {
        val done = listOf(-9, -8, -7, -6, -3, -2, 0).map { event("Дело", 9 * 60, date = Days.shift(today, it), done = true) }
        assertEquals(4, Stats.bestStreak(done, today))
        assertEquals(1, Stats.streak(done, today))
        assertEquals(0, Stats.bestStreak(emptyList(), today))
    }
}
