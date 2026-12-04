package se.niska.smsbackup.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.google.android.gms.auth.api.identity.Identity
import se.niska.smsbackup.calendar.CalendarInfo
import se.niska.smsbackup.data.ErrorKind
import se.niska.smsbackup.sync.SchedulePlan
import se.niska.smsbackup.sync.Stream
import java.text.NumberFormat

private val REQUIRED_PERMISSIONS: Array<String> = buildList {
    add(Manifest.permission.READ_SMS)
    add(Manifest.permission.READ_CALL_LOG)
    add(Manifest.permission.READ_CONTACTS)
    add(Manifest.permission.READ_CALENDAR)
    add(Manifest.permission.WRITE_CALENDAR)
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

private enum class OpenDialog { NONE, ACCOUNT, LABEL, CALENDAR, INTERVAL, RESET }

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("BatteryLife")
@Composable
fun MainScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val status by vm.status.collectAsState()
    val run by vm.runState.collectAsState()
    val calendars by vm.calendars.collectAsState()
    val consent by vm.consent.collectAsState()
    val connecting by vm.connecting.collectAsState()
    val errorDialog by vm.errorDialog.collectAsState()
    val snackbarHost = remember { SnackbarHostState() }

    // Permissions and battery state change outside the app, so read them again on each resume.
    var tick by remember { mutableIntStateOf(0) }
    val permissionsOk = remember(tick) {
        REQUIRED_PERMISSIONS.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    }
    val backgroundOk = remember(tick) {
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        tick++
        vm.refreshCalendars()
    }
    LaunchedEffect(Unit) { vm.snackbar.collect { snackbarHost.showSnackbar(it) } }

    var askedPermissions by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        askedPermissions = true
        tick++
        vm.refreshCalendars()
    }
    val consentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        try {
            vm.finishConnect(Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(r.data))
        } catch (e: Exception) {
            vm.consentFailed(e.message ?: e.javaClass.simpleName)
        }
    }
    LaunchedEffect(consent) {
        consent?.let {
            consentLauncher.launch(IntentSenderRequest.Builder(it.intentSender).build())
            vm.consentLaunched()
        }
    }

    var dialog by rememberSaveable { mutableStateOf(OpenDialog.NONE) }

    fun requestPermissions() {
        // After a second "deny", Android does not show the question again: open the app settings instead.
        if (askedPermissions) {
            context.startActivity(
                Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
            )
        } else {
            permissionLauncher.launch(REQUIRED_PERMISSIONS)
        }
    }

    fun allowBackground() = context.startActivity(
        Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")),
    )

    val steps = HomeState.steps(settings, permissionsOk, backgroundOk)
    val hero = HomeState.hero(settings, status, run, steps)
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = { TopAppBar(title = { Text("SMS Backup") }, scrollBehavior = scrollBehavior) },
        snackbarHost = { SnackbarHost(snackbarHost) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                HeroCard(
                    hero = hero,
                    schedule = HomeState.scheduleSummary(settings),
                    totals = status.totals,
                    connecting = connecting,
                    onBackupNow = vm::backupNow,
                    onConnect = vm::connect,
                    details = (hero as? Hero.Problem)?.details,
                )
            }

            if (steps.values.any { !it }) item {
                SetupCard(steps, connecting) { step ->
                    when (step) {
                        SetupStep.PERMISSIONS -> requestPermissions()
                        SetupStep.ACCOUNT -> vm.connect()
                        SetupStep.CALENDAR -> dialog = OpenDialog.CALENDAR
                        SetupStep.BACKGROUND -> allowBackground()
                    }
                }
            }

            item { SectionTitle("Messages to Gmail") }
            item {
                Group {
                    NavRow(
                        "Google account",
                        settings.accountEmail ?: "Not connected",
                        onClick = { if (settings.accountEmail == null) vm.connect() else dialog = OpenDialog.ACCOUNT },
                    )
                    Divider()
                    NavRow("Gmail label", settings.labelName, onClick = { dialog = OpenDialog.LABEL })
                    Divider()
                    SwitchRow("SMS", "Text messages", settings.smsEnabled) { vm.setEnabled(Stream.SMS, it) }
                    Divider()
                    SwitchRow("MMS", "Pictures, video and group messages", settings.mmsEnabled) { vm.setEnabled(Stream.MMS, it) }
                }
            }

            item { SectionTitle("Calls to calendar") }
            item {
                Group {
                    SwitchRow("Add calls to calendar", "Each call becomes an event", settings.callsEnabled) {
                        vm.setEnabled(Stream.CALLS, it)
                    }
                    Divider()
                    NavRow(
                        "Calendar",
                        settings.calendarName ?: "Not selected",
                        enabled = settings.callsEnabled,
                        onClick = { dialog = OpenDialog.CALENDAR },
                    )
                }
            }

            item { SectionTitle("Schedule") }
            item {
                Group {
                    SwitchRow(
                        "Back up new items at once",
                        "About 30 seconds after a new SMS or call",
                        settings.instantBackup,
                        vm::setInstantBackup,
                    )
                    Divider()
                    NavRow("Regular backup", SchedulePlan.intervalName(settings.intervalMinutes), onClick = { dialog = OpenDialog.INTERVAL })
                    Divider()
                    SwitchRow(
                        "Only on Wi-Fi",
                        "Automatic backups do not use mobile data. \"Back up now\" always runs.",
                        settings.wifiOnly,
                        vm::setWifiOnly,
                    )
                }
            }

            item { SectionTitle("Advanced") }
            item {
                Group {
                    ListItem(
                        headlineContent = { Text("Back up everything again", color = MaterialTheme.colorScheme.error) },
                        supportingContent = { Text("Copies all items again. Items that are already backed up will be there two times.") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.selectable(
                            selected = false,
                            enabled = !run.running,
                            role = Role.Button,
                            onClick = { dialog = OpenDialog.RESET },
                        ),
                    )
                }
            }
        }
    }

    when (dialog) {
        OpenDialog.NONE -> Unit
        OpenDialog.ACCOUNT -> AlertDialog(
            onDismissRequest = { dialog = OpenDialog.NONE },
            title = { Text("Google account") },
            text = { Text("Connected as ${settings.accountEmail}.\n\nConnect again if the backup asks you to sign in, or to change the account.") },
            confirmButton = { TextButton(onClick = { dialog = OpenDialog.NONE; vm.connect() }) { Text("Connect again") } },
            dismissButton = { TextButton(onClick = { dialog = OpenDialog.NONE; vm.disconnect() }) { Text("Disconnect") } },
        )
        OpenDialog.LABEL -> LabelDialog(settings.labelName, onDismiss = { dialog = OpenDialog.NONE }) {
            vm.setLabel(it)
            dialog = OpenDialog.NONE
        }
        OpenDialog.CALENDAR -> CalendarDialog(calendars, settings.calendarId, onDismiss = { dialog = OpenDialog.NONE }) {
            vm.setCalendar(it)
            dialog = OpenDialog.NONE
        }
        OpenDialog.INTERVAL -> ChoiceDialog(
            title = "Regular backup",
            choices = SchedulePlan.INTERVAL_CHOICES,
            selected = settings.intervalMinutes,
            label = SchedulePlan::intervalName,
            onDismiss = { dialog = OpenDialog.NONE },
        ) {
            vm.setInterval(it)
            dialog = OpenDialog.NONE
        }
        OpenDialog.RESET -> AlertDialog(
            onDismissRequest = { dialog = OpenDialog.NONE },
            title = { Text("Back up everything again?") },
            text = { Text("The next backup copies all SMS, MMS and calls again. Items that are already in Gmail or in the calendar will be there two times.") },
            confirmButton = {
                TextButton(onClick = { dialog = OpenDialog.NONE; vm.reset() }) {
                    Text("Back up again", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { dialog = OpenDialog.NONE }) { Text("Cancel") } },
        )
    }

    errorDialog?.let { text ->
        AlertDialog(
            onDismissRequest = vm::dismissError,
            icon = { Icon(Icons.Filled.Warning, contentDescription = null) },
            title = { Text("Could not connect") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = vm::dismissError) { Text("OK") } },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Status card

@Composable
private fun HeroCard(
    hero: Hero,
    schedule: String,
    totals: Map<Stream, Long>,
    connecting: Boolean,
    details: String?,
    onBackupNow: () -> Unit,
    onConnect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (hero) {
        is Hero.Problem -> if (hero.kind == ErrorKind.TEMPORARY) colors.secondaryContainer to colors.onSecondaryContainer
        else colors.errorContainer to colors.onErrorContainer
        is Hero.NeedsSetup -> colors.surfaceContainerHighest to colors.onSurface
        else -> colors.primaryContainer to colors.onPrimaryContainer
    }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val numbers = remember { NumberFormat.getIntegerInstance() }

    Card(colors = CardDefaults.cardColors(containerColor = container, contentColor = content)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                when (hero) {
                    is Hero.Running, Hero.Starting -> CircularProgressIndicator(Modifier.size(28.dp), color = content, strokeWidth = 3.dp)
                    is Hero.Problem -> Icon(if (hero.kind == ErrorKind.TEMPORARY) Icons.Filled.Refresh else Icons.Filled.Warning, null, Modifier.size(28.dp))
                    is Hero.NeedsSetup -> Icon(Icons.Outlined.Info, null, Modifier.size(28.dp))
                    is Hero.UpToDate -> Icon(Icons.Filled.CheckCircle, null, Modifier.size(28.dp))
                }
                Text(
                    when (hero) {
                        is Hero.Running -> "Backing up"
                        Hero.Starting -> "Starting backup…"
                        is Hero.NeedsSetup -> "Finish setup to start"
                        is Hero.Problem -> HomeState.problemTitle(hero.kind)
                        is Hero.UpToDate -> if (hero.lastRunMillis == null) "Ready for the first backup" else "Backup is up to date"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )
            }

            when (hero) {
                is Hero.Running -> {
                    val fraction = hero.fraction
                    if (fraction != null) {
                        LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth(), color = content)
                        Text(
                            "${numbers.format(hero.done)} of ${numbers.format(hero.total)} items · " +
                                "You can close the app. The backup continues.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = content)
                        Text("Looking for new items…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Hero.Starting -> Text("Waiting for Android to start the backup. If \"Only on Wi-Fi\" is on, it waits for Wi-Fi.", style = MaterialTheme.typography.bodyMedium)
                is Hero.NeedsSetup -> {
                    LinearProgressIndicator(progress = { hero.done.toFloat() / hero.total }, Modifier.fillMaxWidth(), color = colors.primary)
                    Text("${hero.done} of ${hero.total} steps done. See the steps below.", style = MaterialTheme.typography.bodyMedium)
                }
                is Hero.Problem -> {
                    Text(
                        details.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = if (showDetails) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = { showDetails = !showDetails }, contentPadding = PaddingValues(0.dp)) {
                        Text(if (showDetails) "Show less" else "Show details", color = content)
                    }
                }
                is Hero.UpToDate -> Text(
                    (hero.lastRunMillis?.let { "Last backup " + DateUtils.getRelativeTimeSpanString(it).toString().lowercase() + ". " } ?: "") + schedule,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (hero !is Hero.NeedsSetup) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Backed up in total", style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.fillMaxWidth()) {
                        for ((stream, label) in listOf(Stream.SMS to "SMS", Stream.MMS to "MMS", Stream.CALLS to "Calls")) {
                            Column(Modifier.weight(1f)) {
                                Text(numbers.format(totals[stream] ?: 0L), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                                Text(label, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }

            when {
                hero is Hero.Problem && hero.kind == ErrorKind.SIGN_IN ->
                    Button(onClick = onConnect, enabled = !connecting, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(if (connecting) "Connecting…" else "Connect again")
                    }
                hero is Hero.UpToDate || hero is Hero.Problem ->
                    Button(onClick = onBackupNow, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Back up now") }
                else -> Unit
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Setup checklist

@Composable
private fun SetupCard(steps: Map<SetupStep, Boolean>, connecting: Boolean, onStep: (SetupStep) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(
                "Setup",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
            )
            for ((step, done) in steps) {
                ListItem(
                    leadingContent = {
                        if (done) Icon(Icons.Filled.CheckCircle, contentDescription = "Done", tint = MaterialTheme.colorScheme.primary)
                        else Box(Modifier.size(24.dp)) // Same indent as the check mark.
                    },
                    headlineContent = {
                        Text(
                            step.title,
                            color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    supportingContent = if (!step.required && !done) {
                        { Text("Recommended. Some phones stop background work.") }
                    } else null,
                    trailingContent = if (!done) {
                        {
                            val busy = step == SetupStep.ACCOUNT && connecting
                            FilledTonalButton(onClick = { onStep(step) }, enabled = !busy) { Text(if (busy) "…" else step.action) }
                        }
                    } else null,
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Settings rows

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp).semantics { heading() },
    )
}

@Composable
private fun Group(content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column { content() }
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)

/** A row that opens a choice. The whole row is the touch target. */
@Composable
private fun NavRow(title: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.selectable(selected = false, enabled = enabled, role = Role.Button, onClick = onClick),
    )
}

/** A row with a switch. The whole row toggles, so the target is big. */
@Composable
private fun SwitchRow(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    )
}

// ---------------------------------------------------------------------------------------------
// Dialogs

@Composable
private fun LabelDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Gmail label") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("New messages get this label. The app makes the label if it does not exist.")
                OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Label") })
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CalendarDialog(calendars: List<CalendarInfo>, selected: Long?, onDismiss: () -> Unit, onSelect: (CalendarInfo) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Calendar for calls") },
        text = {
            if (calendars.isEmpty()) {
                Text("No calendar found that the app can write to. Add your Google account on the phone, or allow the calendar access.")
            } else {
                // Grouped by account, so that the right calendar is easy to find in a long list.
                val byAccount = calendars.groupBy { it.accountName }
                LazyColumn(Modifier.heightIn(max = 420.dp).selectableGroup()) {
                    for ((account, list) in byAccount) {
                        item {
                            Text(
                                account,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                            )
                        }
                        items(list, key = { it.id }) { cal ->
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .selectable(selected = cal.id == selected, role = Role.RadioButton, onClick = { onSelect(cal) }),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = cal.id == selected, onClick = null)
                                Text(cal.name, Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun <T> ChoiceDialog(
    title: String,
    choices: List<T>,
    selected: T,
    label: (T) -> String,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.selectableGroup()) {
                for (choice in choices) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = choice == selected, role = Role.RadioButton, onClick = { onSelect(choice) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice == selected, onClick = null)
                        Text(label(choice), Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
