package app.workpulse.data.remote

import android.os.Build
import app.workpulse.core.AppConfig
import app.workpulse.core.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import java.io.IOException
import java.time.Instant

sealed interface AuthResult {
    data object Ok : AuthResult
    data object CheckEmail : AuthResult
    data class Failed(val message: String) : AuthResult
}

class AuthRepository(
    private val supabase: Supabase?,
    private val settings: SettingsStore,
) {
    val session: Flow<app.workpulse.core.AuthSession?> = settings.session
    val configured: Boolean get() = supabase != null

    suspend fun signIn(email: String, password: String): AuthResult {
        val api = supabase ?: return AuthResult.Failed("No backend configured in this build.")
        return try {
            val res = api.auth.signIn(Credentials(email.trim(), password))
            when {
                res.isSuccessful -> {
                    settings.saveSession(api.sessionFrom(res.body()!!))
                    registerDevice()
                    AuthResult.Ok
                }
                res.code() == 400 -> AuthResult.Failed("Email or password is incorrect, or the email isn't confirmed yet.")
                res.code() == 429 -> AuthResult.Failed("Too many attempts. Wait a minute and try again.")
                else -> AuthResult.Failed("Sign-in failed (HTTP ${res.code()}).")
            }
        } catch (e: IOException) {
            AuthResult.Failed("No connection to the server.")
        }
    }

    /** Sign in with no account: each install gets its own anonymous identity so its activity can upload
     *  and stay private under RLS, without any signup. */
    suspend fun signInAnonymously(): AuthResult {
        val api = supabase ?: return AuthResult.Failed("No backend configured in this build.")
        return try {
            val res = api.auth.signInAnonymous(JsonObject(emptyMap()))
            if (res.isSuccessful) {
                settings.saveSession(api.sessionFrom(res.body()!!))
                registerDevice()
                AuthResult.Ok
            } else AuthResult.Failed("Anonymous sign-in failed (HTTP ${res.code()}).")
        } catch (e: IOException) {
            AuthResult.Failed("No connection to the server.")
        }
    }

    suspend fun signUp(email: String, password: String): AuthResult {
        val api = supabase ?: return AuthResult.Failed("No backend configured in this build.")
        if (password.length < 8) return AuthResult.Failed("Use at least 8 characters.")
        return try {
            val res = api.auth.signUp(Credentials(email.trim(), password))
            when {
                res.isSuccessful -> {
                    val body: JsonObject? = res.body()
                    if (body?.containsKey("access_token") == true) signIn(email, password) else AuthResult.CheckEmail
                }
                res.code() == 422 || res.code() == 403 -> AuthResult.Failed("New sign-ups are turned off for this server, or the email is already registered.")
                else -> AuthResult.Failed("Sign-up failed (HTTP ${res.code()}).")
            }
        } catch (e: IOException) {
            AuthResult.Failed("No connection to the server.")
        }
    }

    suspend fun signOut() {
        val s = settings.currentSession()
        val api = supabase
        if (s != null && api != null) runCatching { api.auth.signOut("Bearer ${s.accessToken}") }
        settings.saveSession(null)
    }

    suspend fun registerDevice() {
        val api = supabase ?: return
        val s = api.validSession() ?: return
        val dto = DeviceDto(
            id = settings.deviceId(), userId = s.userId, name = "${Build.MANUFACTURER} ${Build.MODEL}".take(100),
            model = Build.MODEL.take(100), osVersion = "Android ${Build.VERSION.RELEASE}",
            appVersion = AppConfig.versionName, lastSeenAt = Instant.now().toString(),
        )
        api.rest.upsert("devices", "id", SupabaseJson.encodeToJsonElement(listOf(dto))).orThrow()
    }

    /** Server-side deletion of uploaded activity rows (all devices of this user). */
    suspend fun deleteRemoteActivity() {
        val api = supabase ?: throw NotSignedIn()
        api.validSession() ?: throw NotSignedIn()
        api.rest.rpc("delete_my_activity_data", JsonObject(emptyMap())).orThrow()
    }

    /** Deletes the account and, by cascade, every row that belongs to it on the server. */
    suspend fun deleteAccount() {
        val api = supabase ?: throw NotSignedIn()
        api.validSession() ?: throw NotSignedIn()
        api.rest.rpc("delete_my_account", JsonObject(emptyMap())).orThrow()
        settings.saveSession(null)
    }
}
