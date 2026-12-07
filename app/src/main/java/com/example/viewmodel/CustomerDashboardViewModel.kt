package com.example.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.BuildConfig
import com.example.R
import com.example.core.BulkMaterialCalculator
import com.example.core.MaterialOrderCalculator
import com.example.core.UiState
import com.example.core.formatFriendlyAiError
import com.example.core.toFriendlyMessage
import com.example.data.ai.AiChatMessage
import com.example.data.ai.SmartBuildAiException
import com.example.data.ai.SmartBuildAiService
import com.example.data.ai.SmartBuildDatabaseContextBuilder
import com.example.data.model.*
import com.example.data.preferences.AppPreferences
import com.example.data.preferences.CheckoutSessionSerializer
import com.example.data.remote.BackendTargetProfile
import com.example.data.remote.PaymentBackendResponseException
import com.example.data.remote.PaymentBackendUnreachableException
import com.example.data.remote.RazorpayBackendConfig
import com.example.data.repository.SmartBuildRepository
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun <T> Flow<T>.asUiStateFlow(
    scope: kotlinx.coroutines.CoroutineScope,
    tag: String,
    fallbackError: String
): StateFlow<UiState<T>> = map<T, UiState<T>> { UiState.Success(it) }
    .catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(tag, fallbackError, rootError)
        emit(UiState.Error(rootError.toFriendlyMessage(fallbackError)))
    }
    .stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = UiState.Loading
    )

class CustomerDashboardViewModel(
    private val repository: SmartBuildRepository,
    private val uid: String,
    private val appContext: Context? = null,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle()
) : ViewModel() {

    private val prefs: AppPreferences? = appContext?.let { AppPreferences(it) }

    val projectsState: StateFlow<UiState<List<ConstructionProject>>> =
        repository.observeMyProjects(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load projects")

    val providersState: StateFlow<UiState<List<ProviderListing>>> =
        repository.observeVerifiedProviders().asUiStateFlow(viewModelScope, TAG, "Failed to load providers")

    val materialsState: StateFlow<UiState<List<MaterialItem>>> =
        repository.observeAvailableMaterials().asUiStateFlow(viewModelScope, TAG, "Failed to load materials")

    val requestsState: StateFlow<UiState<List<ServiceRequest>>> =
        repository.observeMyServiceRequests(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load requests")

    val quotationsState: StateFlow<UiState<List<Quotation>>> =
        repository.observeMyQuotations(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load quotations")

    val paymentsState: StateFlow<UiState<List<PaymentRecord>>> =
        repository.observeMyPayments(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load payments")

    val materialOrdersState: StateFlow<UiState<List<MaterialOrder>>> =
        repository.observeMyMaterialOrders(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load material orders")

    val notificationsState: StateFlow<UiState<List<AppNotification>>> =
        repository.observeMyNotifications(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load notifications")

    val ticketsState: StateFlow<UiState<List<SupportTicket>>> =
        repository.observeMySupportTickets(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load support tickets")

    val installmentPlansState: StateFlow<UiState<List<InstallmentPlan>>> =
        repository.observeMyInstallmentPlans(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load installment plans")

    val pendingCheckoutsState: StateFlow<UiState<List<PendingCheckoutSession>>> =
        repository.observeMyPendingCheckouts(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load pending checkouts")

    val deliveryAddressesState: StateFlow<UiState<List<DeliveryAddress>>> =
        repository.observeMyDeliveryAddresses(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load delivery addresses")

    val portfolioProjectsState: StateFlow<UiState<List<PortfolioProject>>> =
        repository.observeAllPortfolioProjects().asUiStateFlow(viewModelScope, TAG, "Failed to load portfolio projects")

    val reviewsState: StateFlow<UiState<List<ProviderReview>>> =
        repository.observeAllReviews().asUiStateFlow(viewModelScope, TAG, "Failed to load customer reviews")

    val complaintsState: StateFlow<UiState<List<ComplaintRecord>>> =
        repository.observeMyComplaints(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load complaints")

    val conversationsState: StateFlow<UiState<List<ConversationThread>>> =
        repository.observeMyConversations(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load messages")

    private val _selectedTabIndex = MutableStateFlow(savedStateHandle.get<Int>(KEY_SELECTED_TAB) ?: 0)
    val selectedTabIndex: StateFlow<Int> = _selectedTabIndex.asStateFlow()

    private val _selectedProjectId = MutableStateFlow(savedStateHandle.get<String>(KEY_SELECTED_PROJECT_ID) ?: "")
    val selectedProjectId: StateFlow<String> = _selectedProjectId.asStateFlow()

    private val _selectedExploreSegment = MutableStateFlow(savedStateHandle.get<Int>(KEY_EXPLORE_SEGMENT) ?: 0)
    val selectedExploreSegment: StateFlow<Int> = _selectedExploreSegment.asStateFlow()

    private val _materialRequirementCart = MutableStateFlow<List<MaterialCartEntry>>(emptyList())
    val materialRequirementCart: StateFlow<List<MaterialCartEntry>> = _materialRequirementCart.asStateFlow()

    private val _activeQrCheckout = MutableStateFlow<DynamicQrCheckoutSession?>(
        savedStateHandle.get<String>(KEY_ACTIVE_CHECKOUT)?.let {
            sanitizeCheckoutSession(CheckoutSessionSerializer.decode(it))
        }
    )
    val activeQrCheckout: StateFlow<DynamicQrCheckoutSession?> = _activeQrCheckout.asStateFlow()

    private val _latestOrderResult = MutableStateFlow<MaterialOrder?>(null)
    val latestOrderResult: StateFlow<MaterialOrder?> = _latestOrderResult.asStateFlow()

    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    private val _latestPaymentResult = MutableStateFlow<PaymentRecord?>(null)
    val latestPaymentResult: StateFlow<PaymentRecord?> = _latestPaymentResult.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _isDemoProcessing = MutableStateFlow(false)
    val isDemoProcessing: StateFlow<Boolean> = _isDemoProcessing.asStateFlow()

    private val _isSyncingPayments = MutableStateFlow(false)
    val isSyncingPayments: StateFlow<Boolean> = _isSyncingPayments.asStateFlow()

    private val _backendTargetProfile = MutableStateFlow(BackendTargetProfile.HOSTED)
    val backendTargetProfile: StateFlow<BackendTargetProfile> = _backendTargetProfile.asStateFlow()

    private val _customBackendUrl = MutableStateFlow(RazorpayBackendConfig.resolveBackendUrl())
    val customBackendUrl: StateFlow<String> = _customBackendUrl.asStateFlow()

    private val _activeBackendUrl = MutableStateFlow(repository.activeBackendUrl())
    val activeBackendUrl: StateFlow<String> = _activeBackendUrl.asStateFlow()

    private val _isBackendUnreachable = MutableStateFlow(false)
    val isBackendUnreachable: StateFlow<Boolean> = _isBackendUnreachable.asStateFlow()

    private val _backendHealthNote = MutableStateFlow<String?>(null)
    val backendHealthNote: StateFlow<String?> = _backendHealthNote.asStateFlow()

    private val aiService = SmartBuildAiService(appContext)
    private val _aiMessages = MutableStateFlow<List<AiChatMessage>>(emptyList())
    val aiMessages: StateFlow<List<AiChatMessage>> = _aiMessages.asStateFlow()

    private val _isAiGenerating = MutableStateFlow(false)
    val isAiGenerating: StateFlow<Boolean> = _isAiGenerating.asStateFlow()

    private val initRestoreJob: Job? = prefs?.let { store ->
        viewModelScope.launch {
            val savedCustomUrl = store.customBackendUrl.first()
            val resolvedUrl = RazorpayBackendConfig.resolveBackendUrl(customUrl = savedCustomUrl)
            store.saveBackendConnectionConfig(BackendTargetProfile.HOSTED, resolvedUrl)
            _backendTargetProfile.value = BackendTargetProfile.HOSTED
            _customBackendUrl.value = resolvedUrl
            RazorpayBackendConfig.updateRuntimeOverride(BackendTargetProfile.HOSTED, resolvedUrl)
            _activeBackendUrl.value = repository.activeBackendUrl()

            if (_activeQrCheckout.value == null) {
                val savedRaw = store.activeCheckoutJson.first()
                val decoded = sanitizeCheckoutSession(CheckoutSessionSerializer.decode(savedRaw))
                if (decoded != null) {
                    _activeQrCheckout.value = decoded
                    savedStateHandle[KEY_ACTIVE_CHECKOUT] = CheckoutSessionSerializer.encode(decoded)
                }
            }
            if (_selectedTabIndex.value == 0 && !savedStateHandle.contains(KEY_SELECTED_TAB)) {
                val persistedTab = store.lastCustomerTab.first()
                val persistedProj = store.lastSelectedProjectId.first()
                val persistedExplore = store.lastExploreSegment.first()
                if (persistedTab != 0 || persistedProj.isNotBlank() || persistedExplore != 0) {
                    _selectedTabIndex.value = persistedTab
                    _selectedProjectId.value = persistedProj
                    _selectedExploreSegment.value = persistedExplore
                    savedStateHandle[KEY_SELECTED_TAB] = persistedTab
                    savedStateHandle[KEY_SELECTED_PROJECT_ID] = persistedProj
                    savedStateHandle[KEY_EXPLORE_SEGMENT] = persistedExplore
                }
            }
        }
    }

    private fun setActiveCheckout(session: DynamicQrCheckoutSession?) {
        _activeQrCheckout.value = session
        if (session == null) {
            savedStateHandle.remove<String>(KEY_ACTIVE_CHECKOUT)
        } else {
            savedStateHandle[KEY_ACTIVE_CHECKOUT] = CheckoutSessionSerializer.encode(session)
        }
        prefs?.let { p -> viewModelScope.launch { p.saveActiveCheckoutSession(session) } }
    }

    fun selectTab(index: Int) {
        _selectedTabIndex.value = index
        savedStateHandle[KEY_SELECTED_TAB] = index
        prefs?.let { p ->
            viewModelScope.launch {
                p.saveCustomerNavState(index, _selectedProjectId.value, _selectedExploreSegment.value)
            }
        }
    }

    fun selectProjectId(projectId: String) {
        _selectedProjectId.value = projectId
        savedStateHandle[KEY_SELECTED_PROJECT_ID] = projectId
        prefs?.let { p ->
            viewModelScope.launch {
                p.saveCustomerNavState(_selectedTabIndex.value, projectId, _selectedExploreSegment.value)
            }
        }
    }

    fun selectExploreSegment(segment: Int) {
        val normalized = segment.coerceIn(0, 2)
        _selectedExploreSegment.value = normalized
        savedStateHandle[KEY_EXPLORE_SEGMENT] = normalized
        prefs?.let { p ->
            viewModelScope.launch {
                p.saveCustomerNavState(_selectedTabIndex.value, _selectedProjectId.value, normalized)
            }
        }
    }

    fun clearFeedback() { _feedbackMessage.value = null }
    fun clearPaymentResult() { _latestPaymentResult.value = null }
    fun clearOrderResult() { _latestOrderResult.value = null }
    fun dismissQrCheckout() {
        _isBackendUnreachable.value = false
        _backendHealthNote.value = null
        setActiveCheckout(null)
    }
    fun clearAiChat() { _aiMessages.value = emptyList() }

    private fun sanitizeCheckoutSession(session: DynamicQrCheckoutSession?): DynamicQrCheckoutSession? {
        if (session == null) return null
        val sanitizedLink = if (RazorpayBackendConfig.isStalePrivateOrLocalUrl(session.paymentLinkUrl)) {
            RazorpayBackendConfig.rewriteCheckoutUrlToAuthoritativePublic(session.paymentLinkUrl)
        } else {
            session.paymentLinkUrl
        }
        val sanitizedQr = if (RazorpayBackendConfig.isStalePrivateOrLocalUrl(session.qrPayload)) {
            RazorpayBackendConfig.rewriteCheckoutUrlToAuthoritativePublic(session.qrPayload)
        } else {
            session.qrPayload
        }
        val staleMarkers = listOf(
            "unreachable", "10.240.151.171", "10.0.2.2", "127.0.0.1", "localhost", ":5000", ":8787", "auto-detect", "wi-fi", "server.js"
        )
        val clearDiag = staleMarkers.any { session.apiDiagnostic.contains(it, ignoreCase = true) }
        val clearStatus = staleMarkers.any { session.statusMessage.contains(it, ignoreCase = true) }
        return if (clearDiag || clearStatus || sanitizedLink != session.paymentLinkUrl || sanitizedQr != session.qrPayload) {
            session.copy(
                paymentLinkUrl = sanitizedLink,
                qrPayload = sanitizedQr,
                apiDiagnostic = if (clearDiag) "" else session.apiDiagnostic,
                statusMessage = if (clearStatus) "" else session.statusMessage
            )
        } else {
            session
        }
    }

    private fun applyPreparedCheckoutSession(session: DynamicQrCheckoutSession) {
        _activeBackendUrl.value = repository.activeBackendUrl()
        _isBackendUnreachable.value = false
        _backendHealthNote.value = null
        setActiveCheckout(sanitizeCheckoutSession(session))
    }

    fun checkBackendConnectivityNow(silentIfReachable: Boolean = false) {
        viewModelScope.launch {
            initRestoreJob?.join()
            _isBusy.value = true
            _activeBackendUrl.value = repository.activeBackendUrl()
            val healthRes = repository.checkPaymentBackendHealth(allowMockOnly = BuildConfig.DEBUG)
            _isBusy.value = false
            healthRes.onSuccess { status ->
                _isBackendUnreachable.value = false
                _backendHealthNote.value = if (status.keyConfigured) {
                    "Connected to Razorpay Test backend (${status.backendUrl})"
                } else {
                    "Connected to Demo Mock backend (${status.backendUrl})"
                }
                val active = _activeQrCheckout.value
                if (active != null && !active.hasGatewaySession) {
                    setActiveCheckout(
                        active.copy(
                            status = QrCheckoutStatus.PENDING,
                            apiDiagnostic = if (status.keyConfigured) {
                                "Payment server is online (${status.backendUrl}). Tap Pay Now."
                            } else {
                                "Mock payment server is online (${status.backendUrl}). Tap Pay Now (Demo)."
                            },
                            statusMessage = ""
                        )
                    )
                }
                if (!silentIfReachable) {
                    _feedbackMessage.value = "Payment server connected (${status.backendUrl})."
                }
            }.onFailure { err ->
                val msg = when (err) {
                    is PaymentBackendUnreachableException -> err.describeUnreachableReason()
                    is PaymentBackendResponseException -> err.message?.takeIf { it.isNotBlank() }
                        ?: "Unexpected HTTP ${err.httpCode} response from payment backend."
                    else -> err.toFriendlyMessage("Payment backend check failed.")
                }
                if (BuildConfig.DEBUG) {
                    runCatching { android.util.Log.w("CustomerDashboardVM", "Backend health check failed: $msg", err) }
                }
                _isBackendUnreachable.value = err is PaymentBackendUnreachableException
                _backendHealthNote.value = msg
                val active = _activeQrCheckout.value
                if (active != null && !active.hasGatewaySession) {
                    setActiveCheckout(
                        active.copy(
                            status = QrCheckoutStatus.PENDING,
                            apiDiagnostic = msg
                        )
                    )
                }
                _feedbackMessage.value = msg
            }
        }
    }

    /**
     * Primary action behind the "Pay Now" button.
     * Always verifies `/health` first, creates or reuses a genuine Razorpay Test Payment Link
     * via the verifier backend, and opens Razorpay Checkout (`short_url`) in the external browser.
     * Never marks payment SUCCESS locally and never flips to FAILED when backend is unreachable.
     */
    fun launchSandboxPaymentCheckout(onLaunchUrl: (String) -> Unit) {
        val current = sanitizeCheckoutSession(_activeQrCheckout.value) ?: return
        if (_isBusy.value || _isDemoProcessing.value || current.status == QrCheckoutStatus.SUCCESS) return
        viewModelScope.launch {
            initRestoreJob?.join()
            _isBusy.value = true
            _activeBackendUrl.value = repository.activeBackendUrl()
            val res = repository.ensureRazorpayOrderForSession(current)
            _isBusy.value = false
            res.onSuccess { updated ->
                val launchTarget = updated.paymentLinkUrl.ifBlank { updated.qrPayload }
                if (launchTarget.isBlank() || !updated.hasGatewaySession) {
                    _feedbackMessage.value = "Could not obtain Razorpay Test Checkout URL."
                    return@onSuccess
                }
                _isBackendUnreachable.value = false
                _backendHealthNote.value = null
                val readySession = updated.copy(
                    status = QrCheckoutStatus.PENDING,
                    apiDiagnostic = "",
                    statusMessage = "Complete payment in Razorpay Test Mode browser checkout to verify automatically."
                )
                setActiveCheckout(readySession)
                onLaunchUrl(launchTarget)
            }.onFailure { err ->
                if (err is PaymentBackendUnreachableException) {
                    val diag = err.describeUnreachableReason()
                    if (BuildConfig.DEBUG) {
                        runCatching {
                            android.util.Log.w("CustomerDashboardVM", "Pay Now backend unreachable: $diag", err)
                        }
                    }
                    _isBackendUnreachable.value = true
                    _backendHealthNote.value = diag
                    setActiveCheckout(
                        current.copy(
                            status = QrCheckoutStatus.PENDING,
                            apiDiagnostic = diag,
                            statusMessage = diag
                        )
                    )
                    _feedbackMessage.value = diag
                } else {
                    val msg = if (err is PaymentBackendResponseException) {
                        err.message?.takeIf { it.isNotBlank() }
                            ?: "Payment backend returned HTTP ${err.httpCode}."
                    } else {
                        err.toFriendlyMessage("Could not start Razorpay Test Mode checkout.")
                    }
                    _isBackendUnreachable.value = false
                    _backendHealthNote.value = msg
                    setActiveCheckout(
                        current.copy(
                            status = if (current.status == QrCheckoutStatus.FAILED) QrCheckoutStatus.FAILED else QrCheckoutStatus.PENDING,
                            apiDiagnostic = msg,
                            statusMessage = msg
                        )
                    )
                    _feedbackMessage.value = msg
                }
            }
        }
    }

    /**
     * Executes the debug/demo mock payment workflow without calling Razorpay APIs:
     * calls `POST /api/payments/mock-success`, saves `paymentMode = "MOCK"` and
     * `paymentStatus = "SIMULATED_SUCCESS"` in Firestore, refreshes order/payment status
     * from the backend, and displays the confirmation receipt with amount, order ID,
     * mock transaction ID, and timestamp.
     */
    fun payNowDemo(customerName: String, onDone: (Boolean) -> Unit = {}) {
        val current = _activeQrCheckout.value ?: return
        if (_isBusy.value || _isDemoProcessing.value || current.status == QrCheckoutStatus.SUCCESS) return
        viewModelScope.launch {
            initRestoreJob?.join()
            _isDemoProcessing.value = true
            _activeBackendUrl.value = repository.activeBackendUrl()
            val res = try {
                repository.executeMockDemoPayment(current, customerName)
            } finally {
                _isDemoProcessing.value = false
            }
            res.onSuccess { outcome ->
                val mockRes = outcome.mockResult
                val statusRes = outcome.backendStatus
                val txId = statusRes?.mockTransactionId?.ifBlank { mockRes.mockTransactionId }
                    ?: mockRes.mockTransactionId
                val amountInr = outcome.paymentRecord.amount.takeIf { it > 0.0 } ?: mockRes.amountInr
                val mode = outcome.paymentRecord.paymentMode.ifBlank { mockRes.paymentMode }.ifBlank { "MOCK" }
                val payStatus = outcome.paymentRecord.paymentStatus.ifBlank { mockRes.paymentStatus }
                    .ifBlank { "SIMULATED_SUCCESS" }
                val verificationSrc = outcome.paymentRecord.verificationSource.ifBlank {
                    if (statusRes != null) "MOCK_DEMO_BACKEND" else "MOCK_DEMO_IN_APP"
                }
                val formattedDate = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US)
                    .format(Date(mockRes.timestampEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis()))

                if (current.isMaterialOrder) {
                    removeMaterialsForSupplier(current.supplierUid)
                }

                val receipt = PaymentConfirmationReceipt(
                    smartBuildOrderId = mockRes.orderId.ifBlank { current.orderId },
                    orderNumber = current.orderNumber.ifBlank { mockRes.orderNumber },
                    razorpayOrderId = "",
                    razorpayPaymentId = txId,
                    amountInr = amountInr,
                    paymentDateLabel = formattedDate,
                    payeeName = current.payeeName,
                    description = outcome.paymentRecord.description.ifBlank { current.title },
                    verificationSource = verificationSrc,
                    paymentMode = mode,
                    paymentStatus = payStatus,
                    mockTransactionId = txId
                )

                _isBackendUnreachable.value = false
                _backendHealthNote.value = null
                setActiveCheckout(
                    current.copy(
                        razorpayPaymentId = txId,
                        totalAmount = amountInr,
                        status = QrCheckoutStatus.SUCCESS,
                        apiDiagnostic = "",
                        statusMessage = mockRes.message.ifBlank { "Demo payment confirmed ($txId)" },
                        receipt = receipt
                    )
                )
                _latestPaymentResult.value = outcome.paymentRecord
                if (outcome.materialOrder != null) {
                    _latestOrderResult.value = outcome.materialOrder
                }
                onDone(true)
            }.onFailure { err ->
                val detail = err.toFriendlyMessage("Demo payment could not be completed.")
                _isBackendUnreachable.value = false
                _backendHealthNote.value = null
                if (BuildConfig.DEBUG) {
                    runCatching { android.util.Log.w("CustomerDashboardVM", "payNowDemo failed: $detail", err) }
                }
                setActiveCheckout(
                    current.copy(
                        status = current.status,
                        apiDiagnostic = detail,
                        statusMessage = detail
                    )
                )
                _feedbackMessage.value = detail
                onDone(false)
            }
        }
    }

    fun observeConversationMessages(conversationId: String): Flow<UiState<List<ChatMessageRecord>>> =
        repository.observeConversationMessages(conversationId, uid, isAdmin = false)
            .map<List<ChatMessageRecord>, UiState<List<ChatMessageRecord>>> { UiState.Success(it) }
            .catch { err ->
                val fe = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                if (fe == null && err is CancellationException) throw err
                emit(UiState.Error((fe ?: err).toFriendlyMessage("Failed to load conversation messages.")))
            }

    fun askAi(question: String, account: UserAccount) {
        val trimmed = question.trim()
        if (trimmed.isEmpty() || _isAiGenerating.value) return
        val userMsg = AiChatMessage(id = "u_${System.nanoTime()}", isUser = true, text = trimmed)
        val botId = "a_${System.nanoTime()}"
        val priorHistory = _aiMessages.value
        _aiMessages.value = priorHistory + userMsg + AiChatMessage(
            id = botId,
            isUser = false,
            text = "",
            isStreaming = true
        )
        _isAiGenerating.value = true

        viewModelScope.launch {
            val contextSnapshot = SmartBuildDatabaseContextBuilder.buildCustomerContext(
                account = account,
                projects = (projectsState.value as? UiState.Success)?.data ?: emptyList(),
                providers = (providersState.value as? UiState.Success)?.data ?: emptyList(),
                materials = (materialsState.value as? UiState.Success)?.data ?: emptyList(),
                requests = (requestsState.value as? UiState.Success)?.data ?: emptyList(),
                quotations = (quotationsState.value as? UiState.Success)?.data ?: emptyList(),
                payments = (paymentsState.value as? UiState.Success)?.data ?: emptyList(),
                materialOrders = (materialOrdersState.value as? UiState.Success)?.data ?: emptyList()
            )
            try {
                aiService.streamAnalysis(trimmed, contextSnapshot, priorHistory).collect { partial ->
                    _aiMessages.value = _aiMessages.value.map { msg ->
                        if (msg.id == botId) msg.copy(text = partial, isStreaming = true) else msg
                    }
                }
                _aiMessages.value = _aiMessages.value.map { msg ->
                    if (msg.id == botId) msg.copy(isStreaming = false) else msg
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Customer AI advisor failed", e)
                val (category, errText) = if (e is SmartBuildAiException) {
                    e.category to e.message
                } else {
                    formatFriendlyAiError(e, appContext)
                }
                _aiMessages.value = _aiMessages.value.map { msg ->
                    if (msg.id == botId) {
                        msg.copy(
                            text = errText,
                            isStreaming = false,
                            isError = true,
                            errorCategory = category,
                            failedPrompt = trimmed
                        )
                    } else msg
                }
            } finally {
                _isAiGenerating.value = false
            }
        }
    }

    fun addOrIncrementMaterial(item: MaterialItem) {
        val maxAllowed = BulkMaterialCalculator.effectiveMaxAllowed(item).coerceAtLeast(1L).toInt()
        val moq = item.effectiveMinOrderQty.coerceAtMost(maxAllowed.toLong()).coerceAtLeast(1L).toInt()
        val current = _materialRequirementCart.value
        val existing = current.firstOrNull { it.item.id == item.id }
        _materialRequirementCart.value = if (existing == null) {
            current + MaterialCartEntry(item = item, quantity = moq)
        } else {
            val nextQty = (existing.quantity + 1).coerceAtMost(maxAllowed)
            current.map { if (it.item.id == item.id) it.copy(item = item, quantity = nextQty) else it }
        }
    }

    fun setMaterialQuantity(item: MaterialItem, quantity: Int) {
        val current = _materialRequirementCart.value
        if (quantity <= 0) {
            _materialRequirementCart.value = current.filterNot { it.item.id == item.id }
            return
        }
        val clamped = quantity.coerceIn(1, 10_000_000)
        val existing = current.firstOrNull { it.item.id == item.id }
        _materialRequirementCart.value = if (existing == null) {
            current + MaterialCartEntry(item = item, quantity = clamped)
        } else {
            current.map { if (it.item.id == item.id) it.copy(item = item, quantity = clamped) else it }
        }
    }

    fun decrementMaterial(materialId: String) {
        val current = _materialRequirementCart.value
        val existing = current.firstOrNull { it.item.id == materialId } ?: return
        _materialRequirementCart.value = if (existing.quantity <= 1) {
            current.filterNot { it.item.id == materialId }
        } else {
            current.map { if (it.item.id == materialId) it.copy(quantity = it.quantity - 1) else it }
        }
    }

    fun removeMaterialFromCart(materialId: String) {
        _materialRequirementCart.value = _materialRequirementCart.value.filterNot { it.item.id == materialId }
    }

    fun removeMaterialsForSupplier(supplierUid: String) {
        _materialRequirementCart.value = _materialRequirementCart.value.filterNot { it.item.supplierUid == supplierUid }
    }

    fun clearCart() {
        _materialRequirementCart.value = emptyList()
    }

    fun observeProjectDetail(projectId: String): Flow<UiState<ConstructionProject?>> =
        repository.observeProject(projectId).map<ConstructionProject?, UiState<ConstructionProject?>> { UiState.Success(it) }
            .catch { error ->
                val fe = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                if (fe == null && error is CancellationException) throw error
                emit(UiState.Error((fe ?: error).toFriendlyMessage("Failed to load project")))
            }

    fun observeProjectTimeline(projectId: String): Flow<UiState<List<TimelineEvent>>> =
        repository.observeProjectTimeline(projectId, uid).map<List<TimelineEvent>, UiState<List<TimelineEvent>>> { UiState.Success(it) }
            .catch { error ->
                val fe = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                if (fe == null && error is CancellationException) throw error
                emit(UiState.Error((fe ?: error).toFriendlyMessage("Failed to load timeline")))
            }

    fun observeProjectDesigns(projectId: String): Flow<UiState<List<DesignDocument>>> =
        repository.observeProjectDesigns(projectId, uid).map<List<DesignDocument>, UiState<List<DesignDocument>>> { UiState.Success(it) }
            .catch { error ->
                val fe = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                if (fe == null && error is CancellationException) throw error
                emit(UiState.Error((fe ?: error).toFriendlyMessage("Failed to load designs")))
            }

    fun createProject(
        customerName: String,
        name: String,
        location: String,
        plotArea: Double,
        areaUnit: AreaUnit,
        propertyType: PropertyType,
        floors: Long,
        budget: Double,
        preferredStyle: String,
        expectedStartDate: String,
        additionalRequirements: String,
        referenceImageUri: String,
        onCreated: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.createProject(
                customerName, name, location, plotArea, areaUnit, propertyType,
                floors, budget, preferredStyle, expectedStartDate, additionalRequirements, referenceImageUri
            )
            _isBusy.value = false
            res.onSuccess { id ->
                _feedbackMessage.value = "Project \"$name\" created."
                onCreated(id)
            }.onFailure { _feedbackMessage.value = it.toFriendlyMessage("Could not create project.") }
        }
    }

    fun sendServiceRequest(
        customerName: String,
        provider: ProviderListing,
        project: ConstructionProject,
        requirements: String,
        materialItemsSummary: String = "",
        materialSupplierUid: String = "",
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.createServiceRequest(customerName, provider, project, requirements, materialItemsSummary)
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = "Request sent to ${provider.name}."
                if (materialSupplierUid.isNotBlank()) {
                    removeMaterialsForSupplier(materialSupplierUid)
                } else if (materialItemsSummary.isNotBlank()) {
                    clearCart()
                }
                onDone()
            }.onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to send request.") }
        }
    }

    fun respondToQuotation(quotation: Quotation, accept: Boolean) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.respondToQuotation(quotation, accept)
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = if (accept) "Quotation accepted!" else "Quotation rejected."
            }.onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to update quotation.") }
        }
    }

    fun startMaterialQrCheckout(
        entries: List<MaterialCartEntry>,
        deliveryAddress: String,
        project: ConstructionProject?,
        notes: String,
        onReady: () -> Unit = {}
    ) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.prepareMaterialCheckoutSession(entries, deliveryAddress, project, notes)
            _isBusy.value = false
            res.onSuccess { session ->
                applyPreparedCheckoutSession(session)
                onReady()
            }.onFailure { err ->
                _feedbackMessage.value = err.toFriendlyMessage("Could not prepare material checkout.")
            }
        }
    }

    fun startQuotationQrCheckout(quotation: Quotation, onReady: () -> Unit = {}) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.prepareQuotationCheckoutSession(quotation)
            _isBusy.value = false
            res.onSuccess { session ->
                applyPreparedCheckoutSession(session)
                onReady()
            }.onFailure { err ->
                _feedbackMessage.value = err.toFriendlyMessage("Could not prepare quotation checkout.")
            }
        }
    }

    fun createAndPayInstallmentPlan(
        quotation: Quotation,
        schedule: List<InstallmentScheduleTemplate>,
        installmentIndexToPay: Int = 1,
        onReady: () -> Unit = {}
    ) {
        if (_isBusy.value) return
        if (quotation.providerRole != UserRole.CONTRACTOR) {
            _feedbackMessage.value = "Installment plans are only supported for construction company payments."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val planRes = repository.createInstallmentPlan(quotation, schedule)
            if (planRes.isFailure) {
                _isBusy.value = false
                _feedbackMessage.value = planRes.exceptionOrNull()?.toFriendlyMessage("Could not create installment schedule.")
                return@launch
            }
            val plan = planRes.getOrThrow()
            val checkoutRes = repository.prepareInstallmentCheckoutSession(plan, installmentIndexToPay)
            _isBusy.value = false
            checkoutRes.onSuccess { session ->
                applyPreparedCheckoutSession(session)
                onReady()
            }.onFailure { err ->
                _feedbackMessage.value = err.toFriendlyMessage("Installment plan saved, but could not prepare Razorpay checkout.")
            }
        }
    }

    fun startInstallmentQrCheckout(
        plan: InstallmentPlan,
        installmentIndex: Int,
        onReady: () -> Unit = {}
    ) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.prepareInstallmentCheckoutSession(plan, installmentIndex)
            _isBusy.value = false
            res.onSuccess { session ->
                applyPreparedCheckoutSession(session)
                onReady()
            }.onFailure { err ->
                _feedbackMessage.value = err.toFriendlyMessage("Could not prepare installment checkout.")
            }
        }
    }

    fun syncPendingPayments(customerName: String, silentIfNone: Boolean = false) {
        if (_isSyncingPayments.value) return
        viewModelScope.launch {
            _isSyncingPayments.value = true
            val res = repository.reconcilePendingCheckouts(customerName)
            _isSyncingPayments.value = false
            res.onSuccess { recovered ->
                if (recovered > 0) {
                    _feedbackMessage.value = "$recovered Razorpay payment(s) synchronized & confirmed!"
                } else if (!silentIfNone) {
                    _feedbackMessage.value = "All pending payments are up to date."
                }
            }.onFailure { err ->
                if (!silentIfNone) {
                    _feedbackMessage.value = err.toFriendlyMessage("Could not sync pending Razorpay payments.")
                }
            }
        }
    }

    /**
     * Triggered when the app returns to foreground or receives a callback deep link.
     * Re-verifies any active PENDING/CANCELLED/FAILED session with Razorpay backend so the user
     * lands directly back on the exact payment screen with live synchronized status.
     */
    fun onAppResumeSyncActiveCheckout(
        customerName: String,
        deepLinkPaymentId: String = "",
        deepLinkOrderId: String = "",
        deepLinkPaymentLinkId: String = "",
        deepLinkPaymentLinkReferenceId: String = "",
        deepLinkPaymentLinkStatus: String = "",
        deepLinkSignature: String = "",
        deepLinkStatus: String = "",
        deepLinkSmartBuildOrderId: String = "",
        deepLinkErrorCode: String = "",
        deepLinkErrorDescription: String = ""
    ) {
        viewModelScope.launch {
            initRestoreJob?.join()
            var current = _activeQrCheckout.value
            if (current == null && (deepLinkOrderId.isNotBlank() || deepLinkPaymentLinkId.isNotBlank() || deepLinkSmartBuildOrderId.isNotBlank())) {
                val recovered = repository.findPendingCheckoutByRazorpayOrderId(
                    customerUid = uid,
                    razorpayOrderId = deepLinkOrderId,
                    smartBuildOrderId = deepLinkSmartBuildOrderId,
                    paymentLinkId = deepLinkPaymentLinkId
                )
                if (recovered != null) {
                    setActiveCheckout(recovered)
                    current = recovered
                }
            }
            if (current != null && current.status != QrCheckoutStatus.SUCCESS && !_isBusy.value) {
                when {
                    deepLinkStatus.equals("cancelled", ignoreCase = true) -> {
                        handleRazorpaySdkCancelled(customerName)
                    }
                    deepLinkPaymentId.isNotBlank() && deepLinkSignature.isNotBlank() -> {
                        handleRazorpaySdkSuccess(
                            customerName = customerName,
                            razorpayOrderId = deepLinkOrderId.ifBlank { current.razorpayOrderId },
                            razorpayPaymentId = deepLinkPaymentId,
                            razorpaySignature = deepLinkSignature,
                            paymentLinkId = deepLinkPaymentLinkId.ifBlank { current.razorpayPaymentLinkId },
                            paymentLinkReferenceId = deepLinkPaymentLinkReferenceId.ifBlank { current.razorpayPaymentLinkReferenceId },
                            paymentLinkStatus = deepLinkPaymentLinkStatus
                        )
                    }
                    deepLinkStatus.equals("failed", ignoreCase = true) ||
                        deepLinkStatus.equals("expired", ignoreCase = true) -> {
                        handleRazorpaySdkFailure(
                            customerName = customerName,
                            errorCode = deepLinkErrorCode,
                            errorDescription = deepLinkErrorDescription,
                            razorpayOrderId = deepLinkOrderId.ifBlank { current.razorpayOrderId },
                            razorpayPaymentId = deepLinkPaymentId
                        )
                    }
                    current.isLiveApiBacked -> {
                        pollActiveQrStatusSilently(customerName, knownPaymentId = deepLinkPaymentId)
                    }
                }
            }
            syncPendingPayments(customerName, silentIfNone = true)
        }
    }

    fun pollActiveQrStatusSilently(customerName: String, knownPaymentId: String = "") {
        val session = _activeQrCheckout.value ?: return
        if (_isBusy.value || !session.isLiveApiBacked || session.status == QrCheckoutStatus.SUCCESS) return
        viewModelScope.launch {
            val verification = repository.verifyRazorpayCheckoutPayment(session, knownPaymentId).getOrNull() ?: return@launch
            if (verification.verified) {
                val canFallbackDirectCommit = !verification.firestoreAdminConfigured
                if (!verification.firestoreUpdated && !verification.alreadyRecovered && !canFallbackDirectCommit) {
                    val currentSession = _activeQrCheckout.value
                    if (currentSession?.orderId == session.orderId && currentSession.status != QrCheckoutStatus.SUCCESS) {
                        setActiveCheckout(
                            currentSession.copy(
                                razorpayOrderId = verification.razorpayOrderId.ifBlank { currentSession.razorpayOrderId },
                                razorpayPaymentLinkId = verification.paymentLinkId.ifBlank { currentSession.razorpayPaymentLinkId },
                                razorpayPaymentId = verification.paymentId,
                                statusMessage = verification.firestoreError.ifBlank {
                                    "Razorpay payment verified; awaiting SmartBuild ledger sync."
                                }
                            )
                        )
                    }
                    return@launch
                }
                val currentSession = _activeQrCheckout.value
                if (currentSession?.orderId == session.orderId && currentSession.status != QrCheckoutStatus.SUCCESS) {
                    finalizeVerifiedCheckout(
                        session = currentSession.copy(
                            razorpayOrderId = verification.razorpayOrderId.ifBlank { currentSession.razorpayOrderId },
                            razorpayPaymentLinkId = verification.paymentLinkId.ifBlank { currentSession.razorpayPaymentLinkId },
                            razorpayPaymentId = verification.paymentId,
                            razorpaySignature = verification.razorpaySignature
                        ),
                        customerName = customerName,
                        targetStatus = PaymentStatus.SUCCESS,
                        verifiedTxRef = verification.paymentId,
                        verifiedViaRazorpayApi = true,
                        signatureVerified = verification.signatureVerified,
                        verificationSource = verification.verificationSource.ifBlank { "RAZORPAY_ORDER_RECONCILE" },
                        idempotentRecovery = true,
                        verifiedViaBackendFirestoreUpdated = verification.firestoreUpdated,
                        allowDirectInAppCommit = canFallbackDirectCommit,
                        onDone = {}
                    )
                }
            }
        }
    }

    /**
     * Automatically called when Razorpay Test Mode Checkout or Payment Link completes with
     * callback parameters and `razorpay_signature`.
     */
    fun handleRazorpaySdkSuccess(
        customerName: String,
        razorpayOrderId: String,
        razorpayPaymentId: String,
        razorpaySignature: String,
        paymentLinkId: String = "",
        paymentLinkReferenceId: String = "",
        paymentLinkStatus: String = "",
        onDone: (Boolean) -> Unit = {}
    ) {
        val session = _activeQrCheckout.value ?: return
        if (_isBusy.value) return
        if (session.status == QrCheckoutStatus.SUCCESS) {
            onDone(true)
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val verificationRes = repository.verifyRazorpaySdkResponse(
                session = session,
                razorpayOrderId = razorpayOrderId,
                razorpayPaymentId = razorpayPaymentId,
                razorpaySignature = razorpaySignature,
                paymentLinkId = paymentLinkId,
                paymentLinkReferenceId = paymentLinkReferenceId,
                paymentLinkStatus = paymentLinkStatus
            )
            _isBusy.value = false

            if (verificationRes.isFailure) {
                val msg = verificationRes.exceptionOrNull()?.toFriendlyMessage("Could not verify payment with backend.")
                    ?: "Could not verify Razorpay signature."
                setActiveCheckout(
                    session.copy(
                        razorpayOrderId = razorpayOrderId.ifBlank { session.razorpayOrderId },
                        razorpayPaymentLinkId = paymentLinkId.ifBlank { session.razorpayPaymentLinkId },
                        razorpayPaymentId = razorpayPaymentId.ifBlank { session.razorpayPaymentId },
                        razorpaySignature = razorpaySignature.ifBlank { session.razorpaySignature },
                        status = session.status,
                        statusMessage = "$msg Tap Verify Payment Status to retry verification."
                    )
                )
                _feedbackMessage.value = msg
                onDone(false)
                return@launch
            }

            val verification = verificationRes.getOrThrow()
            if (!verification.verified) {
                if (verification.status.equals("FAILED", ignoreCase = true)) {
                    val updated = session.copy(
                        razorpayOrderId = verification.razorpayOrderId.ifBlank { session.razorpayOrderId },
                        razorpayPaymentId = razorpayPaymentId.ifBlank { session.razorpayPaymentId },
                        razorpaySignature = razorpaySignature,
                        status = QrCheckoutStatus.FAILED,
                        statusMessage = verification.message.ifBlank { "Payment or signature verification failed." }
                    )
                    setActiveCheckout(updated)
                    finalizeVerifiedCheckout(
                        session = updated,
                        customerName = customerName,
                        targetStatus = PaymentStatus.FAILED,
                        verifiedTxRef = razorpayPaymentId,
                        verifiedViaRazorpayApi = false,
                        signatureVerified = false,
                        verificationSource = verification.verificationSource,
                        failureReason = verification.message,
                        idempotentRecovery = false,
                        verifiedViaBackendFirestoreUpdated = false,
                        onDone = { onDone(false) }
                    )
                } else {
                    val pendingMsg = verification.message.ifBlank {
                        "Payment status is ${verification.status.ifBlank { "PENDING" }} in Razorpay. Tap Verify Payment Status once captured."
                    }
                    setActiveCheckout(
                        session.copy(
                            razorpayOrderId = verification.razorpayOrderId.ifBlank { session.razorpayOrderId },
                            razorpayPaymentId = verification.paymentId.ifBlank { razorpayPaymentId },
                            razorpaySignature = razorpaySignature,
                            status = QrCheckoutStatus.PENDING,
                            statusMessage = pendingMsg
                        )
                    )
                    _feedbackMessage.value = pendingMsg
                    onDone(false)
                }
                return@launch
            }

            val canFallbackDirectCommit = !verification.firestoreAdminConfigured
            if (!verification.firestoreUpdated && !verification.alreadyRecovered && !canFallbackDirectCommit) {
                val syncMsg = verification.firestoreError.ifBlank {
                    "Razorpay payment verified, but SmartBuild database sync did not complete yet. Tap Verify Payment Status to sync."
                }
                setActiveCheckout(
                    session.copy(
                        razorpayOrderId = verification.razorpayOrderId.ifBlank { session.razorpayOrderId },
                        razorpayPaymentId = verification.paymentId.ifBlank { razorpayPaymentId },
                        razorpaySignature = razorpaySignature,
                        status = QrCheckoutStatus.PENDING,
                        statusMessage = syncMsg
                    )
                )
                _feedbackMessage.value = syncMsg
                onDone(false)
                return@launch
            }

            finalizeVerifiedCheckout(
                session = session.copy(
                    razorpayOrderId = verification.razorpayOrderId.ifBlank { session.razorpayOrderId },
                    razorpayPaymentId = verification.paymentId.ifBlank { razorpayPaymentId },
                    razorpaySignature = razorpaySignature
                ),
                customerName = customerName,
                targetStatus = PaymentStatus.SUCCESS,
                verifiedTxRef = verification.paymentId.ifBlank { razorpayPaymentId },
                verifiedViaRazorpayApi = true,
                signatureVerified = verification.signatureVerified,
                verificationSource = verification.verificationSource.ifBlank { "RAZORPAY_HMAC_AND_API" },
                idempotentRecovery = false,
                verifiedViaBackendFirestoreUpdated = verification.firestoreUpdated,
                allowDirectInAppCommit = canFallbackDirectCommit,
                onDone = onDone
            )
        }
    }

    fun handleRazorpaySdkFailure(
        customerName: String,
        errorCode: String,
        errorDescription: String,
        razorpayOrderId: String = "",
        razorpayPaymentId: String = ""
    ) {
        val session = _activeQrCheckout.value ?: return
        if (_isBusy.value || session.status == QrCheckoutStatus.SUCCESS) return
        val reason = listOf(errorCode, errorDescription).filter { it.isNotBlank() }.joinToString(": ")
            .ifBlank { "Payment declined or failed in Razorpay Test Mode." }
        viewModelScope.launch {
            if (session.isLiveApiBacked) {
                val liveCheck = repository.verifyRazorpayCheckoutPayment(session, razorpayPaymentId).getOrNull()
                if (liveCheck != null && liveCheck.verified && (liveCheck.firestoreUpdated || liveCheck.alreadyRecovered)) {
                    finalizeVerifiedCheckout(
                        session = session.copy(
                            razorpayOrderId = liveCheck.razorpayOrderId.ifBlank { session.razorpayOrderId },
                            razorpayPaymentId = liveCheck.paymentId.ifBlank { razorpayPaymentId },
                            razorpaySignature = liveCheck.razorpaySignature
                        ),
                        customerName = customerName,
                        targetStatus = PaymentStatus.SUCCESS,
                        verifiedTxRef = liveCheck.paymentId.ifBlank { razorpayPaymentId },
                        verifiedViaRazorpayApi = true,
                        signatureVerified = liveCheck.signatureVerified,
                        verificationSource = liveCheck.verificationSource.ifBlank { "RAZORPAY_API" },
                        idempotentRecovery = true,
                        verifiedViaBackendFirestoreUpdated = liveCheck.firestoreUpdated,
                        onDone = {}
                    )
                    return@launch
                }
            }
            finalizeVerifiedCheckout(
                session = session.copy(
                    razorpayOrderId = razorpayOrderId.ifBlank { session.razorpayOrderId },
                    razorpayPaymentId = razorpayPaymentId
                ),
                customerName = customerName,
                targetStatus = PaymentStatus.FAILED,
                verifiedTxRef = razorpayPaymentId,
                verifiedViaRazorpayApi = false,
                signatureVerified = false,
                verificationSource = "RAZORPAY_CHECKOUT_ERROR",
                failureReason = reason,
                idempotentRecovery = false,
                verifiedViaBackendFirestoreUpdated = false,
                onDone = {}
            )
        }
    }

    fun handleRazorpaySdkCancelled(customerName: String) {
        val session = _activeQrCheckout.value ?: return
        if (_isBusy.value || session.status == QrCheckoutStatus.SUCCESS) return
        viewModelScope.launch {
            repository.markCheckoutCancelled(session, "Customer dismissed Razorpay Checkout.")
            setActiveCheckout(
                session.copy(
                    status = QrCheckoutStatus.CANCELLED,
                    statusMessage = "Payment cancelled before completion. Retry anytime using the same order."
                )
            )
            // Also check Razorpay order in case payment actually completed right before dismissal
            if (session.isLiveApiBacked) {
                pollActiveQrStatusSilently(customerName)
            }
        }
    }

    /**
     * Explicit "Verify Payment Status" verification against Razorpay backend API.
     * Never bypasses server verification.
     */
    fun verifyActiveCheckoutWithBackend(customerName: String, onDone: (Boolean) -> Unit = {}) {
        val session = _activeQrCheckout.value ?: return
        if (_isBusy.value || session.status == QrCheckoutStatus.SUCCESS) return
        viewModelScope.launch {
            _isBusy.value = true
            val verificationRes = repository.verifyRazorpayCheckoutPayment(session, session.razorpayPaymentId)
            _isBusy.value = false
            if (verificationRes.isFailure) {
                val err = verificationRes.exceptionOrNull()
                val unreachable = err is PaymentBackendUnreachableException
                val errMsg = if (unreachable) {
                    (err as PaymentBackendUnreachableException).describeUnreachableReason()
                } else {
                    err?.toFriendlyMessage("Could not verify payment with Razorpay.")
                        ?: "Could not verify payment with Razorpay."
                }
                _isBackendUnreachable.value = unreachable
                setActiveCheckout(session.copy(status = session.status, apiDiagnostic = errMsg, statusMessage = errMsg))
                _feedbackMessage.value = errMsg
                onDone(false)
                return@launch
            }
            val verification = verificationRes.getOrThrow()
            if (!verification.verified) {
                val nextUiStatus = if (verification.status.equals("failed", ignoreCase = true)) {
                    QrCheckoutStatus.FAILED
                } else {
                    QrCheckoutStatus.PENDING
                }
                setActiveCheckout(session.copy(status = nextUiStatus, statusMessage = verification.message))
                _feedbackMessage.value = verification.message
                onDone(false)
                return@launch
            }
            val canFallbackDirectCommit = !verification.firestoreAdminConfigured
            if (!verification.firestoreUpdated && !verification.alreadyRecovered && !canFallbackDirectCommit) {
                val syncMsg = verification.firestoreError.ifBlank {
                    "Razorpay payment verified, but SmartBuild database sync did not complete yet. Please try Verify Payment Status again."
                }
                setActiveCheckout(
                    session.copy(
                        razorpayOrderId = verification.razorpayOrderId.ifBlank { session.razorpayOrderId },
                        razorpayPaymentId = verification.paymentId,
                        status = QrCheckoutStatus.PENDING,
                        statusMessage = syncMsg
                    )
                )
                _feedbackMessage.value = syncMsg
                onDone(false)
                return@launch
            }
            finalizeVerifiedCheckout(
                session = session.copy(
                    razorpayOrderId = verification.razorpayOrderId.ifBlank { session.razorpayOrderId },
                    razorpayPaymentId = verification.paymentId,
                    razorpaySignature = verification.razorpaySignature
                ),
                customerName = customerName,
                targetStatus = PaymentStatus.SUCCESS,
                verifiedTxRef = verification.paymentId,
                verifiedViaRazorpayApi = true,
                signatureVerified = verification.signatureVerified,
                verificationSource = verification.verificationSource.ifBlank { "RAZORPAY_API" },
                idempotentRecovery = false,
                verifiedViaBackendFirestoreUpdated = verification.firestoreUpdated,
                allowDirectInAppCommit = canFallbackDirectCommit,
                onDone = onDone
            )
        }
    }

    /**
     * Reuses the same `orderId` and `razorpayOrderId` on retry to prevent duplicate orders.
     * Only regenerates if the session expired or lacked a Razorpay Order ID.
     */
    fun retryActiveCheckout() {
        val current = _activeQrCheckout.value ?: return
        if (current.status == QrCheckoutStatus.SUCCESS) return
        if (current.status == QrCheckoutStatus.EXPIRED || !current.hasGatewaySession) {
            regenerateExpiredQrCheckout()
        } else {
            setActiveCheckout(
                current.copy(
                    status = QrCheckoutStatus.PENDING,
                    statusMessage = "Ready to retry payment for Order ${current.orderNumber}."
                )
            )
        }
    }

    fun markQrCheckoutExpired() {
        val current = _activeQrCheckout.value ?: return
        if (current.status == QrCheckoutStatus.PENDING) {
            setActiveCheckout(
                current.copy(
                    status = QrCheckoutStatus.EXPIRED,
                    statusMessage = "Checkout session expired for security. Tap Retry to start a new session."
                )
            )
        }
    }

    fun regenerateExpiredQrCheckout() {
        val current = _activeQrCheckout.value ?: return
        if (current.isInstallment) {
            val plan = (installmentPlansState.value as? UiState.Success)?.data
                ?.firstOrNull { it.quotationId == current.installmentPlanId }
            if (plan != null) {
                startInstallmentQrCheckout(plan, current.installmentIndex)
            }
        } else if (current.isMaterialOrder) {
            val cartLookup = _materialRequirementCart.value.associateBy { it.item.id }
            val rebuiltEntries = current.lines.mapNotNull { line ->
                val item = cartLookup[line.materialId]?.item ?: MaterialItem(
                    id = line.materialId,
                    supplierUid = current.supplierUid,
                    supplierName = current.payeeName,
                    productName = line.productName,
                    category = line.category,
                    unit = line.unit,
                    price = if (line.baseUnitPrice > 0.0) line.baseUnitPrice else line.unitPrice
                )
                MaterialCartEntry(item = item, quantity = line.quantity.toInt())
            }
            val proj = if (current.projectId.isNotBlank()) {
                ConstructionProject(id = current.projectId, name = current.projectName)
            } else null
            startMaterialQrCheckout(rebuiltEntries, current.deliveryAddress, proj, current.notes)
        } else if (current.quotation != null) {
            startQuotationQrCheckout(current.quotation)
        }
    }

    private fun buildConfirmationReceipt(
        session: DynamicQrCheckoutSession,
        record: PaymentRecord,
        verificationSource: String
    ): PaymentConfirmationReceipt {
        val dateFormatted = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(Date())
        return PaymentConfirmationReceipt(
            smartBuildOrderId = session.orderNumber.ifBlank { record.orderId },
            orderNumber = session.orderNumber,
            razorpayOrderId = record.razorpayOrderId.ifBlank { session.razorpayOrderId },
            razorpayPaymentId = record.razorpayPaymentId.ifBlank { record.transactionRef },
            amountInr = record.amount,
            paymentDateLabel = dateFormatted,
            payeeName = session.payeeName,
            description = record.description,
            verificationSource = verificationSource,
            paymentMode = record.paymentMode.ifBlank { "RAZORPAY" },
            paymentStatus = record.paymentStatus.ifBlank { "SUCCESS" },
            mockTransactionId = record.mockTransactionId,
            razorpayPaymentLinkId = session.razorpayPaymentLinkId
        )
    }

    private suspend fun finalizeVerifiedCheckout(
        session: DynamicQrCheckoutSession,
        customerName: String,
        targetStatus: PaymentStatus,
        verifiedTxRef: String,
        verifiedViaRazorpayApi: Boolean,
        signatureVerified: Boolean,
        verificationSource: String,
        failureReason: String = "",
        idempotentRecovery: Boolean,
        verifiedViaBackendFirestoreUpdated: Boolean = false,
        allowDirectInAppCommit: Boolean = false,
        paymentModeOverride: String = "RAZORPAY",
        paymentStatusLabelOverride: String = "SUCCESS",
        mockTransactionIdOverride: String = "",
        onDone: (Boolean) -> Unit
    ) {
        if (_isBusy.value) return
        _isBusy.value = true
        val simulateSuccess = targetStatus == PaymentStatus.SUCCESS
        if (session.isInstallment) {
            val res = repository.confirmInstallmentPayment(
                session = session,
                customerName = customerName,
                simulateSuccess = simulateSuccess,
                transactionRefInput = verifiedTxRef,
                verifiedViaRazorpayApi = verifiedViaRazorpayApi,
                idempotentRecovery = idempotentRecovery,
                razorpayOrderId = session.razorpayOrderId,
                razorpayPaymentId = session.razorpayPaymentId.ifBlank { verifiedTxRef },
                razorpaySignature = session.razorpaySignature,
                signatureVerified = signatureVerified,
                verificationSource = verificationSource,
                paymentStatusOverride = targetStatus,
                failureReason = failureReason,
                verifiedViaBackendFirestoreUpdated = verifiedViaBackendFirestoreUpdated,
                allowDirectInAppCommit = allowDirectInAppCommit,
                paymentModeOverride = paymentModeOverride,
                paymentStatusLabelOverride = paymentStatusLabelOverride,
                mockTransactionIdOverride = mockTransactionIdOverride
            )
            _isBusy.value = false
            res.onSuccess { record ->
                if (simulateSuccess) {
                    _isBackendUnreachable.value = false
                    _backendHealthNote.value = null
                    val receipt = buildConfirmationReceipt(session, record, verificationSource)
                    setActiveCheckout(
                        session.copy(
                            razorpayPaymentId = record.razorpayPaymentId.ifBlank { record.transactionRef },
                            status = QrCheckoutStatus.SUCCESS,
                            apiDiagnostic = "",
                            statusMessage = "Installment #${session.installmentIndex} verified (${record.transactionRef})!",
                            receipt = receipt
                        )
                    )
                    _latestPaymentResult.value = record
                    onDone(true)
                } else {
                    setActiveCheckout(
                        session.copy(
                            status = QrCheckoutStatus.FAILED,
                            statusMessage = failureReason.ifBlank { "Installment payment failed or declined. Retry to continue." }
                        )
                    )
                    _feedbackMessage.value = "Installment payment failed."
                    onDone(false)
                }
            }.onFailure { err ->
                val msg = err.toFriendlyMessage("Could not verify installment payment.")
                setActiveCheckout(
                    session.copy(
                        status = when {
                            "expired" in msg.lowercase() -> QrCheckoutStatus.EXPIRED
                            simulateSuccess -> QrCheckoutStatus.PENDING
                            else -> QrCheckoutStatus.FAILED
                        },
                        statusMessage = msg
                    )
                )
                _feedbackMessage.value = msg
                onDone(false)
            }
        } else if (session.isMaterialOrder) {
            val res = repository.confirmMaterialOrderPayment(
                session = session,
                customerName = customerName,
                simulateSuccess = simulateSuccess,
                transactionRefInput = verifiedTxRef,
                verifiedViaRazorpayApi = verifiedViaRazorpayApi,
                idempotentRecovery = idempotentRecovery,
                razorpayOrderId = session.razorpayOrderId,
                razorpayPaymentId = session.razorpayPaymentId.ifBlank { verifiedTxRef },
                razorpaySignature = session.razorpaySignature,
                signatureVerified = signatureVerified,
                verificationSource = verificationSource,
                paymentStatusOverride = targetStatus,
                failureReason = failureReason,
                verifiedViaBackendFirestoreUpdated = verifiedViaBackendFirestoreUpdated,
                allowDirectInAppCommit = allowDirectInAppCommit,
                paymentModeOverride = paymentModeOverride,
                paymentStatusLabelOverride = paymentStatusLabelOverride,
                mockTransactionIdOverride = mockTransactionIdOverride
            )
            _isBusy.value = false
            res.onSuccess { (record, order) ->
                if (order != null) {
                    removeMaterialsForSupplier(session.supplierUid)
                    _isBackendUnreachable.value = false
                    _backendHealthNote.value = null
                    val receipt = buildConfirmationReceipt(session, record, verificationSource)
                    setActiveCheckout(
                        session.copy(
                            razorpayPaymentId = record.razorpayPaymentId.ifBlank { record.transactionRef },
                            status = QrCheckoutStatus.SUCCESS,
                            apiDiagnostic = "",
                            statusMessage = "Payment verified & order ${order.orderNumber} placed!",
                            receipt = receipt
                        )
                    )
                    _latestPaymentResult.value = record
                    _latestOrderResult.value = order
                    onDone(true)
                } else {
                    setActiveCheckout(
                        session.copy(
                            status = QrCheckoutStatus.FAILED,
                            statusMessage = failureReason.ifBlank { "Payment failed or declined. No order was placed." }
                        )
                    )
                    _feedbackMessage.value = "Payment failed. No order created."
                    onDone(false)
                }
            }.onFailure { err ->
                val msg = err.toFriendlyMessage("Could not verify payment.")
                setActiveCheckout(
                    session.copy(
                        status = when {
                            "expired" in msg.lowercase() -> QrCheckoutStatus.EXPIRED
                            simulateSuccess -> QrCheckoutStatus.PENDING
                            else -> QrCheckoutStatus.FAILED
                        },
                        statusMessage = msg
                    )
                )
                _feedbackMessage.value = msg
                onDone(false)
            }
        } else {
            val quotation = session.quotation ?: run {
                _isBusy.value = false
                return
            }
            val methodLabel = when {
                paymentModeOverride == "MOCK" -> "MOCK_DEMO"
                signatureVerified -> "RAZORPAY_TEST_CHECKOUT"
                allowDirectInAppCommit -> "RAZORPAY_TEST"
                else -> "RAZORPAY_API"
            }
            val res = repository.processQuotationPayment(
                quotation = quotation,
                paymentMethod = methodLabel,
                simulateSuccess = simulateSuccess,
                transactionRefInput = verifiedTxRef,
                orderIdOverride = session.orderId,
                idempotentRecovery = idempotentRecovery,
                razorpayOrderId = session.razorpayOrderId,
                razorpayPaymentId = session.razorpayPaymentId.ifBlank { verifiedTxRef },
                razorpaySignature = session.razorpaySignature,
                signatureVerified = signatureVerified,
                verificationSource = verificationSource,
                paymentStatusOverride = targetStatus,
                failureReason = failureReason,
                verifiedViaBackendFirestoreUpdated = verifiedViaBackendFirestoreUpdated,
                allowDirectInAppCommit = allowDirectInAppCommit,
                paymentModeOverride = paymentModeOverride,
                paymentStatusLabelOverride = paymentStatusLabelOverride,
                mockTransactionIdOverride = mockTransactionIdOverride
            )
            _isBusy.value = false
            res.onSuccess { record ->
                if (simulateSuccess) {
                    _isBackendUnreachable.value = false
                    _backendHealthNote.value = null
                    val receipt = buildConfirmationReceipt(session, record, verificationSource)
                    setActiveCheckout(
                        session.copy(
                            razorpayPaymentId = record.razorpayPaymentId.ifBlank { record.transactionRef },
                            status = QrCheckoutStatus.SUCCESS,
                            apiDiagnostic = "",
                            statusMessage = "Quotation payment verified (${record.transactionRef})!",
                            receipt = receipt
                        )
                    )
                    _latestPaymentResult.value = record
                    onDone(true)
                } else {
                    setActiveCheckout(
                        session.copy(
                            status = QrCheckoutStatus.FAILED,
                            statusMessage = failureReason.ifBlank { "Payment failed or declined. Please retry." }
                        )
                    )
                    _feedbackMessage.value = "Payment failed."
                    onDone(false)
                }
            }.onFailure { err ->
                val msg = err.toFriendlyMessage("Payment could not be processed.")
                setActiveCheckout(
                    session.copy(
                        status = when {
                            "expired" in msg.lowercase() -> QrCheckoutStatus.EXPIRED
                            simulateSuccess -> QrCheckoutStatus.PENDING
                            else -> QrCheckoutStatus.FAILED
                        },
                        statusMessage = msg
                    )
                )
                _feedbackMessage.value = msg
                onDone(false)
            }
        }
    }

    fun reviewDesign(project: ConstructionProject, design: DesignDocument, approved: Boolean, feedback: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.reviewDesignDocument(project, design, approved, feedback)
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = if (approved) "Design approved!" else "Revision request sent."
            }.onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to review design.") }
        }
    }

    // --- ADDRESSES, REVIEWS, COMPLAINTS, MESSAGING ---

    fun saveDeliveryAddress(address: DeliveryAddress, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.saveDeliveryAddress(address)
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = "Delivery address saved."
                onDone(true)
            }.onFailure {
                _feedbackMessage.value = it.toFriendlyMessage("Failed to save delivery address.")
                onDone(false)
            }
        }
    }

    fun deleteDeliveryAddress(addressId: String) {
        viewModelScope.launch {
            val res = repository.deleteDeliveryAddress(addressId)
            res.onSuccess { _feedbackMessage.value = "Delivery address removed." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Could not remove address.") }
        }
    }

    fun submitVerifiedReview(
        project: ConstructionProject,
        provider: ProviderListing,
        customerName: String,
        rating: Int,
        comment: String,
        onDone: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.submitVerifiedReview(project, provider, customerName, rating, comment)
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = "Verified review published!"
                onDone(true)
            }.onFailure {
                _feedbackMessage.value = it.toFriendlyMessage("Could not submit review.")
                onDone(false)
            }
        }
    }

    fun raiseComplaint(
        customerName: String,
        targetUid: String,
        targetName: String,
        targetRole: UserRole,
        orderId: String = "",
        projectId: String = "",
        subject: String,
        description: String,
        onDone: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.createComplaint(
                customerName, targetUid, targetName, targetRole, orderId, projectId, subject, description
            )
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = "Complaint submitted to $targetName."
                onDone(true)
            }.onFailure {
                _feedbackMessage.value = it.toFriendlyMessage("Could not submit complaint.")
                onDone(false)
            }
        }
    }

    fun sendMessageOrInquiry(
        customerName: String,
        professionalUid: String,
        professionalName: String,
        professionalRole: UserRole,
        text: String,
        isInquiry: Boolean = false,
        relatedProjectId: String = "",
        onSent: (String?) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.sendMessageOrInquiry(
                customerUid = uid,
                customerName = customerName,
                professionalUid = professionalUid,
                professionalName = professionalName,
                professionalRole = professionalRole,
                senderName = customerName,
                senderRole = UserRole.CUSTOMER,
                text = text,
                isInquiry = isInquiry,
                relatedProjectId = relatedProjectId
            )
            _isBusy.value = false
            res.onSuccess { convId ->
                if (isInquiry) _feedbackMessage.value = "Inquiry sent to $professionalName."
                onSent(convId)
            }.onFailure {
                _feedbackMessage.value = it.toFriendlyMessage("Could not send message.")
                onSent(null)
            }
        }
    }

    fun markConversationRead(conversationId: String) {
        viewModelScope.launch { repository.markConversationRead(conversationId, readerIsCustomer = true) }
    }

    fun markNotificationRead(notificationId: String) {
        viewModelScope.launch { repository.markNotificationRead(notificationId) }
    }

    fun markAllNotificationsRead(list: List<AppNotification>) {
        viewModelScope.launch { repository.markAllNotificationsRead(list) }
    }

    fun createSupportTicket(userName: String, subject: String, category: TicketCategory, message: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.createSupportTicket(userName, UserRole.CUSTOMER, subject, category, message)
            _isBusy.value = false
            res.onSuccess { _feedbackMessage.value = "Support ticket submitted." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Could not submit ticket.") }
        }
    }

    companion object {
        private const val TAG = "CustomerDashboardVM"
        internal const val KEY_ACTIVE_CHECKOUT = "active_checkout_json"
        internal const val KEY_SELECTED_TAB = "customer_selected_tab"
        internal const val KEY_SELECTED_PROJECT_ID = "customer_selected_project_id"
        internal const val KEY_EXPLORE_SEGMENT = "customer_explore_segment"

        fun factory(uid: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val savedState = createSavedStateHandle()
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                CustomerDashboardViewModel(SmartBuildRepository(db), uid, app.applicationContext, savedState)
            }
        }
    }
}
