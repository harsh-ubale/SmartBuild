package com.example.core

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import kotlinx.coroutines.tasks.await

private const val TAG = "AppCheckInit"
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"

/**
 * Debug-build-only App Check provider installer.
 * Compiled exclusively into debug builds via `src/debug/` and `debugImplementation`.
 */
object AppCheckProviderInstaller {

    @SuppressLint("ApplySharedPref")
    fun install(context: Context, intent: Intent?): AppCheckProviderMode {
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        val intentToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim()
        if (!intentToken.isNullOrEmpty()) {
            // Synchronous commit() ensures DebugAppCheckProviderFactory reads the secret immediately.
            prefs.edit()
                .putString(DEBUG_SECRET_KEY, intentToken)
                .commit()
            Log.d(TAG, "App Check debug secret persisted synchronously from launch Intent.")
        } else {
            val cachedSecret = prefs.getString(DEBUG_SECRET_KEY, null)?.trim()
            if (cachedSecret.isNullOrEmpty()) {
                Log.w(
                    TAG,
                    "No FIREBASE_APPCHECK_DEBUG_TOKEN in Intent or cache. " +
                        "DebugAppCheckProviderFactory will generate a device-specific UUID. " +
                        "Register that UUID in Firebase Console > App Check > Manage debug tokens."
                )
            } else {
                Log.i(
                    TAG,
                    "App Check debug secret loaded for this device install (register in Firebase Console > App Check if new): $cachedSecret"
                )
            }
        }

        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
            DebugAppCheckProviderFactory.getInstance()
        )
        Log.d(TAG, "DebugAppCheckProviderFactory installed (DEBUG build).")
        return AppCheckProviderMode.DEBUG
    }

    suspend fun attemptFallbackRecovery(context: Context): Boolean {
        return try {
            val result = FirebaseAppCheck.getInstance().getAppCheckToken(true).await()
            val token = getDebugTokenForDiagnostics(context)
            if (!token.isNullOrBlank()) {
                Log.i(
                    TAG,
                    "App Check debug token UUID for THIS device (add in Firebase Console > App Check > Manage debug tokens): $token"
                )
            }
            result.token.isNotBlank()
        } catch (e: Exception) {
            val token = getDebugTokenForDiagnostics(context)
            if (!token.isNullOrBlank()) {
                Log.e(
                    TAG,
                    "App Check verification failed in DEBUG build. Register this device debug token UUID in Firebase Console > App Check: $token",
                    e
                )
            } else {
                Log.w(TAG, "App Check debug token refresh failed", e)
            }
            false
        }
    }

    fun getDebugTokenForDiagnostics(context: Context): String? {
        return try {
            if (FirebaseApp.getApps(context).isEmpty()) return null
            val persistenceKey = FirebaseApp.getInstance().persistenceKey
            val prefs = context.getSharedPreferences(
                "$DEBUG_STORE_PREFIX$persistenceKey",
                Context.MODE_PRIVATE
            )
            prefs.getString(DEBUG_SECRET_KEY, null)?.trim()?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    fun isPlayIntegrityActive(): Boolean = false
}
