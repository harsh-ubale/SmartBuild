package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.core.GstinValidationResult
import com.example.core.PickedBusinessDocument
import com.example.core.UiState
import com.example.core.toFriendlyMessage
import com.example.data.model.AccessStatus
import com.example.data.model.BusinessDocType
import com.example.data.model.BusinessDocument
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import com.example.data.repository.AuthRepository
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class UserSessionViewModel(
    private val authRepository: AuthRepository,
    private val uid: String,
    userEmail: String,
    isEmailVerified: Boolean
) : ViewModel() {

    private val isEligibleAdmin = AuthRepository.isAdminBootstrapCandidate(userEmail, isEmailVerified)

    private val _isBootstrappingAdmin = MutableStateFlow(isEligibleAdmin)
    val isBootstrappingAdmin: StateFlow<Boolean> = _isBootstrappingAdmin.asStateFlow()

    @Volatile
    private var customerPromotionTriggered = false

    val userAccountState: StateFlow<UiState<UserAccount?>> = authRepository.observeUserAccount(uid)
        .map<UserAccount?, UiState<UserAccount?>> { account ->
            if (!customerPromotionTriggered &&
                account != null &&
                account.roleEnum == UserRole.CUSTOMER &&
                account.accessStatusEnum == AccessStatus.PENDING
            ) {
                customerPromotionTriggered = true
                viewModelScope.launch { authRepository.promotePendingCustomerToApproved() }
            }
            UiState.Success(account)
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing user account", rootError)
            emit(UiState.Error(rootError.toFriendlyMessage("Failed to load account status.")))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    val businessDocumentsState: StateFlow<UiState<List<BusinessDocument>>> =
        authRepository.observeMyBusinessDocuments(uid)
            .map<List<BusinessDocument>, UiState<List<BusinessDocument>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                emit(UiState.Error((firestoreError ?: error).toFriendlyMessage("Failed to load documents.")))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Success(emptyList())
            )

    private val _gstinCheckResult = MutableStateFlow<GstinValidationResult?>(null)
    val gstinCheckResult: StateFlow<GstinValidationResult?> = _gstinCheckResult.asStateFlow()

    private val _isCheckingGstin = MutableStateFlow(false)
    val isCheckingGstin: StateFlow<Boolean> = _isCheckingGstin.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _isSubmitting = MutableStateFlow(false)
    val isSubmitting: StateFlow<Boolean> = _isSubmitting.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                authRepository.ensureAdminBootstrapIfEligible()
            } finally {
                _isBootstrappingAdmin.value = false
            }
        }
    }

    fun clearMessage() {
        _actionMessage.value = null
    }

    fun verifyGstinUnique(rawGstin: String) {
        viewModelScope.launch {
            _isCheckingGstin.value = true
            val res = authRepository.verifyGstinUnique(rawGstin)
            _isCheckingGstin.value = false
            res.onSuccess {
                _gstinCheckResult.value = it
            }.onFailure { err ->
                _actionMessage.value = err.toFriendlyMessage("Failed to verify GSTIN uniqueness.")
            }
        }
    }

    fun clearGstinCheck() {
        _gstinCheckResult.value = null
    }

    fun submitApplication(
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
        isResubmission: Boolean = false,
        onResult: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isSubmitting.value = true
            val result = authRepository.submitAccessApplication(
                fullName = fullName,
                phone = phone,
                address = address,
                role = role,
                businessName = businessName,
                gstin = gstin,
                businessEmail = businessEmail,
                businessAddress = businessAddress,
                mobileVerified = mobileVerified,
                specialization = specialization,
                location = location,
                experienceYears = experienceYears,
                startingPrice = startingPrice,
                bio = bio,
                uploadedDocuments = uploadedDocuments,
                existingGstin = existingGstin,
                isResubmission = isResubmission
            )
            _isSubmitting.value = false
            result.onSuccess {
                _actionMessage.value = if (role == UserRole.CUSTOMER) {
                    "Welcome to SmartBuild! Opening your Customer Dashboard."
                } else {
                    "Business application submitted for admin verification."
                }
                onResult(true)
            }.onFailure { err ->
                _actionMessage.value = err.toFriendlyMessage("Could not submit application.")
                onResult(false)
            }
        }
    }

    fun updateProfile(
        fullName: String,
        phone: String,
        address: String,
        businessName: String = "",
        specialization: String = "",
        location: String = "",
        experienceYears: Long = 0L,
        startingPrice: Double = 0.0,
        bio: String = ""
    ) {
        viewModelScope.launch {
            _isSubmitting.value = true
            val result = authRepository.updateProfile(
                fullName = fullName,
                phone = phone,
                address = address,
                businessName = businessName,
                specialization = specialization,
                location = location,
                experienceYears = experienceYears,
                startingPrice = startingPrice,
                bio = bio
            )
            _isSubmitting.value = false
            result.onSuccess {
                _actionMessage.value = "Profile updated."
            }.onFailure { err ->
                _actionMessage.value = err.toFriendlyMessage("Failed to update profile.")
            }
        }
    }

    companion object {
        private const val TAG = "UserSessionVM"

        fun factory(
            uid: String,
            userEmail: String = "",
            isEmailVerified: Boolean = false
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                UserSessionViewModel(AuthRepository(db), uid, userEmail, isEmailVerified)
            }
        }
    }
}
