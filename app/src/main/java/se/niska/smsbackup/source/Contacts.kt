package se.niska.smsbackup.source

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import se.niska.smsbackup.sync.ContactNames
import java.util.Locale

/** Number → contact name, with a cache for one sync run. Returns null without READ_CONTACTS. */
class ContactResolver(private val resolver: ContentResolver) : ContactNames {
    private val cache = mutableMapOf<String, String?>()

    @Synchronized
    override fun nameOf(number: String): String? {
        if (number.isBlank()) return null
        return cache.getOrPut(number) {
            try {
                resolver.query(
                    Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                    null, null, null,
                )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}

/** Makes "070-123 45 67" and "+46701234567" the same key, with the country of the SIM card. */
class NumberNormalizer(context: Context) : (String) -> String {
    private val country: String = run {
        val tm = context.getSystemService(TelephonyManager::class.java)
        listOfNotNull(tm?.simCountryIso, tm?.networkCountryIso, Locale.getDefault().country)
            .firstOrNull { it.isNotBlank() }.orEmpty().uppercase()
    }

    override fun invoke(number: String): String {
        val trimmed = number.trim()
        if (trimmed.none { it.isDigit() }) return trimmed.lowercase() // Alphanumeric sender, e.g. "Bank".
        return PhoneNumberUtils.formatNumberToE164(trimmed, country)
            ?: trimmed.filter { it.isDigit() || it == '+' }
    }
}
