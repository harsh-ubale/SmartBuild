package com.example.core

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write")
}

fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val currentUser = Firebase.auth.currentUser
    val providerInfoList = currentUser?.providerData?.map { provider ->
        JSONObject().apply {
            put("providerId", provider.providerId)
            put("email", provider.email)
        }
    } ?: emptyList()

    val authInfoJson = JSONObject().apply {
        put("userId", currentUser?.uid)
        put("email", currentUser?.email)
        put("emailVerified", currentUser?.isEmailVerified)
        put("tenantId", currentUser?.tenantId)
        put("providerInfo", JSONArray(providerInfoList))
    }

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError.toString())
        put("operationType", operationType.value)
        put("path", path)
        put("authInfo", authInfoJson)
    }

    val jsonString = errorInfoJson.toString()
    Log.e("FirestoreError", "Firestore Error: $jsonString")
    return jsonString
}

fun Throwable.toFriendlyMessage(fallback: String = "Operation failed. Please try again."): String {
    if (this is com.example.data.remote.PaymentBackendUnreachableException) {
        return describeUnreachableReason()
    }
    val rawMessage = message?.trim().orEmpty()
    if (rawMessage.startsWith("Firestore permission denied on ", ignoreCase = true)) {
        return rawMessage
    }
    val firestoreException = generateSequence(this) { it.cause }
        .filterIsInstance<FirebaseFirestoreException>()
        .firstOrNull()
    return when (firestoreException?.code) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED -> {
            val detail = firestoreException.message
                ?.trim()
                ?.removePrefix("PERMISSION_DENIED:")
                ?.trim()
                .orEmpty()
                .take(160)
            if (detail.isNotBlank() && !detail.equals("Missing or insufficient permissions.", ignoreCase = true)) {
                "Firestore permission denied: $detail"
            } else {
                "Firestore permission denied (Missing or insufficient permissions). Ensure your account is signed in, approved, and allowed to modify this record."
            }
        }
        FirebaseFirestoreException.Code.UNAVAILABLE ->
            "Network unavailable. Check your connection and retry."
        FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
            "Firestore daily quota exceeded. Please try again tomorrow."
        FirebaseFirestoreException.Code.NOT_FOUND ->
            "Requested record was not found."
        else -> firestoreException?.localizedMessage ?: localizedMessage ?: fallback
    }
}
