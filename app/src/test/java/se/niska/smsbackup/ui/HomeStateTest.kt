package se.niska.smsbackup.ui

import se.niska.smsbackup.data.ErrorKind
import se.niska.smsbackup.data.Settings
import se.niska.smsbackup.data.Status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class HomeStateTest {
    private val ready = Settings(accountEmail = "me@x.se", calendarId = 1)
    private val idle = RunState(running = false, queued = false, done = 0, total = 0)

    @Test fun `steps hide account and calendar when their features are off`() {
        val steps = HomeState.steps(Settings(smsEnabled = false, mmsEnabled = false, callsEnabled = false), true, true)
        assertEquals(setOf(SetupStep.PERMISSIONS, SetupStep.BACKGROUND), steps.keys)
    }

    @Test fun `missing required step shows setup progress, missing background does not block`() {
        val steps = HomeState.steps(ready.copy(accountEmail = null), permissionsOk = true, backgroundOk = false)
        assertEquals(Hero.NeedsSetup(done = 2, total = 4), HomeState.hero(ready, Status(), idle, steps))
        val onlyBattery = HomeState.steps(ready, permissionsOk = true, backgroundOk = false)
        assertIs<Hero.UpToDate>(HomeState.hero(ready, Status(), idle, onlyBattery))
    }

    @Test fun `running wins over everything and gives a fraction`() {
        val steps = HomeState.steps(ready, true, true)
        val hero = HomeState.hero(ready, Status(lastError = "x"), RunState(true, false, 250, 1000), steps)
        assertEquals(0.25f, (hero as Hero.Running).fraction)
        assertNull(Hero.Running(5, 0).fraction)
    }

    @Test fun `queued shows starting, error shows problem with its kind`() {
        val steps = HomeState.steps(ready, true, true)
        assertEquals(Hero.Starting, HomeState.hero(ready, Status(), RunState(false, true, 0, 0), steps))
        assertEquals(Hero.Problem(ErrorKind.SIGN_IN, "SMS: x"),
            HomeState.hero(ready, Status(lastError = "SMS: x", errorKind = ErrorKind.SIGN_IN), idle, steps))
    }

    @Test fun `schedule summary in plain words`() {
        assertEquals("Backs up after each new SMS or call and every hour.", HomeState.scheduleSummary(Settings()))
        assertEquals("Backs up once a day. Only on Wi-Fi.",
            HomeState.scheduleSummary(Settings(instantBackup = false, intervalMinutes = 1440, wifiOnly = true)))
        assertEquals("Automatic backup is off. Use \"Back up now\".",
            HomeState.scheduleSummary(Settings(instantBackup = false, intervalMinutes = 0, wifiOnly = true)))
    }
}
