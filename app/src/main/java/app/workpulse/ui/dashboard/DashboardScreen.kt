package app.workpulse.ui.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.workpulse.AppContainer
import app.workpulse.core.AppConfig
import app.workpulse.core.Format
import app.workpulse.ui.DashboardViewModel
import app.workpulse.ui.components.AppIcon
import app.workpulse.ui.components.SectionCard
import app.workpulse.ui.components.ShareBar
import app.workpulse.ui.components.StatTile
import app.workpulse.ui.components.StatusPill
import app.workpulse.ui.jobs.JobRow
import app.workpulse.ui.theme.LocalStatus

@Composable
fun DashboardScreen(c: AppContainer, onOpen: (String) -> Unit, onJob: (String) -> Unit) {
    val vm: DashboardViewModel = viewModel { DashboardViewModel(c) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    val today by vm.today.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val events by vm.events.collectAsStateWithLifecycle()
    val jobs by vm.newestJobs.collectAsStateWithLifecycle()
    val lastSync by vm.lastActivitySync.collectAsStateWithLifecycle()
    val lastJobs by vm.lastJobsSync.collectAsStateWithLifecycle()
    val recent by vm.recentActivitySync.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val sc = LocalStatus.current

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Today", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                when {
                    !status.enabled -> StatusPill("Monitoring off", sc.muted, Icons.Outlined.PauseCircle)
                    !status.permission -> StatusPill("Permission needed", sc.warn, Icons.Outlined.ErrorOutline)
                    else -> StatusPill("Monitoring on", sc.ok, Icons.Outlined.FiberManualRecord)
                }
            }
        }
        item {
            SectionCard(action = { TextButton(onClick = { onOpen("activity") }) { Text("Details") } }, title = "App usage") {
                if (!status.enabled || !status.permission) {
                    Text(if (!status.enabled) "The activity monitor is off. Turn it on in Settings to see app usage here."
                    else "Allow Usage Access in Settings so WorkPulse can read app usage times.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { onOpen("settings") }) { Text("Open Settings") }
                } else {
                    val total = today.sumOf { it.foregroundMs }
                    Row {
                        StatTile("Screen time in apps", Format.duration(total), Modifier.weight(1f))
                        StatTile("Apps used", today.size.toString(), Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                    today.take(5).forEach { row ->
                        Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(row.packageName, row.appName, 32.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row {
                                    Text(row.appName ?: row.packageName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(Format.duration(row.foregroundMs), style = MaterialTheme.typography.labelLarge)
                                }
                                Spacer(Modifier.height(4.dp))
                                ShareBar(if (total > 0) row.foregroundMs.toFloat() / total else 0f)
                            }
                        }
                    }
                    if (today.isEmpty()) Text("No app usage recorded yet today.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            SectionCard(title = "Recent app changes", action = { TextButton(onClick = { onOpen("activity") }) { Text("All") } }) {
                if (events.isEmpty()) Text("No installs, updates or uninstalls recorded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                events.forEach { e ->
                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(e.packageName, e.appName, 28.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.appName ?: e.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text((if (e.approximate) "about " else "") + Format.dateTime(e.occurredAtMs),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusPill(Format.label(e.eventType)!!, when (e.eventType) { "installed" -> sc.ok; "uninstalled" -> sc.bad; else -> sc.muted })
                    }
                }
            }
        }
        item {
            SectionCard(title = "Recently discovered jobs", action = { TextButton(onClick = { onOpen("jobs") }) { Text("All jobs") } }) {
                if (jobs.isEmpty()) Text("No jobs yet. Sign in to sync, or add one from a link in the Jobs tab.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                jobs.forEach { j -> JobRow(j, Modifier.clickable { onJob(j.id) }) }
            }
        }
        item {
            SectionCard(title = "Sync") {
                val ok = recent?.status == "ok" || recent == null
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(
                        when { !AppConfig.backendConfigured -> "Local only"; session == null -> "Not signed in"; ok -> "Up to date"; else -> "Last upload failed" },
                        if (session != null && ok) sc.ok else if (session == null) sc.muted else sc.bad,
                        if (session != null && ok) Icons.Outlined.CloudDone else Icons.Outlined.CloudOff,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text("Activity last uploaded: " + (lastSync?.let { Format.dateTime(it.finishedAtMs) } ?: "never"), style = MaterialTheme.typography.bodyMedium)
                Text("Jobs last refreshed: " + (lastJobs?.let { Format.dateTime(it.finishedAtMs) } ?: "never"), style = MaterialTheme.typography.bodyMedium)
                Text("Waiting to upload: $pending item(s), kept on this phone until the server confirms", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (recent != null && recent!!.status != "ok") {
                    Text("Error: ${recent!!.error ?: recent!!.status}", style = MaterialTheme.typography.bodySmall, color = sc.bad)
                }
            }
        }
    }
}
