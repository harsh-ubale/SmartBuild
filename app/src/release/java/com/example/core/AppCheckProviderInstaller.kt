package com.example.core

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.tasks.await

private const val TAG = "AppCheckInit"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
private const val PLAY_STORE_PACKAGE = "com.android.vending"
private const val PLAY_SERVICES_PACKAGE = "com.google.android.gms"

/**
 * Release-build-only App Check provider installer.
 * Uses Google Play Integrity for Google Play installations (including internal testing)
 * and reCAPTCHA Enterprise for direct/sideloaded signed release APKs or fallback.
 * Contains zero references to DebugAppCheckProviderFactory.
 */
object AppCheckProviderInstaller {

    @Volatile
    private var activeMode: AppCheckProviderMode = AppCheckProviderMode.UNCONFIGURED

    @SuppressLint("DiscouragedApi")
    fun install(context: Context, @Suppress("UNUSED_PARAMETER") intent: Intent?): AppCheckProviderMode {
        val appCheck = FirebaseAppCheck.getInstance()
        val playServicesAvailable = isPlayServicesInstalled(context)
        val installedFromPlay = isInstalledFromPlayStore(context)
        val siteKey = resolveRecaptchaSiteKey(context)

        return when {
            installedFromPlay && playServicesAvailable -> {
                appCheck.installAppCheckProviderFactory(
                    PlayIntegrityAppCheckProviderFactory.getInstance()
                )
                activeMode = AppCheckProviderMode.PLAY_INTEGRITY
                Log.d(TAG, "PlayIntegrityAppCheckProviderFactory installed (Play-distributed release).")
                activeMode
            }
            !siteKey.isNullOrBlank() -> {
                appCheck.installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                activeMode = AppCheckProviderMode.RECAPTCHA_ENTERPRISE
                Log.d(TAG, "RecaptchaAppCheckProviderFactory installed (direct/fallback release).")
                activeMode
            }
            playServicesAvailable -> {
                appCheck.installAppCheckProviderFactory(
                    PlayIntegrityAppCheckProviderFactory.getInstance()
                )
                activeMode = AppCheckProviderMode.PLAY_INTEGRITY
                Log.d(TAG, "PlayIntegrityAppCheckProviderFactory installed.")
                activeMode
            }
            else -> {
                activeMode = AppCheckProviderMode.UNCONFIGURED
                Log.e(
                    TAG,
                    "No valid production App Check provider could be configured: Play Services unavailable and recaptcha_site_key missing."
                )
                activeMode
            }
        }
    }

    suspend fun attemptFallbackRecovery(context: Context): Boolean {
        val appCheck = FirebaseAppCheck.getInstance()
        // First try refreshing current provider token
        val directSuccess = runCatching {
            appCheck.getAppCheckToken(true).await().token.isNotBlank()
        }.getOrDefault(false)
        if (directSuccess) return true

        // If Play Integrity failed (e.g., sideloaded build or Play Integrity not yet linked) and reCAPTCHA key exists, fall back cleanly
        if (activeMode == AppCheckProviderMode.PLAY_INTEGRITY) {
            val siteKey = resolveRecaptchaSiteKey(context)
            if (!siteKey.isNullOrBlank()) {
                return try {
                    Log.w(TAG, "Play Integrity token acquisition failed; falling back to RecaptchaAppCheckProviderFactory.")
                    appCheck.installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                    activeMode = AppCheckProviderMode.RECAPTCHA_ENTERPRISE
                    appCheck.getAppCheckToken(true).await().token.isNotBlank()
                } catch (e: Exception) {
                    Log.e(TAG, "reCAPTCHA fallback App Check token fetch also failed", e)
                    false
                }
            }
        }
        return false
    }

    fun getDebugTokenForDiagnostics(@Suppress("UNUSED_PARAMETER") context: Context): String? = null

    fun isPlayIntegrityActive(): Boolean = activeMode == AppCheckProviderMode.PLAY_INTEGRITY

    @SuppressLint("DiscouragedApi")
    private fun resolveRecaptchaSiteKey(context: Context): String? {
        val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
        if (resId == 0) return null
        return context.getString(resId).trim().takeIf { it.isNotBlank() }
    }

    private fun isPlayServicesInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(PLAY_SERVICES_PACKAGE, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun isInstalledFromPlayStore(context: Context): Boolean {
        return try {
            val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                context.packageManager.getInstallerPackageName(context.packageName)
            }
            installer == PLAY_STORE_PACKAGE
        } catch (_: Exception) {
            false
        }
    }
}
