package app.workpulse.ui

import androidx.compose.foundation.layout.padding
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
import app.workpulse.ui.activity.ActivityScreen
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
private val deepRoutes = setOf("jobs", "saved", "settings", "activity")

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
        NavHost(nav, startDestination = "jobs", modifier = Modifier.padding(padding)) {
            composable("activity") { ActivityScreen(container) }
            composable("jobs") { JobsScreen(container, onJob = { nav.navigate("job/$it") }, onImport = { nav.navigate("import") }) }
            composable("saved") { SavedScreen(container, onJob = { nav.navigate("job/$it") }) }
            composable("settings") { SettingsScreen(container, onOpenActivity = { nav.navigate("activity") }) }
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
