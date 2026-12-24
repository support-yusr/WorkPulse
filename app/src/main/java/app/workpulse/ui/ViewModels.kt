package app.workpulse.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.workpulse.AppContainer
import app.workpulse.core.AppConfig
import app.workpulse.core.Settings
import app.workpulse.data.db.AppEventEntity
import app.workpulse.data.db.AppTotal
import app.workpulse.data.db.DailyReportEntity
import app.workpulse.data.db.DailyUsageEntity
import app.workpulse.data.db.DayTotal
import app.workpulse.data.db.JobEntity
import app.workpulse.data.db.SyncLogEntity
import app.workpulse.data.db.TrackedJobEntity
import app.workpulse.data.remote.AuthResult
import app.workpulse.jobs.FeedImport
import app.workpulse.jobs.JobDraft
import app.workpulse.jobs.JobFilter
import app.workpulse.jobs.JobItem
import app.workpulse.jobs.JobSearch
import app.workpulse.update.AvailableUpdate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

private fun <T> kotlinx.coroutines.flow.Flow<T>.state(vm: ViewModel, initial: T): StateFlow<T> =
    stateIn(vm.viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

class MainViewModel(c: AppContainer) : ViewModel() {
    val settings: StateFlow<Settings?> = c.settings.settings.map<Settings, Settings?> { it }.state(this, null)
}

data class MonitorStatus(val enabled: Boolean, val permission: Boolean)

class DashboardViewModel(private val c: AppContainer) : ViewModel() {
    private val _today = MutableStateFlow<List<DailyUsageEntity>>(emptyList())
    val today = _today.asStateFlow()
    private val _status = MutableStateFlow(MonitorStatus(false, false))
    val status = _status.asStateFlow()

    val events = c.db.events().observeRecent(6).state(this, emptyList())
    val newestJobs = c.jobs.observeNewest(5).state(this, emptyList())
    val lastActivitySync = c.db.syncLog().observeLastSuccess("activity").state(this, null)
    val lastJobsSync = c.db.syncLog().observeLastSuccess("jobs").state(this, null)
    val recentActivitySync = c.db.syncLog().observe("activity", 1).map { it.firstOrNull() }.state(this, null)
    val pending = combine(c.db.usage().observePendingDaily(), c.db.events().observePending(), c.db.reports().observePending()) { a, b, d -> a + b + d }
        .state(this, 0)
    val session = c.auth.session.state(this, null)

    fun refresh() = viewModelScope.launch {
        val s = c.settings.current()
        _status.value = MonitorStatus(s.monitoringEnabled, c.device.hasUsageAccess())
        if (s.monitoringEnabled) {
            c.activity.collect()
            c.activity.reconcilePackages() // catches changes made while the app wasn't running
        }
        _today.value = c.activity.todayLive()
    }
}

enum class Period { DAY, WEEK, MONTH }

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityViewModel(private val c: AppContainer) : ViewModel() {
    val period = MutableStateFlow(Period.DAY)
    val date = MutableStateFlow(LocalDate.now())

    private val range = combine(period, date) { p, d ->
        when (p) {
            Period.DAY -> d to d
            Period.WEEK -> d.minusDays(6) to d
            Period.MONTH -> d.withDayOfMonth(1) to d.with(TemporalAdjusters.lastDayOfMonth())
        }
    }
    val dayRows: StateFlow<List<DailyUsageEntity>> = date.flatMapLatest { c.db.usage().observeDaily(it.toString()) }.state(this, emptyList())
    val rangeApps: StateFlow<List<AppTotal>> = range.flatMapLatest { (a, b) -> c.db.usage().observeRange(a.toString(), b.toString()) }.state(this, emptyList())
    val dayTotals: StateFlow<List<DayTotal>> = range.flatMapLatest { (a, b) -> c.db.usage().observeDayTotals(a.toString(), b.toString()) }.state(this, emptyList())
    val events: StateFlow<List<AppEventEntity>> = c.db.events().observeRecent(200).state(this, emptyList())
    val reports: StateFlow<List<DailyReportEntity>> = c.db.reports().observeRecent(90).state(this, emptyList())
    val rangeBounds = range.state(this, LocalDate.now() to LocalDate.now())

    fun refresh() = viewModelScope.launch { c.activity.collect() }
    fun shift(days: Long) { date.value = date.value.plusDays(days).coerceAtMost(LocalDate.now()) }
    fun generateReportNow() = viewModelScope.launch {
        c.activity.collect(); c.reports.generate(date.value); c.scheduler.syncNow()
    }
    fun topApps(r: DailyReportEntity) = c.reports.topApps(r)
}

sealed interface ImportState {
    data object Idle : ImportState
    data object Loading : ImportState
    data class Editing(val draft: JobDraft) : ImportState
    data class Saved(val jobId: String) : ImportState
}

@OptIn(ExperimentalCoroutinesApi::class)
class JobsViewModel(private val c: AppContainer) : ViewModel() {
    private val _filter = MutableStateFlow(JobFilter())
    val filter = _filter.asStateFlow()
    val items: StateFlow<List<JobItem>?> = c.jobs.observe(_filter).map<List<JobItem>, List<JobItem>?> { it }.state(this, null)
    val allJobs: StateFlow<List<JobEntity>> = c.jobs.observeAllJobs().state(this, emptyList())
    val lastSync = c.db.syncLog().observe("jobs", 1).map { it.firstOrNull() }.state(this, null)
    val signedIn = c.auth.session.map { it != null }.state(this, false)
    val backend = AppConfig.backendConfigured

    private val _importState = MutableStateFlow<ImportState>(ImportState.Idle)
    val importState = _importState.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    init {
        viewModelScope.launch { _filter.value = _filter.value.copy(country = c.settings.current().defaultCountry.ifBlank { null }) }
    }

    fun update(f: (JobFilter) -> JobFilter) { _filter.value = f(_filter.value) }
    fun facets(pick: (JobEntity) -> String?) = JobSearch.facets(allJobs.value, pick)
    fun refresh() {
        if (backend) { c.scheduler.refreshJobsNow(); c.scheduler.syncNow(); _message.value = "Refreshing jobs…" }
        else _message.value = "Offline build: showing the jobs bundled with the app. Import a feed or add a job by link to add more."
    }
    fun toggleBookmark(id: String) = viewModelScope.launch { c.jobs.toggleBookmark(id); c.scheduler.syncNow() }
    fun consumeMessage() { _message.value = null }

    fun startImport(url: String) = viewModelScope.launch {
        _importState.value = ImportState.Loading
        _importState.value = ImportState.Editing(c.jobs.importer.draftFromUrl(url))
    }
    fun startBlankImport() { _importState.value = ImportState.Editing(JobDraft()) }
    fun editDraft(d: JobDraft) { _importState.value = ImportState.Editing(d) }
    fun saveDraft(d: JobDraft) = viewModelScope.launch {
        val job = c.jobs.saveManual(d)
        _importState.value = ImportState.Saved(job.id)
        c.scheduler.syncNow()
    }
    fun resetImport() { _importState.value = ImportState.Idle }

    fun importFeed(text: String) = viewModelScope.launch {
        val r: FeedImport = c.jobs.importFeed(text)
        _message.value = "Imported ${r.jobs.size} job(s) from ${r.generator}" + if (r.errors.isNotEmpty()) "; ${r.errors.size} skipped" else ""
    }
}

class JobDetailViewModel(private val c: AppContainer, val jobId: String) : ViewModel() {
    val job = c.jobs.observeJob(jobId).state(this, null)
    val tracked: StateFlow<TrackedJobEntity?> = c.jobs.observeTracked(jobId).state(this, null)
    private var notesJob: Job? = null

    fun toggleBookmark() = viewModelScope.launch { c.jobs.toggleBookmark(jobId); c.scheduler.syncNow() }
    fun setStatus(s: String?) = viewModelScope.launch { c.jobs.setStatus(jobId, s); c.scheduler.syncNow() }
    fun setAppliedOn(d: String?) = viewModelScope.launch { c.jobs.setAppliedOn(jobId, d); c.scheduler.syncNow() }
    fun setNotes(n: String) {
        notesJob?.cancel()
        notesJob = viewModelScope.launch { kotlinx.coroutines.delay(600); c.jobs.setNotes(jobId, n); c.scheduler.syncNow() }
    }
    fun delete(done: () -> Unit) = viewModelScope.launch { c.jobs.deleteLocalJob(jobId); done() }
}

class SavedViewModel(c: AppContainer) : ViewModel() {
    val status = MutableStateFlow<String?>(null)
    val items = combine(c.jobs.observeTracker(), status) { list, s ->
        if (s == null) list else if (s == "bookmarked") list.filter { it.tracked?.bookmarked == true } else list.filter { it.tracked?.status == s }
    }.state(this, emptyList())
    val counts = c.jobs.observeTracker().map { list ->
        list.groupingBy { it.tracked?.status ?: "" }.eachCount() + ("bookmarked" to list.count { it.tracked?.bookmarked == true })
    }.state(this, emptyMap())
}

class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val settings = c.settings.settings.map<Settings, Settings?> { it }.state(this, null)
    val session = c.auth.session.state(this, null)
    val activityLog: StateFlow<List<SyncLogEntity>> = c.db.syncLog().observe("activity", 10).state(this, emptyList())
    val backend = AppConfig.backendConfigured
    val updatesConfigured = AppConfig.updatesConfigured
    private val _permission = MutableStateFlow(false)
    val permission = _permission.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val _update = MutableStateFlow<AvailableUpdate?>(null)
    val update = _update.asStateFlow()

    fun refreshPermission() { _permission.value = c.device.hasUsageAccess() }
    fun consumeMessage() { _message.value = null }

    private fun act(work: suspend () -> String?) = viewModelScope.launch {
        _busy.value = true
        try { _message.value = work() } catch (e: Exception) { _message.value = e.message ?: "Something went wrong" } finally { _busy.value = false }
    }

    fun setMonitoring(on: Boolean) = act {
        c.activity.setMonitoring(on)
        c.applySchedules()
        if (on) { c.activity.collect(); c.activity.reconcilePackages() }
        if (on) "Activity monitoring is on" else "Activity monitoring is off. Nothing is recorded until you turn it back on."
    }
    fun setReportTime(h: Int, m: Int) = act { c.settings.setReportTime(h, m); c.scheduler.scheduleReport(h, m); "Daily report time set to %02d:%02d".format(h, m) }
    fun setUpload(on: Boolean) = act { c.settings.setUploadActivity(on); if (on) c.scheduler.syncNow(); null }
    fun setCountry(code: String) = act { c.settings.setDefaultCountry(code); null }
    fun syncNow() = act { c.scheduler.syncNow(); "Sync queued; it runs as soon as there is a connection." }

    fun signIn(email: String, password: String, create: Boolean, done: () -> Unit) = act {
        val r = if (create) c.auth.signUp(email, password) else c.auth.signIn(email, password)
        when (r) {
            AuthResult.Ok -> { c.applySchedules(); c.scheduler.syncNow(); done(); "Signed in" }
            AuthResult.CheckEmail -> { done(); "Check your email to confirm the account, then sign in." }
            is AuthResult.Failed -> r.message
        }
    }
    fun signOut() = act { c.auth.signOut(); "Signed out. Local data stays on this phone." }
    fun deleteLocalActivity() = act { c.activity.deleteLocalActivityData(); "Activity data on this phone deleted." }
    fun deleteRemoteActivity() = act { c.auth.deleteRemoteActivity(); "Uploaded activity data deleted from the server." }
    fun deleteAccount() = act {
        c.auth.deleteAccount()
        c.activity.deleteLocalActivityData()
        c.db.tracker().clear()
        "Account and all its server data deleted."
    }
    fun checkUpdate() = act {
        c.settings.setLastUpdateCheck(System.currentTimeMillis())
        val u = c.updater.check()
        _update.value = u
        if (u == null) "You have the latest version (${AppConfig.versionName})." else null
    }
    fun installUpdate(launchPermission: () -> Unit) = act {
        val u = _update.value ?: return@act null
        if (!c.updater.canInstall()) { launchPermission(); return@act "Allow WorkPulse to install updates, then tap Install again." }
        val f = c.updater.download(u)
        c.updater.install(f)
        null
    }
    fun installPermissionIntent() = c.updater.installPermissionIntent()
}
