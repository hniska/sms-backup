package se.niska.smsbackup

import android.Manifest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import se.niska.smsbackup.data.AppStore
import se.niska.smsbackup.sync.Stream
import se.niska.smsbackup.sync.StreamResult
import se.niska.smsbackup.sync.SyncReport

/**
 * Puts demo data in the app for the README screenshots (scripts/readme-screenshots.sh).
 * It runs only with the argument demoData=true, so normal test runs skip it.
 * All data is fake: no real account, numbers or names.
 */
@RunWith(AndroidJUnit4::class)
class ReadmeDemoData {
    @get:Rule val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.READ_SMS, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
        Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR, Manifest.permission.POST_NOTIFICATIONS,
    )

    @Test fun writeDemoData(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("demoData") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val email = "alex@example.com"
        val calendar = LocalTestCalendar(context.contentResolver, accountName = email, displayName = "Calls")

        val store = AppStore(context)
        store.setAccount(email)
        store.setCalendar(calendar.id, "Calls ($email)")
        store.addTotals(mapOf(Stream.SMS to 14_826, Stream.MMS to 912, Stream.CALLS to 2_307))
        store.saveReport(
            SyncReport(listOf(StreamResult(Stream.SMS, 3), StreamResult(Stream.MMS, 0), StreamResult(Stream.CALLS, 1))),
            System.currentTimeMillis() - 4 * 60_000,
        )
        Unit
    }
}
