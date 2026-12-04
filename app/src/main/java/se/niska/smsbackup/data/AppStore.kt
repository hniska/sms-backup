package se.niska.smsbackup.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import se.niska.smsbackup.gmail.AuthRequiredException
import se.niska.smsbackup.gmail.TransientException
import se.niska.smsbackup.sync.Stream
import se.niska.smsbackup.sync.SyncConfig
import se.niska.smsbackup.sync.SyncReport
import se.niska.smsbackup.sync.SyncStore

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "smsbackup")

data class Settings(
    val accountEmail: String? = null,
    val labelName: String = DEFAULT_LABEL,
    val calendarId: Long? = null,
    val calendarName: String? = null,
    val smsEnabled: Boolean = true,
    val mmsEnabled: Boolean = true,
    val callsEnabled: Boolean = true,
    /** Minutes between regular backups. 0 = off. */
    val intervalMinutes: Int = 60,
    /** Start a backup some seconds after a new SMS, MMS or call. */
    val instantBackup: Boolean = true,
    /** Automatic backups only on an unmetered network (Wi-Fi). "Back up now" always runs. */
    val wifiOnly: Boolean = false,
) {
    fun toConfig() = SyncConfig(accountEmail, labelName, calendarId, smsEnabled, mmsEnabled, callsEnabled)

    companion object {
        const val DEFAULT_LABEL = "SMS"
    }
}

data class Status(
    val lastRunMillis: Long? = null,
    val lastSummary: String? = null,
    val lastError: String? = null,
    val totals: Map<Stream, Long> = emptyMap(),
    val errorKind: ErrorKind? = null,
)

enum class ErrorKind { SIGN_IN, TEMPORARY, OTHER }

class AppStore(private val dataStore: DataStore<Preferences>) : SyncStore {
    constructor(context: Context) : this(context.applicationContext.dataStore)

    private object K {
        val email = stringPreferencesKey("account_email")
        val label = stringPreferencesKey("label_name")
        val calendarId = longPreferencesKey("calendar_id")
        val calendarName = stringPreferencesKey("calendar_name")
        val sms = booleanPreferencesKey("sms_enabled")
        val mms = booleanPreferencesKey("mms_enabled")
        val calls = booleanPreferencesKey("calls_enabled")
        val interval = intPreferencesKey("interval_minutes")
        val instant = booleanPreferencesKey("instant_backup")
        val wifiOnly = booleanPreferencesKey("wifi_only")
        val lastErrorKind = stringPreferencesKey("last_error_kind")
        val lastRun = longPreferencesKey("last_run")
        val lastSummary = stringPreferencesKey("last_summary")
        val lastError = stringPreferencesKey("last_error")
        fun cursor(s: Stream) = longPreferencesKey("cursor_${s.name}")
        fun ahead(s: Stream) = stringSetPreferencesKey("ahead_${s.name}")
        fun total(s: Stream) = longPreferencesKey("total_${s.name}")
        fun thread(key: String) = stringPreferencesKey("thread:$key")
    }

    val settings: Flow<Settings> = dataStore.data.map { p ->
        Settings(
            accountEmail = p[K.email],
            labelName = p[K.label] ?: Settings.DEFAULT_LABEL,
            calendarId = p[K.calendarId],
            calendarName = p[K.calendarName],
            smsEnabled = p[K.sms] ?: true,
            mmsEnabled = p[K.mms] ?: true,
            callsEnabled = p[K.calls] ?: true,
            intervalMinutes = p[K.interval] ?: 60,
            instantBackup = p[K.instant] ?: true,
            wifiOnly = p[K.wifiOnly] ?: false,
        )
    }

    val status: Flow<Status> = dataStore.data.map { p ->
        Status(
            lastRunMillis = p[K.lastRun],
            lastSummary = p[K.lastSummary],
            lastError = p[K.lastError],
            errorKind = p[K.lastErrorKind]?.let { runCatching { ErrorKind.valueOf(it) }.getOrNull() },
            totals = Stream.entries.associateWith { p[K.total(it)] ?: 0L },
        )
    }

    suspend fun currentSettings(): Settings = settings.first()

    suspend fun setAccount(email: String?) = dataStore.edit { p ->
        if (email == null) p.remove(K.email) else p[K.email] = email
    }

    suspend fun setLabel(name: String) = dataStore.edit { it[K.label] = name.trim().ifEmpty { Settings.DEFAULT_LABEL } }

    suspend fun setCalendar(id: Long?, name: String?) = dataStore.edit { p ->
        if (id == null) p.remove(K.calendarId) else p[K.calendarId] = id
        if (name == null) p.remove(K.calendarName) else p[K.calendarName] = name
    }

    suspend fun setEnabled(stream: Stream, enabled: Boolean) = dataStore.edit {
        it[when (stream) { Stream.SMS -> K.sms; Stream.MMS -> K.mms; Stream.CALLS -> K.calls }] = enabled
    }

    suspend fun setInterval(minutes: Int) = dataStore.edit { it[K.interval] = minutes }
    suspend fun setInstantBackup(on: Boolean) = dataStore.edit { it[K.instant] = on }
    suspend fun setWifiOnly(on: Boolean) = dataStore.edit { it[K.wifiOnly] = on }

    /** Adds items that are backed up. Called during a run, so the numbers on the screen grow. */
    suspend fun addTotals(added: Map<Stream, Int>) = dataStore.edit { p ->
        for ((stream, n) in added) if (n > 0) p[K.total(stream)] = (p[K.total(stream)] ?: 0L) + n
    }

    suspend fun saveReport(report: SyncReport, nowMillis: Long) = dataStore.edit { p ->
        p[K.lastRun] = nowMillis
        p[K.lastSummary] = report.results.joinToString("\n") { r ->
            val state = when {
                r.error != null -> "error"
                r.skippedReason != null -> r.skippedReason
                r.waiting -> "waits for a message that is not sent yet"
                else -> "ok"
            }
            "${r.stream.name}: ${r.backedUp} new ($state)"
        }
        val errors = report.results.filter { it.error != null }
            .joinToString("\n") { "${it.stream.name}: ${it.error!!.message ?: it.error.javaClass.simpleName}" }
        if (errors.isEmpty()) p.remove(K.lastError) else p[K.lastError] = errors
        val kind = report.errors.let { e ->
            when {
                e.isEmpty() -> null
                e.any { it is AuthRequiredException } -> ErrorKind.SIGN_IN
                e.all { it is TransientException } -> ErrorKind.TEMPORARY
                else -> ErrorKind.OTHER
            }
        }
        if (kind == null) p.remove(K.lastErrorKind) else p[K.lastErrorKind] = kind.name
    }

    /** Starts all streams from the beginning. Gmail threads are kept, so new copies join the old threads. */
    suspend fun resetCursors() = dataStore.edit { p ->
        Stream.entries.forEach { p.remove(K.cursor(it)); p.remove(K.ahead(it)); p.remove(K.total(it)) }
        p.remove(K.lastError)
        p.remove(K.lastErrorKind)
    }

    override suspend fun cursor(stream: Stream): Long = dataStore.data.first()[K.cursor(stream)] ?: 0L
    override suspend fun doneAhead(stream: Stream): Set<Long> =
        dataStore.data.first()[K.ahead(stream)].orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    override suspend fun setStreamState(stream: Stream, cursor: Long, doneAhead: Set<Long>) {
        dataStore.edit {
            it[K.cursor(stream)] = cursor
            if (doneAhead.isEmpty()) it.remove(K.ahead(stream)) else it[K.ahead(stream)] = doneAhead.map(Long::toString).toSet()
        }
    }
    override suspend fun threadId(conversationKey: String): String? = dataStore.data.first()[K.thread(conversationKey)]
    override suspend fun setThreadId(conversationKey: String, threadId: String) {
        dataStore.edit { it[K.thread(conversationKey)] = threadId }
    }
}
