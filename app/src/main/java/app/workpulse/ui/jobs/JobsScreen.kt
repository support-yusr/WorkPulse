package app.workpulse.ui.jobs

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.workpulse.AppContainer
import app.workpulse.core.Format
import app.workpulse.jobs.Countries
import app.workpulse.jobs.JobFilter
import app.workpulse.jobs.SortOrder
import app.workpulse.ui.JobsViewModel
import app.workpulse.ui.components.EmptyState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobsScreen(c: AppContainer, onJob: (String) -> Unit, onImport: () -> Unit) {
    val vm: JobsViewModel = viewModel { JobsViewModel(c) }
    val items by vm.items.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val lastSync by vm.lastSync.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var showFilters by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }

    val pickFeed = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val text = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
        if (text != null) vm.importFeed(text)
    }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.consumeMessage() } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End) {
                DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                    DropdownMenuItem(text = { Text("Add from a link") }, leadingIcon = { Icon(Icons.Outlined.Link, null) },
                        onClick = { addMenu = false; onImport() })
                    DropdownMenuItem(text = { Text("Import a job feed file") }, leadingIcon = { Icon(Icons.Outlined.FileOpen, null) },
                        onClick = { addMenu = false; pickFeed.launch(arrayOf("application/json", "text/plain", "*/*")) })
                }
                FloatingActionButton(onClick = { addMenu = true }) { Icon(Icons.Outlined.Add, "Add a job") }
            }
        },
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            Row(Modifier.padding(16.dp, 16.dp, 8.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Jobs", style = MaterialTheme.typography.headlineMedium)
                    Text("${items?.size ?: 0} shown · refreshed ${lastSync?.let { Format.dateTime(it.finishedAtMs) } ?: "never"}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = vm::refresh) { Icon(Icons.Outlined.Refresh, "Refresh jobs") }
                BadgedBox(badge = { if (filter.activeCount > 0) Badge { Text("${filter.activeCount}") } }) {
                    IconButton(onClick = { showFilters = true }) { Icon(Icons.Outlined.FilterList, "Filters") }
                }
            }
            OutlinedTextField(
                value = filter.query, onValueChange = { q -> vm.update { it.copy(query = q) } },
                leadingIcon = { Icon(Icons.Outlined.Search, null) }, placeholder = { Text("Title, company, keyword") },
                singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(filter.country == null, { vm.update { it.copy(country = null) } }, { Text("All countries") })
                }
                items(listOf("QA", "SA", "BH")) { code ->
                    FilterChip(filter.country == code, { vm.update { it.copy(country = code) } }, { Text(Countries.name(code)) })
                }
                item {
                    FilterChip(filter.experienceLevels == setOf("internship", "entry", "junior"),
                        { vm.update { it.copy(experienceLevels = if (it.experienceLevels.isEmpty()) setOf("internship", "entry", "junior") else emptySet()) } },
                        { Text("Entry level") })
                }
                item {
                    FilterChip(filter.sort == SortOrder.DEADLINE,
                        { vm.update { it.copy(sort = if (it.sort == SortOrder.NEWEST) SortOrder.DEADLINE else SortOrder.NEWEST) } },
                        { Text(if (filter.sort == SortOrder.DEADLINE) "Closing soonest" else "Newest first") })
                }
            }
            val list = items
            when {
                list == null -> Unit
                list.isEmpty() -> EmptyState(Icons.Outlined.SearchOff, "No jobs match",
                    if (filter.activeCount > 0 || filter.query.isNotBlank()) "Try removing a filter." else "Sign in to sync jobs, or add one from a link with the + button.")
                else -> LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(list, key = { it.job.id }) { item ->
                        JobCard(item.job, item.tracked, onClick = { onJob(item.job.id) }, onBookmark = { vm.toggleBookmark(item.job.id) })
                    }
                }
            }
        }
    }
    if (showFilters) {
        ModalBottomSheet(onDismissRequest = { showFilters = false }) {
            FilterSheet(vm, filter) { showFilters = false }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(vm: JobsViewModel, f: JobFilter, close: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Filters", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.update { JobFilter(query = it.query, country = it.country, sort = it.sort) } }) { Text("Clear") }
        }
        Group("Country") {
            Chip("All", f.country == null) { vm.update { it.copy(country = null) } }
            (listOf("QA", "SA", "BH") + vm.facets { it.country }.filter { it !in listOf("QA", "SA", "BH") }).forEach { code ->
                Chip(Countries.name(code), f.country == code) { vm.update { it.copy(country = code) } }
            }
        }
        Picker("City", f.city, vm.facets { if (f.country == null || it.country == f.country) it.city else null }.take(15)) { v -> vm.update { it.copy(city = v) } }
        Group("Experience") {
            listOf("internship", "entry", "junior", "mid", "senior").forEach { lvl ->
                Chip(Format.label(lvl)!!, lvl in f.experienceLevels) {
                    vm.update { it.copy(experienceLevels = if (lvl in it.experienceLevels) it.experienceLevels - lvl else it.experienceLevels + lvl) }
                }
            }
        }
        Group("Employment type") {
            listOf("full_time", "part_time", "contract", "internship", "temporary").forEach { t ->
                Chip(Format.label(t)!!, t in f.employmentTypes) {
                    vm.update { it.copy(employmentTypes = if (t in it.employmentTypes) it.employmentTypes - t else it.employmentTypes + t) }
                }
            }
        }
        Group("Posted") {
            listOf(null to "Any time", 1 to "24 hours", 7 to "7 days", 30 to "30 days").forEach { (d, label) ->
                Chip(label, f.postedWithinDays == d) { vm.update { it.copy(postedWithinDays = d) } }
            }
        }
        Picker("Company", f.company, vm.facets { it.company }.take(20)) { v -> vm.update { it.copy(company = v) } }
        Picker("Industry", f.industry, vm.facets { it.industry }.take(15)) { v -> vm.update { it.copy(industry = v) } }
        Group("Source") {
            vm.facets { it.source }.take(12).forEach { s ->
                Chip(s, s in f.sources) { vm.update { it.copy(sources = if (s in it.sources) it.sources - s else it.sources + s) } }
            }
        }
        Toggle("Hide nationality-restricted roles", f.hideRestricted) { v -> vm.update { it.copy(hideRestricted = v) } }
        Toggle("Hide expired listings", f.hideExpired) { v -> vm.update { it.copy(hideExpired = v) } }
        Toggle("Verified postings only", f.verifiedOnly) { v -> vm.update { it.copy(verifiedOnly = v) } }
        androidx.compose.material3.Button(onClick = close, modifier = Modifier.fillMaxWidth()) { Text("Show results") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) =
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })

@Composable
private fun Picker(title: String, value: String?, options: List<String>, set: (String?) -> Unit) {
    if (options.isEmpty() && value == null) return
    Group(title) {
        Chip("Any", value == null) { set(null) }
        options.forEach { o -> Chip(o, value == o) { set(if (value == o) null else o) } }
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, set: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = set)
    }
}
