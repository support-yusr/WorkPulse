package app.workpulse.data.remote

import app.workpulse.core.AppConfig
import app.workpulse.core.AuthSession
import app.workpulse.core.SettingsStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

class NotSignedIn : IOException("Not signed in")
class AuthExpired : IOException("Your session expired. Sign in again.")
class ApiError(val code: Int, body: String?) : IOException("Server returned $code${body?.let { ": " + it.take(300) } ?: ""}") {
    /** 4xx except 408/429 will not succeed on retry; 5xx and network errors may. */
    val retryable get() = code >= 500 || code == 408 || code == 429
}

val SupabaseJson = Json { ignoreUnknownKeys = true; explicitNulls = true; encodeDefaults = true }

/**
 * Builds the HTTP clients. Every request carries the publishable key; signed-in requests also carry the
 * user's access token, refreshed automatically shortly before it expires or when the server answers 401.
 */
class Supabase(
    private val settings: SettingsStore,
    baseUrl: String = AppConfig.supabaseUrl,
    private val publishableKey: String = AppConfig.publishableKey,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val refreshLock = Mutex()
    private val mediaType = "application/json".toMediaType()

    private val baseClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("apikey", publishableKey).build()) }
        .build()

    val auth: AuthApi = Retrofit.Builder()
        .baseUrl("$baseUrl/auth/v1/")
        .client(baseClient)
        .addConverterFactory(SupabaseJson.asConverterFactory(mediaType))
        .build().create(AuthApi::class.java)

    private val userClient = baseClient.newBuilder()
        .addInterceptor(Interceptor { chain ->
            val token = runBlocking { validSession()?.accessToken } ?: throw NotSignedIn()
            chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer $token").build())
        })
        .authenticator(object : Authenticator {
            override fun authenticate(route: Route?, response: Response): Request? {
                if (response.priorResponse != null) return null // already retried once
                val sent = response.request.header("Authorization")?.removePrefix("Bearer ")
                val fresh = runBlocking { forceRefresh(sent) } ?: return null
                return response.request.newBuilder().header("Authorization", "Bearer ${fresh.accessToken}").build()
            }
        })
        .build()

    val rest: RestApi = Retrofit.Builder()
        .baseUrl("$baseUrl/rest/v1/")
        .client(userClient)
        .addConverterFactory(SupabaseJson.asConverterFactory(mediaType))
        .build().create(RestApi::class.java)

    // Anonymous reads: the publishable key alone (sent as the apikey header by baseClient) resolves to the
    // anon role, so public rows (e.g. shared jobs, which RLS exposes to anon) are fetched with no user token.
    // No Authorization header is sent — the modern publishable key is not a JWT and must not be a bearer.
    val restAnon: RestApi = Retrofit.Builder()
        .baseUrl("$baseUrl/rest/v1/")
        .client(baseClient)
        .addConverterFactory(SupabaseJson.asConverterFactory(mediaType))
        .build().create(RestApi::class.java)

    fun sessionFrom(t: TokenResponse) = AuthSession(
        accessToken = t.accessToken,
        refreshToken = t.refreshToken,
        expiresAtMs = clock() + t.expiresIn * 1000,
        userId = t.user.id,
        email = t.user.email,
    )

    /** The current session, refreshed first if it expires within a minute. Null when signed out. */
    suspend fun validSession(): AuthSession? {
        val s = settings.currentSession() ?: return null
        if (s.expiresAtMs - clock() > 60_000) return s
        return forceRefresh(s.accessToken)
    }

    private suspend fun forceRefresh(staleAccessToken: String?): AuthSession? = refreshLock.withLock {
        val s = settings.currentSession() ?: return null
        // Another request may already have refreshed while we waited for the lock.
        if (staleAccessToken != null && s.accessToken != staleAccessToken && s.expiresAtMs - clock() > 60_000) return s
        val res = try {
            auth.refresh(RefreshRequest(s.refreshToken))
        } catch (e: IOException) {
            return null // offline: keep the session, the caller will retry later
        }
        if (res.isSuccessful) {
            val fresh = sessionFrom(res.body()!!)
            settings.saveSession(fresh)
            fresh
        } else {
            if (res.code() in 400..403) settings.saveSession(null) // refresh token revoked or expired
            null
        }
    }
}

/** Throws [ApiError] for non-2xx responses so callers can decide whether to retry. */
fun <T> retrofit2.Response<T>.orThrow(): T? {
    if (isSuccessful) return body()
    throw ApiError(code(), errorBody()?.string())
}
