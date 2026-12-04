package se.niska.smsbackup.data


import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import se.niska.smsbackup.gmail.TransientException
import se.niska.smsbackup.sync.Stream
import se.niska.smsbackup.sync.StreamResult
import se.niska.smsbackup.sync.SyncReport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val store by lazy {
        AppStore(PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("test.preferences_pb").also { it.delete() } })
    }

    @After fun tearDown() = scope.cancel()

    @Test fun `defaults are all streams on with label SMS`() = runBlocking {
        val s = store.currentSettings()
        assertEquals(Settings(), s)
        assertNull(s.toConfig().ownerEmail)
        assertEquals("SMS", s.toConfig().labelName)
    }

    @Test fun `cursors and threads persist and reset keeps threads`() = runBlocking {
        store.setStreamState(Stream.SMS, 42, setOf(44L, 47L))
        store.setThreadId("+461", "th1")
        assertEquals(42L, store.cursor(Stream.SMS))
        assertEquals(setOf(44L, 47L), store.doneAhead(Stream.SMS))
        assertEquals(0L, store.cursor(Stream.CALLS))
        store.setStreamState(Stream.SMS, 47, emptySet())
        assertEquals(emptySet(), store.doneAhead(Stream.SMS))
        store.setStreamState(Stream.SMS, 42, setOf(44L))
        store.resetCursors()
        assertEquals(0L, store.cursor(Stream.SMS))
        assertEquals(emptySet(), store.doneAhead(Stream.SMS))
        assertEquals("th1", store.threadId("+461"))
    }

    @Test fun `totals grow during the run and report stores errors`() = runBlocking {
        store.addTotals(mapOf(Stream.SMS to 3, Stream.CALLS to 2))
        store.addTotals(mapOf(Stream.SMS to 1))
        store.saveReport(SyncReport(listOf(StreamResult(Stream.SMS, 4))), 1000)
        store.saveReport(SyncReport(listOf(StreamResult(Stream.SMS, 0, error = TransientException("quota")))), 2000)
        val status = store.status.first()
        assertEquals(4L, status.totals[Stream.SMS], "the report does not count the items again")
        assertEquals(2L, status.totals[Stream.CALLS])
        assertEquals(ErrorKind.TEMPORARY, status.errorKind)
        assertEquals(2000L, status.lastRunMillis)
        assertTrue(status.lastError!!.contains("SMS: quota"))
        store.saveReport(SyncReport(listOf(StreamResult(Stream.SMS, 0))), 3000)
        assertNull(store.status.first().lastError)
    }

    @Test fun `blank label falls back to default`() = runBlocking {
        store.setLabel("  ")
        assertEquals("SMS", store.currentSettings().labelName)
        store.setLabel(" Texts ")
        assertEquals("Texts", store.currentSettings().labelName)
    }
}
