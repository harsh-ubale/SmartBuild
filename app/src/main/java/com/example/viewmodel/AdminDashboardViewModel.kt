package com.example.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.core.UiState
import com.example.core.toFriendlyMessage
import com.example.data.ai.AiChatMessage
import com.example.data.ai.SmartBuildAiException
import com.example.data.ai.SmartBuildAiService
import com.example.data.ai.SmartBuildDatabaseContextBuilder
import com.example.data.model.*
import com.example.data.repository.SmartBuildRepository
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class AdminDashboardViewModel(
    private val repository: SmartBuildRepository,
    private val appContext: Context? = null
) : ViewModel() {

    val usersState: StateFlow<UiState<List<UserAccount>>> =
        repository.observeAllUsers().asUiStateFlow(viewModelScope, TAG, "Failed to load user directory")

    val providersState: StateFlow<UiState<List<ProviderListing>>> =
        repository.observeAllProviders().asUiStateFlow(viewModelScope, TAG, "Failed to load providers")

    val projectsState: StateFlow<UiState<List<ConstructionProject>>> =
        repository.observeAllProjects().asUiStateFlow(viewModelScope, TAG, "Failed to load projects")

    val paymentsState: StateFlow<UiState<List<PaymentRecord>>> =
        repository.observeAllPayments().asUiStateFlow(viewModelScope, TAG, "Failed to load payments")

    val materialOrdersState: StateFlow<UiState<List<MaterialOrder>>> =
        repository.observeAllMaterialOrders().asUiStateFlow(viewModelScope, TAG, "Failed to load material orders")

    val ticketsState: StateFlow<UiState<List<SupportTicket>>> =
        repository.observeAllSupportTickets().asUiStateFlow(viewModelScope, TAG, "Failed to load support tickets")

    val allBusinessDocumentsState: StateFlow<UiState<List<BusinessDocument>>> =
        repository.observeAllBusinessDocuments().asUiStateFlow(viewModelScope, TAG, "Failed to load uploaded documents")

    val settlementsState: StateFlow<UiState<List<SettlementRecord>>> =
        repository.observeAllSettlements().asUiStateFlow(viewModelScope, TAG, "Failed to load supplier settlements")

    val complaintsState: StateFlow<UiState<List<ComplaintRecord>>> =
        repository.observeAllComplaints().asUiStateFlow(viewModelScope, TAG, "Failed to load complaints")

    val conversationsState: StateFlow<UiState<List<ConversationThread>>> =
        repository.observeAllConversations().asUiStateFlow(viewModelScope, TAG, "Failed to load conversations")

    val reviewsState: StateFlow<UiState<List<ProviderReview>>> =
        repository.observeAllReviews().asUiStateFlow(viewModelScope, TAG, "Failed to load customer reviews")

    val portfolioProjectsState: StateFlow<UiState<List<PortfolioProject>>> =
        repository.observeAllPortfolioProjects().asUiStateFlow(viewModelScope, TAG, "Failed to load portfolio projects")

    private val _inspectedUserUid = MutableStateFlow<String?>(null)
    val inspectedUserDocumentsState: StateFlow<UiState<List<BusinessDocument>>> = _inspectedUserUid
        .flatMapLatest { targetUid ->
            if (targetUid.isNullOrBlank()) {
                flowOf<UiState<List<BusinessDocument>>>(UiState.Success(emptyList()))
            } else {
                repository.observeUserBusinessDocuments(targetUid)
                    .map<List<BusinessDocument>, UiState<List<BusinessDocument>>> { UiState.Success(it) }
                    .catch { err -> emit(UiState.Error(err.toFriendlyMessage("Failed to load uploaded documents."))) }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Success(emptyList())
        )

    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val aiService = SmartBuildAiService(appContext)
    private val _aiMessages = MutableStateFlow<List<AiChatMessage>>(emptyList())
    val aiMessages: StateFlow<List<AiChatMessage>> = _aiMessages.asStateFlow()

    private val _isAiGenerating = MutableStateFlow(false)
    val isAiGenerating: StateFlow<Boolean> = _isAiGenerating.asStateFlow()

    fun clearFeedback() { _feedbackMessage.value = null }
    fun clearAiChat() { _aiMessages.value = emptyList() }
    fun setInspectedUserUid(uid: String?) { _inspectedUserUid.value = uid }

    fun observeConversationMessages(conversationId: String, adminUid: String): Flow<UiState<List<ChatMessageRecord>>> =
        repository.observeConversationMessages(conversationId, adminUid, isAdmin = true)
            .map<List<ChatMessageRecord>, UiState<List<ChatMessageRecord>>> { UiState.Success(it) }
            .catch { err ->
                val fe = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                if (fe == null && err is CancellationException) throw err
                emit(UiState.Error((fe ?: err).toFriendlyMessage("Failed to load messages.")))
            }

    fun askAi(question: String) {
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
            val contextSnapshot = SmartBuildDatabaseContextBuilder.buildAdminContext(
                users = (usersState.value as? UiState.Success)?.data ?: emptyList(),
                providers = (providersState.value as? UiState.Success)?.data ?: emptyList(),
                projects = (projectsState.value as? UiState.Success)?.data ?: emptyList(),
                payments = (paymentsState.value as? UiState.Success)?.data ?: emptyList(),
                tickets = (ticketsState.value as? UiState.Success)?.data ?: emptyList(),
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
                Log.e(TAG, "Admin AI analysis failed", e)
                val (category, errText) = if (e is SmartBuildAiException) {
                    e.category to e.message
                } else {
                    com.example.core.formatFriendlyAiError(e, appContext)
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

    fun updateUserAccess(
        targetUser: UserAccount,
        newStatus: AccessStatus,
        newRole: UserRole,
        adminNote: String,
        rejectionReason: String = ""
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.adminUpdateUserAccess(targetUser, newStatus, newRole, adminNote, rejectionReason)
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = "${targetUser.fullName}: ${newStatus.label}"
            }.onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to update user access.") }
        }
    }

    fun reviewBusinessDocument(
        docId: String,
        verificationStatus: String,
        adminRemarks: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.adminReviewBusinessDocument(docId, verificationStatus, adminRemarks)
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = "Document marked as $verificationStatus."
            }.onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to update document status.") }
        }
    }

    fun toggleProviderVerification(provider: ProviderListing, verified: Boolean) {
        viewModelScope.launch {
            val res = repository.adminToggleProviderVerification(provider, verified)
            res.onSuccess {
                _feedbackMessage.value = "${provider.name} ${if (verified) "verified" else "unverified"}."
            }.onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to update verification.") }
        }
    }

    fun updateSupplierDeliveryCharge(
        provider: ProviderListing,
        deliveryCharge: Double,
        freeDeliveryAbove: Double,
        dispatchAddress: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.adminUpdateSupplierDeliveryCharge(
                provider = provider,
                deliveryCharge = deliveryCharge,
                freeDeliveryAbove = freeDeliveryAbove,
                dispatchAddress = dispatchAddress
            )
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = "Updated delivery settings for ${provider.name}."
            }.onFailure {
                _feedbackMessage.value = it.toFriendlyMessage("Failed to update delivery charges.")
            }
        }
    }

    fun resolveTicket(ticket: SupportTicket, status: TicketStatus, reply: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.adminResolveSupportTicket(ticket, status, reply)
            _isBusy.value = false
            res.onSuccess { _feedbackMessage.value = "Support ticket updated." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to update ticket.") }
        }
    }

    fun updateOrderStatus(
        order: MaterialOrder,
        actorName: String,
        newStatus: OrderStatus,
        estimatedDeliveryDate: String,
        deliveryPartner: String,
        trackingId: String,
        remarks: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.updateMaterialOrderStatus(
                order = order,
                actorName = actorName,
                newStatus = newStatus,
                estimatedDeliveryDate = estimatedDeliveryDate,
                deliveryPartner = deliveryPartner,
                trackingId = trackingId,
                remarks = remarks
            )
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = "${order.orderNumber} updated to ${newStatus.label}."
            }.onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to update order status.") }
        }
    }

    fun updateSettlementStatus(
        settlement: SettlementRecord,
        newStatus: SettlementStatus,
        settlementReferenceId: String,
        settlementDate: String,
        onDone: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.adminUpdateSettlementStatus(
                settlement = settlement,
                newStatus = newStatus,
                settlementReferenceId = settlementReferenceId,
                settlementDate = settlementDate
            )
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = "Settlement updated to ${newStatus.label}."
                onDone(true)
            }.onFailure {
                _feedbackMessage.value = it.toFriendlyMessage("Could not update settlement.")
                onDone(false)
            }
        }
    }

    fun respondToComplaint(
        complaint: ComplaintRecord,
        newStatus: ComplaintStatus,
        providerResponse: String,
        adminNote: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.respondToComplaint(complaint, newStatus, providerResponse, adminNote)
            _isBusy.value = false
            res.onSuccess { _feedbackMessage.value = "Complaint updated to ${newStatus.label}." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to update complaint.") }
        }
    }

    fun moderateReview(reviewId: String, hidden: Boolean, reason: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.adminModerateReview(reviewId, hidden, reason)
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = if (hidden) "Review hidden from public profile." else "Review restored."
            }.onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to update review.") }
        }
    }

    fun seedMarketplaceDirectory() {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.adminSeedMarketplaceDirectory()
            _isBusy.value = false
            res.onSuccess { _feedbackMessage.value = "Verified Designers, Contractors & Materials added!" }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to seed marketplace.") }
        }
    }

    companion object {
        private const val TAG = "AdminDashboardVM"
        fun factory(): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                AdminDashboardViewModel(SmartBuildRepository(db), app.applicationContext)
            }
        }
    }
}
