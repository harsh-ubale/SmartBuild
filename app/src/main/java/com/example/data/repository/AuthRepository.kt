package com.example.data.repository

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.example.core.GstinValidationResult
import com.example.core.GstinValidator
import com.example.core.OperationType
import com.example.core.PickedBusinessDocument
import com.example.core.handleFirestoreError
import com.example.data.model.AccessStatus
import com.example.data.model.BusinessDocType
import com.example.data.model.BusinessDocument
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        trySend(firebaseAuth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
) {
    if (Firebase.auth.currentUser != null) {
        onAuthSuccess()
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onUnauthenticated()
        return
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()

    scope.launch {
        try {
            val result = credentialManager.getCredential(context, request)
            val cred = result.credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {}
) {
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onAuthError("Google Sign-In configuration missing: default_web_client_id not found")
        return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    scope.launch {
        try {
            val activity = context as? Activity
                ?: throw IllegalStateException("Activity context required for Google Sign-In")
            val result = credentialManager.getCredential(activity, request)
            val cred = result.credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onAuthError("Unexpected credential type returned.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w("Auth", "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
            onAuthCancelled()
        } catch (e: Exception) {
            Log.e("Auth", "Google Sign-In failed", e)
            onAuthError(e.localizedMessage ?: "Google Sign-In failed")
        }
    }
}

fun signOutUser(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}

class AuthRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireCurrentUser(): FirebaseUser =
        auth.currentUser ?: throw IllegalStateException("User must be signed in with Google.")

    fun observeUserAccount(uid: String): Flow<UserAccount?> {
        val docRef = db.collection("users").document(uid)
        return docRef.snapshots()
            .map { snapshot ->
                if (snapshot.exists()) {
                    snapshot.toObject(
                        UserAccount::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                } else {
                    null
                }
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val exceptionToLog = firestoreError ?: (error as? Exception)
                if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                    handleFirestoreError(exceptionToLog, OperationType.GET, docRef.path)
                }
                throw error
            }
    }

    fun observeMyBusinessDocuments(uid: String): Flow<List<BusinessDocument>> {
        val query = db.collection("business_documents").whereEqualTo("ownerUid", uid)
        return query.snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    BusinessDocument::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ).sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val exceptionToLog = firestoreError ?: (error as? Exception)
                if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                    handleFirestoreError(exceptionToLog, OperationType.LIST, "business_documents")
                }
                throw error
            }
    }

    suspend fun verifyGstinUnique(rawGstin: String): Result<GstinValidationResult> {
        val user = try {
            requireCurrentUser()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val validation = GstinValidator.validate(rawGstin)
        if (!validation.isValid) {
            return Result.success(validation)
        }
        return try {
            val regSnap = db.collection("gstin_registry")
                .document(validation.normalizedGstin)
                .get()
                .await()
            if (regSnap.exists()) {
                val existingOwner = regSnap.getString("ownerUid") ?: ""
                if (existingOwner.isNotBlank() && existingOwner != user.uid) {
                    return Result.success(
                        validation.copy(
                            isValid = false,
                            errorMessage = "GSTIN ${validation.normalizedGstin} is already registered to another business."
                        )
                    )
                }
            }
            Result.success(validation)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, "gstin_registry/${validation.normalizedGstin}")
            Result.failure(e)
        }
    }

    suspend fun ensureAdminBootstrapIfEligible(): Result<Unit> {
        val user = auth.currentUser ?: return Result.failure(IllegalStateException("Not signed in"))
        val email = user.email ?: ""
        val isDigestMatch = isAdminBootstrapCandidate(email, user.isEmailVerified)
        val docPath = "users/${user.uid}"
        return try {
            val isDatabaseAdmin = try {
                db.collection("admins").document(user.uid).get().await().exists()
            } catch (_: Exception) {
                false
            }
            if (!isDatabaseAdmin && !isDigestMatch) {
                return Result.success(Unit)
            }
            val docRef = db.collection("users").document(user.uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val payload = mapOf(
                    "uid" to user.uid,
                    "fullName" to (user.displayName?.takeIf { it.isNotBlank() } ?: "Platform Admin"),
                    "email" to email,
                    "phone" to "",
                    "address" to "Administration",
                    "photoUrl" to (user.photoUrl?.toString() ?: ""),
                    "role" to UserRole.ADMIN.name,
                    "accessStatus" to AccessStatus.APPROVED.name,
                    "businessName" to "Platform Administration",
                    "adminNote" to "Authorized administrator",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    companion object {
        private const val ADMIN_EMAIL_SHA256 = "99929957d519b2a804f0ae7e7b5acf9ba0bdc969d06d50c2e3e8632ad2dea2a0"

        fun isAdminBootstrapCandidate(email: String, isEmailVerified: Boolean): Boolean {
            if (!isEmailVerified || email.isBlank()) return false
            val normalized = email.trim().lowercase(java.util.Locale.US)
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(normalized.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            return digest == ADMIN_EMAIL_SHA256
        }
    }

    suspend fun submitAccessApplication(
        fullName: String,
        phone: String,
        address: String,
        role: UserRole,
        businessName: String,
        gstin: String = "",
        businessEmail: String = "",
        businessAddress: String = "",
        mobileVerified: Boolean = false,
        specialization: String,
        location: String,
        experienceYears: Long,
        startingPrice: Double,
        bio: String,
        uploadedDocuments: Map<BusinessDocType, PickedBusinessDocument> = emptyMap(),
        existingGstin: String = "",
        isResubmission: Boolean = false
    ): Result<Unit> {
        val user = try {
            requireCurrentUser()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val safeRole = if (role == UserRole.ADMIN) UserRole.CUSTOMER else role
        val isBusiness = safeRole != UserRole.CUSTOMER
        val targetStatus = if (isBusiness) AccessStatus.PENDING else AccessStatus.APPROVED
        val trimmedName = fullName.trim().take(80)
        if (trimmedName.isBlank()) {
            return Result.failure(IllegalArgumentException("Full name is required."))
        }
        val cleanPhone = phone.trim().take(25)
        val cleanAddress = address.trim().take(200)
        val email = (user.email ?: "").ifBlank { "${user.uid}@smartbuild.user" }
        val cleanBusinessName = businessName.trim().take(100)
        val cleanBusinessEmail = businessEmail.trim().ifBlank { email }.take(120)
        val cleanBusinessAddress = businessAddress.trim().ifBlank { cleanAddress }.take(250)
        val cleanLocation = location.trim().ifBlank { cleanBusinessAddress }.take(100)
        val normalizedGstin = if (isBusiness) GstinValidator.normalize(gstin) else ""

        if (isBusiness) {
            if (cleanBusinessName.length < 2) {
                return Result.failure(IllegalArgumentException("Company / Business Name is required."))
            }
            if (cleanPhone.filter { it.isDigit() }.length < 10) {
                return Result.failure(IllegalArgumentException("Valid registered mobile number (at least 10 digits) is required."))
            }
            if (cleanBusinessAddress.length < 4) {
                return Result.failure(IllegalArgumentException("Business address is required."))
            }
            val gstinCheck = GstinValidator.validate(normalizedGstin)
            if (!gstinCheck.isValid) {
                return Result.failure(IllegalArgumentException(gstinCheck.errorMessage ?: "Invalid GSTIN format."))
            }
        }

        val docPath = "users/${user.uid}"
        return try {
            if (isBusiness) {
                val regRef = db.collection("gstin_registry").document(normalizedGstin)
                val regSnap = regRef.get().await()
                if (regSnap.exists()) {
                    val owner = regSnap.getString("ownerUid") ?: ""
                    if (owner.isNotBlank() && owner != user.uid) {
                        return Result.failure(
                            IllegalStateException("GSTIN $normalizedGstin is already registered by another business account.")
                        )
                    }
                    regRef.update(
                        mapOf(
                            "businessName" to cleanBusinessName,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } else {
                    regRef.set(
                        mapOf(
                            "gstin" to normalizedGstin,
                            "ownerUid" to user.uid,
                            "businessName" to cleanBusinessName,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }

                val oldCleanGstin = GstinValidator.normalize(existingGstin)
                if (oldCleanGstin.isNotBlank() && oldCleanGstin != normalizedGstin) {
                    val oldRef = db.collection("gstin_registry").document(oldCleanGstin)
                    val oldSnap = oldRef.get().await()
                    if (oldSnap.exists() && oldSnap.getString("ownerUid") == user.uid) {
                        oldRef.delete().await()
                    }
                }

                uploadedDocuments.forEach { (docType, picked) ->
                    val docId = "${user.uid}_${docType.name}"
                    val bDocRef = db.collection("business_documents").document(docId)
                    val existingDocSnap = bDocRef.get().await()
                    val label = BusinessDocType.titleForRole(docType, safeRole).take(120)
                    if (existingDocSnap.exists()) {
                        bDocRef.update(
                            mapOf(
                                "docType" to docType.name,
                                "label" to label,
                                "fileName" to picked.fileName.take(120),
                                "mimeType" to picked.mimeType,
                                "fileSizeBytes" to picked.fileSizeBytes,
                                "contentBase64" to picked.contentBase64,
                                "verificationStatus" to "SUBMITTED",
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    } else {
                        bDocRef.set(
                            mapOf(
                                "ownerUid" to user.uid,
                                "docType" to docType.name,
                                "label" to label,
                                "fileName" to picked.fileName.take(120),
                                "mimeType" to picked.mimeType,
                                "fileSizeBytes" to picked.fileSizeBytes,
                                "contentBase64" to picked.contentBase64,
                                "verificationStatus" to "SUBMITTED",
                                "adminRemarks" to "",
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    }
                }
            }

            val docRef = db.collection("users").document(user.uid)
            if (isResubmission) {
                val updates = mutableMapOf<String, Any>(
                    "fullName" to trimmedName,
                    "phone" to cleanPhone,
                    "address" to cleanAddress,
                    "role" to safeRole.name,
                    "accessStatus" to targetStatus.name,
                    "businessName" to cleanBusinessName,
                    "gstin" to normalizedGstin,
                    "businessEmail" to cleanBusinessEmail,
                    "businessAddress" to cleanBusinessAddress,
                    "mobileVerified" to mobileVerified,
                    "specialization" to specialization.trim().take(100),
                    "location" to cleanLocation,
                    "experienceYears" to experienceYears.coerceIn(0L, 80L),
                    "startingPrice" to startingPrice.coerceAtLeast(0.0),
                    "bio" to bio.trim().take(500),
                    "rejectionReason" to "",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updates).await()
            } else {
                val payload = mapOf(
                    "uid" to user.uid,
                    "fullName" to trimmedName,
                    "email" to email.take(120),
                    "phone" to cleanPhone,
                    "address" to cleanAddress,
                    "photoUrl" to (user.photoUrl?.toString()?.take(500) ?: ""),
                    "role" to safeRole.name,
                    "accessStatus" to targetStatus.name,
                    "businessName" to cleanBusinessName,
                    "gstin" to normalizedGstin,
                    "businessEmail" to cleanBusinessEmail,
                    "businessAddress" to cleanBusinessAddress,
                    "mobileVerified" to mobileVerified,
                    "specialization" to specialization.trim().take(100),
                    "location" to cleanLocation,
                    "experienceYears" to experienceYears.coerceIn(0L, 80L),
                    "startingPrice" to startingPrice.coerceAtLeast(0.0),
                    "bio" to bio.trim().take(500),
                    "rejectionReason" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }

            if (isBusiness) {
                db.collection("notifications").document().set(
                    mapOf(
                        "recipientUid" to user.uid,
                        "title" to "Business Verification Submitted",
                        "body" to "Your ${safeRole.displayName} application for $cleanBusinessName (GSTIN: $normalizedGstin) is under admin review.",
                        "category" to "ACCESS",
                        "targetId" to user.uid,
                        "read" to false,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun promotePendingCustomerToApproved(): Result<Unit> {
        val user = auth.currentUser ?: return Result.success(Unit)
        val docPath = "users/${user.uid}"
        return try {
            db.collection("users").document(user.uid).update(
                mapOf(
                    "accessStatus" to AccessStatus.APPROVED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateProfile(
        fullName: String,
        phone: String,
        address: String,
        businessName: String,
        specialization: String,
        location: String,
        experienceYears: Long,
        startingPrice: Double,
        bio: String
    ): Result<Unit> {
        val user = try {
            requireCurrentUser()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val trimmedName = fullName.trim().take(80)
        if (trimmedName.isBlank()) {
            return Result.failure(IllegalArgumentException("Full name cannot be empty."))
        }
        val docPath = "users/${user.uid}"
        return try {
            val updates = mapOf(
                "fullName" to trimmedName,
                "phone" to phone.trim().take(25),
                "address" to address.trim().take(200),
                "businessName" to businessName.trim().take(100),
                "specialization" to specialization.trim().take(100),
                "location" to location.trim().take(100),
                "experienceYears" to experienceYears.coerceIn(0L, 80L),
                "startingPrice" to startingPrice.coerceAtLeast(0.0),
                "bio" to bio.trim().take(500),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("users").document(user.uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }
}
