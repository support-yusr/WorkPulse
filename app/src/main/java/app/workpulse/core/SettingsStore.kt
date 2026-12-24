package app.workpulse.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore("settings")

data class Settings(
    val onboardingDone: Boolean,
    val monitoringEnabled: Boolean,
    val consentAtMs: Long?,
    val reportHour: Int,
    val reportMinute: Int,
    val uploadActivity: Boolean,
    val defaultCountry: String,
    val inventoryBaselineDone: Boolean,
    val lastUpdateCheckMs: Long,
)

@Serializable
data class AuthSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long,
    val userId: String,
    val email: String?,
)

class SettingsStore(private val store: DataStore<Preferences>, private val cipher: Cipherer) {
    constructor(context: Context, cipher: Cipherer) : this(context.settingsDataStore, cipher)

    private object K {
        val onboarding = booleanPreferencesKey("onboarding_done")
        val monitoring = booleanPreferencesKey("monitoring_enabled")
        val consentAt = longPreferencesKey("consent_at")
        val reportHour = intPreferencesKey("report_hour")
        val reportMinute = intPreferencesKey("report_minute")
        val uploadActivity = booleanPreferencesKey("upload_activity")
        val country = stringPreferencesKey("default_country")
        val baseline = booleanPreferencesKey("inventory_baseline")
        val deviceId = stringPreferencesKey("device_id")
        val session = stringPreferencesKey("auth_session_enc")
        val lastUpdateCheck = longPreferencesKey("last_update_check")
    }

    private val json = Json { ignoreUnknownKeys = true }

    val settings: Flow<Settings> = store.data.map { p ->
        Settings(
            onboardingDone = p[K.onboarding] ?: false,
            monitoringEnabled = p[K.monitoring] ?: false,
            consentAtMs = p[K.consentAt],
            reportHour = p[K.reportHour] ?: 23,
            reportMinute = p[K.reportMinute] ?: 30,
            uploadActivity = p[K.uploadActivity] ?: true,
            defaultCountry = p[K.country] ?: "QA",
            inventoryBaselineDone = p[K.baseline] ?: false,
            lastUpdateCheckMs = p[K.lastUpdateCheck] ?: 0L,
        )
    }

    suspend fun current(): Settings = settings.first()

    suspend fun deviceId(): String {
        store.data.first()[K.deviceId]?.let { return it }
        val id = Ids.random()
        store.edit { if (it[K.deviceId] == null) it[K.deviceId] = id }
        return store.data.first()[K.deviceId]!!
    }

    suspend fun setOnboardingDone() = store.edit { it[K.onboarding] = true }

    suspend fun setMonitoring(enabled: Boolean, nowMs: Long) = store.edit {
        it[K.monitoring] = enabled
        if (enabled && it[K.consentAt] == null) it[K.consentAt] = nowMs
    }

    suspend fun setReportTime(hour: Int, minute: Int) = store.edit {
        it[K.reportHour] = hour.coerceIn(0, 23)
        it[K.reportMinute] = minute.coerceIn(0, 59)
    }

    suspend fun setUploadActivity(enabled: Boolean) = store.edit { it[K.uploadActivity] = enabled }
    suspend fun setDefaultCountry(code: String) = store.edit { it[K.country] = code }
    suspend fun setInventoryBaselineDone(done: Boolean) = store.edit { it[K.baseline] = done }
    suspend fun setLastUpdateCheck(ms: Long) = store.edit { it[K.lastUpdateCheck] = ms }

    // ---- auth session, stored encrypted
    val session: Flow<AuthSession?> = store.data.map { p -> p[K.session]?.let(::decode) }

    suspend fun currentSession(): AuthSession? = session.first()

    suspend fun saveSession(s: AuthSession?) = store.edit {
        if (s == null) it.remove(K.session) else it[K.session] = cipher.encrypt(json.encodeToString(AuthSession.serializer(), s))
    }

    private fun decode(enc: String): AuthSession? =
        cipher.decrypt(enc)?.let { runCatching { json.decodeFromString(AuthSession.serializer(), it) }.getOrNull() }
}
