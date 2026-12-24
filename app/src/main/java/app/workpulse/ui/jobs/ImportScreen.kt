package app.workpulse.ui.jobs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.workpulse.AppContainer
import app.workpulse.jobs.Countries
import app.workpulse.jobs.JobDraft
import app.workpulse.ui.ImportState
import app.workpulse.ui.JobsViewModel

/**
 * Add a job from a link (pasted, or shared from a browser / the LinkedIn app). The page is read once for
 * its published job data; every field stays editable and nothing unknown is filled in for you.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(c: AppContainer, initialUrl: String?, onBack: () -> Unit, onSaved: (String) -> Unit) {
    val vm: JobsViewModel = viewModel(key = "import") { JobsViewModel(c) }
    val state by vm.importState.collectAsStateWithLifecycle()
    var url by remember { mutableStateOf(initialUrl.orEmpty()) }
    LaunchedEffect(initialUrl) { if (!initialUrl.isNullOrBlank()) vm.startImport(initialUrl) }
    LaunchedEffect(state) { (state as? ImportState.Saved)?.let { vm.resetImport(); onSaved(it.jobId) } }
    DisposableEffect(Unit) { onDispose { vm.resetImport() } }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Add a job") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } })
    }) { inner ->
        Column(Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val s = state) {
                ImportState.Idle, is ImportState.Saved -> {
                    Text("Paste the link to a job posting - LinkedIn, a company careers page, a recruiter or a job board. " +
                        "You can also use Share > WorkPulse from your browser or the LinkedIn app.",
                        style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(url, { url = it }, label = { Text("Job link") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button({ vm.startImport(url) }, enabled = url.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Read the posting") }
                    OutlinedButton({ vm.startBlankImport() }, modifier = Modifier.fillMaxWidth()) { Text("Enter details by hand") }
                }
                ImportState.Loading -> {
                    CircularProgressIndicator()
                    Text("Reading the posting…")
                }
                is ImportState.Editing -> DraftForm(s.draft, onChange = vm::editDraft, onSave = vm::saveDraft)
            }
        }
    }
}

@Composable
private fun DraftForm(d: JobDraft, onChange: (JobDraft) -> Unit, onSave: (JobDraft) -> Unit) {
    d.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    Field("Job title *", d.title) { onChange(d.copy(title = it)) }
    Field("Company *", d.company) { onChange(d.copy(company = it)) }
    Field("Location", d.location.orEmpty()) { onChange(d.copy(location = it.ifBlank { null }, country = Countries.of(it) ?: d.country)) }
    Field("Apply link *", d.applyUrl) { onChange(d.copy(applyUrl = it, verified = false)) }
    Field("Posted on (YYYY-MM-DD)", d.postedAt.orEmpty()) { onChange(d.copy(postedAt = it.ifBlank { null })) }
    Field("Deadline (YYYY-MM-DD)", d.deadline.orEmpty()) { onChange(d.copy(deadline = it.ifBlank { null })) }
    Field("Experience required", d.experienceText.orEmpty()) { onChange(d.copy(experienceText = it.ifBlank { null })) }
    OutlinedTextField(d.summary.orEmpty(), { onChange(d.copy(summary = it.ifBlank { null })) }, label = { Text("Summary") },
        minLines = 3, modifier = Modifier.fillMaxWidth())
    val dateOk = listOf(d.postedAt, d.deadline).all { it == null || it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) }
    val valid = d.title.isNotBlank() && d.company.isNotBlank() && d.applyUrl.startsWith("http") && dateOk
    Button({ onSave(d) }, enabled = valid, modifier = Modifier.fillMaxWidth()) { Text("Save job") }
    if (!dateOk) Text("Dates must look like 2027-01-31.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Field(label: String, value: String, set: (String) -> Unit) =
    OutlinedTextField(value, set, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
