package app.takt.domain

import app.takt.Fixtures
import app.takt.data.CalendarRepository
import app.takt.data.MemoryBlobStore
import app.takt.data.MemoryDocumentStore
import app.takt.data.PlatformStorage
import app.takt.domain.time.Days
import app.takt.domain.time.FixedAppClock
import app.takt.platform.PlatformServices
import app.takt.ui.components.AlertState
import app.takt.ui.components.BlobImages
import app.takt.ui.components.ToastState
import app.takt.ui.nav.Navigator
import app.takt.ui.nav.Route
import app.takt.ui.screens.AppModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** Month grid edges and the change of date while the app stays open. */
class DaysTest {
    @Test
    fun februaryYearChangeAndSixRows() {
        assertEquals(28, Days.daysInMonth(LocalDate(2026, 2, 1)))
        assertEquals(29, Days.daysInMonth(LocalDate(2028, 2, 1)))
        assertEquals(LocalDate(2027, 1, 1), Days.shiftMonth(LocalDate(2026, 12, 1), 1))
        assertEquals(LocalDate(2025, 12, 1), Days.shiftMonth(LocalDate(2026, 1, 1), -1))
        // August 2026 starts on Saturday: 5 blanks + 31 days = 6 rows.
        val aug = LocalDate(2026, 8, 1)
        assertEquals(5, Days.leadingBlanks(aug))
        assertEquals(6, (Days.leadingBlanks(aug) + Days.daysInMonth(aug) + 6) / 7)
        // A week across the new year starts on Monday 28.12.2026.
        assertEquals(LocalDate(2026, 12, 28), Days.weekStart(LocalDate(2027, 1, 2)))
    }

    @Test
    fun midnightMovesTodayAndTheShownDay() {
        val clock = FixedAppClock(LocalDateTime(2026, 12, 18, 23, 58), Fixtures.berlin)
        val services = PlatformServices(PlatformStorage(MemoryDocumentStore(), MemoryBlobStore(), "тест"), clock = clock)
        val repo = CalendarRepository(services.storage, { "Europe/Berlin" }, Fixtures::id)
        val m = AppModel(services, repo, CoroutineScope(Dispatchers.Unconfined), Navigator(Route.Day), ToastState(), AlertState(), BlobImages(services.storage.blobs))
        assertEquals(Fixtures.today, m.today)
        clock.advanceMinutes(3)
        m.refreshToday()
        assertEquals(LocalDate(2026, 12, 19), m.today)
        assertEquals(LocalDate(2026, 12, 19), m.day)
        // A day picked by hand stays where it is.
        m.day = LocalDate(2026, 12, 25)
        clock.advanceMinutes(24 * 60)
        m.refreshToday()
        assertEquals(LocalDate(2026, 12, 20), m.today)
        assertEquals(LocalDate(2026, 12, 25), m.day)
    }
}
