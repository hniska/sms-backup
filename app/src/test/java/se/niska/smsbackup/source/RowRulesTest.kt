package se.niska.smsbackup.source

import se.niska.smsbackup.model.Direction
import se.niska.smsbackup.source.RowRules.Decision
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class RowRulesTest {
    private val now = 1_000_000_000_000L
    private val hour = 3_600_000L

    @Test fun `sms inbox and sent are backed up, drafts and failed are skipped`() {
        assertEquals(Decision.Backup(Direction.INCOMING), RowRules.sms(1, now, now))
        assertEquals(Decision.Backup(Direction.OUTGOING), RowRules.sms(2, now, now))
        assertEquals(Decision.Skip, RowRules.sms(3, now, now))
        assertEquals(Decision.Skip, RowRules.sms(5, now, now))
    }

    @Test fun `sms in outbox or queue waits, but not forever`() {
        assertEquals(Decision.Wait, RowRules.sms(4, now - hour, now))
        assertEquals(Decision.Wait, RowRules.sms(6, now - hour, now))
        assertEquals(Decision.Skip, RowRules.sms(4, now - 25 * hour, now))
    }

    @Test fun `mms notification that is not downloaded is skipped, outbox waits`() {
        assertEquals(Decision.Skip, RowRules.mms(1, 130, now, now))
        assertEquals(Decision.Backup(Direction.INCOMING), RowRules.mms(1, 132, now, now))
        assertEquals(Decision.Backup(Direction.OUTGOING), RowRules.mms(2, 128, now, now))
        assertEquals(Decision.Wait, RowRules.mms(4, 128, now, now))
        assertEquals(Decision.Skip, RowRules.mms(3, 128, now, now))
    }

    @Test fun `own address placeholders`() {
        assertTrue(RowRules.isOwnPlaceholder("insert-address-token"))
        assertTrue(RowRules.isOwnPlaceholder(null))
        assertFalse(RowRules.isOwnPlaceholder("+46701234567"))
    }
}
