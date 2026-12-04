package se.niska.smsbackup.calendar

import android.content.ContentResolver
import android.content.ContentValues
import android.provider.CalendarContract
import se.niska.smsbackup.sync.CalendarSink
import java.util.TimeZone

data class CalendarInfo(val id: Long, val name: String, val accountName: String, val accountType: String)

class CalendarRepo(private val resolver: ContentResolver) : CalendarSink {

    /** Calendars that we can write to, Google calendars first. */
    fun writableCalendars(): List<CalendarInfo> {
        val result = mutableListOf<CalendarInfo>()
        resolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME,
                CalendarContract.Calendars.ACCOUNT_TYPE,
            ),
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?",
            arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                result += CalendarInfo(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getString(3).orEmpty())
            }
        }
        return result.sortedWith(compareBy({ it.accountType != GOOGLE }, { it.accountName }, { it.name }))
    }

    override fun insert(calendarId: Long, event: CallEvent) {
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, event.title)
            put(CalendarContract.Events.DESCRIPTION, event.description)
            put(CalendarContract.Events.DTSTART, event.startMillis)
            put(CalendarContract.Events.DTEND, event.endMillis)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_FREE)
            put(CalendarContract.Events.HAS_ALARM, 0)
        }
        resolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: throw IllegalStateException("The calendar did not accept the event (calendar $calendarId)")
    }

    companion object {
        const val GOOGLE = "com.google"
    }
}
