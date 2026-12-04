package se.niska.smsbackup

import android.Manifest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import se.niska.smsbackup.calendar.CalendarRepo
import se.niska.smsbackup.calendar.CallEvent
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CalendarRepoTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

    private val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
    private lateinit var calendar: LocalTestCalendar

    @Before fun setUp() {
        calendar = LocalTestCalendar(resolver)
    }

    @After fun tearDown() = calendar.delete()

    @Test fun listsWritableCalendarAndInsertsEvent() {
        val repo = CalendarRepo(resolver)
        assertTrue(repo.writableCalendars().any { it.id == calendar.id })
        repo.insert(calendar.id, CallEvent("Incoming call: Åsa", "Number: +46701234567", 1_700_000_000_000, 1_700_000_065_000))
        assertEquals(
            listOf(LocalTestCalendar.Row("Incoming call: Åsa", "Number: +46701234567", 1_700_000_000_000, 1_700_000_065_000)),
            calendar.events(),
        )
    }
}
