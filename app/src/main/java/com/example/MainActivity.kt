package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.UiState
import com.example.core.configureAppCheck
import com.example.data.model.AccessStatus
import com.example.data.model.ThemeMode
import com.example.data.model.UserRole
import com.example.data.preferences.AppPreferences
import com.example.data.repository.attemptAutoSignIn
import com.example.data.repository.authStateFlow
import com.example.data.repository.signOutUser
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.OnboardingScreen
import com.example.ui.auth.PendingAccessScreen
import com.example.ui.auth.RegistrationStartPath
import com.example.ui.auth.RoleApplicationScreen
import com.example.ui.auth.SplashScreen
import com.example.ui.components.ErrorPane
import com.example.ui.components.LoadingPane
import com.example.ui.dashboards.admin.AdminDashboard
import com.example.ui.dashboards.contractor.ContractorDashboard
import com.example.ui.dashboards.customer.CustomerDashboard
import com.example.ui.dashboards.designer.DesignerDashboard
import com.example.ui.dashboards.supplier.SupplierDashboard
import com.example.ui.theme.SmartBuildTheme
import com.example.viewmodel.UserSessionViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PaymentDeepLinkPayload(
    val razorpayPaymentId: String = "",
    val razorpayOrderId: String = "",
    val razorpayPaymentLinkId: String = "",
    val razorpayPaymentLinkReferenceId: String = "",
    val razorpayPaymentLinkStatus: String = "",
    val razorpaySignature: String = "",
    val status: String = "",
    val smartBuildOrderId: String = "",
    val errorCode: String = "",
    val errorDescription: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

object AppSessionState {
    @Volatile
    var splashCompleted: Boolean = false
}

object PaymentCallbackBus {
    private val _latestCallback = MutableStateFlow<PaymentDeepLinkPayload?>(null)
    val latestCallback = _latestCallback.asStateFlow()

    fun dispatchFromIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "smartbuild" && data.host == "payment-callback") {
            val payId = data.getQueryParameter("razorpay_payment_id").orEmpty()
            val orderId = data.getQueryParameter("razorpay_order_id").orEmpty()
            val paymentLinkId = data.getQueryParameter("razorpay_payment_link_id").orEmpty()
            val paymentLinkReferenceId = data.getQueryParameter("razorpay_payment_link_reference_id").orEmpty()
            val paymentLinkStatus = data.getQueryParameter("razorpay_payment_link_status").orEmpty()
            val signature = data.getQueryParameter("razorpay_signature").orEmpty()
            val status = paymentLinkStatus.takeIf { it.isNotBlank() }
                ?: data.getQueryParameter("status").orEmpty()
            val smartBuildOrderId = data.getQueryParameter("smartbuild_order_id").orEmpty()
            val errorCode = data.getQueryParameter("error_code").orEmpty()
            val errorDescription = data.getQueryParameter("error_description").orEmpty()
            _latestCallback.value = PaymentDeepLinkPayload(
                razorpayPaymentId = payId,
                razorpayOrderId = orderId,
                razorpayPaymentLinkId = paymentLinkId,
                razorpayPaymentLinkReferenceId = paymentLinkReferenceId,
                razorpayPaymentLinkStatus = paymentLinkStatus,
                razorpaySignature = signature,
                status = status,
                smartBuildOrderId = smartBuildOrderId,
                errorCode = errorCode,
                errorDescription = errorDescription
            )
        }
    }

    fun consume() {
        _latestCallback.value = null
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        if (savedInstanceState == null) {
            PaymentCallbackBus.dispatchFromIntent(intent)
        }
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val prefs = remember { AppPreferences(context) }
            val themeMode by prefs.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val onboardingCompleted by prefs.onboardingCompleted.collectAsStateWithLifecycle(initialValue = true)
            val scope = rememberCoroutineScope()

            SmartBuildTheme(themeMode = themeMode) {
                SmartBuildRoot(
                    onboardingCompleted = onboardingCompleted,
                    currentTheme = themeMode,
                    onThemeSelected = { mode -> scope.launch { prefs.setThemeMode(mode) } },
                    onOnboardingComplete = { scope.launch { prefs.setOnboardingCompleted(true) } }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        PaymentCallbackBus.dispatchFromIntent(intent)
        if (BuildConfig.DEBUG) {
            configureAppCheck(this, intent)
        }
    }
}

@Composable
private fun SmartBuildRoot(
    onboardingCompleted: Boolean,
    currentTheme: ThemeMode,
    onThemeSelected: (ThemeMode) -> Unit,
    onOnboardingComplete: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }
    val auth = remember { Firebase.auth }
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)

    var showSplash by remember { mutableStateOf(!AppSessionState.splashCompleted) }
    var autoSignInAttempted by remember { mutableStateOf(false) }
    var selectedStartPath by remember { mutableStateOf<RegistrationStartPath?>(null) }

    LaunchedEffect(Unit) {
        if (!autoSignInAttempted) {
            autoSignInAttempted = true
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = {},
                onUnauthenticated = {},
                scope = scope
            )
        }
    }

    when {
        showSplash -> SplashScreen(
            onFinished = {
                AppSessionState.splashCompleted = true
                showSplash = false
            }
        )
        !onboardingCompleted -> OnboardingScreen(onComplete = onOnboardingComplete)
        currentUser == null -> AuthScreen(onAuthSuccess = { path -> selectedStartPath = path })
        else -> {
            val user = currentUser!!
            key(user.uid) {
                AuthenticatedAppRouter(
                    user = user,
                    initialStartPath = selectedStartPath,
                    currentTheme = currentTheme,
                    onThemeSelected = onThemeSelected,
                    onSignOut = {
                        selectedStartPath = null
                        signOutUser(credentialManager = credentialManager, scope = scope)
                    }
                )
            }
        }
    }
}

@Composable
private fun AuthenticatedAppRouter(
    user: FirebaseUser,
    initialStartPath: RegistrationStartPath?,
    currentTheme: ThemeMode,
    onThemeSelected: (ThemeMode) -> Unit,
    onSignOut: () -> Unit
) {
    val sessionVm: UserSessionViewModel = viewModel(
        key = user.uid,
        factory = UserSessionViewModel.factory(
            uid = user.uid,
            userEmail = user.email ?: "",
            isEmailVerified = user.isEmailVerified
        )
    )
    val accountState by sessionVm.userAccountState.collectAsStateWithLifecycle()
    val docsState by sessionVm.businessDocumentsState.collectAsStateWithLifecycle()
    val gstinCheckResult by sessionVm.gstinCheckResult.collectAsStateWithLifecycle()
    val isCheckingGstin by sessionVm.isCheckingGstin.collectAsStateWithLifecycle()
    val isBootstrappingAdmin by sessionVm.isBootstrappingAdmin.collectAsStateWithLifecycle()
    val isSubmitting by sessionVm.isSubmitting.collectAsStateWithLifecycle()
    val actionMessage by sessionVm.actionMessage.collectAsStateWithLifecycle()
    var isResubmitting by remember(user.uid) { mutableStateOf(false) }
    var resubmitStartStep by remember(user.uid) { mutableIntStateOf(1) }

    val existingDocuments = (docsState as? UiState.Success)?.data ?: emptyList()

    when (val state = accountState) {
        is UiState.Loading -> LoadingPane("Verifying SmartBuild access...")
        is UiState.Error -> ErrorPane(state.message)
        is UiState.Success -> {
            val account = state.data
            if (account == null && isBootstrappingAdmin) {
                LoadingPane("Initializing Admin Control...")
            } else if (account == null || isResubmitting) {
                BackHandler(enabled = isResubmitting) { isResubmitting = false }
                RoleApplicationScreen(
                    defaultName = user.displayName ?: "",
                    email = user.email ?: "",
                    initialPath = initialStartPath,
                    existingAccount = account,
                    existingDocuments = existingDocuments,
                    initialBusinessStep = if (isResubmitting) resubmitStartStep else 1,
                    gstinCheckResult = gstinCheckResult,
                    isCheckingGstin = isCheckingGstin,
                    isSubmitting = isSubmitting,
                    actionMessage = actionMessage,
                    onVerifyGstinUnique = sessionVm::verifyGstinUnique,
                    onClearGstinCheck = sessionVm::clearGstinCheck,
                    onSubmit = { name, phone, addr, role, biz, gstin, bizEmail, bizAddr, mobVerified, spec, loc, exp, price, bio, docs ->
                        sessionVm.submitApplication(
                            fullName = name,
                            phone = phone,
                            address = addr,
                            role = role,
                            businessName = biz,
                            gstin = gstin,
                            businessEmail = bizEmail,
                            businessAddress = bizAddr,
                            mobileVerified = mobVerified,
                            specialization = spec,
                            location = loc,
                            experienceYears = exp,
                            startingPrice = price,
                            bio = bio,
                            uploadedDocuments = docs,
                            existingGstin = account?.gstin ?: "",
                            isResubmission = account != null,
                            onResult = { ok ->
                                if (ok) isResubmitting = false
                            }
                        )
                    },
                    onBack = if (isResubmitting) { { isResubmitting = false } } else null,
                    onSignOut = onSignOut
                )
            } else if (account.accessStatusEnum != AccessStatus.APPROVED) {
                PendingAccessScreen(
                    account = account,
                    documents = existingDocuments,
                    onResubmitClick = { startStep ->
                        resubmitStartStep = startStep
                        isResubmitting = true
                    },
                    onSignOut = onSignOut
                )
            } else {
                // Strictly isolated dashboards per approved role
                when (account.roleEnum) {
                    UserRole.CUSTOMER -> CustomerDashboard(
                        uid = user.uid,
                        userAccount = account,
                        currentTheme = currentTheme,
                        onThemeSelected = onThemeSelected,
                        sessionViewModel = sessionVm,
                        onSignOut = onSignOut
                    )
                    UserRole.DESIGNER -> DesignerDashboard(
                        uid = user.uid,
                        userAccount = account,
                        currentTheme = currentTheme,
                        onThemeSelected = onThemeSelected,
                        sessionViewModel = sessionVm,
                        onSignOut = onSignOut
                    )
                    UserRole.CONTRACTOR -> ContractorDashboard(
                        uid = user.uid,
                        userAccount = account,
                        currentTheme = currentTheme,
                        onThemeSelected = onThemeSelected,
                        sessionViewModel = sessionVm,
                        onSignOut = onSignOut
                    )
                    UserRole.SUPPLIER -> SupplierDashboard(
                        uid = user.uid,
                        userAccount = account,
                        currentTheme = currentTheme,
                        onThemeSelected = onThemeSelected,
                        sessionViewModel = sessionVm,
                        onSignOut = onSignOut
                    )
                    UserRole.ADMIN -> AdminDashboard(
                        userAccount = account,
                        currentTheme = currentTheme,
                        onThemeSelected = onThemeSelected,
                        onSignOut = onSignOut
                    )
                }
            }
        }
    }
}
