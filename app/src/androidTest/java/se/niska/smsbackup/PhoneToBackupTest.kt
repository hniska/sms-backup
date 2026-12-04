package se.niska.smsbackup

import android.Manifest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import se.niska.smsbackup.calendar.CalendarRepo
import se.niska.smsbackup.mime.MessageComposer
import se.niska.smsbackup.source.CallLogReader
import se.niska.smsbackup.source.ContactResolver
import se.niska.smsbackup.source.MmsReader
import se.niska.smsbackup.source.NumberNormalizer
import se.niska.smsbackup.source.SmsReader
import se.niska.smsbackup.sync.Stream
import se.niska.smsbackup.sync.SyncConfig
import se.niska.smsbackup.sync.SyncEngine
import java.time.ZoneId
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Runs the real phone readers and the real calendar with a fake Gmail.
 * scripts/e2e-emulator.sh first puts SMS and calls on the emulator and gives their markers as arguments.
 */
@RunWith(AndroidJUnit4::class)
class PhoneToBackupTest {
    @get:Rule val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.READ_SMS, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
        Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR,
    )

    private val args = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private lateinit var calendar: LocalTestCalendar

    @Before fun setUp() {
        calendar = LocalTestCalendar(resolver)
    }

    @After fun tearDown() = calendar.delete()

    private fun engine(store: MemoryStore, mail: CapturingMail) = SyncEngine(
        store, SmsReader(resolver), MmsReader(resolver), CallLogReader(resolver), ContactResolver(resolver),
        mail, CalendarRepo(resolver), MessageComposer(ZoneId.systemDefault()), NumberNormalizer(context),
    )

    private fun decodedBody(raw: String): String {
        val b64 = raw.substringAfter("Content-Transfer-Encoding: base64\r\n\r\n").substringBefore("\r\n--").replace("\r\n", "")
        return String(Base64.getDecoder().decode(b64), Charsets.UTF_8)
    }

    @Test fun smsAndCallsFromThePhoneEndUpInMailAndCalendar() = runBlocking {
        val smsMarker = args.getString("smsMarker")
        val smsNumber = args.getString("smsNumber")
        val callNumber = args.getString("callNumber")
        assumeTrue("Run scripts/e2e-emulator.sh to give test data", smsMarker != null && smsNumber != null && callNumber != null)

        val store = MemoryStore()
        val mail = CapturingMail()
        val config = SyncConfig("me@example.com", "SMS", calendar.id, smsEnabled = true, mmsEnabled = true, callsEnabled = true)
        val report = engine(store, mail).run(config)
        assertTrue(report.errors.isEmpty(), "errors: ${report.errors}")

        // SMS: the injected messages are in Gmail format, in one thread, with the right headers.
        val ours = mail.messages.filter { decodedBody(it.first).contains(smsMarker!!) }
        assertEquals(2, ours.size, "two SMS with the marker")
        val digits = smsNumber!!.filter { it.isDigit() }
        ours.forEach { (raw, _) ->
            assertTrue(raw.contains("X-SmsBackup-Type: sms"))
            assertTrue(raw.contains("X-SmsBackup-Direction: incoming"))
            assertTrue(Regex("From: .*$digits@sms\\.invalid>").containsMatchIn(raw), raw.substringBefore("\r\n\r\n"))
            assertTrue(raw.contains("To: <me@example.com>"))
        }
        // Earlier SMS from the same number can exist (earlier runs), so the thread may exist already.
        val firstThread = ours[0].second ?: "th${mail.messages.indexOf(ours[0]) + 1}"
        assertEquals(firstThread, ours[1].second, "second SMS joins the thread of the first")
        assertTrue(ours.any { decodedBody(it.first).contains("åäö") }, "UTF-8 text is kept")

        // Calls: an event for the injected call.
        val events = calendar.events()
        assertTrue(events.any { it.description.contains(callNumber!!.filter(Char::isDigit)) }, "events: $events")
        assertTrue(events.all { it.end > it.start })

        // A second run finds nothing new.
        val before = mail.messages.size to calendar.events().size
        val again = engine(store, mail).run(config)
        assertEquals(0, again.total)
        assertEquals(before, mail.messages.size to calendar.events().size)
        assertTrue(store.cursors[Stream.SMS]!! > 0 && store.cursors[Stream.CALLS]!! > 0)
    }
}
