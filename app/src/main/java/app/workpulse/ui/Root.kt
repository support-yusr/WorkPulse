package app.workpulse.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.workpulse.AppContainer
import app.workpulse.ui.jobs.ImportScreen
import app.workpulse.ui.jobs.JobDetailScreen
import app.workpulse.ui.jobs.JobsScreen
import app.workpulse.ui.onboarding.OnboardingScreen
import app.workpulse.ui.saved.SavedScreen
import app.workpulse.ui.settings.SettingsScreen

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("jobs", "Jobs", Icons.Outlined.WorkOutline),
    Tab("saved", "Tracker", Icons.Outlined.TrackChanges),
    Tab("settings", "Settings", Icons.Outlined.Settings),
)

// Routes reachable from a notification or deep link but not shown as tabs.
private val deepRoutes = setOf("jobs", "saved", "settings")

@Composable
fun WorkPulseRoot(
    container: AppContainer,
    sharedUrl: String?,
    onSharedUrlConsumed: () -> Unit,
    startRoute: String?,
    onRouteConsumed: () -> Unit,
) {
    val main: MainViewModel = viewModel { MainViewModel(container) }
    val settings by main.settings.collectAsStateWithLifecycle()
    val s = settings ?: return // first frame while settings load
    if (!s.onboardingDone) {
        OnboardingScreen(container)
        return
    }

    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route

    // Show a banner if monitoring is on but Usage Access was turned off. Re-checked each time the app resumes.
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var usageOff by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, s.monitoringEnabled) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                usageOff = s.monitoringEnabled && !app.workpulse.monitor.AndroidDeviceAccess(context).hasUsageAccess()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    fun go(route: String) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    LaunchedEffect(sharedUrl) {
        if (sharedUrl != null) {
            nav.navigate("import?url=" + android.net.Uri.encode(sharedUrl))
            onSharedUrlConsumed()
        }
    }
    LaunchedEffect(startRoute) {
        if (startRoute != null && startRoute in deepRoutes) {
            if (tabs.any { it.route == startRoute }) go(startRoute) else nav.navigate(startRoute)
            onRouteConsumed()
        }
    }

    Scaffold(
        bottomBar = {
            if (tabs.any { it.route == current }) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    tabs.forEach { t ->
                        NavigationBarItem(
                            selected = current == t.route,
                            onClick = { go(t.route) },
                            icon = { Icon(t.icon, null) },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
      androidx.compose.foundation.layout.Column(Modifier.padding(padding)) {
        if (usageOff) {
            androidx.compose.material3.Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth().clickable {
                    runCatching {
                        context.startActivity(
                            app.workpulse.monitor.AndroidDeviceAccess.usageAccessSettings(context)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }.onFailure {
                        context.startActivity(
                            android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
            ) {
                Text(
                    "Monitoring is off — Usage Access was turned off. Tap to turn it back on.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(16.dp, 12.dp),
                )
            }
        }
        NavHost(nav, startDestination = "jobs") {
            composable("jobs") { JobsScreen(container, onJob = { nav.navigate("job/$it") }, onImport = { nav.navigate("import") }) }
            composable("saved") { SavedScreen(container, onJob = { nav.navigate("job/$it") }) }
            composable("settings") { SettingsScreen(container) }
            composable("job/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { e ->
                JobDetailScreen(container, e.arguments!!.getString("id")!!, onBack = { nav.popBackStack() })
            }
            composable("import?url={url}", arguments = listOf(navArgument("url") { type = NavType.StringType; nullable = true; defaultValue = null })) { e ->
                ImportScreen(container, initialUrl = e.arguments?.getString("url"), onBack = { nav.popBackStack() },
                    onSaved = { id -> nav.popBackStack(); nav.navigate("job/$id") })
            }
        }
      }
    }
}
