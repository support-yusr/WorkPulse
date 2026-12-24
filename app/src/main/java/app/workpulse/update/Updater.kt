package app.workpulse.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import app.workpulse.core.AppConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** update.json, attached to every GitHub Release by the release workflow. */
@Serializable
data class UpdateManifest(val versionCode: Int, val versionName: String, val apk: String, val sha256: String, val notes: String? = null)

data class AvailableUpdate(val manifest: UpdateManifest, val apkUrl: String, val releaseUrl: String)

/**
 * Free update channel: GitHub Releases of a public repository. The app reads the latest release's
 * update.json, downloads the APK, checks its SHA-256, and hands it to Android's installer. Android
 * itself refuses an update signed with a different key, and asks the user to confirm every install.
 */
class Updater(
    private val context: Context,
    private val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable private data class Asset(val name: String, val browser_download_url: String)
    @Serializable private data class Release(val html_url: String, val assets: List<Asset> = emptyList(), val draft: Boolean = false, val prerelease: Boolean = false)

    suspend fun check(): AvailableUpdate? = withContext(Dispatchers.IO) {
        if (!AppConfig.updatesConfigured) return@withContext null
        // Local demo: read a single update.json directly (its "apk" is an absolute URL), bypassing GitHub.
        if (AppConfig.updateManifestUrl.isNotBlank()) {
            val manifest = get(AppConfig.updateManifestUrl) { json.decodeFromString(UpdateManifest.serializer(), it) }
                ?: return@withContext null
            if (manifest.versionCode <= AppConfig.versionCode) return@withContext null
            val base = AppConfig.updateManifestUrl.substringBeforeLast('/', "")
            val apkUrl = if (manifest.apk.startsWith("http")) manifest.apk else "$base/${manifest.apk}"
            return@withContext AvailableUpdate(manifest, apkUrl, AppConfig.updateManifestUrl)
        }
        val release = get("https://api.github.com/repos/${AppConfig.updateRepo}/releases/latest") {
            json.decodeFromString(Release.serializer(), it)
        } ?: return@withContext null
        val manifestUrl = release.assets.firstOrNull { it.name == "update.json" }?.browser_download_url ?: return@withContext null
        val manifest = get(manifestUrl) { json.decodeFromString(UpdateManifest.serializer(), it) } ?: return@withContext null
        if (manifest.versionCode <= AppConfig.versionCode) return@withContext null
        val apk = release.assets.firstOrNull { it.name == manifest.apk } ?: return@withContext null
        AvailableUpdate(manifest, apk.browser_download_url, release.html_url)
    }

    /** Downloads and verifies the APK; returns the file ready for [install]. */
    suspend fun download(update: AvailableUpdate): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val file = File(dir, "WorkPulse-${update.manifest.versionName}.apk")
        http.newCall(Request.Builder().url(update.apkUrl).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Download failed: HTTP ${r.code}")
            file.outputStream().use { out -> r.body!!.byteStream().copyTo(out) }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        if (!digest.equals(update.manifest.sha256, ignoreCase = true)) {
            file.delete()
            throw IOException("The downloaded file failed its integrity check and was discarded.")
        }
        file
    }

    fun canInstall(): Boolean = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    fun install(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun <T> get(url: String, parse: (String) -> T): T? = try {
        http.newCall(Request.Builder().url(url).header("Accept", "application/vnd.github+json").build()).execute().use { r ->
            if (r.isSuccessful) parse(r.body!!.string()) else null
        }
    } catch (e: Exception) {
        null
    }
}
