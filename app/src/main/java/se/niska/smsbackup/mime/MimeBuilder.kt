package se.niska.smsbackup.mime

import se.niska.smsbackup.model.Attachment
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

data class MailAddress(val name: String?, val email: String)

class MimeInput(
    val from: MailAddress,
    val to: List<MailAddress>,
    val subject: String,
    val date: ZonedDateTime,
    /** Without angle brackets. */
    val messageId: String,
    /** Without angle brackets. Used for both References and In-Reply-To. */
    val threadRoot: String?,
    /** Extra ASCII headers, for example X-SmsBackup-Id. */
    val extraHeaders: List<Pair<String, String>>,
    val text: String,
    val attachments: List<Attachment>,
)

/** Builds a small RFC 5322 / MIME message. Lines end with CRLF. */
object MimeBuilder {
    private const val CRLF = "\r\n"
    private val dateFormat: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.US)

    fun build(input: MimeInput, boundary: String = "smsbackup-" + input.messageId.hashCode().toUInt()): ByteArray {
        val out = StringBuilder()
        fun header(name: String, value: String) {
            out.append(name).append(": ").append(value).append(CRLF)
        }
        header("MIME-Version", "1.0")
        header("Date", dateFormat.format(input.date))
        header("From", formatAddress(input.from))
        header("To", input.to.joinToString(",$CRLF ") { formatAddress(it) })
        header("Subject", encodeHeaderText(input.subject))
        header("Message-ID", "<${ascii(input.messageId)}>")
        input.threadRoot?.let {
            header("References", "<${ascii(it)}>")
            header("In-Reply-To", "<${ascii(it)}>")
        }
        for ((name, value) in input.extraHeaders) header(ascii(name), ascii(value))

        if (input.attachments.isEmpty()) {
            textPartHeaders(out)
            out.append(CRLF)
            out.append(base64Lines(input.text.toByteArray(Charsets.UTF_8)))
        } else {
            header("Content-Type", "multipart/mixed; boundary=\"$boundary\"")
            out.append(CRLF)
            out.append("This is a multi-part message in MIME format.").append(CRLF)
            out.append("--").append(boundary).append(CRLF)
            textPartHeaders(out)
            out.append(CRLF)
            out.append(base64Lines(input.text.toByteArray(Charsets.UTF_8)))
            for (attachment in input.attachments) {
                out.append("--").append(boundary).append(CRLF)
                header("Content-Type", ascii(attachment.contentType.ifBlank { "application/octet-stream" }))
                header("Content-Transfer-Encoding", "base64")
                header("Content-Disposition", contentDisposition(attachment.fileName))
                out.append(CRLF)
                out.append(base64Lines(attachment.bytes))
            }
            out.append("--").append(boundary).append("--").append(CRLF)
        }
        return out.toString().toByteArray(Charsets.US_ASCII)
    }

    private fun textPartHeaders(out: StringBuilder) {
        out.append("Content-Type: text/plain; charset=UTF-8").append(CRLF)
        out.append("Content-Transfer-Encoding: base64").append(CRLF)
    }

    fun formatAddress(address: MailAddress): String {
        val email = ascii(address.email).replace(Regex("[<>\\s,\"]"), "")
        val name = address.name?.let(::singleLine)?.takeIf { it.isNotBlank() } ?: return "<$email>"
        val shown = if (isPlainAscii(name)) "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        else encodeHeaderText(name)
        return "$shown <$email>"
    }

    /** RFC 2047: plain ASCII stays as it is; other text becomes one or more UTF-8 B-encoded words. */
    fun encodeHeaderText(text: String): String {
        val clean = singleLine(text)
        if (isPlainAscii(clean)) return clean
        // An encoded word must be at most 75 chars: "=?UTF-8?B?" + base64 + "?=" → at most 45 bytes per word.
        val words = mutableListOf<String>()
        val chunk = ByteArrayOutputStream()
        var i = 0
        while (i < clean.length) {
            val cp = clean.codePointAt(i)
            val bytes = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)
            if (chunk.size() + bytes.size > 45) {
                words += encodedWord(chunk.toByteArray())
                chunk.reset()
            }
            chunk.write(bytes)
            i += Character.charCount(cp)
        }
        if (chunk.size() > 0) words += encodedWord(chunk.toByteArray())
        return words.joinToString("$CRLF ")
    }

    private fun encodedWord(bytes: ByteArray) = "=?UTF-8?B?" + Base64.getEncoder().encodeToString(bytes) + "?="

    private fun contentDisposition(fileName: String?): String {
        val name = fileName?.let(::singleLine)?.replace("\"", "")?.takeIf { it.isNotBlank() } ?: return "attachment"
        return if (isPlainAscii(name)) "attachment; filename=\"$name\""
        else "attachment; filename*=UTF-8''" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    }

    private fun base64Lines(bytes: ByteArray): String =
        Base64.getMimeEncoder(76, CRLF.toByteArray()).encodeToString(bytes).let { if (it.isEmpty()) "" else it + CRLF }

    private fun isPlainAscii(s: String) = s.all { it.code in 0x20..0x7e }

    private fun singleLine(s: String) = s.replace(Regex("[\\r\\n\\t]+"), " ").trim()

    /** Removes everything that is not printable ASCII, so that a value cannot break the header block. */
    private fun ascii(s: String) = s.filter { it.code in 0x21..0x7e || it == ' ' }.trim()
}
