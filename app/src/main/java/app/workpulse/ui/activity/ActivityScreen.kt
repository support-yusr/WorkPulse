package app.workpulse.ui.activity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.workpulse.AppContainer
import app.workpulse.core.Format
import app.workpulse.ui.ActivityViewModel
import app.workpulse.ui.Period
import app.workpulse.ui.components.AppIcon
import app.workpulse.ui.components.BarChart
import app.workpulse.ui.components.EmptyState
import app.workpulse.ui.components.SectionCard
import app.workpulse.ui.components.ShareBar
import app.workpulse.ui.components.StatTile
import app.workpulse.ui.components.StatusPill
import app.workpulse.ui.theme.LocalStatus
import java.time.LocalDate

@Composable
fun ActivityScreen(c: AppContainer) {
    val vm: ActivityViewModel = viewModel { ActivityViewModel(c) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Text("Activity", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 8.dp))
        PrimaryTabRow(selectedTabIndex = tab) {
            listOf("Usage", "App events", "Reports").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
        }
        when (tab) {
            0 -> UsageTab(vm)
            1 -> EventsTab(vm)
            else -> ReportsTab(vm)
        }
    }
}

@Composable
private fun UsageTab(vm: ActivityViewModel) {
    val period by vm.period.collectAsStateWithLifecycle()
    val date by vm.date.collectAsStateWithLifecycle()
    val dayRows by vm.dayRows.collectAsStateWithLifecycle()
    val rangeApps by vm.rangeApps.collectAsStateWithLifecycle()
    val dayTotals by vm.dayTotals.collectAsStateWithLifecycle()
    val bounds by vm.rangeBounds.collectAsStateWithLifecycle()

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Period.entries.forEachIndexed { i, p ->
                    SegmentedButton(period == p, { vm.period.value = p }, SegmentedButtonDefaults.itemShape(i, Period.entries.size)) {
                        Text(when (p) { Period.DAY -> "Day"; Period.WEEK -> "7 days"; Period.MONTH -> "Month" })
                    }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ vm.shift(if (period == Period.MONTH) -30 else if (period == Period.WEEK) -7 else -1) }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Earlier")
                }
                Text(
                    when (period) {
                        Period.DAY -> if (date == LocalDate.now()) "Today" else Format.day(date)
                        Period.WEEK -> "${Format.day(bounds.first)} – ${Format.day(bounds.second)}"
                        Period.MONTH -> date.month.name.lowercase().replaceFirstChar { it.uppercase() } + " ${date.year}"
                    },
                    Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                IconButton({ vm.shift(if (period == Period.MONTH) 30 else if (period == Period.WEEK) 7 else 1) }, enabled = date < LocalDate.now()) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, "Later")
                }
            }
        }
        if (period == Period.DAY) {
            val total = dayRows.sumOf { it.foregroundMs }
            item {
                SectionCard {
                    Row {
                        StatTile("Total", Format.duration(total), Modifier.weight(1f))
                        StatTile("Apps", dayRows.size.toString(), Modifier.weight(1f))
                        StatTile("Sessions", dayRows.sumOf { it.sessions }.toString(), Modifier.weight(1f))
                    }
                }
            }
            if (dayRows.isEmpty()) item { EmptyState(Icons.Outlined.Apps, "No usage recorded", "Nothing was recorded for this day.") }
            items(dayRows, key = { it.id }) { r ->
                AppUsageRow(r.packageName, r.appName, r.foregroundMs, r.sessions, if (total > 0) r.foregroundMs.toFloat() / total else 0f,
                    subtitle = listOfNotNull(r.firstUsedMs?.let { "first ${Format.time(it)}" }, r.lastUsedMs?.let { "last ${Format.time(it)}" }).joinToString(" · "))
            }
        } else {
            val total = rangeApps.sumOf { it.foregroundMs }
            val days = (bounds.first.datesUntil(bounds.second.plusDays(1)).toList())
            val byDate = dayTotals.associateBy { it.date }
            item {
                SectionCard {
                    Row {
                        StatTile("Total", Format.duration(total), Modifier.weight(1f))
                        StatTile("Daily average", Format.duration(if (dayTotals.isEmpty()) 0 else total / dayTotals.size), Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(16.dp))
                    BarChart(days.map { (if (period == Period.WEEK) it.dayOfWeek.name.take(2) else it.dayOfMonth.toString()) to (byDate[it.toString()]?.foregroundMs ?: 0L) },
                        format = Format::duration)
                }
            }
            if (rangeApps.isEmpty()) item { EmptyState(Icons.Outlined.Apps, "No usage recorded", "Nothing was recorded in this period.") }
            items(rangeApps, key = { it.packageName }) { a ->
                AppUsageRow(a.packageName, a.appName, a.foregroundMs, a.sessions, if (total > 0) a.foregroundMs.toFloat() / total else 0f,
                    subtitle = "used on ${a.days} day(s)")
            }
        }
    }
}

@Composable
private fun AppUsageRow(pkg: String, name: String?, ms: Long, sessions: Int, share: Float, subtitle: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(pkg, name)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name ?: pkg, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                Text(Format.duration(ms), style = MaterialTheme.typography.labelLarge)
            }
            Text("$sessions session${if (sessions == 1) "" else "s"}" + if (subtitle.isNotBlank()) " · $subtitle" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            ShareBar(share)
        }
    }
}

@Composable
private fun EventsTab(vm: ActivityViewModel) {
    val events by vm.events.collectAsStateWithLifecycle()
    val sc = LocalStatus.current
    if (events.isEmpty()) {
        EmptyState(Icons.Outlined.SystemUpdate, "No app changes yet",
            "Installs, updates and uninstalls appear here once monitoring is on. The first check records what is already installed without listing it as new.")
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp)) {
        items(events, key = { it.id }) { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(e.packageName, e.appName)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.appName ?: e.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(e.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        (if (e.approximate) "Noticed " else "") + Format.dateTime(e.occurredAtMs) +
                            (e.versionName?.let { " · v$it" } ?: "") + if (e.approximate) " (exact time not reported by Android)" else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusPill(Format.label(e.eventType)!!, when (e.eventType) { "installed" -> sc.ok; "uninstalled" -> sc.bad; else -> sc.muted })
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun ReportsTab(vm: ActivityViewModel) {
    val reports by vm.reports.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            OutlinedButton(onClick = { vm.generateReportNow() }, modifier = Modifier.fillMaxWidth()) { Text("Generate today's report now") }
            Text("Reports are also made automatically at the time set in Settings (23:30 by default; Android may run it a few minutes late).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
        if (reports.isEmpty()) item { EmptyState(Icons.Outlined.Description, "No reports yet", "Your first daily report appears tonight.") }
        items(reports, key = { it.id }) { r ->
            SectionCard(title = Format.day(LocalDate.parse(r.date))) {
                Row {
                    StatTile("Total", Format.duration(r.totalForegroundMs), Modifier.weight(1f))
                    StatTile("Apps", r.appCount.toString(), Modifier.weight(1f))
                    StatTile("Sessions", r.sessions.toString(), Modifier.weight(1f))
                }
                Text("${r.installs} installed · ${r.updates} updated · ${r.uninstalls} uninstalled",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                vm.topApps(r).take(5).forEach { t ->
                    Row(Modifier.padding(vertical = 2.dp)) {
                        Text(t.appName ?: t.packageName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${Format.duration(t.foregroundMs)} · ${t.sessions}", style = MaterialTheme.typography.labelLarge)
                    }
                }
                Text(if (r.syncedAtMs != null && r.syncedAtMs >= r.generatedAtMs) "Uploaded" else "Kept on phone, not uploaded yet",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}
