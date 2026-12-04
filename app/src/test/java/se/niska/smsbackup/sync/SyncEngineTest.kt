package se.niska.smsbackup.sync

import kotlinx.coroutines.test.runTest
import se.niska.smsbackup.calendar.CallEvent
import se.niska.smsbackup.gmail.InsertResult
import se.niska.smsbackup.gmail.TransientException
import se.niska.smsbackup.mime.MessageComposer
import se.niska.smsbackup.model.CallRecord
import se.niska.smsbackup.model.CallType
import se.niska.smsbackup.model.Direction
import se.niska.smsbackup.model.MessageKind
import se.niska.smsbackup.model.SourceRow
import se.niska.smsbackup.model.TextMessage
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncEngineTest {
    class FakeSource<T>(val rows: MutableList<SourceRow<T>> = mutableListOf()) : RowSource<T> {
        val reads = mutableListOf<Long>()
        override fun readAfter(afterId: Long, limit: Int): List<SourceRow<T>> {
            reads += afterId
            return rows.filter { it.id > afterId }.sortedBy { it.id }.take(limit)
        }
        override fun maxId() = rows.maxOfOrNull { it.id } ?: 0
        override fun countAfter(afterId: Long) = rows.count { it.id > afterId }
    }

    class FakeStore : SyncStore {
        val cursors = mutableMapOf<Stream, Long>()
        val ahead = mutableMapOf<Stream, Set<Long>>()
        val threads = mutableMapOf<String, String>()
        override suspend fun cursor(stream: Stream) = cursors[stream] ?: 0
        override suspend fun doneAhead(stream: Stream) = ahead[stream].orEmpty()
        override suspend fun setStreamState(stream: Stream, cursor: Long, doneAhead: Set<Long>) {
            cursors[stream] = cursor
            ahead[stream] = doneAhead
        }
        override suspend fun threadId(conversationKey: String) = threads[conversationKey]
        override suspend fun setThreadId(conversationKey: String, threadId: String) { threads[conversationKey] = threadId }
    }

    class FakeMail : MailSink {
        data class Sent(val raw: String, val labelId: String, val threadId: String?)
        val sent = mutableListOf<Sent>()
        var failAfter = Int.MAX_VALUE
        var labelCalls = 0
        override suspend fun labelId(name: String): String { labelCalls++; return "Label_$name" }
        override suspend fun insert(raw: ByteArray, labelId: String, threadId: String?): InsertResult {
            if (sent.size >= failAfter) throw TransientException("quota")
            sent += Sent(String(raw), labelId, threadId)
            return InsertResult("m${sent.size}", threadId ?: "th${sent.size}")
        }
    }

    private val store = FakeStore()
    private val sms = FakeSource<TextMessage>()
    private val mms = FakeSource<TextMessage>()
    private val calls = FakeSource<CallRecord>()
    private val mail = FakeMail()
    private val events = mutableListOf<Pair<Long, CallEvent>>()

    private fun engine(pageSize: Int = 2) = SyncEngine(
        store, sms, mms, calls,
        contacts = { if (it == "+461") "Anna" else null },
        mail = mail,
        calendar = { id, e -> events += id to e },
        composer = MessageComposer(ZoneOffset.UTC),
        normalizeNumber = { n -> n.filter { it.isDigit() || it == '+' }.replace(Regex("^0"), "+46") },
        pageSize = pageSize,
    )

    private val config = SyncConfig("me@x.se", "SMS", 5L, smsEnabled = true, mmsEnabled = true, callsEnabled = true)

    private fun text(id: Long, number: String = "+461", kind: MessageKind = MessageKind.SMS) =
        SourceRow.Ready(id, TextMessage(kind, id, id * 1000, Direction.INCOMING, listOf(number), null, "msg $id"))

    private fun call(id: Long, type: CallType = CallType.INCOMING) =
        SourceRow.Ready(id, CallRecord(id, id * 1000, 30, "+461", type, null))

    @Test fun `backs up all rows oldest first over several pages and moves cursors`() = runTest {
        sms.rows += listOf(text(3), text(1), text(2), text(5))
        mms.rows += listOf(text(10, kind = MessageKind.MMS))
        calls.rows += listOf(call(7), call(8))
        val report = engine().run(config)

        assertEquals(listOf("msg 1", "msg 2", "msg 3", "msg 5", "msg 10").map { "X-SmsBackup-Id: ${it.removePrefix("msg ")}" },
            mail.sent.map { Regex("X-SmsBackup-Id: \\d+").find(it.raw)!!.value })
        assertEquals(mapOf(Stream.SMS to 5L, Stream.MMS to 10L, Stream.CALLS to 8L), store.cursors)
        assertEquals(listOf(5L, 5L), events.map { it.first })
        assertEquals("Incoming call: Anna", events[0].second.title)
        assertEquals(7, report.total)
        assertTrue(report.errors.isEmpty())
        assertEquals(1, mail.labelCalls)
        assertTrue(mail.sent.all { it.labelId == "Label_SMS" })
    }

    @Test fun `second run sends nothing again`() = runTest {
        sms.rows += listOf(text(1), text(2))
        calls.rows += call(1)
        engine().run(config)
        val report = engine().run(config)
        assertEquals(2, mail.sent.size)
        assertEquals(1, events.size)
        assertEquals(0, report.total)
    }

    @Test fun `failure keeps cursor at last success and next run continues without duplicates`() = runTest {
        sms.rows += listOf(text(1), text(2), text(3))
        calls.rows += call(1)
        mail.failAfter = 2
        val first = engine().run(config)
        assertEquals(2L, store.cursors[Stream.SMS])
        assertIs<TransientException>(first.results.single { it.stream == Stream.SMS }.error)
        assertEquals(1, events.size, "a Gmail error must not stop the calls")

        mail.failAfter = Int.MAX_VALUE
        engine().run(config)
        assertEquals(3, mail.sent.size)
        assertTrue(mail.sent.last().raw.contains("X-SmsBackup-Id: 3"))
    }

    @Test fun `messages of one conversation reuse the gmail thread, others get their own`() = runTest {
        sms.rows += listOf(text(1, "+461"), text(2, "+462"), text(3, "01"))
        engine().run(config)
        assertNull(mail.sent[0].threadId)
        assertNull(mail.sent[1].threadId)
        assertEquals("th1", mail.sent[2].threadId, "0 1 normalizes to +461, same conversation")
    }

    @Test fun `pending row stops the stream without moving past it, skip rows move the cursor`() = runTest {
        sms.rows += listOf(text(1), SourceRow.Skip(2), SourceRow.Pending(3), text(4))
        val report = engine().run(config)
        assertEquals(1, mail.sent.size)
        assertEquals(2L, store.cursors[Stream.SMS])
        assertTrue(report.results.single { it.stream == Stream.SMS }.waiting)

        sms.rows[2] = text(3)
        engine().run(config)
        assertEquals(3, mail.sent.size)
        assertEquals(4L, store.cursors[Stream.SMS])
    }

    @Test fun `blocked calls are not put in the calendar but the cursor moves`() = runTest {
        calls.rows += listOf(call(1, CallType.BLOCKED), call(2, CallType.MISSED))
        engine().run(config)
        assertEquals(listOf("Missed call: Anna"), events.map { it.second.title })
        assertEquals(2L, store.cursors[Stream.CALLS])
    }

    @Test fun `disabled or not configured streams are skipped and keep their cursors`() = runTest {
        sms.rows += text(1)
        calls.rows += call(1)
        val report = engine().run(config.copy(ownerEmail = null, calendarId = null, mmsEnabled = false))
        assertEquals(0, mail.sent.size)
        assertEquals(0, events.size)
        assertTrue(store.cursors.isEmpty())
        assertEquals(listOf("not signed in", "off", "no calendar selected"), report.results.map { it.skippedReason })
        assertEquals(0, mail.labelCalls)
    }

    @Test fun `provider with lower max id than cursor is reported as reset`() = runTest {
        store.cursors[Stream.SMS] = 500
        sms.rows += text(1)
        val report = engine().run(config)
        assertIs<DatabaseResetException>(report.results.single { it.stream == Stream.SMS }.error)
        assertEquals(0, mail.sent.size)
        assertEquals(500L, store.cursors[Stream.SMS])
    }
}

/** Parallel Gmail uploads. Uses virtual time: delays make uploads finish out of order. */
class SyncEngineParallelTest {
    private val store = SyncEngineTest.FakeStore()
    private val sms = SyncEngineTest.FakeSource<TextMessage>()

    /** Fake Gmail where each upload takes [delayOf] ms and can fail one time. */
    private inner class SlowMail(val delayOf: (Long) -> Long) : MailSink {
        val sent = mutableListOf<Long>()
        val threadsUsed = mutableListOf<Pair<Long, String?>>()
        var inFlight = 0
        var maxInFlight = 0
        val failOnce = mutableSetOf<Long>()
        override suspend fun labelId(name: String) = "L"
        override suspend fun insert(raw: ByteArray, labelId: String, threadId: String?): InsertResult {
            val id = Regex("X-SmsBackup-Id: (\\d+)").find(String(raw))!!.groupValues[1].toLong()
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            try {
                kotlinx.coroutines.delay(delayOf(id))
                if (failOnce.remove(id)) throw TransientException("quota")
                sent += id
                threadsUsed += id to threadId
                return InsertResult("m$id", threadId ?: "th$id")
            } finally {
                inFlight--
            }
        }
    }

    private fun engine(mail: MailSink, concurrency: Int = 8) = SyncEngine(
        store, sms, SyncEngineTest.FakeSource(), SyncEngineTest.FakeSource(),
        contacts = { null }, mail = mail, calendar = { _, _ -> },
        composer = MessageComposer(ZoneOffset.UTC), normalizeNumber = { it },
        pageSize = 50, mailConcurrency = concurrency,
    )

    private val config = SyncConfig("me@x.se", "SMS", null, smsEnabled = true, mmsEnabled = false, callsEnabled = false)

    private fun text(id: Long, number: String) =
        SourceRow.Ready(id, TextMessage(MessageKind.SMS, id, id * 1000, Direction.INCOMING, listOf(number), null, "msg $id"))

    @Test fun `uploads run in parallel up to the limit and all items are sent once`() = runTest {
        for (i in 1L..40L) sms.rows += text(i, "+46${i % 10}")
        val mail = SlowMail { 100 + (it * 37) % 90 }
        val report = engine(mail, concurrency = 4).run(config)
        assertEquals(40, report.total)
        assertEquals((1L..40L).toSet(), mail.sent.toSet())
        assertEquals(40, mail.sent.size)
        assertEquals(4, mail.maxInFlight)
        assertEquals(40L, store.cursors[Stream.SMS])
        assertTrue(store.ahead[Stream.SMS].orEmpty().isEmpty())
    }

    @Test fun `one conversation makes exactly one thread, then its messages upload in parallel`() = runTest {
        for (i in 1L..24L) sms.rows += text(i, if (i % 2 == 0L) "+46A" else "+46B")
        val mail = SlowMail { 100 }
        engine(mail).run(config)
        for (parity in listOf(0L, 1L)) {
            val conv = mail.threadsUsed.filter { it.first % 2 == parity }
            assertEquals(12, conv.size)
            val creators = conv.filter { it.second == null }
            assertEquals(1, creators.size, "only one upload makes the thread")
            assertTrue(conv.filter { it.second != null }.all { it.second == "th${creators.single().first}" })
        }
        assertEquals(8, mail.maxInFlight, "after the threads exist, uploads run in parallel")
    }

    @Test fun `failure keeps done-ahead items so the next run sends no duplicates and no gaps`() = runTest {
        for (i in 1L..10L) sms.rows += text(i, "+46$i") // ten different conversations
        val mail = SlowMail { if (it == 3L) 500 else 10 }
        mail.failOnce += 3L
        val first = engine(mail).run(config)
        assertTrue(first.results.single { it.stream == Stream.SMS }.error is TransientException)
        assertEquals(2L, store.cursors[Stream.SMS], "cursor stops before the failed item")
        assertTrue(store.ahead[Stream.SMS]!!.all { it > 3 && it in mail.sent })
        assertEquals(store.ahead[Stream.SMS]!!.size, engine(mail).remaining(Stream.SMS).let { 8 - it })

        engine(mail).run(config)
        assertEquals((1L..10L).toList(), mail.sent.sorted(), "each item exactly once")
        assertEquals(10L, store.cursors[Stream.SMS])
        assertTrue(store.ahead[Stream.SMS].orEmpty().isEmpty())
    }

    @Test fun `remaining counts rows after cursor minus done-ahead`() = runTest {
        for (i in 1L..10L) sms.rows += text(i, "+461")
        store.setStreamState(Stream.SMS, 4, setOf(6L, 7L))
        assertEquals(4, engine(SlowMail { 1 }).remaining(Stream.SMS))
    }
}
