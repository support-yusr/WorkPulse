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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import app.workpulse.ui.theme.LocalStatus

private enum class Confirm { LOCAL, REMOTE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(c: AppContainer) {
    val vm: SettingsViewModel = viewModel { SettingsViewModel(c) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val permission by vm.permission.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val sc = LocalStatus.current
    val snackbar = remember { SnackbarHostState() }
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
                Text("This app records app usage on this phone and backs it up automatically.", style = MaterialTheme.typography.bodyMedium)
                Text("Recording runs only while Usage Access is allowed. You can review or turn it off in Android settings at any time.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton({
                        runCatching { context.startActivity(AndroidDeviceAccess.usageAccessSettings(context)) }
                            .onFailure { context.startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                    }) { Text(if (permission) "Manage in Android settings" else "Turn on in Android settings") }
                    if (Build.VERSION.SDK_INT >= 33 && !notifGranted) {
                        TextButton({ notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow reminder") }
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
                if (vm.backend) {
                    OutlinedButton({ confirm = Confirm.REMOTE }, Modifier.fillMaxWidth()) { Text("Delete backed-up activity data") }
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

    confirm?.let { which ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(when (which) { Confirm.LOCAL -> "Delete activity data on this phone?"; Confirm.REMOTE -> "Delete backed-up activity data?" }) },
            text = { Text(when (which) {
                Confirm.LOCAL -> "All usage history, app events and reports stored on this phone are erased. This cannot be undone. Data already backed up stays in the cloud."
                Confirm.REMOTE -> "All activity data backed up from this phone is permanently erased from the cloud. This cannot be undone."
            }) },
            confirmButton = { TextButton({
                confirm = null
                when (which) { Confirm.LOCAL -> vm.deleteLocalActivity(); Confirm.REMOTE -> vm.deleteRemoteActivity() }
            }) { Text("Delete permanently", color = sc.bad) } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } },
        )
    }
}
