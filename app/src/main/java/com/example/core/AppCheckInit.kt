package com.example.core

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import kotlinx.coroutines.tasks.await
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

private const val TAG = "AppCheckInit"

enum class AppCheckProviderMode(val label: String) {
    DEBUG("Debug App Check"),
    PLAY_INTEGRITY("Play Integrity"),
    RECAPTCHA_ENTERPRISE("reCAPTCHA Enterprise"),
    UNCONFIGURED("Not Configured")
}

enum class AiErrorCategory(val badgeLabel: String) {
    APP_CHECK("App Verification Error"),
    NETWORK("Network Error"),
    AUTH("Authentication Required"),
    QUOTA("Quota / Rate Limit"),
    TIMEOUT("Request Timed Out"),
    API("Gemini Service Error")
}

@Volatile
private var currentProviderMode: AppCheckProviderMode = AppCheckProviderMode.UNCONFIGURED

fun currentAppCheckProviderMode(): AppCheckProviderMode = currentProviderMode

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        val appCheck = FirebaseAppCheck.getInstance()
        appCheck.setTokenAutoRefreshEnabled(true)

        currentProviderMode = AppCheckProviderInstaller.install(context.applicationContext, intent)
    } catch (e: Exception) {
        currentProviderMode = AppCheckProviderMode.UNCONFIGURED
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

suspend fun refreshOrRecoverAppCheckToken(context: Context?): Boolean {
    return try {
        if (context != null) {
            AppCheckProviderInstaller.attemptFallbackRecovery(context.applicationContext)
        } else {
            val result = FirebaseAppCheck.getInstance().getAppCheckToken(true).await()
            result.token.isNotBlank()
        }
    } catch (e: Exception) {
        Log.w(TAG, "App Check token recovery failed", e)
        false
    }
}

fun getAppCheckDebugTokenIfDebug(context: Context?): String? {
    if (!BuildConfig.DEBUG || context == null) return null
    return AppCheckProviderInstaller.getDebugTokenForDiagnostics(context.applicationContext)
}

fun isAppCheckError(error: Throwable): Boolean =
    classifyAiError(error) == AiErrorCategory.APP_CHECK

fun classifyAiError(error: Throwable): AiErrorCategory {
    val causes = generateSequence(error) { it.cause }.toList()
    val fullChain = causes.joinToString(" | ") {
        "${it::class.java.simpleName}: ${it.message.orEmpty()}"
    }.lowercase()

    if (causes.any { it.javaClass.simpleName.contains("TimeoutCancellationException") } ||
        "timed out after" in fullChain
    ) {
        return AiErrorCategory.TIMEOUT
    }

    if (causes.any { it is UnknownHostException || it is ConnectException || it is SocketTimeoutException }) {
        return AiErrorCategory.NETWORK
    }

    if ("app check" in fullChain ||
        "appcheck" in fullChain ||
        "app_check" in fullChain ||
        "play integrity" in fullChain ||
        ("integrity" in fullChain && ("token" in fullChain || "403" in fullChain || "attest" in fullChain)) ||
        "recaptcha" in fullChain ||
        "attestation" in fullChain ||
        "token is invalid" in fullChain ||
        "app not verified" in fullChain ||
        "http 403" in fullChain ||
        ("403" in fullChain && ("forbidden" in fullChain || "permission" in fullChain || "firebase" in fullChain))
    ) {
        return AiErrorCategory.APP_CHECK
    }

    if ("network" in fullChain ||
        "unable to resolve host" in fullChain ||
        "failed to connect" in fullChain ||
        "timeout" in fullChain ||
        causes.any { it is IOException }
    ) {
        return AiErrorCategory.NETWORK
    }

    if ("unauthenticated" in fullChain ||
        "firebaseauth" in fullChain ||
        "auth token" in fullChain ||
        "not signed in" in fullChain ||
        "401" in fullChain
    ) {
        return AiErrorCategory.AUTH
    }

    if ("resource_exhausted" in fullChain ||
        "quota" in fullChain ||
        "rate limit" in fullChain ||
        "too many requests" in fullChain ||
        "429" in fullChain
    ) {
        return AiErrorCategory.QUOTA
    }

    return AiErrorCategory.API
}

fun formatFriendlyAiError(
    error: Throwable,
    context: Context? = null,
    isDebugBuild: Boolean = BuildConfig.DEBUG
): Pair<AiErrorCategory, String> {
    val category = classifyAiError(error)
    val message = when (category) {
        AiErrorCategory.APP_CHECK -> {
            if (isDebugBuild) {
                val debugToken = getAppCheckDebugTokenIfDebug(context)
                if (!debugToken.isNullOrBlank()) {
                    "Firebase App Check verification failed on this debug device.\n" +
                        "Register this device's debug token in Firebase Console > App Check > Apps > Manage debug tokens:\n" +
                        debugToken
                } else {
                    "Firebase App Check verification failed in this debug build. " +
                        "Check Logcat tag 'AppCheckInit' / 'DebugAppCheckProvider' for this device's debug secret UUID and register it in Firebase Console > App Check, or install a signed release build."
                }
            } else {
                "Device verification (App Check) failed. Please ensure Google Play Services is up to date, automatic date & time is enabled, and you are using an official signed SmartBuild APK, then tap Retry."
            }
        }
        AiErrorCategory.NETWORK ->
            "Unable to reach SmartBuild AI. Check your Wi-Fi or mobile data connection and tap Retry."
        AiErrorCategory.AUTH ->
            "Your Google session could not be authenticated. Please sign out and sign in again, then retry."
        AiErrorCategory.QUOTA ->
            "SmartBuild AI is temporarily rate-limited due to high demand. Wait a few seconds and tap Retry."
        AiErrorCategory.TIMEOUT ->
            "AI analysis timed out after 60 seconds. Please tap Retry."
        AiErrorCategory.API ->
            error.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "SmartBuild AI could not complete the request. Please tap Retry."
    }
    return category to message
}
