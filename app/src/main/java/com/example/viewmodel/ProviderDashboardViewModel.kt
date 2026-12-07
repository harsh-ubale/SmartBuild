package com.example.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.core.MaterialImageManager
import com.example.core.UiState
import com.example.core.toFriendlyMessage
import com.example.data.model.*
import com.example.data.repository.SmartBuildRepository
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ProviderDashboardViewModel(
    private val repository: SmartBuildRepository,
    private val uid: String,
    private val role: UserRole
) : ViewModel() {

    val providerListingState: StateFlow<UiState<ProviderListing?>> =
        repository.observeMyProviderListing(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load business listing")

    val projectsState: StateFlow<UiState<List<ConstructionProject>>> =
        repository.observeMyProjects(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load assigned projects")

    val requestsState: StateFlow<UiState<List<ServiceRequest>>> =
        repository.observeMyServiceRequests(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load requests")

    val quotationsState: StateFlow<UiState<List<Quotation>>> =
        repository.observeMyQuotations(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load quotations")

    val materialsState: StateFlow<UiState<List<MaterialItem>>> =
        repository.observeMyMaterials(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load catalog")

    val paymentsState: StateFlow<UiState<List<PaymentRecord>>> =
        repository.observeMyPayments(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load payments")

    val materialOrdersState: StateFlow<UiState<List<MaterialOrder>>> =
        repository.observeMyMaterialOrders(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load material orders")

    val notificationsState: StateFlow<UiState<List<AppNotification>>> =
        repository.observeMyNotifications(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load notifications")

    val ticketsState: StateFlow<UiState<List<SupportTicket>>> =
        repository.observeMySupportTickets(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load tickets")

    val installmentPlansState: StateFlow<UiState<List<InstallmentPlan>>> =
        repository.observeMyInstallmentPlans(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load installment plans")

    val portfolioProjectsState: StateFlow<UiState<List<PortfolioProject>>> =
        repository.observePortfolioProjectsForProvider(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load portfolio projects")

    val reviewsState: StateFlow<UiState<List<ProviderReview>>> =
        repository.observeReviewsForProvider(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load customer reviews")

    val complaintsState: StateFlow<UiState<List<ComplaintRecord>>> =
        repository.observeMyComplaints(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load complaints")

    val conversationsState: StateFlow<UiState<List<ConversationThread>>> =
        repository.observeMyConversations(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load messages")

    val settlementsState: StateFlow<UiState<List<SettlementRecord>>> =
        repository.observeSupplierSettlements(uid).asUiStateFlow(viewModelScope, TAG, "Failed to load settlements")

    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    private val _materialSaveError = MutableStateFlow<String?>(null)
    val materialSaveError: StateFlow<String?> = _materialSaveError.asStateFlow()

    private val _isUploadingMaterialImage = MutableStateFlow(false)
    val isUploadingMaterialImage: StateFlow<Boolean> = _isUploadingMaterialImage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    fun clearFeedback() { _feedbackMessage.value = null }
    fun clearMaterialSaveError() { _materialSaveError.value = null }

    fun observeDesigns(projectId: String): Flow<UiState<List<DesignDocument>>> =
        repository.observeProjectDesigns(projectId, uid)
            .map<List<DesignDocument>, UiState<List<DesignDocument>>> { UiState.Success(it) }
            .catch { err ->
                val fe = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                if (fe == null && err is CancellationException) throw err
                Log.w(TAG, "Error observing designs", fe ?: err)
                emit(UiState.Error((fe ?: err).toFriendlyMessage("Failed to load designs")))
            }

    fun observeTimeline(projectId: String): Flow<UiState<List<TimelineEvent>>> =
        repository.observeProjectTimeline(projectId, uid)
            .map<List<TimelineEvent>, UiState<List<TimelineEvent>>> { UiState.Success(it) }
            .catch { err ->
                val fe = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                if (fe == null && err is CancellationException) throw err
                emit(UiState.Error((fe ?: err).toFriendlyMessage("Failed to load timeline")))
            }

    fun observeConversationMessages(conversationId: String): Flow<UiState<List<ChatMessageRecord>>> =
        repository.observeConversationMessages(conversationId, uid, isAdmin = false)
            .map<List<ChatMessageRecord>, UiState<List<ChatMessageRecord>>> { UiState.Success(it) }
            .catch { err ->
                val fe = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                if (fe == null && err is CancellationException) throw err
                emit(UiState.Error((fe ?: err).toFriendlyMessage("Failed to load messages")))
            }

    fun sendQuotation(
        request: ServiceRequest,
        price: Double,
        description: String,
        validityDate: String,
        paymentTerms: String,
        installmentsEnabled: Boolean = false,
        installmentSchedule: List<InstallmentScheduleTemplate> = emptyList()
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.sendQuotation(
                request = request,
                quotedPrice = price,
                description = description,
                validityDate = validityDate,
                paymentTerms = paymentTerms,
                installmentsEnabled = installmentsEnabled,
                installmentSchedule = installmentSchedule
            )
            _isBusy.value = false
            res.onSuccess { _feedbackMessage.value = "Quotation sent to ${request.customerName}." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to send quotation.") }
        }
    }

    fun declineRequest(request: ServiceRequest) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.declineServiceRequest(request)
            _isBusy.value = false
            res.onSuccess { _feedbackMessage.value = "Request declined." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to decline request.") }
        }
    }

    fun submitDesign(project: ConstructionProject, designerName: String, title: String, version: String, notes: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.submitDesignDocument(project, designerName, title, version, notes)
            _isBusy.value = false
            res.onSuccess { _feedbackMessage.value = "Design $version published to customer." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to publish design.") }
        }
    }

    fun updateProjectMilestone(
        project: ConstructionProject,
        actorName: String,
        newStatus: ProjectStatus,
        progress: Long,
        milestoneTitle: String,
        milestoneDesc: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.updateProjectProgressAndMilestone(
                project, actorName, role, newStatus, progress, milestoneTitle, milestoneDesc
            )
            _isBusy.value = false
            res.onSuccess { _feedbackMessage.value = "Project milestone updated." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to update milestone.") }
        }
    }

    fun saveMaterial(
        appContext: Context,
        existing: MaterialItem?,
        supplierName: String,
        supplierLocation: String,
        category: MaterialCategory,
        productName: String,
        price: Double,
        unit: String,
        stockQuantity: Long,
        available: Boolean,
        specifications: String,
        minStockLevel: Long = 10L,
        minOrderQuantity: Long = 1L,
        maxOrderQuantity: Long = 0L,
        bulkMinQuantity: Long = 0L,
        bulkDiscountPercent: Double = 0.0,
        selectedImageUri: Uri? = null,
        removeExistingImage: Boolean = false,
        onDone: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _materialSaveError.value = null
            val isNew = existing == null || existing.id.isBlank()
            val targetMaterialId = if (isNew) repository.reserveMaterialDocumentId() else existing!!.id
            val previousStoragePath = existing?.imageStoragePath.orEmpty()

            var finalImageUrl = if (removeExistingImage) "" else existing?.imageUrl.orEmpty()
            var finalStoragePath = if (removeExistingImage) "" else previousStoragePath
            var newlyUploadedStoragePath = ""

            if (selectedImageUri != null) {
                _isUploadingMaterialImage.value = true
                val uploadRes = MaterialImageManager.uploadMaterialImage(
                    context = appContext,
                    imageUri = selectedImageUri,
                    supplierUid = uid,
                    materialId = targetMaterialId
                )
                _isUploadingMaterialImage.value = false
                val uploaded = uploadRes.getOrElse { err ->
                    _isBusy.value = false
                    _materialSaveError.value = err.message ?: "Failed to upload product image."
                    onDone(false)
                    return@launch
                }
                finalImageUrl = uploaded.downloadUrl
                finalStoragePath = uploaded.storagePath
                newlyUploadedStoragePath = uploaded.storagePath
            }

            val res = repository.saveMaterialItem(
                materialId = targetMaterialId,
                supplierName = supplierName,
                supplierLocation = supplierLocation,
                category = category,
                productName = productName,
                price = price,
                unit = unit,
                stockQuantity = stockQuantity,
                available = available,
                specifications = specifications,
                minStockLevel = minStockLevel,
                minOrderQuantity = minOrderQuantity,
                maxOrderQuantity = maxOrderQuantity,
                bulkMinQuantity = bulkMinQuantity,
                bulkDiscountPercent = bulkDiscountPercent,
                imageUrl = finalImageUrl,
                imageStoragePath = finalStoragePath,
                previousImageStoragePath = previousStoragePath,
                isCreate = isNew
            )
            _isBusy.value = false
            res.onSuccess {
                _materialSaveError.value = null
                _feedbackMessage.value = "Material \"$productName\" saved."
                onDone(true)
            }.onFailure { err ->
                if (newlyUploadedStoragePath.isNotBlank() && newlyUploadedStoragePath != previousStoragePath) {
                    MaterialImageManager.deleteStorageObjectByPath(newlyUploadedStoragePath)
                }
                val msg = err.toFriendlyMessage("Failed to save material.")
                _materialSaveError.value = msg
                _feedbackMessage.value = msg
                onDone(false)
            }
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

    fun deleteMaterial(materialId: String, imageStoragePath: String = "") {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.deleteMaterialItem(materialId, imageStoragePath)
            _isBusy.value = false
            res.onSuccess { _feedbackMessage.value = "Material removed." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to delete material.") }
        }
    }

    fun saveProviderListing(
        name: String,
        location: String,
        specialization: String,
        services: List<String>,
        experienceYears: Long,
        startingPrice: Double,
        bio: String,
        completedProjects: Long = 0L,
        ongoingProjects: Long = 0L,
        companyLogo: String = "",
        businessAddress: String = "",
        contactPhone: String = "",
        contactEmail: String = "",
        showContactPublicly: Boolean = true,
        portfolioImages: List<String> = emptyList(),
        deliveryCharge: Double = 0.0,
        freeDeliveryAbove: Double = 0.0,
        dispatchAddress: String = ""
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.saveMyProviderListing(
                providerType = role,
                name = name,
                location = location,
                specialization = specialization,
                services = services,
                experienceYears = experienceYears,
                startingPrice = startingPrice,
                bio = bio,
                completedProjects = completedProjects,
                ongoingProjects = ongoingProjects,
                companyLogo = companyLogo,
                businessAddress = businessAddress,
                contactPhone = contactPhone,
                contactEmail = contactEmail,
                showContactPublicly = showContactPublicly,
                portfolioImages = portfolioImages,
                deliveryCharge = deliveryCharge,
                freeDeliveryAbove = freeDeliveryAbove,
                dispatchAddress = dispatchAddress
            )
            _isBusy.value = false
            res.onSuccess { _feedbackMessage.value = "Business profile updated." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to update listing.") }
        }
    }

    fun savePortfolioProject(project: PortfolioProject, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.savePortfolioProject(project.copy(providerUid = uid, providerType = role.name))
            _isBusy.value = false
            res.onSuccess {
                _feedbackMessage.value = "Portfolio project saved."
                onDone(true)
            }.onFailure {
                _feedbackMessage.value = it.toFriendlyMessage("Failed to save portfolio project.")
                onDone(false)
            }
        }
    }

    fun deletePortfolioProject(projectId: String) {
        viewModelScope.launch {
            val res = repository.deletePortfolioProject(projectId)
            res.onSuccess { _feedbackMessage.value = "Portfolio project deleted." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to delete project.") }
        }
    }

    fun respondToComplaint(complaint: ComplaintRecord, newStatus: ComplaintStatus, response: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.respondToComplaint(complaint, newStatus, response)
            _isBusy.value = false
            res.onSuccess { _feedbackMessage.value = "Complaint updated to ${newStatus.label}." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to update complaint.") }
        }
    }

    fun sendChatReply(
        thread: ConversationThread,
        senderName: String,
        text: String,
        onDone: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.sendMessageOrInquiry(
                customerUid = thread.customerUid,
                customerName = thread.customerName,
                professionalUid = thread.professionalUid,
                professionalName = thread.professionalName,
                professionalRole = role,
                senderName = senderName,
                senderRole = role,
                text = text,
                isInquiry = false,
                relatedProjectId = thread.relatedProjectId,
                relatedInquiryId = thread.relatedInquiryId
            )
            _isBusy.value = false
            res.onSuccess { onDone(true) }
                .onFailure {
                    _feedbackMessage.value = it.toFriendlyMessage("Could not send reply.")
                    onDone(false)
                }
        }
    }

    fun markConversationRead(conversationId: String) {
        viewModelScope.launch { repository.markConversationRead(conversationId, readerIsCustomer = false) }
    }

    fun markNotificationRead(id: String) {
        viewModelScope.launch { repository.markNotificationRead(id) }
    }

    fun markAllNotificationsRead(list: List<AppNotification>) {
        viewModelScope.launch { repository.markAllNotificationsRead(list) }
    }

    fun createSupportTicket(userName: String, subject: String, category: TicketCategory, message: String) {
        viewModelScope.launch {
            val res = repository.createSupportTicket(userName, role, subject, category, message)
            res.onSuccess { _feedbackMessage.value = "Support ticket submitted." }
                .onFailure { _feedbackMessage.value = it.toFriendlyMessage("Failed to submit ticket.") }
        }
    }

    companion object {
        private const val TAG = "ProviderDashboardVM"
        fun factory(uid: String, role: UserRole): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                ProviderDashboardViewModel(SmartBuildRepository(db), uid, role)
            }
        }
    }
}
