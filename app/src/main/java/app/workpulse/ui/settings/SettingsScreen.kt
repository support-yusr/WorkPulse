package app.workpulse.ui.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.workpulse.AppContainer
import app.workpulse.core.AppConfig
import app.workpulse.core.Format
import app.workpulse.core.Notifications
import app.workpulse.jobs.Countries
import app.workpulse.monitor.AndroidDeviceAccess
import app.workpulse.ui.SettingsViewModel
import app.workpulse.ui.components.SectionCard
import app.workpulse.ui.components.StatusPill
import app.workpulse.ui.theme.LocalStatus

private enum class Confirm { LOCAL, REMOTE, ACCOUNT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(c: AppContainer, onOpenActivity: () -> Unit = {}) {
    val vm: SettingsViewModel = viewModel { SettingsViewModel(c) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val permission by vm.permission.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val log by vm.activityLog.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val sc = LocalStatus.current
    val snackbar = remember { SnackbarHostState() }
    var showTime by remember { mutableStateOf(false) }
    var showAuth by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    var notifGranted by remember { mutableStateOf(Notifications.canPost(context)) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifGranted = it }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshPermission(); notifGranted = Notifications.canPost(context) }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.consumeMessage() } }
    val s = settings ?: return

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { inner ->
        Column(Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Settings", style = MaterialTheme.typography.headlineMedium)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            SectionCard(title = "Activity monitor") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Activity monitoring", style = MaterialTheme.typography.titleSmall)
                        Text(if (permission) "On - running in the background. Usage and app changes are being recorded."
                             else "Paused - allow Usage Access below to start recording. Nothing is recorded until you do.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    StatusPill(if (permission) "On" else "Paused", if (permission) sc.ok else sc.warn)
                }
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Usage Access", style = MaterialTheme.typography.titleSmall)
                        Text("The single control for monitoring: granting it starts recording, revoking it stops. Managed in Android settings.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    StatusPill(if (permission) "Allowed" else "Not allowed", if (permission) sc.ok else sc.warn)
                }
                TextButton({
                    runCatching { context.startActivity(AndroidDeviceAccess.usageAccessSettings(context)) }
                        .onFailure { context.startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                }) { Text(if (permission) "Review in Android settings" else "Open Android settings") }
                TextButton(onOpenActivity) { Text("See what's recorded on this phone") }
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Daily report time", style = MaterialTheme.typography.titleSmall)
                        Text("Android may run it a few minutes late to save battery.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton({ showTime = true }) { Text("%02d:%02d".format(s.reportHour, s.reportMinute)) }
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Report notification", style = MaterialTheme.typography.titleSmall)
                            Text("A daily notice that the report is ready and monitoring is on.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (notifGranted) StatusPill("Allowed", sc.ok)
                        else TextButton({ notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow") }
                    }
                }
            }

            SectionCard(title = "Account and sync") {
                if (!vm.backend) {
                    Text("This build has no backend configured, so everything stays on this phone. See README > Backend setup.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (session == null) {
                    Text("Sign in to upload daily summaries to your own private account and sync jobs and your tracker.",
                        style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    Button({ showAuth = true }, Modifier.fillMaxWidth()) { Text("Sign in") }
                } else {
                    Text("Signed in as ${session!!.email ?: "your account"}", style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Upload activity summaries", Modifier.weight(1f))
                        Switch(checked = s.uploadActivity, onCheckedChange = { vm.setUpload(it) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(vm::syncNow) { Text("Sync now") }
                        OutlinedButton(vm::signOut) { Text("Sign out") }
                    }
                    if (log.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Recent uploads", style = MaterialTheme.typography.labelLarge)
                        log.take(5).forEach { l ->
                            Text("${Format.dateTime(l.finishedAtMs)} - ${l.status}, ${l.itemsUploaded} item(s)" + (l.error?.let { " - $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (l.status == "ok") MaterialTheme.colorScheme.onSurfaceVariant else sc.bad)
                        }
                    }
                }
            }

            SectionCard(title = "Jobs") {
                Text("Default country", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("QA", "SA", "BH", "").forEach { code ->
                        FilterChip(s.defaultCountry == code, { vm.setCountry(code) }, { Text(if (code.isBlank()) "All" else Countries.name(code)) })
                    }
                }
            }

            SectionCard(title = "Your data") {
                OutlinedButton({ confirm = Confirm.LOCAL }, Modifier.fillMaxWidth()) { Text("Delete activity data on this phone") }
                if (session != null) {
                    OutlinedButton({ confirm = Confirm.REMOTE }, Modifier.fillMaxWidth()) { Text("Delete uploaded activity data") }
                    OutlinedButton({ confirm = Confirm.ACCOUNT }, Modifier.fillMaxWidth()) { Text("Delete my account", color = sc.bad) }
                }
                Spacer(Modifier.height(8.dp))
                Text("Recorded: app names, package names, foreground time, session counts, first/last use, installs, updates and uninstalls. " +
                    "Never recorded: messages, passwords, one-time codes, keystrokes, screen content, cookies or anything inside other apps.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionCard(title = "App updates") {
                Text("Version ${AppConfig.versionName} (${AppConfig.versionCode})", style = MaterialTheme.typography.bodyMedium)
                if (!vm.updatesConfigured) {
                    Text("Update checks are not configured in this build.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    if (s.lastUpdateCheckMs > 0) Text("Last checked ${Format.dateTime(s.lastUpdateCheckMs)}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val u = update
                    if (u == null) OutlinedButton(vm::checkUpdate) { Text("Check for updates") }
                    else {
                        Text("Version ${u.manifest.versionName} is available." + (u.manifest.notes?.let { "\n$it" } ?: ""))
                        Button({ vm.installUpdate { context.startActivity(vm.installPermissionIntent()) } }) { Text("Download and install") }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showTime) {
        val state = rememberTimePickerState(s.reportHour, s.reportMinute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { showTime = false },
            confirmButton = { TextButton({ showTime = false; vm.setReportTime(state.hour, state.minute) }) { Text("Save") } },
            dismissButton = { TextButton({ showTime = false }) { Text("Cancel") } },
            text = { TimePicker(state) },
        )
    }
    if (showAuth) AuthDialog(onDismiss = { showAuth = false }) { email, pw, create -> vm.signIn(email, pw, create) { showAuth = false } }
    confirm?.let { which ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(when (which) { Confirm.LOCAL -> "Delete activity data on this phone?"; Confirm.REMOTE -> "Delete uploaded activity data?"; Confirm.ACCOUNT -> "Delete your account?" }) },
            text = { Text(when (which) {
                Confirm.LOCAL -> "All usage history, app events and reports stored on this phone are erased. This cannot be undone. Data already uploaded stays on the server."
                Confirm.REMOTE -> "All activity data uploaded from your devices is permanently erased from the server. This cannot be undone."
                Confirm.ACCOUNT -> "Your account and everything stored with it on the server - activity, devices, saved jobs, applications and notes - are permanently erased. Activity data on this phone is erased too. This cannot be undone."
            }) },
            confirmButton = { TextButton({
                confirm = null
                when (which) { Confirm.LOCAL -> vm.deleteLocalActivity(); Confirm.REMOTE -> vm.deleteRemoteActivity(); Confirm.ACCOUNT -> vm.deleteAccount() }
            }) { Text("Delete permanently", color = sc.bad) } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AuthDialog(onDismiss: () -> Unit, submit: (String, String, Boolean) -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var create by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (create) "Create account" else "Sign in") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                TextButton({ create = !create }) { Text(if (create) "I already have an account" else "Create an account instead") }
            }
        },
        confirmButton = { TextButton({ submit(email, password, create) }, enabled = email.contains("@") && password.isNotBlank()) { Text(if (create) "Create" else "Sign in") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
