package app.workpulse.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.QueryMap

/** Supabase Auth (GoTrue) REST endpoints, relative to <project>/auth/v1/. */
interface AuthApi {
    @POST("token?grant_type=password")
    suspend fun signIn(@Body body: Credentials): Response<TokenResponse>

    @POST("token?grant_type=refresh_token")
    suspend fun refresh(@Body body: RefreshRequest): Response<TokenResponse>

    @POST("signup")
    suspend fun signUp(@Body body: Credentials): Response<JsonObject>

    /** Anonymous sign-in: an empty body creates a session with no email/password (requires anonymous
     *  sign-ins enabled on the project). Returns a full session like a confirmed sign-in. */
    @POST("signup")
    suspend fun signInAnonymous(@Body body: JsonObject): Response<TokenResponse>

    @POST("logout")
    suspend fun signOut(@Header("Authorization") bearer: String): Response<Unit>
}

/** PostgREST endpoints, relative to <project>/rest/v1/. Row Level Security applies to every call. */
interface RestApi {
    @POST("{table}")
    suspend fun upsert(
        @Path("table") table: String,
        @Query("on_conflict") onConflict: String,
        @Body rows: JsonElement,
        @Header("Prefer") prefer: String = "resolution=merge-duplicates,return=minimal",
    ): Response<Unit>

    @GET("{table}")
    suspend fun select(@Path("table") table: String, @QueryMap query: Map<String, String>): Response<List<JsonObject>>

    @DELETE("{table}")
    suspend fun delete(@Path("table") table: String, @QueryMap filter: Map<String, String>): Response<Unit>

    @POST("rpc/{fn}")
    suspend fun rpc(@Path("fn") fn: String, @Body args: JsonElement): Response<Unit>
}

@Serializable
data class Credentials(val email: String, val password: String)

@Serializable
data class RefreshRequest(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class TokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Long,
    val user: AuthUser,
)

@Serializable
data class AuthUser(val id: String, val email: String? = null)

@Serializable
data class DeviceDto(
    val id: String,
    @SerialName("user_id") val userId: String,
    val name: String?,
    val model: String?,
    @SerialName("os_version") val osVersion: String?,
    @SerialName("app_version") val appVersion: String?,
    @SerialName("last_seen_at") val lastSeenAt: String,
)

@Serializable
data class AppUsageDto(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("usage_date") val usageDate: String,
    @SerialName("package_name") val packageName: String,
    @SerialName("app_name") val appName: String?,
    @SerialName("first_used_at") val firstUsedAt: String?,
    @SerialName("last_used_at") val lastUsedAt: String?,
    @SerialName("foreground_ms") val foregroundMs: Long,
    val sessions: Int,
    val timezone: String,
)

@Serializable
data class AppEventDto(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("event_type") val eventType: String,
    @SerialName("package_name") val packageName: String,
    @SerialName("app_name") val appName: String?,
    @SerialName("version_name") val versionName: String?,
    @SerialName("occurred_at") val occurredAt: String,
    @SerialName("detected_by") val detectedBy: String,
    val approximate: Boolean,
)

@Serializable
data class DailyReportDto(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("report_date") val reportDate: String,
    val timezone: String,
    @SerialName("total_foreground_ms") val totalForegroundMs: Long,
    @SerialName("app_count") val appCount: Int,
    val sessions: Int,
    val installs: Int,
    val updates: Int,
    val uninstalls: Int,
    @SerialName("top_apps") val topApps: JsonElement,
    @SerialName("generated_at") val generatedAt: String,
)

@Serializable
data class SyncHistoryDto(
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String?,
    @SerialName("started_at") val startedAt: String,
    @SerialName("finished_at") val finishedAt: String,
    val status: String,
    @SerialName("items_uploaded") val itemsUploaded: Int,
    val error: String?,
)

@Serializable
data class JobDto(
    val id: String,
    @SerialName("dedupe_key") val dedupeKey: String,
    @SerialName("owner_id") val ownerId: String? = null,
    val title: String,
    val company: String,
    val location: String? = null,
    val city: String? = null,
    val country: String? = null,
    @SerialName("employment_type") val employmentType: String? = null,
    @SerialName("experience_level") val experienceLevel: String? = null,
    @SerialName("experience_text") val experienceText: String? = null,
    val industry: String? = null,
    val summary: String? = null,
    @SerialName("posted_at") val postedAt: String? = null,
    val deadline: String? = null,
    @SerialName("apply_url") val applyUrl: String,
    val source: String,
    @SerialName("source_url") val sourceUrl: String? = null,
    val verification: String = "unverified",
    @SerialName("verification_note") val verificationNote: String? = null,
    @SerialName("nationality_restriction") val nationalityRestriction: String? = null,
    val extra: JsonElement? = null,
    val status: String = "active",
    @SerialName("first_seen_at") val firstSeenAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class SavedJobDto(
    @SerialName("user_id") val userId: String,
    @SerialName("job_id") val jobId: String,
    @SerialName("saved_at") val savedAt: String? = null,
)

@Serializable
data class JobApplicationDto(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("job_id") val jobId: String,
    val status: String,
    val notes: String? = null,
    @SerialName("applied_on") val appliedOn: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)
