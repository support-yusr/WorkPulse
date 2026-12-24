package app.workpulse.ui.saved

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.workpulse.AppContainer
import app.workpulse.core.Format
import app.workpulse.jobs.TRACKER_STATUSES
import app.workpulse.ui.SavedViewModel
import app.workpulse.ui.components.EmptyState
import app.workpulse.ui.jobs.JobCard

@Composable
fun SavedScreen(c: AppContainer, onJob: (String) -> Unit) {
    val vm: SavedViewModel = viewModel { SavedViewModel(c) }
    val items by vm.items.collectAsStateWithLifecycle()
    val counts by vm.counts.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Text("My applications", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { FilterChip(status == null, { vm.status.value = null }, { Text("All") }) }
            item { FilterChip(status == "bookmarked", { vm.status.value = "bookmarked" }, { Text("Bookmarked (${counts["bookmarked"] ?: 0})") }) }
            items(TRACKER_STATUSES) { s ->
                FilterChip(status == s, { vm.status.value = s }, { Text("${Format.label(s)} (${counts[s] ?: 0})") })
            }
        }
        if (items.isEmpty()) {
            EmptyState(Icons.Outlined.BookmarkBorder, "Nothing here yet",
                "Bookmark a job or set its status (Interested, Applied, Interview…) and it appears here. This list is private to your account.")
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(items, key = { it.job.id }) { item ->
                    JobCard(item.job, item.tracked, onClick = { onJob(item.job.id) }, onBookmark = { onJob(item.job.id) })
                }
            }
        }
    }
}
