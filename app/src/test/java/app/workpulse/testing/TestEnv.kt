package app.workpulse.testing

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.workpulse.core.Cipherer
import app.workpulse.core.SettingsStore
import app.workpulse.data.db.AppDatabase
import app.workpulse.monitor.DeviceAccess
import app.workpulse.monitor.PackageSnapshot
import app.workpulse.monitor.RawEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.util.Base64

/** Reversible stand-in for the Keystore cipher (Robolectric has no Android Keystore). */
class FakeCipher : Cipherer {
    override fun encrypt(plain: String): String = "enc:" + Base64.getEncoder().encodeToString(plain.toByteArray())
    override fun decrypt(encoded: String): String? = encoded.removePrefix("enc:").let { String(Base64.getDecoder().decode(it)) }
}

class FakeDevice : DeviceAccess {
    var permission = true
    val events = mutableListOf<RawEvent>()
    val installed = linkedMapOf<String, PackageSnapshot>()
    var queries = 0

    override fun hasUsageAccess() = permission
    override fun queryEvents(fromMs: Long, toMs: Long): List<RawEvent> {
        queries++
        return events.filter { it.timeMs in fromMs until toMs }
    }
    override fun launchablePackages(): Map<String, PackageSnapshot> = LinkedHashMap(installed)
    override fun snapshotOf(packageName: String) = installed[packageName]
    override fun appLabel(packageName: String) = installed[packageName]?.appName ?: packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    override fun excludedFromUsage() = setOf("com.launcher")
    var boot = 1_000L
    override fun bootTimeMs() = boot
}

object TestEnv {
    fun context(): Context = ApplicationProvider.getApplicationContext()

    fun db(): AppDatabase = Room.inMemoryDatabaseBuilder(context(), AppDatabase::class.java).allowMainThreadQueries().build()

    fun settings(): SettingsStore {
        val file = File.createTempFile("settings", ".preferences_pb").apply { delete(); deleteOnExit() }
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + SupervisorJob())) { file }
        return SettingsStore(store, FakeCipher())
    }
}
