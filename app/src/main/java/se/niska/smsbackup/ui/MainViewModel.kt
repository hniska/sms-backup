package se.niska.smsbackup.ui

import android.app.Application
import android.app.PendingIntent
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.android.gms.auth.api.identity.AuthorizationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import se.niska.smsbackup.auth.AuthErrors
import se.niska.smsbackup.auth.GoogleAuth
import se.niska.smsbackup.calendar.CalendarInfo
import se.niska.smsbackup.calendar.CalendarRepo
import se.niska.smsbackup.data.AppStore
import se.niska.smsbackup.data.Settings
import se.niska.smsbackup.data.Status
import se.niska.smsbackup.gmail.GmailClient
import se.niska.smsbackup.gmail.TokenProvider
import se.niska.smsbackup.sync.SchedulePlan
import se.niska.smsbackup.sync.Scheduler
import se.niska.smsbackup.sync.Stream
import se.niska.smsbackup.sync.SyncWorker

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = AppStore(app)

    val settings: StateFlow<Settings> = store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())
    val status: StateFlow<Status> = store.status.stateIn(viewModelScope, SharingStarted.Eagerly, Status())

    val runState: StateFlow<RunState> = WorkManager.getInstance(app)
        .getWorkInfosForUniqueWorkFlow(Scheduler.SYNC)
        .map { infos ->
            val running = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
            RunState(
                running = running != null,
                queued = infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED },
                done = running?.progress?.getInt(SyncWorker.KEY_DONE, 0) ?: 0,
                total = running?.progress?.getInt(SyncWorker.KEY_TOTAL, 0) ?: 0,
            )
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, RunState(false, false, 0, 0))

    private val _calendars = MutableStateFlow<List<CalendarInfo>>(emptyList())
    val calendars: StateFlow<List<CalendarInfo>> = _calendars.asStateFlow()

    /** Short confirmations, shown in a snackbar. */
    private val _snackbar = Channel<String>(Channel.BUFFERED)
    val snackbar: Flow<String> = _snackbar.receiveAsFlow()

    /** Problems that need reading, shown in a dialog. */
    private val _errorDialog = MutableStateFlow<String?>(null)
    val errorDialog: StateFlow<String?> = _errorDialog.asStateFlow()

    private val _connecting = MutableStateFlow(false)
    val connecting: StateFlow<Boolean> = _connecting.asStateFlow()

    /** Set when Google needs to show its consent UI. The activity launches it. */
    private val _consent = MutableStateFlow<PendingIntent?>(null)
    val consent: StateFlow<PendingIntent?> = _consent.asStateFlow()

    init {
        // Keep WorkManager in step with the schedule settings.
        viewModelScope.launch {
            store.settings.map(SchedulePlan::from).distinctUntilChanged().collect { Scheduler.apply(app, it) }
        }
    }

    fun refreshCalendars() = viewModelScope.launch {
        _calendars.value = withContext(Dispatchers.IO) {
            try {
                CalendarRepo(getApplication<Application>().contentResolver).writableCalendars()
            } catch (_: SecurityException) {
                emptyList()
            }
        }
    }

    fun connect() = viewModelScope.launch {
        _connecting.value = true
        try {
            val result = GoogleAuth(getApplication(), null).authorize()
            if (result.hasResolution()) _consent.value = result.pendingIntent
            else finishConnect(result)
        } catch (e: Exception) {
            Log.w(TAG, "connect", e)
            consentFailed(e.message ?: e.javaClass.simpleName)
        }
    }

    fun consentLaunched() {
        _consent.value = null
    }

    fun consentFailed(error: String) {
        _connecting.value = false
        val app = getApplication<Application>()
        val text = AuthErrors.explain(error, app.packageName, AuthErrors.signingSha1(app))
        if (text == "Google sign-in was cancelled.") _snackbar.trySend(text) else _errorDialog.value = text
    }

    fun dismissError() {
        _errorDialog.value = null
    }

    fun finishConnect(result: AuthorizationResult) = viewModelScope.launch {
        try {
            val token = result.accessToken ?: throw IllegalStateException("Google gave no access token.")
            val oneToken = object : TokenProvider {
                override suspend fun token() = token
                override suspend fun invalidate(token: String) = Unit
            }
            val gmail = GmailClient(OkHttpClient(), oneToken)
            val email = gmail.userEmail()
            store.setAccount(email)
            // Make the label now, so that an error in the Cloud setup (Gmail API off) shows at once.
            gmail.findOrCreateLabel(settings.value.labelName)
            _snackbar.trySend("Connected as $email")
        } catch (e: Exception) {
            Log.w(TAG, "finishConnect", e)
            _errorDialog.value = "Connected, but the Gmail test failed:\n\n${e.message}"
        } finally {
            _connecting.value = false
        }
    }

    fun disconnect() = viewModelScope.launch {
        store.setAccount(null)
        _snackbar.trySend("Google account disconnected")
    }

    fun setLabel(name: String) = viewModelScope.launch { store.setLabel(name) }

    fun setCalendar(calendar: CalendarInfo) = viewModelScope.launch {
        store.setCalendar(calendar.id, "${calendar.name} (${calendar.accountName})")
    }

    fun setEnabled(stream: Stream, enabled: Boolean) = viewModelScope.launch { store.setEnabled(stream, enabled) }
    fun setInterval(minutes: Int) = viewModelScope.launch { store.setInterval(minutes) }
    fun setInstantBackup(on: Boolean) = viewModelScope.launch { store.setInstantBackup(on) }
    fun setWifiOnly(on: Boolean) = viewModelScope.launch { store.setWifiOnly(on) }

    fun backupNow() {
        Scheduler.syncNow(getApplication(), settings.value.wifiOnly, manual = true)
    }

    fun reset() = viewModelScope.launch {
        store.resetCursors()
        _snackbar.trySend("The next backup starts from the oldest item")
    }

    private companion object {
        const val TAG = "MainViewModel"
    }
}
