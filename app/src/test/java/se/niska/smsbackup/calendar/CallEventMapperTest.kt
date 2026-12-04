package se.niska.smsbackup.calendar

import se.niska.smsbackup.model.CallRecord
import se.niska.smsbackup.model.CallType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CallEventMapperTest {
    private fun call(type: CallType, duration: Long = 125, number: String = "+46701234567", cached: String? = null) =
        CallRecord(1, 1_700_000_000_000, duration, number, type, cached)

    @Test fun `incoming call uses contact name and real duration`() {
        val e = CallEventMapper.map(call(CallType.INCOMING), "Anna")!!
        assertEquals("Incoming call: Anna", e.title)
        assertEquals(1_700_000_000_000, e.startMillis)
        assertEquals(1_700_000_125_000, e.endMillis)
        assertEquals("Number: +46701234567\nType: Incoming call\nDuration: 2:05", e.description)
    }

    @Test fun `missed call without duration lasts one minute`() {
        val e = CallEventMapper.map(call(CallType.MISSED, duration = 0), null)!!
        assertEquals("Missed call: +46701234567", e.title)
        assertEquals(60_000, e.endMillis - e.startMillis)
    }

    @Test fun `cached call log name is used when contact is unknown, private number is named`() {
        assertEquals("Outgoing call: Bob", CallEventMapper.map(call(CallType.OUTGOING, cached = "Bob"), null)!!.title)
        assertEquals("Rejected call: Private number", CallEventMapper.map(call(CallType.REJECTED, number = ""), null)!!.title)
    }

    @Test fun `blocked call gives no event`() {
        assertNull(CallEventMapper.map(call(CallType.BLOCKED), "Spam"))
    }

    @Test fun `long durations show hours`() {
        assertEquals("1:01:01", CallEventMapper.formatDuration(3661))
        assertEquals("0:00", CallEventMapper.formatDuration(-5))
    }
}
