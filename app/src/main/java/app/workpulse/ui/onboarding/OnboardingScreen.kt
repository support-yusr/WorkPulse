package app.workpulse.ui.onboarding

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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ToggleOn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.workpulse.AppContainer
import app.workpulse.core.Power
import app.workpulse.monitor.AndroidDeviceAccess
import app.workpulse.sync.MonitorService
import app.workpulse.ui.components.SectionCard
import kotlinx.coroutines.launch

/** First launch (right after install): explains the app and exactly what is recorded, then sends you to grant
 *  Usage Access. Usage Access is the only control — there is no separate on/off switch. */
@Composable
fun OnboardingScreen(c: AppContainer) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var step by remember { mutableIntStateOf(0) }
    var notGranted by remember { mutableStateOf(false) }
    // So the daily "monitoring is on" notice can show (the main ongoing disclosure once Settings is minimal).
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun askNotif() { if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }

    // Turning monitoring "on" just means the app is ready to record; it records only while Usage Access is granted.
    fun finish() = scope.launch {
        c.activity.setMonitoring(true)
        c.settings.setOnboardingDone()
        c.applySchedules()
        c.scheduler.collectNow()
        c.scheduler.reconcileNow(null, false)
        MonitorService.start(context) // keep collection alive against battery saver
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("WorkPulse", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        if (step == 0) {
            Text("Welcome", style = MaterialTheme.typography.titleLarge)
            SectionCard(title = "Find your next job") {
                Text("Browse, filter, save and track job openings from legitimate sources. Jobs appear automatically — no sign-in needed.",
                    style = MaterialTheme.typography.bodyMedium)
            }
            SectionCard(title = "Activity monitor — what it records") {
                Bullet(Icons.Outlined.CheckCircle, "Which apps are used on this phone, for how long and how often, from today onwards.")
                Bullet(Icons.Outlined.CheckCircle, "Apps installed, updated and uninstalled.")
                Bullet(Icons.Outlined.Block, "Never messages, passwords, codes, keystrokes, screens or anything inside other apps. Opening an app is not proof of a log-in, and the app does not claim it is.")
                Bullet(Icons.Outlined.CloudUpload, "A daily summary can upload to your private backend. A daily notification says monitoring is on.")
                Bullet(Icons.Outlined.ToggleOn, "The only control is Android's Usage Access. Revoke it any time to stop, or delete the data, in Settings.")
            }
            Text("Use this only on your own phone. Monitoring someone else's device without their knowledge is not what this app is for.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { step = 1 }, modifier = Modifier.fillMaxWidth()) { Text("Continue") }
        } else {
            Text("Allow Usage Access", style = MaterialTheme.typography.titleLarge)
            Text("Android keeps app usage times private until you allow it. On the next screen, find WorkPulse and switch on \"Permit usage access\", then come back and tap Done.",
                style = MaterialTheme.typography.bodyMedium)
            Button(onClick = {
                runCatching { context.startActivity(AndroidDeviceAccess.usageAccessSettings(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { context.startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }, modifier = Modifier.fillMaxWidth()) { Text("Open Usage Access settings") }
            Button(
                onClick = {
                    if (AndroidDeviceAccess(context).hasUsageAccess()) { askNotif(); finish() } else { notGranted = true }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Done") }
            if (notGranted) {
                Text("Usage Access is still off. Open the settings above, switch on \"Permit usage access\" for WorkPulse, then tap Done.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            SectionCard(title = "Keep it recording (recommended)") {
                Text("Phones often pause background apps to save battery, which stops recording. These two steps keep it running. You can change them any time.",
                    style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { Power.requestBatteryExemption(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Allow unrestricted battery")
                }
                OutlinedButton(onClick = { Power.openAutoStartSettings(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Open auto-start settings")
                }
                Text("On Samsung: Battery → turn off any limit for WorkPulse, and remove it from \"Sleeping apps\".",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Bullet(icon: ImageVector, text: String) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.size(18.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
