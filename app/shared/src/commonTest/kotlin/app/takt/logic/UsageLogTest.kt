package app.takt.logic

import app.takt.data.CalendarCodec
import app.takt.domain.model.CalendarData
import app.takt.domain.model.UserSettings
import app.takt.domain.model.Usage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UsageLogTest {
    @Test
    fun retentionIsKnownOnlyOnceTheDayHasCome() {
        var u = UsageLog.opened(Usage(), 100, 1_000)
        assertNull(UsageLog.returned(u, 1, 100))
        u = UsageLog.opened(u, 101, 2_000)
        assertEquals(true, UsageLog.returned(u, 1, 101))
        assertEquals(false, UsageLog.returned(u, 7, 110))
        assertNull(UsageLog.returned(u, 30, 110))
        // Opening twice a day counts one day; the first launch is kept.
        assertEquals(listOf(100, 101), UsageLog.opened(u, 101, 3_000).days)
        assertEquals(1_000, u.firstAt)
    }

    @Test
    fun timeToTheFirstPlanIsTakenOnce() {
        var u = UsageLog.opened(Usage(), 100, 1_000)
        u = UsageLog.planSaved(u, 1_090)
        u = UsageLog.planSaved(u, 5_000)
        assertEquals(90, u.firstPlanSeconds)
        assertEquals(2, u.plansSaved)
    }

    @Test
    fun theNumbersNeverLeaveTheDevice() {
        val u = Usage(firstAt = 5, days = listOf(1, 2), phrases = 9, plansSaved = 3)
        val data = CalendarData(settings = UserSettings(usage = u))
        val shared = CloudMerge.shared(data)
        assertEquals(Usage(), shared.settings.usage)
        val backup = Backup.encode(data, emptyMap(), "t")
        assertFalse("\"phrases\":9" in backup)
        // Merging with another device keeps this device's own numbers.
        assertEquals(u, CloudMerge.merge(data, data, CalendarData()).settings.usage)
        assertTrue("\"usage\"" in CalendarCodec.encode(data))
    }

    @Test
    fun cleanShareNeedsEnoughPlans() {
        assertNull(UsageLog.cleanShare(Usage(plansSaved = 4)))
        assertEquals(80, UsageLog.cleanShare(Usage(plansSaved = 10, corrections = 2)))
    }
}
