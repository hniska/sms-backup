package se.niska.smsbackup.mime

import se.niska.smsbackup.model.Attachment
import se.niska.smsbackup.model.Direction
import se.niska.smsbackup.model.MessageKind
import se.niska.smsbackup.model.TextMessage
import java.time.ZoneId
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MimeTest {
    private val zone = ZoneId.of("Europe/Stockholm")
    private val composer = MessageComposer(zone)
    private val names = mapOf("+46701234567" to "Åsa Öberg", "+46709999999" to "Bob")
    private val nameOf: (String) -> String? = { names[it] }

    private fun sms(
        body: String = "Hej! Ska vi ses på fredag? 🎉",
        direction: Direction = Direction.INCOMING,
        recipients: List<String> = listOf("+46701234567"),
        attachments: List<Attachment> = emptyList(),
    ) = TextMessage(
        kind = if (attachments.isEmpty()) MessageKind.SMS else MessageKind.MMS,
        id = 42,
        dateMillis = 1_700_000_000_000, // 2023-11-14 23:13:20 CET
        direction = direction,
        recipients = recipients,
        sender = null,
        body = body,
        attachments = attachments,
    )

    private fun compose(m: TextMessage) =
        String(composer.compose(m, "me@example.com", Conversation.key(m.recipients) { it }, nameOf), Charsets.US_ASCII)

    private fun headerBlock(raw: String) = raw.substringBefore("\r\n\r\n")

    private fun unfoldedHeader(raw: String, name: String): String =
        Regex("(?m)^$name: (.*(?:\r\n[ \t].*)*)").find(headerBlock(raw))!!.groupValues[1].replace(Regex("\r\n[ \t]"), " ")

    private fun decodeWords(value: String): String =
        Regex("=\\?UTF-8\\?B\\?([^?]*)\\?=").findAll(value)
            .map { it.groupValues[1] }
            .fold(ByteArray(0)) { acc, b64 -> acc + Base64.getDecoder().decode(b64) }
            .toString(Charsets.UTF_8)

    @Test
    fun `incoming sms has contact as sender, owner as receiver and correct date`() {
        val raw = compose(sms())
        val from = unfoldedHeader(raw, "From")
        assertEquals("Åsa Öberg", decodeWords(from))
        assertTrue(from.endsWith("<+46701234567@sms.invalid>"))
        assertEquals("<me@example.com>", unfoldedHeader(raw, "To"))
        assertEquals("Tue, 14 Nov 2023 23:13:20 +0100", unfoldedHeader(raw, "Date"))
        assertEquals("<sms-42-1700000000000@sms-backup.local>", unfoldedHeader(raw, "Message-ID"))
    }

    @Test
    fun `outgoing sms has owner as sender`() {
        val raw = compose(sms(direction = Direction.OUTGOING))
        assertEquals("<me@example.com>", unfoldedHeader(raw, "From"))
        assertTrue(unfoldedHeader(raw, "To").endsWith("<+46701234567@sms.invalid>"))
        assertEquals("outgoing", unfoldedHeader(raw, "X-SmsBackup-Direction"))
    }

    @Test
    fun `utf8 body and subject survive round trip`() {
        val raw = compose(sms())
        assertEquals("SMS with Åsa Öberg", decodeWords(unfoldedHeader(raw, "Subject")))
        val body = raw.substringAfter("\r\n\r\n").replace("\r\n", "")
        assertEquals("Hej! Ska vi ses på fredag? 🎉", String(Base64.getDecoder().decode(body), Charsets.UTF_8))
        assertContains(headerBlock(raw), "Content-Type: text/plain; charset=UTF-8")
    }

    @Test
    fun `output is pure ascii with crlf lines of max 998 chars and encoded words of max 75`() {
        val longName = "Ö".repeat(200)
        val raw = String(
            composer.compose(sms(body = "x".repeat(5000)), "me@example.com", "k") { longName },
            Charsets.US_ASCII,
        )
        assertTrue(raw.all { it.code < 128 })
        assertFalse(Regex("(?<!\r)\n").containsMatchIn(raw), "bare LF found")
        raw.split("\r\n").forEach { assertTrue(it.length <= 998) }
        Regex("=\\?UTF-8\\?B\\?[^?]*\\?=").findAll(raw).forEach { assertTrue(it.value.length <= 75, it.value) }
        assertEquals("SMS with $longName", decodeWords(unfoldedHeader(raw, "Subject")))
    }

    @Test
    fun `same conversation gives same subject and thread headers, independent of number order`() {
        val a = compose(sms(recipients = listOf("+46701234567", "+46709999999")))
        val b = compose(sms(recipients = listOf("+46709999999", "+46701234567")))
        assertEquals(unfoldedHeader(a, "References"), unfoldedHeader(b, "References"))
        assertEquals(unfoldedHeader(a, "References"), unfoldedHeader(a, "In-Reply-To"))
        val c = compose(sms(recipients = listOf("+46700000000")))
        assertTrue(unfoldedHeader(a, "References") != unfoldedHeader(c, "References"))
    }

    @Test
    fun `header injection in names is removed`() {
        val raw = String(
            composer.compose(sms(), "me@example.com", "k") { "Evil\r\nBcc: x@y.z" },
            Charsets.US_ASCII,
        )
        assertFalse(Regex("(?m)^Bcc:").containsMatchIn(raw))
    }

    @Test
    fun `mms with attachment is multipart with base64 attachment`() {
        val png = ByteArray(300) { it.toByte() }
        val raw = compose(sms(body = "Titta!", attachments = listOf(Attachment("image/png", "bild åäö.png", png))))
        assertContains(headerBlock(raw), "multipart/mixed; boundary=")
        assertContains(raw, "Content-Type: image/png")
        assertContains(raw, "filename*=UTF-8''bild%20%C3%A5%C3%A4%C3%B6.png")
        val b64 = raw.substringAfter("Content-Type: image/png").substringAfter("\r\n\r\n").substringBefore("--").replace("\r\n", "")
        assertTrue(Base64.getDecoder().decode(b64).contentEquals(png))
        assertEquals("mms", unfoldedHeader(raw, "X-SmsBackup-Type"))
        assertTrue(raw.trimEnd().endsWith("--"))
    }

    @Test
    fun `too large attachments are replaced by a note`() {
        val small = MessageComposer(zone, maxAttachmentBytes = 100)
        val m = sms(body = "Video", attachments = listOf(Attachment("video/mp4", "clip.mp4", ByteArray(500))))
        val raw = String(small.compose(m, "me@example.com", "k", nameOf), Charsets.US_ASCII)
        assertFalse(raw.contains("video/mp4\r\n"))
        val body = raw.substringAfter("charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n").substringBefore("--").replace("\r\n", "")
        assertContains(String(Base64.getDecoder().decode(body), Charsets.UTF_8), "Attachment not backed up, too large: clip.mp4")
    }

    @Test
    fun `party email handles numbers and alphanumeric senders`() {
        assertEquals("+46701234567@sms.invalid", MessageComposer.partyEmail("+46 70-123 45 67"))
        assertEquals("0701234567@sms.invalid", MessageComposer.partyEmail("070-123 45 67"))
        assertEquals("handelsbanken@sms.invalid", MessageComposer.partyEmail("Handelsbanken"))
        assertEquals("unknown@sms.invalid", MessageComposer.partyEmail(""))
    }
}
