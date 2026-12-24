package app.workpulse.ui.jobs

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.workpulse.AppContainer
import app.workpulse.core.Format
import app.workpulse.jobs.Countries
import app.workpulse.jobs.TRACKER_STATUSES
import app.workpulse.ui.JobDetailViewModel
import app.workpulse.ui.components.KeyValue
import app.workpulse.ui.components.SectionCard
import app.workpulse.ui.theme.LocalStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun JobDetailScreen(c: AppContainer, jobId: String, onBack: () -> Unit) {
    val vm: JobDetailViewModel = viewModel(key = jobId) { JobDetailViewModel(c, jobId) }
    val job by vm.job.collectAsStateWithLifecycle()
    val tracked by vm.tracked.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val sc = LocalStatus.current
    var notes by remember(jobId) { mutableStateOf("") }
    var edited by remember(jobId) { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // The tracker row loads after the first frame (and may arrive later from sync): show it until the user types.
    LaunchedEffect(tracked?.notes) { if (!edited) notes = tracked?.notes.orEmpty() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Job") },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
            actions = {
                val j = job
                if (j != null) {
                    IconButton({
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, "${j.title} - ${j.company}\n${j.applyUrl}"), "Share job"))
                    }) { Icon(Icons.Outlined.Share, "Share") }
                    if (j.origin != "remote") IconButton({ confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete job") }
                }
                IconButton(vm::toggleBookmark) {
                    if (tracked?.bookmarked == true) Icon(Icons.Filled.Bookmark, "Remove bookmark", tint = MaterialTheme.colorScheme.primary)
                    else Icon(Icons.Outlined.BookmarkBorder, "Bookmark")
                }
            },
        )
    }) { inner ->
        val j = job ?: return@Scaffold
        Column(Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column {
                Text(j.title, style = MaterialTheme.typography.headlineSmall)
                Text(j.company, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(listOfNotNull(j.location ?: Countries.name(j.country).takeIf { j.country != null }, Format.relativeDay(j.postedAt)?.let { "posted $it" })
                    .joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // APPLY goes straight to the link the source published: the employer's page or the listing itself.
            Button(
                onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(j.applyUrl))) },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(),
            ) {
                Text("APPLY", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
            }
            Text("Opens " + (runCatching { Uri.parse(j.applyUrl).host }.getOrNull() ?: j.applyUrl) + " in your browser.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (j.nationalityRestriction != null) {
                SectionCard {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.WarningAmber, null, tint = sc.bad)
                        Spacer(Modifier.width(8.dp))
                        Text(j.nationalityRestriction, color = sc.bad)
                    }
                }
            }
            Format.daysUntil(j.deadline)?.let { d ->
                if (d >= 0) Text(if (d == 0L) "Closes today" else "Closes in $d day(s) (${j.deadline})", color = if (d <= 14) sc.warn else MaterialTheme.colorScheme.onSurface)
                else Text("Deadline ${j.deadline} has passed", color = sc.bad)
            }

            SectionCard(title = "My application") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TRACKER_STATUSES.forEach { s ->
                        FilterChip(tracked?.status == s, { vm.setStatus(if (tracked?.status == s) null else s) }, { Text(Format.label(s)!!) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Applied on: " + (tracked?.appliedOn ?: "not set"), Modifier.weight(1f))
                    TextButton({ vm.setAppliedOn(LocalDate.now().toString()) }) { Text("Today") }
                    if (tracked?.appliedOn != null) TextButton({ vm.setAppliedOn(null) }) { Text("Clear") }
                }
                OutlinedTextField(
                    value = notes, onValueChange = { notes = it; edited = true; vm.setNotes(it) },
                    label = { Text("Private notes") }, minLines = 3, modifier = Modifier.fillMaxWidth(),
                )
            }

            j.summary?.let { SectionCard(title = "Summary") { Text(it, style = MaterialTheme.typography.bodyMedium) } }

            SectionCard(title = "Details") {
                KeyValue("Experience", listOfNotNull(Format.label(j.experienceLevel), j.experienceText).joinToString(" - ").ifBlank { null })
                KeyValue("Type", Format.label(j.employmentType))
                KeyValue("Industry", j.industry)
                KeyValue("Posted", j.postedAt)
                KeyValue("Deadline", j.deadline)
                KeyValue("Source", j.source)
                KeyValue("Status", Format.label(j.status))
                KeyValue("Verification", (if (j.verification == "verified") "Verified" else "Unverified") + (j.verificationNote?.let { " - $it" } ?: ""))
                val extra = j.extraJson?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                KeyValue("Pay (as stated)", (extra?.get("salary_text") as? JsonPrimitive)?.contentOrNull)
                KeyValue("Track", (extra?.get("track") as? JsonPrimitive)?.contentOrNull)
                KeyValue("CV to use", (extra?.get("cv_variant") as? JsonPrimitive)?.contentOrNull)
                if (j.sourceUrl != null && j.sourceUrl != j.applyUrl) {
                    TextButton({ context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(j.sourceUrl))) }) { Text("Open where it was found") }
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this job?") },
            text = { Text("It is removed from this phone" + if (job?.ownerId != null) " and from your account." else ".") },
            confirmButton = { TextButton({ confirmDelete = false; vm.delete(onBack) }) { Text("Delete") } },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
