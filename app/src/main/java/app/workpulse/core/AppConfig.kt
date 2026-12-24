package app.workpulse.core

import app.workpulse.BuildConfig

/** Build-time configuration. With no Supabase values the app runs fully offline (local-only mode). */
object AppConfig {
    val supabaseUrl: String = BuildConfig.SUPABASE_URL.trimEnd('/')
    val publishableKey: String = BuildConfig.SUPABASE_PUBLISHABLE_KEY
    val updateRepo: String = BuildConfig.UPDATE_REPO
    val versionName: String = BuildConfig.VERSION_NAME
    val versionCode: Int = BuildConfig.VERSION_CODE

    // Local-demo-only (blank in release): see app/build.gradle.kts.
    val demoEmail: String = BuildConfig.DEMO_EMAIL
    val demoPassword: String = BuildConfig.DEMO_PASSWORD
    val updateManifestUrl: String = BuildConfig.UPDATE_MANIFEST_URL

    /** Debug builds may sign in to the local fake backend by themselves for the demo. */
    val demoAutoSignIn: Boolean
        get() = BuildConfig.DEBUG && demoEmail.isNotBlank() && demoPassword.isNotBlank()

    val backendConfigured: Boolean
        get() = publishableKey.isNotBlank() && (supabaseUrl.startsWith("https://") ||
            // Debug builds may point at tools/fake_supabase.py on the development machine.
            (BuildConfig.DEBUG && supabaseUrl.startsWith("http://10.0.2.2:")))

    val updatesConfigured: Boolean
        get() = updateManifestUrl.isNotBlank() || Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(updateRepo)
}
