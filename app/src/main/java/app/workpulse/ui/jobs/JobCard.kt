package app.workpulse.ui.jobs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.workpulse.core.Format
import app.workpulse.data.db.JobEntity
import app.workpulse.data.db.TrackedJobEntity
import app.workpulse.jobs.Countries
import app.workpulse.ui.components.StatusPill
import app.workpulse.ui.theme.LocalStatus

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JobCard(job: JobEntity, tracked: TrackedJobEntity?, onClick: () -> Unit, onBookmark: () -> Unit) {
    val sc = LocalStatus.current
    Card(onClick = onClick, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(job.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(job.company, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    Text(listOfNotNull(job.location ?: Countries.name(job.country).takeIf { job.country != null },
                        Format.relativeDay(job.postedAt)?.let { "posted $it" }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onBookmark) {
                    if (tracked?.bookmarked == true) Icon(Icons.Filled.Bookmark, "Remove bookmark", tint = MaterialTheme.colorScheme.primary)
                    else Icon(Icons.Outlined.BookmarkBorder, "Bookmark")
                }
            }
            job.summary?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tracked?.status?.let { StatusPill(Format.label(it)!!, MaterialTheme.colorScheme.secondary) }
                job.experienceLevel?.let { StatusPill(Format.label(it)!!, sc.muted) }
                job.employmentType?.let { StatusPill(Format.label(it)!!, sc.muted) }
                StatusPill(job.source, sc.muted)
                if (job.verification == "verified") StatusPill("Verified", sc.ok, Icons.Outlined.Verified)
                else StatusPill("Unverified", sc.warn)
                Format.daysUntil(job.deadline)?.let { d ->
                    if (d in 0..14) StatusPill(if (d == 0L) "Closes today" else "Closes in $d d", sc.warn, Icons.Outlined.Schedule)
                }
                if (job.nationalityRestriction != null) StatusPill("Nationality restricted", sc.bad, Icons.Outlined.Block)
                if (job.status != "active") StatusPill(Format.label(job.status)!!, sc.bad)
            }
        }
    }
}

/** Compact row for the dashboard. */
@Composable
fun JobRow(job: JobEntity, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(job.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        Text(listOfNotNull(job.company, job.city, Format.relativeDay(job.postedAt)).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
