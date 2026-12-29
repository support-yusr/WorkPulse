package app.workpulse

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import app.workpulse.sync.MonitorService
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import app.workpulse.jobs.JobImporter
import app.workpulse.ui.WorkPulseRoot
import app.workpulse.ui.theme.WorkPulseTheme

class MainActivity : ComponentActivity() {
    /** A link shared into the app ("Share > WorkPulse") or a route from a notification. */
    private val sharedUrl = mutableStateOf<String?>(null)
    private val route = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handle(intent)
        val container = (application as WorkPulseApp).container
        // Keep collection alive: start the foreground monitor whenever the app is opened and monitoring is on.
        // Starting from a visible activity avoids the background foreground-service-start restriction.
        lifecycleScope.launch {
            if (container.settings.current().monitoringEnabled) MonitorService.start(this@MainActivity)
        }
        setContent {
            WorkPulseTheme {
                // Paint the theme background so light and dark mode both have correct contrast.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    WorkPulseRoot(
                        container = container,
                        sharedUrl = sharedUrl.value,
                        onSharedUrlConsumed = { sharedUrl.value = null },
                        startRoute = route.value,
                        onRouteConsumed = { route.value = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { JobImporter.extractUrl(it) }?.let { sharedUrl.value = it }
        }
        intent?.getStringExtra(EXTRA_ROUTE)?.let { route.value = it }
    }

    companion object { const val EXTRA_ROUTE = "route" }
}
