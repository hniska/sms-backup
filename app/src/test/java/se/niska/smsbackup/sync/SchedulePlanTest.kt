package se.niska.smsbackup.sync

import se.niska.smsbackup.data.Settings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SchedulePlanTest {
    @Test fun `defaults are hourly, instant on, any network`() {
        val plan = SchedulePlan.from(Settings())
        assertEquals(60L, plan.periodicMinutes)
        assertTrue(plan.observeChanges)
        assertFalse(plan.wifiOnly)
    }

    @Test fun `interval off removes periodic work`() {
        assertNull(SchedulePlan.from(Settings(intervalMinutes = 0)).periodicMinutes)
    }

    @Test fun `interval is never shorter than the Android minimum of 15 minutes`() {
        assertEquals(15L, SchedulePlan.from(Settings(intervalMinutes = 5)).periodicMinutes)
    }

    @Test fun `instant off and wifi only are passed on`() {
        val plan = SchedulePlan.from(Settings(instantBackup = false, wifiOnly = true))
        assertFalse(plan.observeChanges)
        assertTrue(plan.wifiOnly)
    }

    @Test fun `interval choices have readable names`() {
        assertEquals(listOf("Every 15 minutes", "Every hour", "Every 6 hours", "Once a day", "Off"),
            SchedulePlan.INTERVAL_CHOICES.map { SchedulePlan.intervalName(it) })
    }
}
