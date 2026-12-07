package com.example.data.repository

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.R
import com.example.core.AddressValidator
import com.example.core.BulkMaterialCalculator
import com.example.core.InstallmentCalculator
import com.example.core.MaterialImageManager
import com.example.core.MaterialOrderCalculator
import com.example.core.MessagingKeyHelper
import com.example.core.OperationType
import com.example.core.SettlementCalculator
import com.example.core.handleFirestoreError
import com.example.data.model.*
import com.example.data.remote.BackendHealthStatus
import com.example.data.remote.BackendPaymentStatusResult
import com.example.data.remote.MockPaymentResult
import com.example.data.remote.PaymentBackendResponseException
import com.example.data.remote.PaymentBackendUnreachableException
import com.example.data.remote.RazorpayApiService
import com.example.data.remote.RazorpayBackendConfig
import com.example.data.remote.RazorpayVerificationResult
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

data class MockDemoPaymentOutcome(
    val mockResult: MockPaymentResult,
    val backendStatus: BackendPaymentStatusResult?,
    val paymentRecord: PaymentRecord,
    val materialOrder: MaterialOrder?
)

class SmartBuildRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
    razorpayApi: RazorpayApiService? = null,
    private val enableDemoMockPayments: Boolean = BuildConfig.DEBUG
) {
    private val razorpayApi: RazorpayApiService = razorpayApi ?: RazorpayApiService(
        idTokenProvider = {
            runCatching { auth.currentUser?.getIdToken(false)?.await()?.token }.getOrNull()
        },
        backendUrlProvider = { RazorpayBackendConfig.resolveBackendUrl() }
    )

    private val inFlightPaymentOrderIds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    fun activeBackendUrl(): String = razorpayApi.cleanBackendUrl

    suspend fun checkPaymentBackendHealth(allowMockOnly: Boolean = false): Result<BackendHealthStatus> =
        razorpayApi.checkBackendHealth(allowMockOnly = allowMockOnly)

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    private suspend fun enrichPaymentPermissionError(
        exception: Exception,
        operationType: OperationType,
        path: String
    ): Exception {
        handleFirestoreError(exception, operationType, path)
        val fsEx = generateSequence<Throwable>(exception) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (fsEx?.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) {
            return exception
        }
        val uid = auth.currentUser?.uid
        val accountNote = if (!uid.isNullOrBlank()) {
            val userSnap = runCatching { db.collection("users").document(uid).get().await() }.getOrNull()
            val role = userSnap?.getString("role") ?: "unknown"
            val accessStatus = userSnap?.getString("accessStatus") ?: "unknown"
            "role=$role, accessStatus=$accessStatus"
        } else {
            "signedOut"
        }
        return IllegalStateException(
            "Firestore permission denied on ${operationType.value} $path ($accountNote): ${fsEx.message ?: exception.message}",
            exception
        )
    }

    private fun <T> Query.observeList(
        clazz: Class<T>,
        path: String,
        expectedUid: String? = auth.currentUser?.uid,
        sortSelector: (T) -> Timestamp?
    ): Flow<List<T>> = snapshots()
        .map { snapshot ->
            snapshot.toObjects(clazz, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                .sortedByDescending { sortSelector(it) ?: Timestamp(0, 0) }
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val exceptionToLog = firestoreError ?: (error as? Exception)
            if (exceptionToLog != null && (expectedUid == null || auth.currentUser?.uid == expectedUid)) {
                handleFirestoreError(exceptionToLog, OperationType.LIST, path)
            }
            throw error
        }

    // --- REALTIME OBSERVERS ---

    fun observeVerifiedProviders(): Flow<List<ProviderListing>> =
        db.collection("providers")
            .whereEqualTo("verified", true)
            .observeList(ProviderListing::class.java, "providers") { it.createdAt }

    fun observeMyProviderListing(uid: String): Flow<ProviderListing?> {
        val docRef = db.collection("providers").document(uid)
        return docRef.snapshots()
            .map { snapshot ->
                if (snapshot.exists()) {
                    snapshot.toObject(ProviderListing::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                } else null
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                if (auth.currentUser?.uid == uid) {
                    handleFirestoreError(firestoreError ?: error, OperationType.GET, docRef.path)
                }
                throw error
            }
    }

    fun observeAvailableMaterials(): Flow<List<MaterialItem>> =
        db.collection("materials")
            .whereEqualTo("available", true)
            .observeList(MaterialItem::class.java, "materials") { it.createdAt }

    fun observeMyMaterials(supplierUid: String): Flow<List<MaterialItem>> =
        db.collection("materials")
            .whereEqualTo("supplierUid", supplierUid)
            .observeList(MaterialItem::class.java, "materials", supplierUid) { it.createdAt }

    fun observeMyProjects(uid: String): Flow<List<ConstructionProject>> =
        db.collection("projects")
            .whereArrayContains("participantUids", uid)
            .observeList(ConstructionProject::class.java, "projects", uid) { it.updatedAt ?: it.createdAt }

    fun observeProject(projectId: String): Flow<ConstructionProject?> {
        val docRef = db.collection("projects").document(projectId)
        return docRef.snapshots()
            .map { snap ->
                if (snap.exists()) snap.toObject(ConstructionProject::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) else null
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                handleFirestoreError(firestoreError ?: error, OperationType.GET, docRef.path)
                throw error
            }
    }

    fun observeProjectTimeline(projectId: String, uid: String): Flow<List<TimelineEvent>> =
        db.collection("projects").document(projectId).collection("timeline")
            .whereArrayContains("participantUids", uid)
            .observeList(TimelineEvent::class.java, "projects/$projectId/timeline", uid) { it.createdAt }

    fun observeProjectDesigns(projectId: String, uid: String): Flow<List<DesignDocument>> =
        db.collection("projects").document(projectId).collection("designs")
            .whereArrayContains("participantUids", uid)
            .observeList(DesignDocument::class.java, "projects/$projectId/designs", uid) { it.createdAt }

    fun observeMyServiceRequests(uid: String): Flow<List<ServiceRequest>> =
        db.collection("service_requests")
            .whereArrayContains("participantUids", uid)
            .observeList(ServiceRequest::class.java, "service_requests", uid) { it.createdAt }

    fun observeMyQuotations(uid: String): Flow<List<Quotation>> =
        db.collection("quotations")
            .whereArrayContains("participantUids", uid)
            .observeList(Quotation::class.java, "quotations", uid) { it.createdAt }

    fun observeMyPayments(uid: String): Flow<List<PaymentRecord>> =
        db.collection("payments")
            .whereArrayContains("participantUids", uid)
            .observeList(PaymentRecord::class.java, "payments", uid) { it.createdAt }

    fun observeMyMaterialOrders(uid: String): Flow<List<MaterialOrder>> =
        db.collection("material_orders")
            .whereArrayContains("participantUids", uid)
            .observeList(MaterialOrder::class.java, "material_orders", uid) { it.updatedAt ?: it.createdAt }

    fun observeMyNotifications(uid: String): Flow<List<AppNotification>> =
        db.collection("notifications")
            .whereEqualTo("recipientUid", uid)
            .observeList(AppNotification::class.java, "notifications", uid) { it.createdAt }

    fun observeMySupportTickets(uid: String): Flow<List<SupportTicket>> =
        db.collection("support_tickets")
            .whereEqualTo("userUid", uid)
            .observeList(SupportTicket::class.java, "support_tickets", uid) { it.createdAt }

    fun observeMyInstallmentPlans(uid: String): Flow<List<InstallmentPlan>> =
        db.collection("installment_plans")
            .whereArrayContains("participantUids", uid)
            .observeList(InstallmentPlan::class.java, "installment_plans", uid) { it.updatedAt ?: it.createdAt }

    fun observeMyPendingCheckouts(uid: String): Flow<List<PendingCheckoutSession>> =
        db.collection("pending_checkouts")
            .whereArrayContains("participantUids", uid)
            .observeList(PendingCheckoutSession::class.java, "pending_checkouts", uid) { it.updatedAt ?: it.createdAt }

    fun observeMyDeliveryAddresses(uid: String): Flow<List<DeliveryAddress>> =
        db.collection("delivery_addresses")
            .whereEqualTo("userUid", uid)
            .observeList(DeliveryAddress::class.java, "delivery_addresses", uid) { it.updatedAt ?: it.createdAt }

    fun observePortfolioProjectsForProvider(providerUid: String): Flow<List<PortfolioProject>> =
        db.collection("portfolio_projects")
            .whereEqualTo("providerUid", providerUid)
            .observeList(PortfolioProject::class.java, "portfolio_projects") { it.updatedAt ?: it.createdAt }

    fun observeAllPortfolioProjects(): Flow<List<PortfolioProject>> =
        db.collection("portfolio_projects")
            .observeList(PortfolioProject::class.java, "portfolio_projects") { it.updatedAt ?: it.createdAt }

    fun observeReviewsForProvider(providerUid: String): Flow<List<ProviderReview>> =
        db.collection("reviews")
            .whereEqualTo("providerUid", providerUid)
            .observeList(ProviderReview::class.java, "reviews") { it.createdAt }

    fun observeAllReviews(): Flow<List<ProviderReview>> =
        db.collection("reviews")
            .observeList(ProviderReview::class.java, "reviews") { it.createdAt }

    fun observeMyComplaints(uid: String): Flow<List<ComplaintRecord>> =
        db.collection("complaints")
            .whereArrayContains("participantUids", uid)
            .observeList(ComplaintRecord::class.java, "complaints", uid) { it.updatedAt ?: it.createdAt }

    fun observeAllComplaints(): Flow<List<ComplaintRecord>> =
        db.collection("complaints")
            .observeList(ComplaintRecord::class.java, "complaints") { it.updatedAt ?: it.createdAt }

    fun observeMyConversations(uid: String): Flow<List<ConversationThread>> =
        db.collection("conversations")
            .whereArrayContains("participantUids", uid)
            .observeList(ConversationThread::class.java, "conversations", uid) { it.updatedAt ?: it.createdAt }

    fun observeAllConversations(): Flow<List<ConversationThread>> =
        db.collection("conversations")
            .observeList(ConversationThread::class.java, "conversations") { it.updatedAt ?: it.createdAt }

    fun observeConversationMessages(
        conversationId: String,
        uid: String,
        isAdmin: Boolean = false
    ): Flow<List<ChatMessageRecord>> {
        val base = db.collection("conversations").document(conversationId).collection("messages")
        val query = if (isAdmin) base else base.whereArrayContains("participantUids", uid)
        return query.snapshots()
            .map { snapshot ->
                snapshot.toObjects(ChatMessageRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedBy { it.createdAt?.toDate()?.time ?: 0L }
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                handleFirestoreError(firestoreError ?: error, OperationType.LIST, "conversations/$conversationId/messages")
                throw error
            }
    }

    fun observeSupplierSettlements(supplierUid: String): Flow<List<SettlementRecord>> =
        db.collection("settlements")
            .whereEqualTo("supplierUid", supplierUid)
            .observeList(SettlementRecord::class.java, "settlements", supplierUid) { it.updatedAt ?: it.createdAt }

    fun observeAllSettlements(): Flow<List<SettlementRecord>> =
        db.collection("settlements")
            .observeList(SettlementRecord::class.java, "settlements") { it.updatedAt ?: it.createdAt }

    // --- ADMIN REALTIME STREAMS (AdminDashboard only) ---

    fun observeAllUsers(): Flow<List<UserAccount>> =
        db.collection("users").observeList(UserAccount::class.java, "users") { it.createdAt }

    fun observeAllProviders(): Flow<List<ProviderListing>> =
        db.collection("providers").observeList(ProviderListing::class.java, "providers") { it.createdAt }

    fun observeAllProjects(): Flow<List<ConstructionProject>> =
        db.collection("projects").observeList(ConstructionProject::class.java, "projects") { it.updatedAt ?: it.createdAt }

    fun observeAllPayments(): Flow<List<PaymentRecord>> =
        db.collection("payments").observeList(PaymentRecord::class.java, "payments") { it.createdAt }

    fun observeAllMaterialOrders(): Flow<List<MaterialOrder>> =
        db.collection("material_orders").observeList(MaterialOrder::class.java, "material_orders") { it.updatedAt ?: it.createdAt }

    fun observeAllSupportTickets(): Flow<List<SupportTicket>> =
        db.collection("support_tickets").observeList(SupportTicket::class.java, "support_tickets") { it.createdAt }

    fun observeAllBusinessDocuments(): Flow<List<BusinessDocument>> =
        db.collection("business_documents")
            .observeList(BusinessDocument::class.java, "business_documents") { it.updatedAt ?: it.createdAt }

    fun observeUserBusinessDocuments(ownerUid: String): Flow<List<BusinessDocument>> =
        db.collection("business_documents")
            .whereEqualTo("ownerUid", ownerUid)
            .observeList(BusinessDocument::class.java, "business_documents") { it.updatedAt ?: it.createdAt }

    // --- HELPER NOTIFICATION WRITER ---

    private suspend fun sendNotificationInternal(
        recipientUid: String,
        title: String,
        body: String,
        category: String,
        targetId: String = ""
    ) {
        if (recipientUid.isBlank()) return
        val docRef = db.collection("notifications").document()
        val payload = mapOf(
            "recipientUid" to recipientUid,
            "title" to title.take(120),
            "body" to body.take(400),
            "category" to category,
            "targetId" to targetId.take(128),
            "read" to false,
            "createdAt" to FieldValue.serverTimestamp()
        )
        docRef.set(payload).await()
    }

    // --- CUSTOMER MUTATIONS ---

    suspend fun createProject(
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
        referenceImageUri: String
    ): Result<String> {
        val docPath = "projects"
        return try {
            val uid = requireUserId()
            val callerSnap = db.collection("users").document(uid).get().await()
            val callerRole = callerSnap.getString("role") ?: ""
            val callerStatus = callerSnap.getString("accessStatus") ?: ""
            if (callerRole != UserRole.CUSTOMER.name || callerStatus != AccessStatus.APPROVED.name) {
                return Result.failure(
                    SecurityException("Only approved customer accounts can create projects.")
                )
            }
            require(name.trim().length >= 2) { "Project name must be at least 2 characters." }
            require(location.trim().length >= 2) { "Project location is required." }
            require(plotArea > 0.0) { "Plot area must be greater than 0." }
            val projectRef = db.collection("projects").document()
            val payload = mapOf(
                "customerUid" to uid,
                "customerName" to customerName.ifBlank { "Customer" }.take(80),
                "name" to name.trim().take(100),
                "location" to location.trim().take(120),
                "plotArea" to plotArea,
                "areaUnit" to areaUnit.name,
                "propertyType" to propertyType.name,
                "floors" to floors.coerceIn(1L, 100L),
                "budget" to budget.coerceAtLeast(0.0),
                "preferredStyle" to preferredStyle.trim().take(80),
                "expectedStartDate" to expectedStartDate.trim().take(40),
                "additionalRequirements" to additionalRequirements.trim().take(800),
                "referenceImageUri" to referenceImageUri.take(500),
                "status" to ProjectStatus.PLANNING.name,
                "progressPercent" to 5L,
                "selectedDesignerUid" to "",
                "selectedDesignerName" to "",
                "selectedContractorUid" to "",
                "selectedContractorName" to "",
                "participantUids" to listOf(uid),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            projectRef.set(payload).await()

            val timelineRef = projectRef.collection("timeline").document()
            timelineRef.set(
                mapOf(
                    "projectId" to projectRef.id,
                    "title" to "Project Created",
                    "description" to "Construction plan initialized for ${name.trim()} in ${location.trim()}.",
                    "actorUid" to uid,
                    "actorName" to customerName.ifBlank { "Customer" }.take(80),
                    "actorRole" to UserRole.CUSTOMER.name,
                    "participantUids" to listOf(uid),
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(projectRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createServiceRequest(
        customerName: String,
        provider: ProviderListing,
        project: ConstructionProject,
        requirements: String,
        materialItemsSummary: String = ""
    ): Result<Unit> {
        val docPath = "service_requests"
        return try {
            val uid = requireUserId()
            require(requirements.trim().length >= 2) { "Please enter project requirements." }
            val reqRef = db.collection("service_requests").document()
            val targetProviderUid = provider.ownerUid.ifBlank { provider.id }
            val safeCustomerName = customerName.ifBlank { "Customer" }.take(80)
            val safeProviderName = provider.name.ifBlank { "SmartBuild Partner" }.take(100)
            val payload = mapOf(
                "customerUid" to uid,
                "customerName" to safeCustomerName,
                "providerUid" to targetProviderUid,
                "providerName" to safeProviderName,
                "providerType" to provider.providerType,
                "projectId" to project.id,
                "projectName" to project.name.ifBlank { "Project" }.take(100),
                "requirements" to requirements.trim().take(800),
                "materialItemsSummary" to materialItemsSummary.trim().take(600),
                "status" to RequestStatus.PENDING.name,
                "participantUids" to listOf(uid, targetProviderUid).distinct(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            reqRef.set(payload).await()

            sendNotificationInternal(
                recipientUid = targetProviderUid,
                title = "New ${provider.providerRole.displayName} Request",
                body = "$customerName requested a quotation for ${project.name}.",
                category = "QUOTATION",
                targetId = reqRef.id
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun respondToQuotation(
        quotation: Quotation,
        accept: Boolean
    ): Result<Unit> {
        val docPath = "quotations/${quotation.id}"
        return try {
            val uid = requireUserId()
            val newStatus = if (accept) QuotationStatus.ACCEPTED.name else QuotationStatus.REJECTED.name
            val quoteRef = db.collection("quotations").document(quotation.id)
            db.runTransaction { tx ->
                val snap = tx.get(quoteRef)
                if (!snap.exists()) {
                    throw IllegalStateException("Quotation no longer exists.")
                }
                val currentStatus = snap.getString("status") ?: QuotationStatus.PENDING.name
                if (currentStatus == QuotationStatus.PAID.name) {
                    throw IllegalStateException("This quotation has already been paid.")
                }
                if (currentStatus != QuotationStatus.PENDING.name) {
                    throw IllegalStateException("This quotation has already been $currentStatus.")
                }
                tx.update(
                    quoteRef,
                    mapOf(
                        "status" to newStatus,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                null
            }.await()

            if (quotation.requestId.isNotBlank()) {
                db.collection("service_requests").document(quotation.requestId).update(
                    mapOf(
                        "status" to if (accept) RequestStatus.ACCEPTED.name else RequestStatus.REJECTED.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            if (accept && quotation.projectId.isNotBlank()) {
                val projRef = db.collection("projects").document(quotation.projectId)
                val projSnap = projRef.get().await()
                val existingProject = projSnap.toObject(ConstructionProject::class.java)
                if (existingProject != null) {
                    val updatedParticipants = (existingProject.participantUids + quotation.providerUid).distinct().take(5)
                    val projectUpdates = mutableMapOf<String, Any>(
                        "participantUids" to updatedParticipants,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    when (quotation.providerRole) {
                        UserRole.DESIGNER -> {
                            projectUpdates["selectedDesignerUid"] = quotation.providerUid
                            projectUpdates["selectedDesignerName"] = quotation.providerName
                            if (existingProject.statusEnum in listOf(ProjectStatus.DRAFT, ProjectStatus.PLANNING, ProjectStatus.DESIGNER_SELECTION)) {
                                projectUpdates["status"] = ProjectStatus.DESIGN_IN_PROGRESS.name
                                projectUpdates["progressPercent"] = maxOf(existingProject.progressPercent, 20L)
                            }
                        }
                        UserRole.CONTRACTOR -> {
                            projectUpdates["selectedContractorUid"] = quotation.providerUid
                            projectUpdates["selectedContractorName"] = quotation.providerName
                            if (existingProject.statusEnum != ProjectStatus.COMPLETED) {
                                projectUpdates["status"] = ProjectStatus.CONSTRUCTION_STARTED.name
                                projectUpdates["progressPercent"] = maxOf(existingProject.progressPercent, 45L)
                            }
                        }
                        else -> Unit
                    }
                    projRef.update(projectUpdates).await()

                    projRef.collection("timeline").document().set(
                        mapOf(
                            "projectId" to quotation.projectId,
                            "title" to "${quotation.providerRole.displayName} Selected",
                            "description" to "${quotation.providerName} assigned after quotation acceptance.",
                            "actorUid" to uid,
                            "actorName" to quotation.customerName.ifBlank { "Customer" }.take(80),
                            "actorRole" to UserRole.CUSTOMER.name,
                            "participantUids" to updatedParticipants,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }

            sendNotificationInternal(
                recipientUid = quotation.providerUid,
                title = if (accept) "Quotation Accepted" else "Quotation Declined",
                body = "${quotation.customerName} ${if (accept) "accepted" else "declined"} your quotation for ${quotation.projectName}.",
                category = "QUOTATION",
                targetId = quotation.id
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun processQuotationPayment(
        quotation: Quotation,
        paymentMethod: String,
        simulateSuccess: Boolean = true,
        transactionRefInput: String = "",
        orderIdOverride: String? = null,
        idempotentRecovery: Boolean = false,
        verifiedViaBackendFirestoreUpdated: Boolean = false,
        razorpayOrderId: String = "",
        razorpayPaymentId: String = "",
        razorpaySignature: String = "",
        signatureVerified: Boolean = false,
        verificationSource: String = "",
        paymentStatusOverride: PaymentStatus? = null,
        failureReason: String = "",
        allowDirectInAppCommit: Boolean = false,
        paymentModeOverride: String = "RAZORPAY",
        paymentStatusLabelOverride: String = "SUCCESS",
        mockTransactionIdOverride: String = ""
    ): Result<PaymentRecord> {
        val docPath = "payments"
        return try {
            val uid = requireUserId()
            val targetStatus = paymentStatusOverride ?: if (simulateSuccess) PaymentStatus.SUCCESS else PaymentStatus.FAILED
            val isPaidSuccess = targetStatus == PaymentStatus.SUCCESS
            if (isPaidSuccess && !signatureVerified && verificationSource.isBlank()) {
                throw SecurityException("Quotation payment cannot be marked PAID without Razorpay backend verification.")
            }

            val safeCustomerName = quotation.customerName.ifBlank { "Customer" }.take(80)
            val safeProviderName = quotation.providerName.ifBlank { "SmartBuild Partner" }.take(100)
            val safeProjectName = quotation.projectName.ifBlank { "Construction Project" }.take(100)
            val safeProjectId = quotation.projectId.ifBlank { "DIRECT_QUOTATION" }.take(128)
            val safeMethod = paymentMethod.ifBlank { "RAZORPAY_TEST" }.take(40)
            val safePaymentMode = paymentModeOverride.trim().uppercase().takeIf { it in listOf("RAZORPAY", "MOCK") } ?: "RAZORPAY"
            val safePaymentStatusLabel = paymentStatusLabelOverride.trim().uppercase()
                .takeIf { it in listOf("SUCCESS", "SIMULATED_SUCCESS") } ?: "SUCCESS"
            val safeMockTxId = mockTransactionIdOverride.trim().take(128)
            val payRef = if (!orderIdOverride.isNullOrBlank()) {
                db.collection("payments").document(orderIdOverride)
            } else {
                db.collection("payments").document()
            }
            val pendingRef = if (!orderIdOverride.isNullOrBlank()) {
                db.collection("pending_checkouts").document(orderIdOverride)
            } else null
            val orderId = payRef.id
            val cleanRzpPayId = razorpayPaymentId.trim().take(128)
            val cleanRzpOrderId = razorpayOrderId.trim().take(128)
            val cleanRzpSig = razorpaySignature.trim().take(256)
            val txRef = safeMockTxId.ifBlank { cleanRzpPayId }.ifBlank { transactionRefInput.trim() }
                .takeIf { it.isNotBlank() }?.take(80)
                ?: "rzp_${targetStatus.name.lowercase()}_${orderId.take(8)}"
            val status = targetStatus.name
            val participants = listOf(uid, quotation.providerUid).filter { it.isNotBlank() }.distinct()
            val description = "$safeProviderName - $safeProjectName".take(300)

            if (isPaidSuccess) {
                var existingPaySnap = runCatching { payRef.get().await() }.getOrNull()
                val alreadyInFirestore = existingPaySnap?.exists() == true &&
                    existingPaySnap.getString("status") == PaymentStatus.SUCCESS.name
                if (!verifiedViaBackendFirestoreUpdated && !alreadyInFirestore) {
                    if (!allowDirectInAppCommit) {
                        throw IllegalStateException(
                            "Payment was verified with Razorpay, but the server could not update Firestore. Check backend Firestore credentials and tap Verify Payment Status."
                        )
                    }
                    val quoteRef = db.collection("quotations").document(quotation.id)
                    val planRef = db.collection("installment_plans").document(quotation.id)
                    db.runTransaction { tx ->
                        val paySnapTx = tx.get(payRef)
                        val quoteSnapTx = tx.get(quoteRef)
                        val planSnapTx = tx.get(planRef)
                        val pendingSnapTx = pendingRef?.let { tx.get(it) }

                        if (paySnapTx.exists() && paySnapTx.getString("status") == PaymentStatus.SUCCESS.name) {
                            return@runTransaction paySnapTx.getDouble("amount") ?: quotation.quotedPrice
                        }
                        if (!quoteSnapTx.exists()) {
                            throw IllegalStateException("Quotation could not be found.")
                        }
                        if (quoteSnapTx.getString("customerUid") != uid) {
                            throw SecurityException("Only the project customer can pay this quotation.")
                        }
                        val qStatus = quoteSnapTx.getString("status") ?: ""
                        if (qStatus == QuotationStatus.PAID.name) {
                            throw IllegalStateException("This quotation has already been paid.")
                        }
                        if (qStatus != QuotationStatus.ACCEPTED.name) {
                            throw IllegalStateException("Only accepted quotations can be paid.")
                        }
                        if (planSnapTx.exists() && (planSnapTx.getDouble("paidAmount") ?: 0.0) > 0.0) {
                            throw IllegalStateException("Installments have already started for this quotation.")
                        }

                        val verifiedAmount = MaterialOrderCalculator.roundToPaise(
                            paySnapTx.takeIf { it.exists() }?.getDouble("amount")
                                ?: quoteSnapTx.getDouble("quotedPrice")
                                ?: quotation.quotedPrice
                        )
                        if (paySnapTx.exists()) {
                            val payUpdates = mutableMapOf<String, Any>(
                                "status" to PaymentStatus.SUCCESS.name,
                                "transactionRef" to txRef,
                                "razorpayOrderId" to cleanRzpOrderId,
                                "razorpayPaymentId" to cleanRzpPayId,
                                "razorpaySignature" to cleanRzpSig,
                                "signatureVerified" to false,
                                "verificationSource" to verificationSource.take(80),
                                "paymentMethod" to safeMethod,
                                "paymentMode" to safePaymentMode,
                                "paymentStatus" to safePaymentStatusLabel,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                            if (safeMockTxId.isNotBlank()) payUpdates["mockTransactionId"] = safeMockTxId
                            tx.update(payRef, payUpdates)
                        } else {
                            val payPayload = mutableMapOf<String, Any>(
                                "customerUid" to uid,
                                "customerName" to safeCustomerName,
                                "providerUid" to quotation.providerUid,
                                "providerName" to safeProviderName,
                                "projectId" to safeProjectId,
                                "quotationId" to quotation.id,
                                "description" to description,
                                "amount" to verifiedAmount,
                                "paymentMethod" to safeMethod,
                                "orderId" to orderId,
                                "transactionRef" to txRef,
                                "razorpayOrderId" to cleanRzpOrderId,
                                "razorpayPaymentId" to cleanRzpPayId,
                                "razorpaySignature" to cleanRzpSig,
                                "signatureVerified" to false,
                                "verificationSource" to verificationSource.take(80),
                                "paymentMode" to safePaymentMode,
                                "paymentStatus" to safePaymentStatusLabel,
                                "status" to PaymentStatus.SUCCESS.name,
                                "participantUids" to participants,
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                            if (safeMockTxId.isNotBlank()) payPayload["mockTransactionId"] = safeMockTxId
                            tx.set(payRef, payPayload)
                        }

                        val existingInstCount = quoteSnapTx.getLong("paidInstallmentsCount") ?: 0L
                        val quoteUpdates = mutableMapOf<String, Any>(
                            "status" to QuotationStatus.PAID.name,
                            "paidAmount" to verifiedAmount,
                            "paidInstallmentsCount" to existingInstCount,
                            "paymentMode" to safePaymentMode,
                            "paymentStatus" to safePaymentStatusLabel,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (safeMockTxId.isNotBlank()) quoteUpdates["mockTransactionId"] = safeMockTxId
                        tx.update(quoteRef, quoteUpdates)

                        if (pendingRef != null && pendingSnapTx?.exists() == true && pendingSnapTx.getString("status") != "PAID") {
                            val pendingUpdates = mutableMapOf<String, Any>(
                                "status" to "PAID",
                                "transactionRef" to txRef,
                                "paymentMode" to safePaymentMode,
                                "paymentStatus" to safePaymentStatusLabel,
                                "razorpayOrderId" to cleanRzpOrderId,
                                "razorpayPaymentId" to cleanRzpPayId,
                                "razorpaySignature" to cleanRzpSig,
                                "failureReason" to "",
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                            if (safeMockTxId.isNotBlank()) pendingUpdates["mockTransactionId"] = safeMockTxId
                            tx.update(pendingRef, pendingUpdates)
                        }
                        verifiedAmount
                    }.await()
                    existingPaySnap = runCatching { payRef.get().await() }.getOrNull()
                }

                val committedRecord = existingPaySnap
                    ?.takeIf { it.exists() }
                    ?.toObject(PaymentRecord::class.java)
                    ?.copy(id = existingPaySnap.id)

                val paidAmount = committedRecord?.amount?.takeIf { it > 0.0 } ?: quotation.quotedPrice
                val resolvedTxRef = committedRecord?.transactionRef?.ifBlank { txRef } ?: txRef

                if (!idempotentRecovery) {
                    if (quotation.projectId.isNotBlank()) {
                        runCatching {
                            val projSnap = db.collection("projects").document(quotation.projectId).get().await()
                            val projParticipants = projSnap.get("participantUids") as? List<*>
                            val safeParticipants = projParticipants?.filterIsInstance<String>()?.ifEmpty { participants } ?: participants
                            if (projSnap.exists()) {
                                db.collection("projects").document(quotation.projectId)
                                    .collection("timeline").document().set(
                                        mapOf(
                                            "projectId" to quotation.projectId,
                                            "title" to "Payment Verified (${MaterialOrderCalculator.formatInr(paidAmount)})",
                                            "description" to "Paid to $safeProviderName via $safeMethod • Ref: $resolvedTxRef",
                                            "actorUid" to uid,
                                            "actorName" to safeCustomerName,
                                            "actorRole" to UserRole.CUSTOMER.name,
                                            "participantUids" to safeParticipants.take(5),
                                            "createdAt" to FieldValue.serverTimestamp()
                                        )
                                    ).await()
                            }
                        }
                    }
                    if (!verifiedViaBackendFirestoreUpdated && !alreadyInFirestore) {
                        runCatching {
                            sendNotificationInternal(
                                recipientUid = quotation.providerUid,
                                title = "Quotation Payment Received",
                                body = "$safeCustomerName paid ${MaterialOrderCalculator.formatInr(paidAmount)} for $safeProjectName (Ref: $resolvedTxRef).",
                                category = "PAYMENT",
                                targetId = payRef.id
                            )
                            sendNotificationInternal(
                                recipientUid = uid,
                                title = "Quotation Payment Confirmed",
                                body = "Payment of ${MaterialOrderCalculator.formatInr(paidAmount)} to $safeProviderName confirmed.",
                                category = "PAYMENT",
                                targetId = payRef.id
                            )
                        }
                    }
                }

                return Result.success(
                    committedRecord ?: PaymentRecord(
                        id = payRef.id,
                        customerUid = uid,
                        customerName = safeCustomerName,
                        providerUid = quotation.providerUid,
                        providerName = safeProviderName,
                        projectId = safeProjectId,
                        quotationId = quotation.id,
                        description = description,
                        amount = paidAmount,
                        paymentMethod = safeMethod,
                        orderId = orderId,
                        transactionRef = resolvedTxRef,
                        razorpayOrderId = cleanRzpOrderId,
                        razorpayPaymentId = cleanRzpPayId,
                        razorpaySignature = cleanRzpSig,
                        signatureVerified = false,
                        verificationSource = verificationSource,
                        paymentMode = safePaymentMode,
                        paymentStatus = safePaymentStatusLabel,
                        mockTransactionId = safeMockTxId,
                        status = PaymentStatus.SUCCESS.name,
                        participantUids = participants
                    )
                )
            }

            // Non-success status (FAILED / CANCELLED / PENDING / EXPIRED): permitted for customer on payments + pending_checkouts
            val quoteRef = db.collection("quotations").document(quotation.id)
            val paidAmount = db.runTransaction { tx ->
                val existingPaySnap = if (!orderIdOverride.isNullOrBlank()) tx.get(payRef) else null
                val quoteSnap = tx.get(quoteRef)
                val pendingSnap = pendingRef?.let { tx.get(it) }

                if (existingPaySnap?.exists() == true && existingPaySnap.getString("status") == PaymentStatus.SUCCESS.name) {
                    return@runTransaction existingPaySnap.getDouble("amount") ?: quotation.quotedPrice
                }
                val verifiedAmount = quoteSnap.getDouble("quotedPrice") ?: quotation.quotedPrice
                if (existingPaySnap?.exists() == true) {
                    tx.update(
                        payRef,
                        mapOf(
                            "status" to status,
                            "transactionRef" to txRef,
                            "razorpayOrderId" to cleanRzpOrderId,
                            "razorpayPaymentId" to cleanRzpPayId,
                            "razorpaySignature" to cleanRzpSig,
                            "signatureVerified" to false,
                            "verificationSource" to verificationSource.take(80),
                            "paymentMethod" to safeMethod,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else if (quoteSnap.exists()) {
                    val payload = mapOf(
                        "customerUid" to uid,
                        "customerName" to safeCustomerName,
                        "providerUid" to quotation.providerUid,
                        "providerName" to safeProviderName,
                        "projectId" to quotation.projectId,
                        "quotationId" to quotation.id,
                        "description" to description,
                        "amount" to verifiedAmount,
                        "paymentMethod" to safeMethod,
                        "orderId" to orderId,
                        "transactionRef" to txRef,
                        "razorpayOrderId" to cleanRzpOrderId,
                        "razorpayPaymentId" to cleanRzpPayId,
                        "razorpaySignature" to cleanRzpSig,
                        "signatureVerified" to false,
                        "verificationSource" to verificationSource.take(80),
                        "status" to status,
                        "participantUids" to participants,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    tx.set(payRef, payload)
                }
                if (pendingRef != null && pendingSnap?.exists() == true && pendingSnap.getString("status") != "PAID") {
                    val pendingStatus = when (targetStatus) {
                        PaymentStatus.CANCELLED -> "CANCELLED"
                        PaymentStatus.EXPIRED -> "EXPIRED"
                        PaymentStatus.PENDING -> "PENDING"
                        else -> "FAILED"
                    }
                    tx.update(
                        pendingRef,
                        mapOf(
                            "status" to pendingStatus,
                            "transactionRef" to txRef,
                            "razorpayOrderId" to cleanRzpOrderId,
                            "razorpayPaymentId" to cleanRzpPayId,
                            "razorpaySignature" to cleanRzpSig,
                            "failureReason" to failureReason.trim().take(300),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                verifiedAmount
            }.await()

            if (targetStatus == PaymentStatus.FAILED) {
                runCatching {
                    sendNotificationInternal(
                        recipientUid = uid,
                        title = "Payment Failed",
                        body = "Razorpay transaction $orderId for ${MaterialOrderCalculator.formatInr(paidAmount)} failed. Please retry.",
                        category = "PAYMENT",
                        targetId = payRef.id
                    )
                }
            }

            Result.success(
                PaymentRecord(
                    id = payRef.id,
                    customerUid = uid,
                    customerName = safeCustomerName,
                    providerUid = quotation.providerUid,
                    providerName = safeProviderName,
                    projectId = quotation.projectId,
                    quotationId = quotation.id,
                    description = description,
                    amount = paidAmount,
                    paymentMethod = safeMethod,
                    orderId = orderId,
                    transactionRef = txRef,
                    razorpayOrderId = cleanRzpOrderId,
                    razorpayPaymentId = cleanRzpPayId,
                    razorpaySignature = cleanRzpSig,
                    signatureVerified = false,
                    verificationSource = verificationSource,
                    status = status,
                    participantUids = participants
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(enrichPaymentPermissionError(e, OperationType.CREATE, docPath))
        }
    }

    // --- CONSTRUCTION COMPANY INSTALLMENT PLANS (CONTRACTOR-ONLY, MAX 3) ---

    suspend fun createInstallmentPlan(
        quotation: Quotation,
        schedule: List<InstallmentScheduleTemplate>
    ): Result<InstallmentPlan> {
        val docPath = "installment_plans/${quotation.id}"
        return try {
            val uid = requireUserId()
            require(quotation.providerRole == UserRole.CONTRACTOR) {
                "Installment payments are available exclusively for Construction Company project quotations."
            }
            val validationError = InstallmentCalculator.validateSchedule(quotation.quotedPrice, schedule)
            require(validationError == null) { validationError ?: "Invalid installment schedule." }

            val quoteRef = db.collection("quotations").document(quotation.id)
            val planRef = db.collection("installment_plans").document(quotation.id)
            val participants = listOf(uid, quotation.providerUid).distinct()

            val createdPlan = db.runTransaction { tx ->
                val quoteSnap = tx.get(quoteRef)
                val existingPlanSnap = tx.get(planRef)

                if (!quoteSnap.exists()) {
                    throw IllegalStateException("Construction quotation could not be found.")
                }
                val providerType = quoteSnap.getString("providerType") ?: ""
                if (providerType != UserRole.CONTRACTOR.name) {
                    throw SecurityException("Installment payments are restricted strictly to Construction Company quotations.")
                }
                if (quoteSnap.getString("customerUid") != uid) {
                    throw SecurityException("Only the project customer can configure installments.")
                }
                val qStatus = quoteSnap.getString("status") ?: ""
                if (qStatus != QuotationStatus.ACCEPTED.name) {
                    throw IllegalStateException("Accept the construction quotation before selecting installments.")
                }
                val livePrice = quoteSnap.getDouble("quotedPrice") ?: quotation.quotedPrice

                if (existingPlanSnap.exists()) {
                    val existingPlan = existingPlanSnap.toObject(InstallmentPlan::class.java)
                    if (existingPlan != null) {
                        if (existingPlan.paidAmount > 0.0 || existingPlan.paidInstallmentsCount > 0) {
                            throw IllegalStateException("An active installment plan with payments already exists.")
                        }
                        return@runTransaction existingPlan.copy(id = existingPlanSnap.id)
                    }
                }

                val scheduleErr = InstallmentCalculator.validateSchedule(livePrice, schedule)
                if (scheduleErr != null) {
                    throw IllegalArgumentException(scheduleErr)
                }

                val installmentMaps = schedule.mapIndexed { i, tpl ->
                    mapOf(
                        "index" to (i + 1),
                        "title" to tpl.title.ifBlank { "Installment ${i + 1}" }.take(100),
                        "amount" to MaterialOrderCalculator.roundToPaise(tpl.amount),
                        "dueDate" to tpl.dueDate.trim().take(40),
                        "status" to InstallmentStatus.PENDING.name,
                        "paymentId" to "",
                        "transactionRef" to "",
                        "paidAtEpochMs" to 0L
                    )
                }

                val planPayload = mapOf(
                    "quotationId" to quotation.id,
                    "projectId" to quotation.projectId,
                    "projectName" to quotation.projectName.take(100),
                    "customerUid" to uid,
                    "customerName" to quotation.customerName.ifBlank { "Customer" }.take(80),
                    "contractorUid" to quotation.providerUid,
                    "contractorName" to quotation.providerName.ifBlank { "Construction Partner" }.take(100),
                    "providerType" to UserRole.CONTRACTOR.name,
                    "totalAmount" to MaterialOrderCalculator.roundToPaise(livePrice),
                    "paidAmount" to 0.0,
                    "installmentCount" to schedule.size,
                    "paidInstallmentsCount" to 0L,
                    "installments" to installmentMaps,
                    "participantUids" to participants,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                tx.set(planRef, planPayload)

                InstallmentPlan(
                    id = quotation.id,
                    quotationId = quotation.id,
                    projectId = quotation.projectId,
                    projectName = quotation.projectName,
                    customerUid = uid,
                    customerName = quotation.customerName,
                    contractorUid = quotation.providerUid,
                    contractorName = quotation.providerName,
                    providerType = UserRole.CONTRACTOR.name,
                    totalAmount = MaterialOrderCalculator.roundToPaise(livePrice),
                    paidAmount = 0.0,
                    installmentCount = schedule.size,
                    paidInstallmentsCount = 0,
                    installments = schedule.mapIndexed { i, tpl ->
                        ConstructionInstallment(
                            index = i + 1,
                            title = tpl.title.ifBlank { "Installment ${i + 1}" },
                            amount = MaterialOrderCalculator.roundToPaise(tpl.amount),
                            dueDate = tpl.dueDate.trim(),
                            status = InstallmentStatus.PENDING.name
                        )
                    },
                    participantUids = participants
                )
            }.await()

            Result.success(createdPlan)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(enrichPaymentPermissionError(e, OperationType.CREATE, docPath))
        }
    }

    suspend fun prepareInstallmentCheckoutSession(
        plan: InstallmentPlan,
        installmentIndex: Int
    ): Result<DynamicQrCheckoutSession> {
        return try {
            val uid = requireUserId()
            require(plan.providerType == UserRole.CONTRACTOR.name) {
                "Installment checkout is restricted strictly to Construction Company payments."
            }
            require(plan.customerUid == uid) { "Only the project homeowner can pay installments." }
            require(installmentIndex in 1..InstallmentCalculator.MAX_INSTALLMENTS) {
                "Invalid installment number."
            }

            val planSnap = db.collection("installment_plans").document(plan.quotationId).get().await()
            if (!planSnap.exists()) {
                throw IllegalStateException("Installment plan not found.")
            }
            val livePlan = planSnap.toObject(InstallmentPlan::class.java)
                ?: throw IllegalStateException("Could not read installment schedule.")
            val seqError = InstallmentCalculator.canPayInstallment(livePlan, installmentIndex)
            if (seqError != null) {
                throw IllegalStateException(seqError)
            }
            val targetInst = livePlan.installments.firstOrNull { it.index == installmentIndex }
                ?: throw IllegalStateException("Installment #$installmentIndex could not be found.")
            val amountInr = MaterialOrderCalculator.roundToPaise(targetInst.amount)
            require(amountInr > 0.0) { "Installment amount must be positive." }

            val quoteSnap = db.collection("quotations").document(livePlan.quotationId).get().await()
            val liveQuotation = quoteSnap.toObject(Quotation::class.java)
                ?: Quotation(
                    id = livePlan.quotationId,
                    projectId = livePlan.projectId,
                    projectName = livePlan.projectName,
                    customerUid = livePlan.customerUid,
                    customerName = livePlan.customerName,
                    providerUid = livePlan.contractorUid,
                    providerName = livePlan.contractorName,
                    providerType = UserRole.CONTRACTOR.name,
                    quotedPrice = livePlan.totalAmount,
                    status = QuotationStatus.ACCEPTED.name
                )

            val orderId = db.collection("payments").document().id
            val orderNumber = MaterialOrderCalculator.generateOrderNumber(orderId)
            val nowMs = System.currentTimeMillis()
            val currentUser = auth.currentUser
            val userSnap = runCatching { db.collection("users").document(uid).get().await() }.getOrNull()
            val instTitle = "Installment $installmentIndex/${livePlan.installmentCount}: ${targetInst.title}".trim()
            val healthRes = if (razorpayApi.hasBackendUrl) {
                razorpayApi.checkBackendHealth(fastProbe = true)
            } else {
                Result.failure(PaymentBackendUnreachableException(""))
            }
            val healthFailure = healthRes.exceptionOrNull()
            if (healthFailure != null &&
                healthFailure.message?.contains("Live Mode", ignoreCase = true) == true
            ) {
                throw healthFailure
            }
            val rzpRes = if (healthRes.isSuccess) {
                razorpayApi.createCheckoutResources(
                    orderId = orderId,
                    orderNumber = orderNumber,
                    amountInr = amountInr,
                    description = "SmartBuild $instTitle (${livePlan.projectName})",
                    payeeName = livePlan.contractorName,
                    installmentIndex = installmentIndex,
                    customerName = userSnap?.getString("fullName") ?: livePlan.customerName,
                    customerEmail = userSnap?.getString("email") ?: currentUser?.email.orEmpty(),
                    customerPhone = userSnap?.getString("phone").orEmpty()
                )
            } else {
                Result.failure(healthFailure!!)
            }

            val rzpResources = rzpRes.getOrElse { err ->
                val isInfraFailure = err is PaymentBackendUnreachableException ||
                    (err is PaymentBackendResponseException && err.isInfrastructureOrProxyFailure())
                val allowDraftFallback = isInfraFailure || (
                    enableDemoMockPayments &&
                        (err !is PaymentBackendResponseException || err.httpCode !in setOf(400, 401, 403, 409))
                    )
                if (allowDraftFallback) {
                    val diag = if (isInfraFailure) "" else (err.message ?: "")
                    val draft = DynamicQrCheckoutSession(
                        sessionId = "qr_$nowMs",
                        orderId = orderId,
                        orderNumber = orderNumber,
                        title = "Construction Installment #$installmentIndex",
                        subtitle = "${livePlan.contractorName} • ${livePlan.projectName}",
                        payeeName = livePlan.contractorName,
                        supplierUid = livePlan.contractorUid,
                        projectId = livePlan.projectId,
                        projectName = livePlan.projectName,
                        quotation = liveQuotation,
                        installmentPlanId = livePlan.quotationId,
                        installmentIndex = installmentIndex,
                        installmentTitle = targetInst.title,
                        subtotal = amountInr,
                        gstAmount = 0.0,
                        totalAmount = amountInr,
                        qrPayload = "",
                        paymentLinkUrl = "",
                        razorpayOrderId = "",
                        isLiveApiBacked = false,
                        isTestMode = true,
                        apiDiagnostic = diag,
                        createdAtEpochMs = nowMs,
                        expiresAtEpochMs = nowMs + MaterialOrderCalculator.QR_EXPIRY_DURATION_MS,
                        status = QrCheckoutStatus.PENDING
                    )
                    savePendingCheckoutRecord(
                        checkoutType = "INSTALLMENT",
                        session = draft,
                        customerUid = uid,
                        customerName = livePlan.customerName
                    )
                    return Result.success(draft)
                }
                throw err
            }

            val session = DynamicQrCheckoutSession(
                sessionId = "qr_$nowMs",
                orderId = orderId,
                orderNumber = orderNumber,
                title = "Construction Installment #$installmentIndex",
                subtitle = "${livePlan.contractorName} • ${livePlan.projectName}",
                payeeName = livePlan.contractorName,
                supplierUid = livePlan.contractorUid,
                projectId = livePlan.projectId,
                projectName = livePlan.projectName,
                quotation = liveQuotation,
                installmentPlanId = livePlan.quotationId,
                installmentIndex = installmentIndex,
                installmentTitle = targetInst.title,
                subtotal = amountInr,
                gstAmount = 0.0,
                totalAmount = amountInr,
                qrPayload = rzpResources.qrPayload,
                paymentLinkUrl = rzpResources.paymentLinkUrl,
                razorpayOrderId = rzpResources.razorpayOrderId,
                razorpayPaymentLinkId = rzpResources.paymentLinkId,
                razorpayQrId = rzpResources.qrCodeId,
                razorpayQrImageUrl = rzpResources.qrImageUrl,
                isLiveApiBacked = rzpResources.isLiveApiBacked,
                isTestMode = rzpResources.isTestMode,
                apiDiagnostic = rzpResources.diagnosticMessage,
                createdAtEpochMs = nowMs,
                expiresAtEpochMs = nowMs + MaterialOrderCalculator.QR_EXPIRY_DURATION_MS,
                status = QrCheckoutStatus.PENDING
            )

            savePendingCheckoutRecord(
                checkoutType = "INSTALLMENT",
                session = session,
                customerUid = uid,
                customerName = livePlan.customerName
            )

            Result.success(session)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(enrichPaymentPermissionError(e, OperationType.GET, "installment_plans/${plan.quotationId}"))
        }
    }

    suspend fun confirmInstallmentPayment(
        session: DynamicQrCheckoutSession,
        customerName: String,
        simulateSuccess: Boolean = true,
        transactionRefInput: String = "",
        verifiedViaRazorpayApi: Boolean = false,
        verifiedViaBackendFirestoreUpdated: Boolean = false,
        idempotentRecovery: Boolean = false,
        razorpayOrderId: String = session.razorpayOrderId,
        razorpayPaymentId: String = session.razorpayPaymentId,
        razorpaySignature: String = session.razorpaySignature,
        signatureVerified: Boolean = false,
        verificationSource: String = "",
        paymentStatusOverride: PaymentStatus? = null,
        failureReason: String = "",
        allowDirectInAppCommit: Boolean = false,
        paymentModeOverride: String = "RAZORPAY",
        paymentStatusLabelOverride: String = "SUCCESS",
        mockTransactionIdOverride: String = ""
    ): Result<PaymentRecord> {
        val docPath = "installment_plans/${session.installmentPlanId}"
        return try {
            val uid = requireUserId()
            require(session.isInstallment && session.installmentPlanId.isNotBlank()) {
                "Invalid construction installment checkout session."
            }
            val targetStatus = paymentStatusOverride ?: if (simulateSuccess) PaymentStatus.SUCCESS else PaymentStatus.FAILED
            val isPaidSuccess = targetStatus == PaymentStatus.SUCCESS
            if (isPaidSuccess && !verifiedViaRazorpayApi && !signatureVerified && (!allowDirectInAppCommit || verificationSource.isBlank())) {
                throw SecurityException("Installment payment cannot be marked PAID without Razorpay backend verification.")
            }

            val safeCustomerName = customerName.ifBlank { "Customer" }.take(80)
            val safeContractorName = session.payeeName.ifBlank { "Construction Partner" }.take(100)
            val safeProjectName = session.projectName.ifBlank { "Construction Project" }.take(100)
            val safeProjectId = session.projectId.ifBlank { "DIRECT_QUOTATION" }.take(128)
            val safePaymentMode = paymentModeOverride.trim().uppercase().takeIf { it in listOf("RAZORPAY", "MOCK") } ?: "RAZORPAY"
            val safePaymentStatusLabel = paymentStatusLabelOverride.trim().uppercase()
                .takeIf { it in listOf("SUCCESS", "SIMULATED_SUCCESS") } ?: "SUCCESS"
            val safeMockTxId = mockTransactionIdOverride.trim().take(128)
            val safeMethod = when {
                safePaymentMode == "MOCK" -> "MOCK_DEMO"
                signatureVerified -> "RAZORPAY_TEST_CHECKOUT"
                verifiedViaRazorpayApi -> "RAZORPAY_API"
                else -> "RAZORPAY_TEST"
            }
            val cleanRzpOrderId = razorpayOrderId.trim().take(128)
            val cleanRzpPayId = razorpayPaymentId.trim().take(128)
            val cleanRzpSig = razorpaySignature.trim().take(256)
            val safeTxRef = safeMockTxId.ifBlank { cleanRzpPayId }.ifBlank { transactionRefInput.trim() }
                .takeIf { it.isNotBlank() }?.take(80)
                ?: "rzp_inst_${targetStatus.name.lowercase()}_${session.orderId.take(8)}"
            val participants = listOf(uid, session.supplierUid).filter { it.isNotBlank() }.distinct()
            val payDescription = "$safeContractorName - Installment #${session.installmentIndex} ($safeProjectName)".take(300)

            val planRef = db.collection("installment_plans").document(session.installmentPlanId)
            val payRef = db.collection("payments").document(session.orderId)
            val pendingRef = db.collection("pending_checkouts").document(session.orderId)

            if (!isPaidSuccess) {
                val pendingStatus = when (targetStatus) {
                    PaymentStatus.CANCELLED -> "CANCELLED"
                    PaymentStatus.EXPIRED -> "EXPIRED"
                    PaymentStatus.PENDING -> "PENDING"
                    else -> "FAILED"
                }
                db.runTransaction { tx ->
                    val existingPaySnap = tx.get(payRef)
                    val planSnap = tx.get(planRef)
                    val pendingSnap = tx.get(pendingRef)
                    if (existingPaySnap.exists() && existingPaySnap.getString("status") == PaymentStatus.SUCCESS.name) {
                        return@runTransaction null
                    }
                    if (planSnap.exists() && targetStatus == PaymentStatus.FAILED) {
                        val livePlan = planSnap.toObject(InstallmentPlan::class.java)
                        if (livePlan != null) {
                            val updatedList = livePlan.installments.map { item ->
                                val nextStatus = if (item.index == session.installmentIndex && item.statusEnum != InstallmentStatus.PAID) {
                                    InstallmentStatus.FAILED.name
                                } else item.status
                                mapOf(
                                    "index" to item.index,
                                    "title" to item.title,
                                    "amount" to item.amount,
                                    "dueDate" to item.dueDate,
                                    "status" to nextStatus,
                                    "paymentId" to item.paymentId,
                                    "transactionRef" to item.transactionRef,
                                    "paidAtEpochMs" to item.paidAtEpochMs
                                )
                            }
                            tx.update(
                                planRef,
                                mapOf(
                                    "installments" to updatedList,
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            )
                        }
                    }
                    if (existingPaySnap.exists()) {
                        tx.update(
                            payRef,
                            mapOf(
                                "status" to targetStatus.name,
                                "transactionRef" to safeTxRef,
                                "razorpayOrderId" to cleanRzpOrderId,
                                "razorpayPaymentId" to cleanRzpPayId,
                                "razorpaySignature" to cleanRzpSig,
                                "signatureVerified" to false,
                                "verificationSource" to verificationSource.take(80),
                                "paymentMethod" to safeMethod,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    } else {
                        tx.set(
                            payRef,
                            mapOf(
                                "customerUid" to uid,
                                "customerName" to safeCustomerName,
                                "providerUid" to session.supplierUid,
                                "providerName" to safeContractorName,
                                "projectId" to safeProjectId,
                                "quotationId" to session.installmentPlanId,
                                "installmentPlanId" to session.installmentPlanId,
                                "installmentIndex" to session.installmentIndex,
                                "description" to payDescription,
                                "amount" to session.totalAmount,
                                "paymentMethod" to safeMethod,
                                "orderId" to session.orderId,
                                "transactionRef" to safeTxRef,
                                "razorpayOrderId" to cleanRzpOrderId,
                                "razorpayPaymentId" to cleanRzpPayId,
                                "razorpaySignature" to cleanRzpSig,
                                "signatureVerified" to false,
                                "verificationSource" to verificationSource.take(80),
                                "status" to targetStatus.name,
                                "participantUids" to participants,
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                    if (pendingSnap.exists() && pendingSnap.getString("status") != "PAID") {
                        tx.update(
                            pendingRef,
                            mapOf(
                                "status" to pendingStatus,
                                "transactionRef" to safeTxRef,
                                "razorpayOrderId" to cleanRzpOrderId,
                                "razorpayPaymentId" to cleanRzpPayId,
                                "razorpaySignature" to cleanRzpSig,
                                "failureReason" to failureReason.trim().take(300),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                    null
                }.await()

                return Result.success(
                    PaymentRecord(
                        id = payRef.id,
                        customerUid = uid,
                        customerName = safeCustomerName,
                        providerUid = session.supplierUid,
                        providerName = safeContractorName,
                        projectId = safeProjectId,
                        quotationId = session.installmentPlanId,
                        installmentPlanId = session.installmentPlanId,
                        installmentIndex = session.installmentIndex,
                        description = payDescription,
                        amount = session.totalAmount,
                        paymentMethod = safeMethod,
                        orderId = session.orderId,
                        transactionRef = safeTxRef,
                        razorpayOrderId = cleanRzpOrderId,
                        razorpayPaymentId = cleanRzpPayId,
                        razorpaySignature = cleanRzpSig,
                        signatureVerified = false,
                        verificationSource = verificationSource,
                        status = targetStatus.name,
                        participantUids = participants
                    )
                )
            }

            var existingPaySnap = runCatching { payRef.get().await() }.getOrNull()
            val alreadyInFirestore = existingPaySnap?.exists() == true &&
                existingPaySnap.getString("status") == PaymentStatus.SUCCESS.name
            if (!verifiedViaBackendFirestoreUpdated && !alreadyInFirestore) {
                if (!allowDirectInAppCommit) {
                    throw IllegalStateException(
                        "Installment payment verified with Razorpay, but the server could not update Firestore. Check backend Firestore credentials and tap Verify Payment Status."
                    )
                }
                val quoteRef = db.collection("quotations").document(session.installmentPlanId)
                db.runTransaction { tx ->
                    val paySnapTx = tx.get(payRef)
                    val planSnapTx = tx.get(planRef)
                    val quoteSnapTx = tx.get(quoteRef)
                    val pendingSnapTx = tx.get(pendingRef)

                    if (paySnapTx.exists() && paySnapTx.getString("status") == PaymentStatus.SUCCESS.name) {
                        return@runTransaction null
                    }
                    val livePlan = planSnapTx.takeIf { it.exists() }?.toObject(InstallmentPlan::class.java)
                        ?: throw IllegalStateException("Installment plan not found.")
                    if (livePlan.customerUid != uid) {
                        throw SecurityException("Only the project homeowner can pay installments.")
                    }
                    if (livePlan.providerType != UserRole.CONTRACTOR.name) {
                        throw SecurityException("Installment payments are restricted strictly to Construction Company quotations.")
                    }
                    val seqError = InstallmentCalculator.canPayInstallment(livePlan, session.installmentIndex)
                    if (seqError != null) {
                        throw IllegalStateException(seqError)
                    }
                    val targetInst = livePlan.installments.firstOrNull { it.index == session.installmentIndex }
                        ?: throw IllegalStateException("Installment #${session.installmentIndex} not found.")
                    val instAmount = MaterialOrderCalculator.roundToPaise(
                        paySnapTx.takeIf { it.exists() }?.getDouble("amount") ?: targetInst.amount
                    )
                    val nowEpochMs = System.currentTimeMillis()
                    val updatedList = livePlan.installments.map { item ->
                        if (item.index == session.installmentIndex) {
                            mapOf(
                                "index" to item.index,
                                "title" to item.title,
                                "amount" to item.amount,
                                "dueDate" to item.dueDate,
                                "status" to InstallmentStatus.PAID.name,
                                "paymentId" to session.orderId,
                                "transactionRef" to safeTxRef,
                                "paidAtEpochMs" to nowEpochMs
                            )
                        } else {
                            mapOf(
                                "index" to item.index,
                                "title" to item.title,
                                "amount" to item.amount,
                                "dueDate" to item.dueDate,
                                "status" to item.status,
                                "paymentId" to item.paymentId,
                                "transactionRef" to item.transactionRef,
                                "paidAtEpochMs" to item.paidAtEpochMs
                            )
                        }
                    }
                    val newPaidCount = livePlan.paidInstallmentsCount + 1
                    val newPaidAmount = MaterialOrderCalculator.roundToPaise(livePlan.paidAmount + instAmount)
                        .coerceAtMost(MaterialOrderCalculator.roundToPaise(livePlan.totalAmount))
                    val allPaid = newPaidCount >= livePlan.installmentCount

                    if (paySnapTx.exists()) {
                        val payUpdates = mutableMapOf<String, Any>(
                            "status" to PaymentStatus.SUCCESS.name,
                            "transactionRef" to safeTxRef,
                            "razorpayOrderId" to cleanRzpOrderId,
                            "razorpayPaymentId" to cleanRzpPayId,
                            "razorpaySignature" to cleanRzpSig,
                            "signatureVerified" to false,
                            "verificationSource" to verificationSource.take(80),
                            "paymentMethod" to safeMethod,
                            "paymentMode" to safePaymentMode,
                            "paymentStatus" to safePaymentStatusLabel,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (safeMockTxId.isNotBlank()) payUpdates["mockTransactionId"] = safeMockTxId
                        tx.update(payRef, payUpdates)
                    } else {
                        val payPayload = mutableMapOf<String, Any>(
                            "customerUid" to uid,
                            "customerName" to safeCustomerName,
                            "providerUid" to session.supplierUid,
                            "providerName" to safeContractorName,
                            "projectId" to safeProjectId,
                            "quotationId" to session.installmentPlanId,
                            "installmentPlanId" to session.installmentPlanId,
                            "installmentIndex" to session.installmentIndex,
                            "description" to payDescription,
                            "amount" to instAmount,
                            "paymentMethod" to safeMethod,
                            "orderId" to session.orderId,
                            "transactionRef" to safeTxRef,
                            "razorpayOrderId" to cleanRzpOrderId,
                            "razorpayPaymentId" to cleanRzpPayId,
                            "razorpaySignature" to cleanRzpSig,
                            "signatureVerified" to false,
                            "verificationSource" to verificationSource.take(80),
                            "paymentMode" to safePaymentMode,
                            "paymentStatus" to safePaymentStatusLabel,
                            "status" to PaymentStatus.SUCCESS.name,
                            "participantUids" to participants,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (safeMockTxId.isNotBlank()) payPayload["mockTransactionId"] = safeMockTxId
                        tx.set(payRef, payPayload)
                    }

                    val planUpdates = mutableMapOf<String, Any>(
                        "paidAmount" to newPaidAmount,
                        "paidInstallmentsCount" to newPaidCount,
                        "paymentMode" to safePaymentMode,
                        "paymentStatus" to safePaymentStatusLabel,
                        "installments" to updatedList,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (safeMockTxId.isNotBlank()) planUpdates["mockTransactionId"] = safeMockTxId
                    tx.update(planRef, planUpdates)

                    if (quoteSnapTx.exists()) {
                        val liveQuotedPrice = quoteSnapTx.getDouble("quotedPrice") ?: livePlan.totalAmount
                        val quoteUpdates = mutableMapOf<String, Any>(
                            "paidAmount" to newPaidAmount.coerceAtMost(liveQuotedPrice),
                            "paidInstallmentsCount" to newPaidCount,
                            "status" to if (allPaid) QuotationStatus.PAID.name else QuotationStatus.ACCEPTED.name,
                            "paymentMode" to safePaymentMode,
                            "paymentStatus" to safePaymentStatusLabel,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (safeMockTxId.isNotBlank()) quoteUpdates["mockTransactionId"] = safeMockTxId
                        tx.update(quoteRef, quoteUpdates)
                    }

                    if (pendingSnapTx.exists() && pendingSnapTx.getString("status") != "PAID") {
                        val pendingUpdates = mutableMapOf<String, Any>(
                            "status" to "PAID",
                            "transactionRef" to safeTxRef,
                            "paymentMode" to safePaymentMode,
                            "paymentStatus" to safePaymentStatusLabel,
                            "razorpayOrderId" to cleanRzpOrderId,
                            "razorpayPaymentId" to cleanRzpPayId,
                            "razorpaySignature" to cleanRzpSig,
                            "failureReason" to "",
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (safeMockTxId.isNotBlank()) pendingUpdates["mockTransactionId"] = safeMockTxId
                        tx.update(pendingRef, pendingUpdates)
                    }
                    null
                }.await()
                existingPaySnap = runCatching { payRef.get().await() }.getOrNull()
            }

            val committedRecord = existingPaySnap
                ?.takeIf { it.exists() }
                ?.toObject(PaymentRecord::class.java)
                ?.copy(id = existingPaySnap.id)
            val paidAmountFinal = committedRecord?.amount?.takeIf { it > 0.0 } ?: session.totalAmount
            val resolvedTxRef = committedRecord?.transactionRef?.ifBlank { safeTxRef } ?: safeTxRef

            val livePlanSnap = runCatching { planRef.get().await() }.getOrNull()
            val livePlan = livePlanSnap?.toObject(InstallmentPlan::class.java)
            val allInstallmentsCompleted = livePlan != null &&
                livePlan.installments.isNotEmpty() &&
                livePlan.installments.all { it.statusEnum == InstallmentStatus.PAID }

            if (!idempotentRecovery) {
                if (session.projectId.isNotBlank()) {
                    runCatching {
                        val projSnap = db.collection("projects").document(session.projectId).get().await()
                        val projParticipants = projSnap.get("participantUids") as? List<*>
                        val safeParticipants = projParticipants?.filterIsInstance<String>()?.ifEmpty { participants } ?: participants
                        if (projSnap.exists()) {
                            val titleSuffix = if (allInstallmentsCompleted) " (Final Installment Paid)" else ""
                            db.collection("projects").document(session.projectId)
                                .collection("timeline").document().set(
                                    mapOf(
                                        "projectId" to session.projectId,
                                        "title" to "Installment #${session.installmentIndex} Paid (${MaterialOrderCalculator.formatInr(paidAmountFinal)})$titleSuffix".take(120),
                                        "description" to "Paid to $safeContractorName via $safeMethod • Ref: $resolvedTxRef",
                                        "actorUid" to uid,
                                        "actorName" to safeCustomerName,
                                        "actorRole" to UserRole.CUSTOMER.name,
                                        "participantUids" to safeParticipants.take(5),
                                        "createdAt" to FieldValue.serverTimestamp()
                                    )
                                ).await()
                        }
                    }
                }
                if (!verifiedViaBackendFirestoreUpdated && !alreadyInFirestore) {
                    runCatching {
                        sendNotificationInternal(
                            recipientUid = session.supplierUid,
                            title = "Installment #${session.installmentIndex} Received",
                            body = "$safeCustomerName paid ${MaterialOrderCalculator.formatInr(paidAmountFinal)} for $safeProjectName (Ref: $resolvedTxRef).",
                            category = "PAYMENT",
                            targetId = payRef.id
                        )
                        sendNotificationInternal(
                            recipientUid = uid,
                            title = "Installment #${session.installmentIndex} Confirmed",
                            body = "Payment of ${MaterialOrderCalculator.formatInr(paidAmountFinal)} to $safeContractorName verified.",
                            category = "PAYMENT",
                            targetId = payRef.id
                        )
                    }
                }
            }

            Result.success(
                committedRecord ?: PaymentRecord(
                    id = payRef.id,
                    customerUid = uid,
                    customerName = safeCustomerName,
                    providerUid = session.supplierUid,
                    providerName = safeContractorName,
                    projectId = safeProjectId,
                    quotationId = session.installmentPlanId,
                    installmentPlanId = session.installmentPlanId,
                    installmentIndex = session.installmentIndex,
                    description = payDescription,
                    amount = paidAmountFinal,
                    paymentMethod = safeMethod,
                    orderId = session.orderId,
                    transactionRef = resolvedTxRef,
                    razorpayOrderId = cleanRzpOrderId,
                    razorpayPaymentId = cleanRzpPayId,
                    razorpaySignature = cleanRzpSig,
                    signatureVerified = false,
                    verificationSource = verificationSource,
                    paymentMode = safePaymentMode,
                    paymentStatus = safePaymentStatusLabel,
                    mockTransactionId = safeMockTxId,
                    status = PaymentStatus.SUCCESS.name,
                    participantUids = participants
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(enrichPaymentPermissionError(e, OperationType.UPDATE, docPath))
        }
    }

    // --- DYNAMIC RAZORPAY QR CHECKOUT & DIRECT MATERIAL ORDERS ---

    private suspend fun savePendingCheckoutRecord(
        checkoutType: String,
        session: DynamicQrCheckoutSession,
        customerUid: String,
        customerName: String
    ) {
        val participants = listOf(customerUid, session.supplierUid).filter { it.isNotBlank() }.distinct()
        val lineMaps = session.lines.map { line ->
            mapOf(
                "materialId" to line.materialId,
                "productName" to line.productName,
                "category" to line.category,
                "unit" to line.unit,
                "unitPrice" to line.unitPrice,
                "baseUnitPrice" to line.baseUnitPrice,
                "discountPercent" to line.discountPercent,
                "quantity" to line.quantity,
                "lineTotal" to line.lineTotal
            )
        }
        val payload = mapOf(
            "checkoutType" to checkoutType,
            "orderId" to session.orderId,
            "orderNumber" to session.orderNumber,
            "customerUid" to customerUid,
            "customerName" to customerName.ifBlank { "Customer" }.take(80),
            "payeeUid" to session.supplierUid,
            "payeeName" to session.payeeName.ifBlank { "SmartBuild Partner" }.take(100),
            "projectId" to session.projectId.take(128),
            "projectName" to session.projectName.take(100),
            "quotationId" to (session.quotation?.id ?: session.installmentPlanId).take(128),
            "installmentPlanId" to session.installmentPlanId.take(128),
            "installmentIndex" to session.installmentIndex.coerceIn(0, 3),
            "installmentTitle" to session.installmentTitle.take(120),
            "deliveryAddress" to session.deliveryAddress.take(350),
            "notes" to session.notes.take(500),
            "lines" to lineMaps,
            "subtotal" to session.subtotal,
            "bulkDiscountAmount" to session.bulkDiscountAmount,
            "deliveryCharge" to session.deliveryCharge,
            "gstAmount" to session.gstAmount,
            "totalAmount" to session.totalAmount,
            "razorpayOrderId" to session.razorpayOrderId.take(128),
            "razorpayPaymentId" to session.razorpayPaymentId.take(128),
            "razorpaySignature" to session.razorpaySignature.take(256),
            "razorpayPaymentLinkId" to session.razorpayPaymentLinkId.take(128),
            "razorpayQrId" to session.razorpayQrId.take(128),
            "razorpayQrImageUrl" to session.razorpayQrImageUrl.take(500),
            "paymentLinkUrl" to session.paymentLinkUrl.take(500),
            "qrPayload" to session.qrPayload.take(1000),
            "liveApiBacked" to session.isLiveApiBacked,
            "status" to "PENDING",
            "failureReason" to "",
            "transactionRef" to "",
            "participantUids" to participants,
            "expiresAtEpochMs" to session.expiresAtEpochMs,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        runCatching {
            val docRef = db.collection("pending_checkouts").document(session.orderId)
            val existing = runCatching { docRef.get().await() }.getOrNull()
            if (existing?.exists() == true) {
                val existingStatus = existing.getString("status") ?: "PENDING"
                if (existingStatus != "PAID") {
                    if (existingStatus != "PENDING") {
                        docRef.update(
                            mapOf(
                                "status" to "PENDING",
                                "failureReason" to "",
                                "razorpayOrderId" to session.razorpayOrderId.take(128),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    }
                    docRef.update(
                        mapOf(
                            "status" to "PENDING",
                            "razorpayOrderId" to session.razorpayOrderId.take(128),
                            "paymentLinkUrl" to session.paymentLinkUrl.take(500),
                            "qrPayload" to session.qrPayload.take(1000),
                            "liveApiBacked" to session.isLiveApiBacked,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            } else {
                docRef.set(payload).await()
            }
        }.onFailure { err ->
            Log.w("SmartBuildRepository", "Could not persist pending_checkouts/${session.orderId}", err)
        }
    }

    suspend fun markCheckoutCancelled(session: DynamicQrCheckoutSession, reason: String = "Checkout dismissed by user") {
        runCatching {
            val uid = requireUserId()
            val pendingRef = db.collection("pending_checkouts").document(session.orderId)
            val snap = pendingRef.get().await()
            if (snap.exists() && snap.getString("customerUid") == uid && snap.getString("status") != "PAID") {
                pendingRef.update(
                    mapOf(
                        "status" to "CANCELLED",
                        "failureReason" to reason.trim().take(300),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        }
    }

    suspend fun prepareMaterialCheckoutSession(
        cartEntries: List<MaterialCartEntry>,
        deliveryAddress: String,
        project: ConstructionProject?,
        notes: String
    ): Result<DynamicQrCheckoutSession> {
        return try {
            val uid = requireUserId()
            require(cartEntries.isNotEmpty()) { "Your material cart is empty." }
            val cleanAddress = deliveryAddress.trim()
            require(cleanAddress.length >= 4) { "Please select or enter a valid delivery address." }
            val supplierUids = cartEntries.map { it.item.supplierUid }.distinct()
            require(supplierUids.size == 1) { "Checkout items per supplier separately so each order has its own tracking & receipt." }

            val supplierUid = supplierUids.first()
            val supplierProvSnap = runCatching { db.collection("providers").document(supplierUid).get().await() }.getOrNull()
            val configuredDeliveryCharge = supplierProvSnap?.getDouble("deliveryCharge")?.coerceAtLeast(0.0) ?: 0.0
            val freeDeliveryAbove = supplierProvSnap?.getDouble("freeDeliveryAbove")?.coerceAtLeast(0.0) ?: 0.0

            val authoritativeLines = mutableListOf<MaterialOrderLine>()
            val authoritativeEntries = mutableListOf<MaterialCartEntry>()
            var resolvedSupplierName = supplierProvSnap?.getString("name")?.takeIf { it.isNotBlank() }
                ?: cartEntries.first().item.supplierName.ifBlank { "Verified Supplier" }

            for (entry in cartEntries) {
                require(entry.quantity > 0) { "Quantity for ${entry.item.productName} must be at least 1." }
                val matSnap = db.collection("materials").document(entry.item.id).get().await()
                if (!matSnap.exists()) {
                    throw IllegalStateException("${entry.item.productName} is no longer available in catalog.")
                }
                val liveItem = matSnap.toObject(MaterialItem::class.java)
                    ?: throw IllegalStateException("Could not load ${entry.item.productName} details.")
                val hasStockField = matSnap.contains("stockQuantity")
                val liveStock = if (hasStockField) (matSnap.getLong("stockQuantity") ?: 0L) else 1000L
                val liveItemWithStock = liveItem.copy(id = matSnap.id, stockQuantity = liveStock)

                val qtyCheck = BulkMaterialCalculator.validateQuantity(liveItemWithStock, entry.quantity.toLong())
                if (!qtyCheck.isValid) {
                    throw IllegalStateException(qtyCheck.errorMessage ?: "Invalid quantity for ${liveItem.productName}.")
                }
                if (liveItem.supplierName.isNotBlank()) {
                    resolvedSupplierName = liveItem.supplierName
                }
                val linePricing = BulkMaterialCalculator.calculateLinePricing(liveItemWithStock, entry.quantity.toLong())
                authoritativeEntries += MaterialCartEntry(item = liveItemWithStock, quantity = entry.quantity)
                authoritativeLines += MaterialOrderLine(
                    materialId = matSnap.id,
                    productName = liveItem.productName,
                    category = liveItem.category,
                    unit = liveItem.unit,
                    unitPrice = linePricing.effectiveUnitPrice,
                    baseUnitPrice = linePricing.baseUnitPrice,
                    discountPercent = linePricing.discountPercent,
                    quantity = entry.quantity.toLong(),
                    lineTotal = linePricing.lineTotal
                )
            }

            val pricing = BulkMaterialCalculator.calculateCartPricingWithDelivery(
                entries = authoritativeEntries,
                configuredDeliveryCharge = configuredDeliveryCharge,
                freeDeliveryAbove = freeDeliveryAbove
            )
            require(pricing.totalAmount > 0.0) { "Total payable amount must be positive." }

            val orderId = db.collection("material_orders").document().id
            val orderNumber = MaterialOrderCalculator.generateOrderNumber(orderId)
            val nowMs = System.currentTimeMillis()
            val currentUser = auth.currentUser
            val userSnap = runCatching { db.collection("users").document(uid).get().await() }.getOrNull()
            val resolvedCustomerName = userSnap?.getString("fullName") ?: currentUser?.displayName.orEmpty()
            val healthRes = if (razorpayApi.hasBackendUrl) {
                razorpayApi.checkBackendHealth(fastProbe = true)
            } else {
                Result.failure(PaymentBackendUnreachableException(""))
            }
            val healthFailure = healthRes.exceptionOrNull()
            if (healthFailure != null &&
                healthFailure.message?.contains("Live Mode", ignoreCase = true) == true
            ) {
                throw healthFailure
            }
            val rzpRes = if (healthRes.isSuccess) {
                razorpayApi.createCheckoutResources(
                    orderId = orderId,
                    orderNumber = orderNumber,
                    amountInr = pricing.totalAmount,
                    description = "SmartBuild Material Order $orderNumber ($resolvedSupplierName)",
                    payeeName = resolvedSupplierName,
                    customerName = resolvedCustomerName,
                    customerEmail = userSnap?.getString("email") ?: currentUser?.email.orEmpty(),
                    customerPhone = userSnap?.getString("phone").orEmpty()
                )
            } else {
                Result.failure(healthFailure!!)
            }

            val rzpResources = rzpRes.getOrElse { err ->
                val isInfraFailure = err is PaymentBackendUnreachableException ||
                    (err is PaymentBackendResponseException && err.isInfrastructureOrProxyFailure())
                val allowDraftFallback = isInfraFailure || (
                    enableDemoMockPayments &&
                        (err !is PaymentBackendResponseException || err.httpCode !in setOf(400, 401, 403, 409))
                    )
                if (allowDraftFallback) {
                    val diag = if (isInfraFailure) "" else (err.message ?: "")
                    val draft = DynamicQrCheckoutSession(
                        sessionId = "qr_$nowMs",
                        orderId = orderId,
                        orderNumber = orderNumber,
                        title = "Material Order Checkout",
                        subtitle = "$resolvedSupplierName • ${authoritativeLines.size} item(s)",
                        payeeName = resolvedSupplierName,
                        supplierUid = supplierUid,
                        projectId = project?.id.orEmpty(),
                        projectName = project?.name.orEmpty(),
                        deliveryAddress = cleanAddress.take(350),
                        notes = notes.trim().take(500),
                        lines = authoritativeLines,
                        quotation = null,
                        subtotal = pricing.netMaterialSubtotal,
                        bulkDiscountAmount = pricing.bulkDiscountAmount,
                        deliveryCharge = pricing.deliveryCharge,
                        gstAmount = pricing.gstAmount,
                        totalAmount = pricing.totalAmount,
                        qrPayload = "",
                        paymentLinkUrl = "",
                        razorpayOrderId = "",
                        isLiveApiBacked = false,
                        isTestMode = true,
                        apiDiagnostic = diag,
                        createdAtEpochMs = nowMs,
                        expiresAtEpochMs = nowMs + MaterialOrderCalculator.QR_EXPIRY_DURATION_MS,
                        status = QrCheckoutStatus.PENDING
                    )
                    savePendingCheckoutRecord(
                        checkoutType = "MATERIAL",
                        session = draft,
                        customerUid = uid,
                        customerName = resolvedCustomerName
                    )
                    return Result.success(draft)
                }
                throw err
            }

            val session = DynamicQrCheckoutSession(
                sessionId = "qr_$nowMs",
                orderId = orderId,
                orderNumber = orderNumber,
                title = "Material Order Checkout",
                subtitle = "$resolvedSupplierName • ${authoritativeLines.size} item(s)",
                payeeName = resolvedSupplierName,
                supplierUid = supplierUid,
                projectId = project?.id.orEmpty(),
                projectName = project?.name.orEmpty(),
                deliveryAddress = cleanAddress.take(350),
                notes = notes.trim().take(500),
                lines = authoritativeLines,
                quotation = null,
                subtotal = pricing.netMaterialSubtotal,
                bulkDiscountAmount = pricing.bulkDiscountAmount,
                deliveryCharge = pricing.deliveryCharge,
                gstAmount = pricing.gstAmount,
                totalAmount = pricing.totalAmount,
                qrPayload = rzpResources.qrPayload,
                paymentLinkUrl = rzpResources.paymentLinkUrl,
                razorpayOrderId = rzpResources.razorpayOrderId,
                razorpayPaymentLinkId = rzpResources.paymentLinkId,
                razorpayQrId = rzpResources.qrCodeId,
                razorpayQrImageUrl = rzpResources.qrImageUrl,
                isLiveApiBacked = rzpResources.isLiveApiBacked,
                isTestMode = rzpResources.isTestMode,
                apiDiagnostic = rzpResources.diagnosticMessage,
                createdAtEpochMs = nowMs,
                expiresAtEpochMs = nowMs + MaterialOrderCalculator.QR_EXPIRY_DURATION_MS,
                status = QrCheckoutStatus.PENDING
            )

            savePendingCheckoutRecord(
                checkoutType = "MATERIAL",
                session = session,
                customerUid = uid,
                customerName = resolvedCustomerName
            )

            Result.success(session)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(enrichPaymentPermissionError(e, OperationType.GET, "materials"))
        }
    }

    suspend fun prepareQuotationCheckoutSession(quotation: Quotation): Result<DynamicQrCheckoutSession> {
        return try {
            val uid = requireUserId()
            val quoteSnap = db.collection("quotations").document(quotation.id).get().await()
            if (!quoteSnap.exists()) {
                throw IllegalStateException("Quotation could not be found.")
            }
            val ownerUid = quoteSnap.getString("customerUid") ?: ""
            if (ownerUid != uid) {
                throw SecurityException("Only the project customer can pay this quotation.")
            }
            val currentStatus = quoteSnap.getString("status") ?: QuotationStatus.PENDING.name
            if (currentStatus == QuotationStatus.PAID.name) {
                throw IllegalStateException("This quotation has already been paid.")
            }
            if (currentStatus != QuotationStatus.ACCEPTED.name) {
                throw IllegalStateException("Only accepted quotations can be paid.")
            }
            val planSnap = runCatching { db.collection("installment_plans").document(quotation.id).get().await() }.getOrNull()
            if (planSnap?.exists() == true && (planSnap.getDouble("paidAmount") ?: 0.0) > 0.0) {
                throw IllegalStateException("Installments have already started for this quotation. Please pay via your installment schedule.")
            }
            val authoritativePrice = MaterialOrderCalculator.roundToPaise(
                quoteSnap.getDouble("quotedPrice") ?: quotation.quotedPrice
            )
            require(authoritativePrice > 0.0) { "Payable amount must be positive." }

            val orderId = db.collection("payments").document().id
            val orderNumber = MaterialOrderCalculator.generateOrderNumber(orderId)
            val nowMs = System.currentTimeMillis()
            val currentUser = auth.currentUser
            val userSnap = runCatching { db.collection("users").document(uid).get().await() }.getOrNull()
            val resolvedCustomerName = userSnap?.getString("fullName") ?: quotation.customerName
            val healthRes = if (razorpayApi.hasBackendUrl) {
                razorpayApi.checkBackendHealth(fastProbe = true)
            } else {
                Result.failure(PaymentBackendUnreachableException(""))
            }
            val healthFailure = healthRes.exceptionOrNull()
            if (healthFailure != null &&
                healthFailure.message?.contains("Live Mode", ignoreCase = true) == true
            ) {
                throw healthFailure
            }
            val rzpRes = if (healthRes.isSuccess) {
                razorpayApi.createCheckoutResources(
                    orderId = orderId,
                    orderNumber = orderNumber,
                    amountInr = authoritativePrice,
                    description = "SmartBuild Quotation $orderNumber (${quotation.projectName})",
                    payeeName = quotation.providerName,
                    customerName = resolvedCustomerName,
                    customerEmail = userSnap?.getString("email") ?: currentUser?.email.orEmpty(),
                    customerPhone = userSnap?.getString("phone").orEmpty()
                )
            } else {
                Result.failure(healthFailure!!)
            }

            val rzpResources = rzpRes.getOrElse { err ->
                val isInfraFailure = err is PaymentBackendUnreachableException ||
                    (err is PaymentBackendResponseException && err.isInfrastructureOrProxyFailure())
                val allowDraftFallback = isInfraFailure || (
                    enableDemoMockPayments &&
                        (err !is PaymentBackendResponseException || err.httpCode !in setOf(400, 401, 403, 409))
                    )
                if (allowDraftFallback) {
                    val diag = if (isInfraFailure) "" else (err.message ?: "")
                    val draft = DynamicQrCheckoutSession(
                        sessionId = "qr_$nowMs",
                        orderId = orderId,
                        orderNumber = orderNumber,
                        title = "Quotation Checkout",
                        subtitle = "${quotation.providerName} • ${quotation.projectName}",
                        payeeName = quotation.providerName,
                        supplierUid = quotation.providerUid,
                        projectId = quotation.projectId,
                        projectName = quotation.projectName,
                        quotation = quotation.copy(quotedPrice = authoritativePrice),
                        subtotal = authoritativePrice,
                        gstAmount = 0.0,
                        totalAmount = authoritativePrice,
                        qrPayload = "",
                        paymentLinkUrl = "",
                        razorpayOrderId = "",
                        isLiveApiBacked = false,
                        isTestMode = true,
                        apiDiagnostic = diag,
                        createdAtEpochMs = nowMs,
                        expiresAtEpochMs = nowMs + MaterialOrderCalculator.QR_EXPIRY_DURATION_MS,
                        status = QrCheckoutStatus.PENDING
                    )
                    savePendingCheckoutRecord(
                        checkoutType = "QUOTATION",
                        session = draft,
                        customerUid = uid,
                        customerName = resolvedCustomerName
                    )
                    return Result.success(draft)
                }
                throw err
            }

            val session = DynamicQrCheckoutSession(
                sessionId = "qr_$nowMs",
                orderId = orderId,
                orderNumber = orderNumber,
                title = "Quotation Checkout",
                subtitle = "${quotation.providerName} • ${quotation.projectName}",
                payeeName = quotation.providerName,
                supplierUid = quotation.providerUid,
                projectId = quotation.projectId,
                projectName = quotation.projectName,
                quotation = quotation.copy(quotedPrice = authoritativePrice),
                subtotal = authoritativePrice,
                gstAmount = 0.0,
                totalAmount = authoritativePrice,
                qrPayload = rzpResources.qrPayload,
                paymentLinkUrl = rzpResources.paymentLinkUrl,
                razorpayOrderId = rzpResources.razorpayOrderId,
                razorpayPaymentLinkId = rzpResources.paymentLinkId,
                razorpayQrId = rzpResources.qrCodeId,
                razorpayQrImageUrl = rzpResources.qrImageUrl,
                isLiveApiBacked = rzpResources.isLiveApiBacked,
                isTestMode = rzpResources.isTestMode,
                apiDiagnostic = rzpResources.diagnosticMessage,
                createdAtEpochMs = nowMs,
                expiresAtEpochMs = nowMs + MaterialOrderCalculator.QR_EXPIRY_DURATION_MS,
                status = QrCheckoutStatus.PENDING
            )

            savePendingCheckoutRecord(
                checkoutType = "QUOTATION",
                session = session,
                customerUid = uid,
                customerName = resolvedCustomerName
            )

            Result.success(session)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(enrichPaymentPermissionError(e, OperationType.GET, "quotations/${quotation.id}"))
        }
    }

    /**
     * Verifies `/health` and either reuses the existing Razorpay Test Mode order ID on this session
     * or creates a genuine Razorpay Test Order via `POST /api/razorpay/orders` for external browser checkout.
     */
    suspend fun ensureRazorpayOrderForSession(session: DynamicQrCheckoutSession): Result<DynamicQrCheckoutSession> {
        return try {
            razorpayApi.checkBackendHealth().getOrThrow()

            if (session.hasRazorpayPaymentLink && session.hasDirectPaymentUrl) {
                val updated = session.copy(
                    isLiveApiBacked = true,
                    apiDiagnostic = "Razorpay Test Payment Link ${session.razorpayPaymentLinkId} ready."
                )
                return Result.success(updated)
            }

            if (session.hasRazorpayOrder) {
                if (session.hasDirectPaymentUrl && !session.paymentLinkUrl.contains("/checkout")) {
                    return Result.success(
                        session.copy(
                            isLiveApiBacked = true,
                            apiDiagnostic = "Razorpay Test Checkout ${session.razorpayPaymentLinkId.ifBlank { session.razorpayOrderId }} ready."
                        )
                    )
                }
                val rebuiltUrl = razorpayApi.buildHostedCheckoutUrl(
                    baseCheckoutUrl = "${razorpayApi.cleanBackendUrl}/checkout",
                    razorpayOrderId = session.razorpayOrderId,
                    smartBuildOrderId = session.orderId,
                    orderNumber = session.orderNumber,
                    title = "${session.title} • ${session.subtitle}",
                    payeeName = session.payeeName,
                    installmentIndex = session.installmentIndex,
                    customerName = auth.currentUser?.displayName.orEmpty(),
                    customerEmail = auth.currentUser?.email.orEmpty(),
                    customerPhone = ""
                )
                val updated = session.copy(
                    paymentLinkUrl = rebuiltUrl,
                    qrPayload = rebuiltUrl,
                    isLiveApiBacked = true,
                    apiDiagnostic = "Razorpay Test Order ${session.razorpayOrderId} ready."
                )
                return Result.success(updated)
            }

            val uid = requireUserId()
            val currentUser = auth.currentUser
            val userSnap = runCatching { db.collection("users").document(uid).get().await() }.getOrNull()
            val resolvedCustomerName = userSnap?.getString("fullName") ?: currentUser?.displayName.orEmpty()
            val description = when {
                session.isInstallment -> "SmartBuild Installment #${session.installmentIndex} (${session.projectName.ifBlank { session.orderNumber }})"
                session.isMaterialOrder -> "SmartBuild Material Order ${session.orderNumber} (${session.payeeName})"
                else -> "SmartBuild Quotation ${session.orderNumber} (${session.projectName.ifBlank { session.payeeName }})"
            }
            val rzpResources = razorpayApi.createCheckoutResources(
                orderId = session.orderId,
                orderNumber = session.orderNumber,
                amountInr = session.totalAmount,
                description = description,
                payeeName = session.payeeName,
                installmentIndex = session.installmentIndex,
                customerName = resolvedCustomerName,
                customerEmail = userSnap?.getString("email") ?: currentUser?.email.orEmpty(),
                customerPhone = userSnap?.getString("phone").orEmpty()
            ).getOrThrow()

            val updatedSession = session.copy(
                qrPayload = rzpResources.qrPayload,
                paymentLinkUrl = rzpResources.paymentLinkUrl,
                razorpayOrderId = rzpResources.razorpayOrderId,
                razorpayPaymentLinkId = rzpResources.paymentLinkId,
                razorpayPaymentLinkReferenceId = rzpResources.referenceId,
                razorpayQrId = rzpResources.qrCodeId,
                razorpayQrImageUrl = rzpResources.qrImageUrl,
                isLiveApiBacked = true,
                isTestMode = rzpResources.isTestMode,
                apiDiagnostic = rzpResources.diagnosticMessage
            )

            val checkoutType = when {
                updatedSession.isInstallment -> "INSTALLMENT"
                updatedSession.isMaterialOrder -> "MATERIAL"
                else -> "QUOTATION"
            }
            savePendingCheckoutRecord(
                checkoutType = checkoutType,
                session = updatedSession,
                customerUid = uid,
                customerName = resolvedCustomerName
            )

            Result.success(updatedSession)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Executes the debug/demo mock payment workflow via `POST /api/payments/mock-success`,
     * commits `paymentMode: "MOCK"` and `paymentStatus: "SIMULATED_SUCCESS"` in Firestore,
     * and refreshes the order/payment state via `GET /api/payments/status`.
     * Never invokes Razorpay APIs or requires Razorpay credentials.
     */
    suspend fun executeMockDemoPayment(
        session: DynamicQrCheckoutSession,
        customerName: String
    ): Result<MockDemoPaymentOutcome> {
        val acquiredLock = inFlightPaymentOrderIds.add(session.orderId)
        if (!acquiredLock) {
            return Result.failure(
                IllegalStateException("Demo payment is already in progress for Order ${session.orderNumber}.")
            )
        }
        return try {
            if (!enableDemoMockPayments) {
                return Result.failure(SecurityException("Demo mock payments are disabled outside debug builds."))
            }
            val uid = requireUserId()
            val safeCustomerName = customerName.ifBlank { auth.currentUser?.displayName.orEmpty() }.ifBlank { "Customer" }

            val pendingDocRef = db.collection("pending_checkouts").document(session.orderId)
            val existingPending = runCatching { pendingDocRef.get().await() }.getOrNull()
            if (existingPending?.exists() != true) {
                val checkoutType = when {
                    session.isInstallment -> "INSTALLMENT"
                    session.isMaterialOrder -> "MATERIAL"
                    else -> "QUOTATION"
                }
                savePendingCheckoutRecord(
                    checkoutType = checkoutType,
                    session = session,
                    customerUid = uid,
                    customerName = safeCustomerName
                )
            }

            val backendRes = if (razorpayApi.hasBackendUrl) {
                razorpayApi.executeMockPayment(
                    orderId = session.orderId,
                    installmentIndex = session.installmentIndex
                )
            } else {
                Result.failure(PaymentBackendUnreachableException(""))
            }

            val backendFailure = backendRes.exceptionOrNull()
            val canFallbackToDirectFirestore = backendFailure is PaymentBackendUnreachableException ||
                (backendFailure is PaymentBackendResponseException && backendFailure.isInfrastructureOrProxyFailure())
            if (backendFailure != null && !canFallbackToDirectFirestore) {
                return Result.failure(backendFailure)
            }

            if (backendRes.isSuccess) {
                val mockResult = backendRes.getOrThrow()
                if (!mockResult.firestoreUpdated && !mockResult.alreadyProcessed) {
                    throw IllegalStateException("Backend could not update SmartBuild Firestore database.")
                }

                val refreshedBackendStatus = razorpayApi.fetchBackendPaymentStatus(session.orderId).getOrNull()
                val paySnap = runCatching { db.collection("payments").document(session.orderId).get().await() }.getOrNull()
                val orderSnap = if (session.isMaterialOrder) {
                    runCatching { db.collection("material_orders").document(session.orderId).get().await() }.getOrNull()
                } else {
                    null
                }
                if (session.isInstallment && session.installmentPlanId.isNotBlank()) {
                    runCatching { db.collection("installment_plans").document(session.installmentPlanId).get().await() }
                }

                val txId = refreshedBackendStatus?.mockTransactionId?.ifBlank { mockResult.mockTransactionId }
                    ?: mockResult.mockTransactionId
                val effectiveAmount = refreshedBackendStatus?.amountInr?.takeIf { it > 0.0 }
                    ?: mockResult.amountInr.takeIf { it > 0.0 }
                    ?: session.totalAmount
                val effectiveMode = refreshedBackendStatus?.paymentMode?.ifBlank { mockResult.paymentMode }
                    ?: mockResult.paymentMode.ifBlank { "MOCK" }
                val effectivePayStatus = refreshedBackendStatus?.paymentStatus?.ifBlank { mockResult.paymentStatus }
                    ?: mockResult.paymentStatus.ifBlank { "SIMULATED_SUCCESS" }

                val paymentRecord = paySnap?.takeIf { it.exists() }
                    ?.toObject(PaymentRecord::class.java)
                    ?.copy(id = paySnap.id)
                    ?: PaymentRecord(
                        id = session.orderId,
                        customerUid = uid,
                        customerName = safeCustomerName,
                        providerUid = session.supplierUid,
                        providerName = session.payeeName,
                        projectId = session.projectId.ifBlank { if (session.isMaterialOrder) "DIRECT_MATERIAL_ORDER" else "DIRECT_QUOTATION" },
                        quotationId = session.quotation?.id ?: session.installmentPlanId.ifBlank { "DIRECT_MATERIAL_ORDER" },
                        installmentPlanId = session.installmentPlanId,
                        installmentIndex = session.installmentIndex,
                        description = session.title.ifBlank { "Demo Payment ${session.orderNumber}" },
                        amount = effectiveAmount,
                        paymentMethod = "MOCK_DEMO",
                        orderId = session.orderId,
                        transactionRef = txId,
                        signatureVerified = false,
                        verificationSource = "MOCK_DEMO_BACKEND",
                        paymentMode = effectiveMode,
                        paymentStatus = effectivePayStatus,
                        mockTransactionId = txId,
                        status = PaymentStatus.SUCCESS.name,
                        participantUids = listOf(uid, session.supplierUid).filter { it.isNotBlank() }.distinct()
                    )

                val materialOrder = if (session.isMaterialOrder) {
                    orderSnap?.takeIf { it.exists() }
                        ?.toObject(MaterialOrder::class.java)
                        ?.copy(id = orderSnap.id)
                        ?: MaterialOrder(
                            id = session.orderId,
                            orderNumber = session.orderNumber,
                            customerUid = uid,
                            customerName = safeCustomerName,
                            supplierUid = session.supplierUid,
                            supplierName = session.payeeName,
                            projectId = session.projectId,
                            projectName = session.projectName,
                            deliveryAddress = session.deliveryAddress,
                            notes = session.notes,
                            items = session.lines,
                            subtotal = session.subtotal,
                            bulkDiscountAmount = session.bulkDiscountAmount,
                            deliveryCharge = session.deliveryCharge,
                            gstAmount = session.gstAmount,
                            totalAmount = effectiveAmount,
                            paymentId = session.orderId,
                            transactionRef = txId,
                            paymentMode = effectiveMode,
                            mockTransactionId = txId,
                            paymentStatus = effectivePayStatus,
                            orderStatus = refreshedBackendStatus?.orderStatus?.ifBlank { OrderStatus.PAYMENT_CONFIRMED.name }
                                ?: OrderStatus.PAYMENT_CONFIRMED.name,
                            participantUids = listOf(uid, session.supplierUid).filter { it.isNotBlank() }.distinct()
                        )
                } else null

                if (!mockResult.alreadyProcessed && !mockResult.duplicatePrevented && session.projectId.isNotBlank()) {
                    runCatching {
                        val projSnap = db.collection("projects").document(session.projectId).get().await()
                        if (projSnap.exists()) {
                            val participants = listOf(uid, session.supplierUid).filter { it.isNotBlank() }.distinct()
                            db.collection("projects").document(session.projectId).collection("timeline").document().set(
                                mapOf(
                                    "projectId" to session.projectId,
                                    "title" to "Demo Payment Confirmed (${session.orderNumber})",
                                    "description" to "Mock payment ${MaterialOrderCalculator.formatInr(effectiveAmount)} confirmed (Txn: $txId).",
                                    "actorUid" to uid,
                                    "actorName" to safeCustomerName,
                                    "actorRole" to UserRole.CUSTOMER.name,
                                    "participantUids" to participants,
                                    "createdAt" to FieldValue.serverTimestamp()
                                )
                            ).await()
                        }
                    }
                }

                return Result.success(
                    MockDemoPaymentOutcome(
                        mockResult = mockResult,
                        backendStatus = refreshedBackendStatus,
                        paymentRecord = paymentRecord,
                        materialOrder = materialOrder
                    )
                )
            }

            // Direct in-app Firestore Demo commit when no external verifier server is reachable
            val existingPaySnap = runCatching { db.collection("payments").document(session.orderId).get().await() }.getOrNull()
            val alreadyProcessed = existingPaySnap?.exists() == true &&
                existingPaySnap.getString("status") == PaymentStatus.SUCCESS.name
            val nowMs = System.currentTimeMillis()
            val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date(nowMs))

            if (alreadyProcessed) {
                val existingPay = existingPaySnap?.toObject(PaymentRecord::class.java)?.copy(id = existingPaySnap.id)
                    ?: throw IllegalStateException("Existing payment could not be decoded.")
                val existingOrder = if (session.isMaterialOrder) {
                    runCatching {
                        db.collection("material_orders").document(session.orderId).get().await()
                            .toObject(MaterialOrder::class.java)?.copy(id = session.orderId)
                    }.getOrNull()
                } else null
                val txId = existingPay.mockTransactionId.ifBlank { existingPay.transactionRef }
                val checkoutType = when {
                    session.isMaterialOrder -> "MATERIAL"
                    session.isInstallment -> "INSTALLMENT"
                    else -> "QUOTATION"
                }
                val mockOutcome = MockPaymentResult(
                    success = true,
                    verified = true,
                    orderId = session.orderId,
                    orderNumber = session.orderNumber,
                    checkoutType = checkoutType,
                    amountInr = existingPay.amount,
                    amountPaise = MaterialOrderCalculator.toPaise(existingPay.amount),
                    mockTransactionId = txId,
                    transactionRef = txId,
                    paymentMode = existingPay.paymentMode.ifBlank { "MOCK" },
                    paymentStatus = existingPay.paymentStatus.ifBlank { "SIMULATED_SUCCESS" },
                    timestampIso = isoFormat,
                    timestampEpochMs = nowMs,
                    firestoreUpdated = false,
                    alreadyProcessed = true,
                    duplicatePrevented = true,
                    message = "Payment already processed for Order ${session.orderNumber}."
                )
                return Result.success(
                    MockDemoPaymentOutcome(
                        mockResult = mockOutcome,
                        backendStatus = null,
                        paymentRecord = existingPay,
                        materialOrder = existingOrder
                    )
                )
            }

            val txId = "mock_txn_${nowMs}_${session.orderId.takeLast(6)}"
            val (committedPay, committedOrder, checkoutType) = when {
                session.isMaterialOrder -> {
                    val pair = confirmMaterialOrderPayment(
                        session = session,
                        customerName = safeCustomerName,
                        simulateSuccess = true,
                        transactionRefInput = txId,
                        verifiedViaRazorpayApi = false,
                        verifiedViaBackendFirestoreUpdated = false,
                        idempotentRecovery = false,
                        razorpayOrderId = "",
                        razorpayPaymentId = "",
                        razorpaySignature = "",
                        signatureVerified = false,
                        verificationSource = "MOCK_DEMO_IN_APP",
                        paymentStatusOverride = PaymentStatus.SUCCESS,
                        allowDirectInAppCommit = true,
                        paymentModeOverride = "MOCK",
                        paymentStatusLabelOverride = "SIMULATED_SUCCESS",
                        mockTransactionIdOverride = txId
                    ).getOrThrow()
                    Triple(pair.first, pair.second, "MATERIAL")
                }
                session.isInstallment -> {
                    val rec = confirmInstallmentPayment(
                        session = session,
                        customerName = safeCustomerName,
                        simulateSuccess = true,
                        transactionRefInput = txId,
                        verifiedViaRazorpayApi = false,
                        verifiedViaBackendFirestoreUpdated = false,
                        idempotentRecovery = false,
                        razorpayOrderId = "",
                        razorpayPaymentId = "",
                        razorpaySignature = "",
                        signatureVerified = false,
                        verificationSource = "MOCK_DEMO_IN_APP",
                        paymentStatusOverride = PaymentStatus.SUCCESS,
                        allowDirectInAppCommit = true,
                        paymentModeOverride = "MOCK",
                        paymentStatusLabelOverride = "SIMULATED_SUCCESS",
                        mockTransactionIdOverride = txId
                    ).getOrThrow()
                    Triple(rec, null, "INSTALLMENT")
                }
                else -> {
                    val quotation = session.quotation ?: throw IllegalStateException("Quotation details missing.")
                    val rec = processQuotationPayment(
                        quotation = quotation,
                        paymentMethod = "MOCK_DEMO",
                        simulateSuccess = true,
                        transactionRefInput = txId,
                        orderIdOverride = session.orderId,
                        idempotentRecovery = false,
                        verifiedViaBackendFirestoreUpdated = false,
                        razorpayOrderId = "",
                        razorpayPaymentId = "",
                        razorpaySignature = "",
                        signatureVerified = false,
                        verificationSource = "MOCK_DEMO_IN_APP",
                        paymentStatusOverride = PaymentStatus.SUCCESS,
                        allowDirectInAppCommit = true,
                        paymentModeOverride = "MOCK",
                        paymentStatusLabelOverride = "SIMULATED_SUCCESS",
                        mockTransactionIdOverride = txId
                    ).getOrThrow()
                    Triple(rec, null, "QUOTATION")
                }
            }

            val mockResult = MockPaymentResult(
                success = true,
                verified = true,
                orderId = session.orderId,
                orderNumber = session.orderNumber,
                checkoutType = checkoutType,
                amountInr = committedPay.amount,
                amountPaise = MaterialOrderCalculator.toPaise(committedPay.amount),
                mockTransactionId = txId,
                transactionRef = txId,
                paymentMode = "MOCK",
                paymentStatus = "SIMULATED_SUCCESS",
                timestampIso = isoFormat,
                timestampEpochMs = nowMs,
                firestoreUpdated = true,
                alreadyProcessed = false,
                duplicatePrevented = false,
                message = "Demo payment confirmed for Order ${session.orderNumber}"
            )
            Result.success(
                MockDemoPaymentOutcome(
                    mockResult = mockResult,
                    backendStatus = null,
                    paymentRecord = committedPay,
                    materialOrder = committedOrder
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            inFlightPaymentOrderIds.remove(session.orderId)
        }
    }

    suspend fun verifyRazorpayCheckoutPayment(
        session: DynamicQrCheckoutSession,
        knownPaymentId: String = ""
    ): Result<RazorpayVerificationResult> {
        return razorpayApi.verifyPaymentStatus(
            razorpayOrderId = session.razorpayOrderId,
            paymentLinkId = session.razorpayPaymentLinkId,
            qrCodeId = session.razorpayQrId,
            expectedAmountPaise = MaterialOrderCalculator.toPaise(session.totalAmount),
            knownPaymentId = knownPaymentId,
            smartBuildOrderId = session.orderId
        )
    }

    suspend fun verifyRazorpaySdkResponse(
        session: DynamicQrCheckoutSession,
        razorpayOrderId: String,
        razorpayPaymentId: String,
        razorpaySignature: String,
        paymentLinkId: String = "",
        paymentLinkReferenceId: String = "",
        paymentLinkStatus: String = ""
    ): Result<RazorpayVerificationResult> {
        val effectiveOrderId = razorpayOrderId.trim().ifBlank { session.razorpayOrderId }
        val effectiveLinkId = paymentLinkId.trim().ifBlank { session.razorpayPaymentLinkId }
        val effectiveLinkRefId = paymentLinkReferenceId.trim().ifBlank { session.razorpayPaymentLinkReferenceId }
        return razorpayApi.verifyCheckoutPayment(
            razorpayOrderId = effectiveOrderId,
            razorpayPaymentId = razorpayPaymentId,
            razorpaySignature = razorpaySignature,
            expectedAmountPaise = MaterialOrderCalculator.toPaise(session.totalAmount),
            smartBuildOrderId = session.orderId,
            paymentLinkId = effectiveLinkId,
            paymentLinkReferenceId = effectiveLinkRefId,
            paymentLinkStatus = paymentLinkStatus
        )
    }

    suspend fun findPendingCheckoutByRazorpayOrderId(
        customerUid: String,
        razorpayOrderId: String,
        smartBuildOrderId: String = "",
        paymentLinkId: String = ""
    ): DynamicQrCheckoutSession? {
        return try {
            val uid = requireUserId()
            if (customerUid != uid) return null

            val cleanSbOrderId = smartBuildOrderId.trim()
            val cleanRzpOrderId = razorpayOrderId.trim()
            val cleanLinkId = paymentLinkId.trim()
            val matchedDoc = if (cleanSbOrderId.isNotBlank()) {
                val direct = runCatching { db.collection("pending_checkouts").document(cleanSbOrderId).get().await() }.getOrNull()
                if (direct?.exists() == true && direct.getString("customerUid") == uid) direct else null
            } else null

            val pendingObj = matchedDoc?.toObject(PendingCheckoutSession::class.java)?.copy(id = matchedDoc.id)
                ?: run {
                    if (cleanRzpOrderId.isBlank() && cleanLinkId.isBlank()) return null
                    val snap = db.collection("pending_checkouts")
                        .whereArrayContains("participantUids", uid)
                        .get()
                        .await()
                    snap.documents
                        .mapNotNull { doc -> doc.toObject(PendingCheckoutSession::class.java)?.copy(id = doc.id) }
                        .firstOrNull {
                            it.customerUid == uid &&
                                ((cleanRzpOrderId.isNotBlank() && it.razorpayOrderId == cleanRzpOrderId) ||
                                    (cleanLinkId.isNotBlank() && it.razorpayPaymentLinkId == cleanLinkId))
                        }
                }
                ?: return null

            pendingCheckoutToSession(pendingObj)
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun pendingCheckoutToSession(pending: PendingCheckoutSession): DynamicQrCheckoutSession {
        val quotationObj = if (pending.quotationId.isNotBlank() && pending.quotationId != "DIRECT_MATERIAL_ORDER") {
            runCatching {
                db.collection("quotations").document(pending.quotationId).get().await()
                    .toObject(Quotation::class.java)?.copy(id = pending.quotationId)
            }.getOrNull() ?: Quotation(
                id = pending.quotationId,
                projectId = pending.projectId,
                projectName = pending.projectName,
                customerUid = pending.customerUid,
                customerName = pending.customerName,
                providerUid = pending.payeeUid,
                providerName = pending.payeeName,
                providerType = UserRole.CONTRACTOR.name,
                quotedPrice = pending.totalAmount,
                status = QuotationStatus.ACCEPTED.name
            )
        } else null

        val checkoutTitle = when (pending.checkoutType) {
            "INSTALLMENT" -> "Construction Installment #${pending.installmentIndex}"
            "MATERIAL" -> "Material Order Checkout"
            else -> "Quotation Checkout"
        }
        val uiStatus = when (pending.status) {
            "PAID" -> QrCheckoutStatus.SUCCESS
            "CANCELLED" -> QrCheckoutStatus.CANCELLED
            "FAILED" -> QrCheckoutStatus.FAILED
            "EXPIRED" -> QrCheckoutStatus.EXPIRED
            else -> QrCheckoutStatus.PENDING
        }

        return DynamicQrCheckoutSession(
            sessionId = "rec_${pending.orderId}",
            orderId = pending.orderId,
            orderNumber = pending.orderNumber,
            title = checkoutTitle,
            subtitle = pending.payeeName,
            payeeName = pending.payeeName,
            supplierUid = pending.payeeUid,
            projectId = pending.projectId,
            projectName = pending.projectName,
            deliveryAddress = pending.deliveryAddress,
            notes = pending.notes,
            lines = pending.lines,
            quotation = quotationObj,
            installmentPlanId = pending.installmentPlanId,
            installmentIndex = pending.installmentIndex,
            installmentTitle = pending.installmentTitle,
            subtotal = pending.subtotal,
            bulkDiscountAmount = pending.bulkDiscountAmount,
            deliveryCharge = pending.deliveryCharge,
            gstAmount = pending.gstAmount,
            totalAmount = pending.totalAmount,
            qrPayload = if (RazorpayBackendConfig.isStalePrivateOrLocalUrl(pending.qrPayload)) {
                RazorpayBackendConfig.rewriteCheckoutUrlToAuthoritativePublic(pending.qrPayload)
            } else {
                pending.qrPayload
            },
            paymentLinkUrl = if (RazorpayBackendConfig.isStalePrivateOrLocalUrl(pending.paymentLinkUrl)) {
                RazorpayBackendConfig.rewriteCheckoutUrlToAuthoritativePublic(pending.paymentLinkUrl)
            } else {
                pending.paymentLinkUrl
            },
            razorpayOrderId = pending.razorpayOrderId,
            razorpayPaymentId = pending.razorpayPaymentId,
            razorpaySignature = pending.razorpaySignature,
            razorpayPaymentLinkId = pending.razorpayPaymentLinkId,
            razorpayQrId = pending.razorpayQrId,
            razorpayQrImageUrl = pending.razorpayQrImageUrl,
            isLiveApiBacked = pending.liveApiBacked,
            isTestMode = true,
            createdAtEpochMs = System.currentTimeMillis(),
            expiresAtEpochMs = pending.expiresAtEpochMs.takeIf { it > 0L }
                ?: (System.currentTimeMillis() + MaterialOrderCalculator.QR_EXPIRY_DURATION_MS),
            status = uiStatus,
            statusMessage = pending.failureReason
        )
    }

    suspend fun confirmMaterialOrderPayment(
        session: DynamicQrCheckoutSession,
        customerName: String,
        simulateSuccess: Boolean = true,
        transactionRefInput: String = "",
        verifiedViaRazorpayApi: Boolean = false,
        verifiedViaBackendFirestoreUpdated: Boolean = false,
        idempotentRecovery: Boolean = false,
        razorpayOrderId: String = session.razorpayOrderId,
        razorpayPaymentId: String = session.razorpayPaymentId,
        razorpaySignature: String = session.razorpaySignature,
        signatureVerified: Boolean = false,
        verificationSource: String = "",
        paymentStatusOverride: PaymentStatus? = null,
        failureReason: String = "",
        allowDirectInAppCommit: Boolean = false,
        paymentModeOverride: String = "RAZORPAY",
        paymentStatusLabelOverride: String = "SUCCESS",
        mockTransactionIdOverride: String = ""
    ): Result<Pair<PaymentRecord, MaterialOrder?>> {
        val docPath = "material_orders/${session.orderId}"
        return try {
            val uid = requireUserId()
            require(session.isMaterialOrder && session.lines.isNotEmpty()) { "Invalid material checkout session." }
            val targetStatus = paymentStatusOverride ?: if (simulateSuccess) PaymentStatus.SUCCESS else PaymentStatus.FAILED
            val isPaidSuccess = targetStatus == PaymentStatus.SUCCESS
            if (isPaidSuccess && !verifiedViaRazorpayApi && !signatureVerified && (!allowDirectInAppCommit || verificationSource.isBlank())) {
                throw SecurityException("Material order cannot be marked PAID without Razorpay backend verification.")
            }

            val safeCustomerName = customerName.ifBlank { "Customer" }.take(80)
            val safeSupplierName = session.payeeName.ifBlank { "Verified Supplier" }.take(100)
            val cleanRzpOrderId = razorpayOrderId.trim().take(128)
            val cleanRzpPayId = razorpayPaymentId.trim().take(128)
            val cleanRzpSig = razorpaySignature.trim().take(256)
            val safePaymentMode = paymentModeOverride.trim().uppercase().takeIf { it in listOf("RAZORPAY", "MOCK") } ?: "RAZORPAY"
            val safePaymentStatusLabel = paymentStatusLabelOverride.trim().uppercase()
                .takeIf { it in listOf("SUCCESS", "SIMULATED_SUCCESS") } ?: "SUCCESS"
            val safeMockTxId = mockTransactionIdOverride.trim().take(128)
            val safeTxRef = safeMockTxId.ifBlank { cleanRzpPayId }.ifBlank { transactionRefInput.trim() }
                .takeIf { it.isNotBlank() }?.take(80)
                ?: "rzp_mat_${targetStatus.name.lowercase()}_${session.orderId.take(8)}"
            val participants = listOf(uid, session.supplierUid).filter { it.isNotBlank() }.distinct()
            val payDescription = "Material Order ${session.orderNumber} (${session.lines.size} items)".take(300)
            val payMethodUsed = when {
                safePaymentMode == "MOCK" -> "MOCK_DEMO"
                signatureVerified -> "RAZORPAY_TEST_CHECKOUT"
                verifiedViaRazorpayApi -> "RAZORPAY_API"
                else -> "RAZORPAY_TEST"
            }
            val payRef = db.collection("payments").document(session.orderId)
            val pendingRef = db.collection("pending_checkouts").document(session.orderId)

            if (!isPaidSuccess) {
                val pendingStatus = when (targetStatus) {
                    PaymentStatus.CANCELLED -> "CANCELLED"
                    PaymentStatus.EXPIRED -> "EXPIRED"
                    PaymentStatus.PENDING -> "PENDING"
                    else -> "FAILED"
                }
                db.runTransaction { tx ->
                    val existingPaySnap = tx.get(payRef)
                    val pendingSnap = tx.get(pendingRef)
                    if (existingPaySnap.exists() && existingPaySnap.getString("status") == PaymentStatus.SUCCESS.name) {
                        return@runTransaction null
                    }
                    if (existingPaySnap.exists()) {
                        tx.update(
                            payRef,
                            mapOf(
                                "status" to targetStatus.name,
                                "transactionRef" to safeTxRef,
                                "razorpayOrderId" to cleanRzpOrderId,
                                "razorpayPaymentId" to cleanRzpPayId,
                                "razorpaySignature" to cleanRzpSig,
                                "signatureVerified" to false,
                                "verificationSource" to verificationSource.take(80),
                                "paymentMethod" to payMethodUsed,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    } else {
                        tx.set(
                            payRef,
                            mapOf(
                                "customerUid" to uid,
                                "customerName" to safeCustomerName,
                                "providerUid" to session.supplierUid,
                                "providerName" to safeSupplierName,
                                "projectId" to session.projectId.ifBlank { "DIRECT_MATERIAL_ORDER" },
                                "quotationId" to "DIRECT_MATERIAL_ORDER",
                                "description" to payDescription,
                                "amount" to session.totalAmount,
                                "paymentMethod" to payMethodUsed,
                                "orderId" to session.orderId,
                                "transactionRef" to safeTxRef,
                                "razorpayOrderId" to cleanRzpOrderId,
                                "razorpayPaymentId" to cleanRzpPayId,
                                "razorpaySignature" to cleanRzpSig,
                                "signatureVerified" to false,
                                "verificationSource" to verificationSource.take(80),
                                "status" to targetStatus.name,
                                "participantUids" to participants,
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                    if (pendingSnap.exists() && pendingSnap.getString("status") != "PAID") {
                        tx.update(
                            pendingRef,
                            mapOf(
                                "status" to pendingStatus,
                                "transactionRef" to safeTxRef,
                                "razorpayOrderId" to cleanRzpOrderId,
                                "razorpayPaymentId" to cleanRzpPayId,
                                "razorpaySignature" to cleanRzpSig,
                                "failureReason" to failureReason.trim().take(300),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                    null
                }.await()
                if (targetStatus == PaymentStatus.FAILED) {
                    runCatching {
                        sendNotificationInternal(
                            recipientUid = uid,
                            title = "Material Payment Failed",
                            body = "Razorpay payment for ${session.orderNumber} (${MaterialOrderCalculator.formatInr(session.totalAmount)}) failed. Order was not placed.",
                            category = "PAYMENT",
                            targetId = payRef.id
                        )
                    }
                }
                val failedRecord = PaymentRecord(
                    id = payRef.id,
                    customerUid = uid,
                    customerName = safeCustomerName,
                    providerUid = session.supplierUid,
                    providerName = safeSupplierName,
                    projectId = session.projectId.ifBlank { "DIRECT_MATERIAL_ORDER" },
                    quotationId = "DIRECT_MATERIAL_ORDER",
                    description = payDescription,
                    amount = session.totalAmount,
                    paymentMethod = payMethodUsed,
                    orderId = session.orderId,
                    transactionRef = safeTxRef,
                    razorpayOrderId = cleanRzpOrderId,
                    razorpayPaymentId = cleanRzpPayId,
                    razorpaySignature = cleanRzpSig,
                    signatureVerified = false,
                    verificationSource = verificationSource,
                    status = targetStatus.name,
                    participantUids = participants
                )
                return Result.success(failedRecord to null)
            }

            val orderRef = db.collection("material_orders").document(session.orderId)
            val settleRef = db.collection("settlements").document(session.orderId)
            var existingPaySnap = runCatching { payRef.get().await() }.getOrNull()
            var existingOrderSnap = runCatching { orderRef.get().await() }.getOrNull()
            val alreadyInFirestore = existingPaySnap?.exists() == true &&
                existingPaySnap.getString("status") == PaymentStatus.SUCCESS.name &&
                existingOrderSnap?.exists() == true

            val totalAmountFinal = MaterialOrderCalculator.roundToPaise(session.totalAmount)
            val safeDeliveryAddress = session.deliveryAddress.trim()
                .let { if (it.length < 4) "Site Delivery Address" else it }
                .take(350)

            if (!verifiedViaBackendFirestoreUpdated && !alreadyInFirestore) {
                if (!allowDirectInAppCommit) {
                    throw IllegalStateException(
                        "Payment verified with Razorpay, but the server could not create the Firestore order. Check backend Firestore credentials and tap Verify Payment Status."
                    )
                }

                val distinctMatIds = session.lines.map { it.materialId }.filter { it.isNotBlank() }.distinct()
                val matRefs = distinctMatIds.associateWith { db.collection("materials").document(it) }
                val qtyByMatId = session.lines.groupBy { it.materialId }.mapValues { (_, list) -> list.sumOf { it.quantity } }

                db.runTransaction { tx ->
                    // 1. ALL READS FIRST
                    val paySnapTx = tx.get(payRef)
                    val orderSnapTx = tx.get(orderRef)
                    val settleSnapTx = tx.get(settleRef)
                    val pendingSnapTx = tx.get(pendingRef)
                    val matSnaps = matRefs.mapValues { (_, ref) -> tx.get(ref) }

                    // 2. Idempotency check
                    if (paySnapTx.exists() && paySnapTx.getString("status") == PaymentStatus.SUCCESS.name && orderSnapTx.exists()) {
                        return@runTransaction null
                    }

                    val amountToCommit = MaterialOrderCalculator.roundToPaise(
                        paySnapTx.takeIf { it.exists() }?.getDouble("amount") ?: totalAmountFinal
                    )

                    // 3. Validate material stock
                    val stockUpdates = mutableListOf<Pair<DocumentReference, Long>>()
                    for ((matId, matSnap) in matSnaps) {
                        if (!matSnap.exists()) {
                            throw IllegalStateException("One or more ordered materials are no longer in the catalog.")
                        }
                        if (matSnap.getBoolean("available") == false) {
                            throw IllegalStateException("${matSnap.getString("productName") ?: "Material"} is currently out of stock.")
                        }
                        val neededQty = qtyByMatId[matId] ?: 0L
                        if (neededQty > 0L && matSnap.contains("stockQuantity")) {
                            val curStock = matSnap.getLong("stockQuantity") ?: 0L
                            if (curStock < neededQty) {
                                throw IllegalStateException("Insufficient stock for ${matSnap.getString("productName") ?: "material"} ($curStock available).")
                            }
                            stockUpdates += matRefs.getValue(matId) to (curStock - neededQty).coerceAtLeast(0L)
                        }
                    }

                    val breakdown = SettlementCalculator.computeBreakdown(amountToCommit)
                    val lineMaps = session.lines.map { line ->
                        mapOf(
                            "materialId" to line.materialId,
                            "productName" to line.productName,
                            "category" to line.category,
                            "unit" to line.unit,
                            "unitPrice" to line.unitPrice,
                            "baseUnitPrice" to line.baseUnitPrice,
                            "discountPercent" to line.discountPercent,
                            "quantity" to line.quantity,
                            "lineTotal" to line.lineTotal
                        )
                    }
                    val nowEpochMs = System.currentTimeMillis()
                    val statusHistoryMaps = listOf(
                        mapOf(
                            "status" to OrderStatus.PAYMENT_CONFIRMED.name,
                            "title" to OrderStatus.PAYMENT_CONFIRMED.label,
                            "remarks" to if (safePaymentMode == "MOCK") "Demo payment confirmed ($safeTxRef)." else "Payment confirmed ($safeTxRef).",
                            "updatedByUid" to uid,
                            "updatedByName" to safeCustomerName,
                            "timestampEpochMs" to nowEpochMs
                        )
                    )

                    // 4. ALL WRITES
                    if (paySnapTx.exists()) {
                        val payUpdates = mutableMapOf<String, Any>(
                            "status" to PaymentStatus.SUCCESS.name,
                            "transactionRef" to safeTxRef,
                            "razorpayOrderId" to cleanRzpOrderId,
                            "razorpayPaymentId" to cleanRzpPayId,
                            "razorpaySignature" to cleanRzpSig,
                            "signatureVerified" to false,
                            "verificationSource" to verificationSource.take(80),
                            "paymentMethod" to payMethodUsed,
                            "paymentMode" to safePaymentMode,
                            "paymentStatus" to safePaymentStatusLabel,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (safeMockTxId.isNotBlank()) payUpdates["mockTransactionId"] = safeMockTxId
                        tx.update(payRef, payUpdates)
                    } else {
                        val payPayload = mutableMapOf<String, Any>(
                            "customerUid" to uid,
                            "customerName" to safeCustomerName,
                            "providerUid" to session.supplierUid,
                            "providerName" to safeSupplierName,
                            "projectId" to session.projectId.ifBlank { "DIRECT_MATERIAL_ORDER" },
                            "quotationId" to "DIRECT_MATERIAL_ORDER",
                            "description" to payDescription,
                            "amount" to amountToCommit,
                            "paymentMethod" to payMethodUsed,
                            "orderId" to session.orderId,
                            "transactionRef" to safeTxRef,
                            "razorpayOrderId" to cleanRzpOrderId,
                            "razorpayPaymentId" to cleanRzpPayId,
                            "razorpaySignature" to cleanRzpSig,
                            "signatureVerified" to false,
                            "verificationSource" to verificationSource.take(80),
                            "paymentMode" to safePaymentMode,
                            "paymentStatus" to safePaymentStatusLabel,
                            "status" to PaymentStatus.SUCCESS.name,
                            "participantUids" to participants,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (safeMockTxId.isNotBlank()) payPayload["mockTransactionId"] = safeMockTxId
                        tx.set(payRef, payPayload)
                    }

                    if (!orderSnapTx.exists()) {
                        val orderPayload = mutableMapOf<String, Any>(
                            "orderNumber" to session.orderNumber,
                            "customerUid" to uid,
                            "customerName" to safeCustomerName,
                            "supplierUid" to session.supplierUid,
                            "supplierName" to safeSupplierName,
                            "projectId" to session.projectId,
                            "projectName" to session.projectName,
                            "deliveryAddress" to safeDeliveryAddress,
                            "notes" to session.notes.take(500),
                            "items" to lineMaps,
                            "subtotal" to session.subtotal,
                            "bulkDiscountAmount" to session.bulkDiscountAmount,
                            "deliveryCharge" to session.deliveryCharge,
                            "gstAmount" to session.gstAmount,
                            "totalAmount" to amountToCommit,
                            "paymentId" to session.orderId,
                            "transactionRef" to safeTxRef,
                            "razorpayOrderId" to cleanRzpOrderId,
                            "razorpayPaymentId" to cleanRzpPayId,
                            "razorpaySignature" to cleanRzpSig,
                            "paymentMode" to safePaymentMode,
                            "paymentStatus" to safePaymentStatusLabel,
                            "orderStatus" to OrderStatus.PAYMENT_CONFIRMED.name,
                            "statusHistory" to statusHistoryMaps,
                            "participantUids" to participants,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (safeMockTxId.isNotBlank()) orderPayload["mockTransactionId"] = safeMockTxId
                        tx.set(orderRef, orderPayload)

                        for ((matRef, nextStock) in stockUpdates) {
                            tx.update(
                                matRef,
                                mapOf(
                                    "stockQuantity" to nextStock,
                                    "available" to (nextStock > 0L),
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            )
                        }
                    }

                    if (!settleSnapTx.exists()) {
                        tx.set(
                            settleRef,
                            mapOf(
                                "supplierUid" to session.supplierUid,
                                "supplierName" to safeSupplierName,
                                "orderId" to session.orderId,
                                "paymentId" to session.orderId,
                                "razorpayPaymentId" to cleanRzpPayId.ifBlank { safeTxRef },
                                "orderAmount" to breakdown.orderAmount,
                                "platformCommission" to breakdown.platformCommission,
                                "supplierPayableAmount" to breakdown.supplierPayableAmount,
                                "settlementStatus" to SettlementStatus.PENDING.name,
                                "settlementDate" to "",
                                "settlementReferenceId" to "",
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }

                    if (pendingSnapTx.exists() && pendingSnapTx.getString("status") != "PAID") {
                        val pendingUpdates = mutableMapOf<String, Any>(
                            "status" to "PAID",
                            "transactionRef" to safeTxRef,
                            "paymentMode" to safePaymentMode,
                            "paymentStatus" to safePaymentStatusLabel,
                            "razorpayOrderId" to cleanRzpOrderId,
                            "razorpayPaymentId" to cleanRzpPayId,
                            "razorpaySignature" to cleanRzpSig,
                            "failureReason" to "",
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (safeMockTxId.isNotBlank()) pendingUpdates["mockTransactionId"] = safeMockTxId
                        tx.update(pendingRef, pendingUpdates)
                    }
                    null
                }.await()

                existingPaySnap = runCatching { payRef.get().await() }.getOrNull()
                existingOrderSnap = runCatching { orderRef.get().await() }.getOrNull()

                if (!idempotentRecovery) {
                    if (session.projectId.isNotBlank() && session.projectId != "DIRECT_MATERIAL_ORDER") {
                        runCatching {
                            val projSnap = db.collection("projects").document(session.projectId).get().await()
                            if (projSnap.exists()) {
                                val projParticipants = (projSnap.get("participantUids") as? List<*>)
                                    ?.filterIsInstance<String>()?.ifEmpty { participants } ?: participants
                                db.collection("projects").document(session.projectId)
                                    .collection("timeline").document().set(
                                        mapOf(
                                            "projectId" to session.projectId,
                                            "title" to "Material Order Placed (${session.orderNumber})",
                                            "description" to "Ordered ${session.lines.size} item(s) from $safeSupplierName (${MaterialOrderCalculator.formatInr(totalAmountFinal)}).",
                                            "actorUid" to uid,
                                            "actorName" to safeCustomerName,
                                            "actorRole" to UserRole.CUSTOMER.name,
                                            "participantUids" to projParticipants.take(5),
                                            "createdAt" to FieldValue.serverTimestamp()
                                        )
                                    ).await()
                            }
                        }
                    }
                    runCatching {
                        sendNotificationInternal(
                            recipientUid = session.supplierUid,
                            title = "New Material Order Received",
                            body = "$safeCustomerName placed ${session.orderNumber} for ${MaterialOrderCalculator.formatInr(totalAmountFinal)}.",
                            category = "ORDER",
                            targetId = session.orderId
                        )
                        sendNotificationInternal(
                            recipientUid = uid,
                            title = "Material Order Confirmed",
                            body = "Order ${session.orderNumber} (${MaterialOrderCalculator.formatInr(totalAmountFinal)}) confirmed with $safeSupplierName.",
                            category = "ORDER",
                            targetId = session.orderId
                        )
                    }
                }
            }

            val committedPay = existingPaySnap?.takeIf { it.exists() }?.toObject(PaymentRecord::class.java)?.copy(id = existingPaySnap.id)
            val committedOrder = existingOrderSnap?.takeIf { it.exists() }?.toObject(MaterialOrder::class.java)?.copy(id = existingOrderSnap.id)
                ?: MaterialOrder(
                    id = session.orderId,
                    orderNumber = session.orderNumber,
                    customerUid = uid,
                    customerName = safeCustomerName,
                    supplierUid = session.supplierUid,
                    supplierName = safeSupplierName,
                    projectId = session.projectId,
                    projectName = session.projectName,
                    deliveryAddress = safeDeliveryAddress,
                    notes = session.notes,
                    items = session.lines,
                    subtotal = session.subtotal,
                    bulkDiscountAmount = session.bulkDiscountAmount,
                    deliveryCharge = session.deliveryCharge,
                    gstAmount = session.gstAmount,
                    totalAmount = totalAmountFinal,
                    paymentId = session.orderId,
                    transactionRef = safeTxRef,
                    razorpayOrderId = cleanRzpOrderId,
                    razorpayPaymentId = cleanRzpPayId,
                    razorpaySignature = cleanRzpSig,
                    paymentMode = safePaymentMode,
                    mockTransactionId = safeMockTxId,
                    paymentStatus = safePaymentStatusLabel,
                    orderStatus = OrderStatus.PAYMENT_CONFIRMED.name,
                    statusHistory = listOf(
                        OrderStatusHistoryEntry(
                            status = OrderStatus.PAYMENT_CONFIRMED.name,
                            title = OrderStatus.PAYMENT_CONFIRMED.label,
                            remarks = "Payment confirmed (${safeTxRef}).",
                            updatedByUid = uid,
                            updatedByName = safeCustomerName,
                            timestampEpochMs = System.currentTimeMillis()
                        )
                    ),
                    participantUids = participants
                )

            val paymentRecord = committedPay ?: PaymentRecord(
                id = session.orderId,
                customerUid = uid,
                customerName = safeCustomerName,
                providerUid = session.supplierUid,
                providerName = safeSupplierName,
                projectId = session.projectId.ifBlank { "DIRECT_MATERIAL_ORDER" },
                quotationId = "DIRECT_MATERIAL_ORDER",
                description = payDescription,
                amount = committedOrder.totalAmount,
                paymentMethod = payMethodUsed,
                orderId = session.orderId,
                transactionRef = safeTxRef,
                razorpayOrderId = cleanRzpOrderId,
                razorpayPaymentId = cleanRzpPayId,
                razorpaySignature = cleanRzpSig,
                signatureVerified = false,
                verificationSource = verificationSource,
                paymentMode = safePaymentMode,
                paymentStatus = safePaymentStatusLabel,
                mockTransactionId = safeMockTxId,
                status = PaymentStatus.SUCCESS.name,
                participantUids = participants
            )

            Result.success(paymentRecord to committedOrder)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(enrichPaymentPermissionError(e, OperationType.CREATE, docPath))
        }
    }

    suspend fun reconcilePendingCheckouts(customerName: String): Result<Int> {
        return try {
            val uid = requireUserId()
            val snap = db.collection("pending_checkouts")
                .whereArrayContains("participantUids", uid)
                .get()
                .await()
            val pendingList = snap.documents
                .mapNotNull { doc -> doc.toObject(PendingCheckoutSession::class.java)?.copy(id = doc.id) }
                .filter { it.customerUid == uid && it.status in listOf("PENDING", "FAILED", "CANCELLED") }
            if (pendingList.isEmpty()) return Result.success(0)

            var recoveredCount = 0
            val nowMs = System.currentTimeMillis()
            for (pending in pendingList) {
                val existingPay = runCatching { db.collection("payments").document(pending.orderId).get().await() }.getOrNull()
                if (existingPay?.exists() == true && existingPay.getString("status") == PaymentStatus.SUCCESS.name) {
                    if (pending.liveApiBacked) {
                        // Let backend sync pending_checkouts -> PAID since only admin/backend can set PAID
                        razorpayApi.verifyPaymentStatus(
                            razorpayOrderId = pending.razorpayOrderId,
                            paymentLinkId = pending.razorpayPaymentLinkId,
                            qrCodeId = pending.razorpayQrId,
                            expectedAmountPaise = MaterialOrderCalculator.toPaise(pending.totalAmount),
                            knownPaymentId = pending.razorpayPaymentId,
                            smartBuildOrderId = pending.orderId
                        )
                    }
                    continue
                }

                if (!pending.liveApiBacked) {
                    if (pending.status == "PENDING" && pending.expiresAtEpochMs > 0L && nowMs > pending.expiresAtEpochMs + 15 * 60_000L) {
                        runCatching {
                            db.collection("pending_checkouts").document(pending.orderId).update(
                                mapOf("status" to "EXPIRED", "updatedAt" to FieldValue.serverTimestamp())
                            ).await()
                        }
                    }
                    continue
                }

                val verificationRes = razorpayApi.verifyPaymentStatus(
                    razorpayOrderId = pending.razorpayOrderId,
                    paymentLinkId = pending.razorpayPaymentLinkId,
                    qrCodeId = pending.razorpayQrId,
                    expectedAmountPaise = MaterialOrderCalculator.toPaise(pending.totalAmount),
                    knownPaymentId = pending.razorpayPaymentId,
                    smartBuildOrderId = pending.orderId
                )
                val verification = verificationRes.getOrNull()
                if (verification != null && verification.verified) {
                    val txRef = verification.paymentId.ifBlank { "rzp_sync_${pending.orderId.take(8)}" }
                    val syntheticSession = pendingCheckoutToSession(pending).copy(
                        razorpayOrderId = verification.razorpayOrderId.ifBlank { pending.razorpayOrderId },
                        razorpayPaymentId = verification.paymentId,
                        razorpaySignature = verification.razorpaySignature
                    )

                    val allowDirectInAppCommit = !verification.firestoreAdminConfigured
                    val finalized = when (pending.checkoutType) {
                        "MATERIAL" -> confirmMaterialOrderPayment(
                            session = syntheticSession,
                            customerName = customerName.ifBlank { pending.customerName },
                            simulateSuccess = true,
                            transactionRefInput = txRef,
                            verifiedViaRazorpayApi = true,
                            verifiedViaBackendFirestoreUpdated = verification.firestoreUpdated,
                            allowDirectInAppCommit = allowDirectInAppCommit,
                            idempotentRecovery = true,
                            razorpayOrderId = syntheticSession.razorpayOrderId,
                            razorpayPaymentId = verification.paymentId,
                            razorpaySignature = verification.razorpaySignature,
                            signatureVerified = verification.signatureVerified,
                            verificationSource = verification.verificationSource
                        ).isSuccess
                        "INSTALLMENT" -> confirmInstallmentPayment(
                            session = syntheticSession,
                            customerName = customerName.ifBlank { pending.customerName },
                            simulateSuccess = true,
                            transactionRefInput = txRef,
                            verifiedViaRazorpayApi = true,
                            verifiedViaBackendFirestoreUpdated = verification.firestoreUpdated,
                            allowDirectInAppCommit = allowDirectInAppCommit,
                            idempotentRecovery = true,
                            razorpayOrderId = syntheticSession.razorpayOrderId,
                            razorpayPaymentId = verification.paymentId,
                            razorpaySignature = verification.razorpaySignature,
                            signatureVerified = verification.signatureVerified,
                            verificationSource = verification.verificationSource
                        ).isSuccess
                        else -> {
                            val liveQuote = syntheticSession.quotation
                            if (liveQuote != null) {
                                processQuotationPayment(
                                    quotation = liveQuote,
                                    paymentMethod = "RAZORPAY_API",
                                    simulateSuccess = true,
                                    transactionRefInput = txRef,
                                    orderIdOverride = pending.orderId,
                                    idempotentRecovery = true,
                                    verifiedViaBackendFirestoreUpdated = verification.firestoreUpdated,
                                    allowDirectInAppCommit = allowDirectInAppCommit,
                                    razorpayOrderId = syntheticSession.razorpayOrderId,
                                    razorpayPaymentId = verification.paymentId,
                                    razorpaySignature = verification.razorpaySignature,
                                    signatureVerified = verification.signatureVerified,
                                    verificationSource = verification.verificationSource
                                ).isSuccess
                            } else false
                        }
                    }
                    if (finalized) {
                        recoveredCount++
                    }
                } else if (verification != null && verification.status.equals("failed", ignoreCase = true) && pending.status == "PENDING") {
                    runCatching {
                        db.collection("pending_checkouts").document(pending.orderId).update(
                            mapOf(
                                "status" to "FAILED",
                                "razorpayPaymentId" to verification.paymentId,
                                "failureReason" to verification.message.take(300),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    }
                } else if (pending.status == "PENDING" && pending.expiresAtEpochMs > 0L && nowMs > pending.expiresAtEpochMs + 20 * 60_000L) {
                    runCatching {
                        db.collection("pending_checkouts").document(pending.orderId).update(
                            mapOf("status" to "EXPIRED", "updatedAt" to FieldValue.serverTimestamp())
                        ).await()
                    }
                }
            }
            Result.success(recoveredCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SmartBuildRepository", "Pending checkout reconciliation failed", e)
            Result.failure(e)
        }
    }

    suspend fun updateMaterialOrderStatus(
        order: MaterialOrder,
        actorName: String,
        newStatus: OrderStatus,
        estimatedDeliveryDate: String,
        deliveryPartner: String,
        trackingId: String,
        remarks: String
    ): Result<Unit> {
        val docPath = "material_orders/${order.id}"
        return try {
            val uid = requireUserId()
            val safeActor = actorName.ifBlank { "SmartBuild Partner" }.take(80)
            val cleanEta = estimatedDeliveryDate.trim().take(40)
            val cleanPartner = deliveryPartner.trim().take(100)
            val cleanTracking = trackingId.trim().take(80)
            val cleanRemarks = remarks.trim().take(300)

            val newEntry = OrderStatusHistoryEntry(
                status = newStatus.name,
                title = newStatus.label,
                remarks = cleanRemarks.ifBlank { newStatus.summary },
                updatedByUid = uid,
                updatedByName = safeActor,
                timestampEpochMs = System.currentTimeMillis()
            )
            val updatedHistory = (order.statusHistory + newEntry).takeLast(25).map { entry ->
                mapOf(
                    "status" to entry.status,
                    "title" to entry.title,
                    "remarks" to entry.remarks,
                    "updatedByUid" to entry.updatedByUid,
                    "updatedByName" to entry.updatedByName,
                    "timestampEpochMs" to entry.timestampEpochMs
                )
            }

            db.collection("material_orders").document(order.id).update(
                mapOf(
                    "orderStatus" to newStatus.name,
                    "estimatedDeliveryDate" to cleanEta,
                    "deliveryPartner" to cleanPartner,
                    "trackingId" to cleanTracking,
                    "dispatchRemarks" to cleanRemarks,
                    "statusHistory" to updatedHistory,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            val detailLine = buildString {
                append("${order.orderNumber} is now ${newStatus.label}.")
                if (cleanPartner.isNotBlank()) append(" Partner: $cleanPartner.")
                if (cleanTracking.isNotBlank()) append(" Tracking: $cleanTracking.")
                if (cleanEta.isNotBlank()) append(" ETA: $cleanEta.")
            }

            sendNotificationInternal(
                recipientUid = order.customerUid,
                title = "Order ${newStatus.label}",
                body = detailLine,
                category = "ORDER",
                targetId = order.id
            )
            if (uid != order.supplierUid && order.supplierUid.isNotBlank()) {
                sendNotificationInternal(
                    recipientUid = order.supplierUid,
                    title = "Admin Updated Order ${order.orderNumber}",
                    body = "Status set to ${newStatus.label} by $safeActor. ${cleanRemarks.ifBlank { "" }}".trim(),
                    category = "ORDER",
                    targetId = order.id
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun reviewDesignDocument(
        project: ConstructionProject,
        design: DesignDocument,
        approved: Boolean,
        feedback: String
    ): Result<Unit> {
        val docPath = "projects/${project.id}/designs/${design.id}"
        return try {
            val uid = requireUserId()
            val newDesignStatus = if (approved) DesignStatus.APPROVED.name else DesignStatus.REVISION_REQUESTED.name
            db.collection("projects").document(project.id)
                .collection("designs").document(design.id)
                .update(
                    mapOf(
                        "status" to newDesignStatus,
                        "customerFeedback" to feedback.trim().take(600),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()

            if (approved && project.statusEnum in listOf(
                    ProjectStatus.DRAFT,
                    ProjectStatus.PLANNING,
                    ProjectStatus.DESIGNER_SELECTION,
                    ProjectStatus.DESIGN_IN_PROGRESS,
                    ProjectStatus.DESIGN_APPROVED
                )
            ) {
                db.collection("projects").document(project.id).update(
                    mapOf(
                        "status" to ProjectStatus.DESIGN_APPROVED.name,
                        "progressPercent" to maxOf(project.progressPercent, 40L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            db.collection("projects").document(project.id).collection("timeline").document().set(
                mapOf(
                    "projectId" to project.id,
                    "title" to if (approved) "Design Approved (${design.versionLabel})" else "Revision Requested (${design.versionLabel})",
                    "description" to feedback.ifBlank { if (approved) "Customer finalized architectural design." else "Customer requested layout refinements." }.take(500),
                    "actorUid" to uid,
                    "actorName" to project.customerName,
                    "actorRole" to UserRole.CUSTOMER.name,
                    "participantUids" to project.participantUids,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()

            sendNotificationInternal(
                recipientUid = design.designerUid,
                title = if (approved) "Design Approved" else "Design Revision Requested",
                body = "${project.customerName} ${if (approved) "approved" else "requested revisions on"} ${design.title} (${design.versionLabel}).",
                category = "DESIGN",
                targetId = project.id
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    // --- PROVIDER MUTATIONS (DESIGNER / CONTRACTOR / SUPPLIER) ---

    suspend fun saveMyProviderListing(
        providerType: UserRole,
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
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docPath = "providers/$uid"
        return try {
            require(name.trim().length >= 2) { "Business name is required." }
            require(location.trim().length >= 2) { "Location is required." }
            val safeDelivery = deliveryCharge.coerceIn(0.0, 50_000.0)
            val safeFreeAbove = freeDeliveryAbove.coerceAtLeast(0.0)
            val safeImages = portfolioImages.filter { it.isNotBlank() }.take(8)
            val safeName = name.trim().take(100)
            val docRef = db.collection("providers").document(uid)
            val snap = docRef.get().await()
            val profileMap = mapOf(
                "name" to safeName,
                "location" to location.trim().take(100),
                "specialization" to specialization.trim().take(120),
                "services" to services.take(12),
                "experienceYears" to experienceYears.coerceIn(0L, 80L),
                "startingPrice" to startingPrice.coerceAtLeast(0.0),
                "completedProjects" to completedProjects.coerceAtLeast(0L),
                "ongoingProjects" to ongoingProjects.coerceAtLeast(0L),
                "bio" to bio.trim().take(600),
                "companyLogo" to companyLogo.take(180_000),
                "businessAddress" to businessAddress.trim().take(250),
                "contactPhone" to contactPhone.trim().take(25),
                "contactEmail" to contactEmail.trim().take(120),
                "showContactPublicly" to showContactPublicly,
                "portfolioImages" to safeImages,
                "deliveryCharge" to safeDelivery,
                "freeDeliveryAbove" to safeFreeAbove,
                "dispatchAddress" to dispatchAddress.trim().take(250),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            if (snap.exists()) {
                docRef.update(profileMap).await()
            } else {
                docRef.set(
                    profileMap + mapOf(
                        "ownerUid" to uid,
                        "providerType" to providerType.name,
                        "rating" to 4.9,
                        "reviewCount" to 0L,
                        "verified" to true,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            // Propagate updated company name across associated non-historical records using permanent UID
            runCatching {
                val batch = db.batch()
                val qSnap = db.collection("quotations").whereEqualTo("providerUid", uid).get().await()
                qSnap.documents.forEach { doc ->
                    batch.update(doc.reference, mapOf("providerName" to safeName, "updatedAt" to FieldValue.serverTimestamp()))
                }
                val moSnap = db.collection("material_orders").whereEqualTo("supplierUid", uid).get().await()
                moSnap.documents.forEach { doc ->
                    if (doc.getString("orderStatus") != OrderStatus.DELIVERED.name) {
                        batch.update(doc.reference, mapOf("supplierName" to safeName, "updatedAt" to FieldValue.serverTimestamp()))
                    }
                }
                val srSnap = db.collection("service_requests").whereEqualTo("providerUid", uid).get().await()
                srSnap.documents.forEach { doc ->
                    batch.update(doc.reference, mapOf("providerName" to safeName, "updatedAt" to FieldValue.serverTimestamp()))
                }
                val matSnap = db.collection("materials").whereEqualTo("supplierUid", uid).get().await()
                matSnap.documents.forEach { doc ->
                    batch.update(doc.reference, mapOf("supplierName" to safeName, "updatedAt" to FieldValue.serverTimestamp()))
                }
                val instSnap = db.collection("installment_plans").whereEqualTo("contractorUid", uid).get().await()
                instSnap.documents.forEach { doc ->
                    batch.update(doc.reference, mapOf("contractorName" to safeName, "updatedAt" to FieldValue.serverTimestamp()))
                }
                val projDesignerSnap = db.collection("projects").whereEqualTo("selectedDesignerUid", uid).get().await()
                projDesignerSnap.documents.forEach { doc ->
                    batch.update(doc.reference, mapOf("selectedDesignerName" to safeName, "updatedAt" to FieldValue.serverTimestamp()))
                }
                val projContractorSnap = db.collection("projects").whereEqualTo("selectedContractorUid", uid).get().await()
                projContractorSnap.documents.forEach { doc ->
                    batch.update(doc.reference, mapOf("selectedContractorName" to safeName, "updatedAt" to FieldValue.serverTimestamp()))
                }
                batch.commit().await()
            }.onFailure { err ->
                Log.w("SmartBuildRepository", "Failed to propagate company profile update across documents for provider $uid", err)
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun sendQuotation(
        request: ServiceRequest,
        quotedPrice: Double,
        description: String,
        validityDate: String,
        paymentTerms: String,
        installmentsEnabled: Boolean = false,
        installmentSchedule: List<InstallmentScheduleTemplate> = emptyList()
    ): Result<Unit> {
        val docPath = "quotations"
        return try {
            val uid = requireUserId()
            require(quotedPrice > 0.0) { "Quoted price must be positive." }
            require(description.trim().length >= 2) { "Quotation scope description is required." }

            val allowInstallments = request.providerRole == UserRole.CONTRACTOR && installmentsEnabled
            val validatedSchedule = if (allowInstallments && installmentSchedule.isNotEmpty()) {
                val err = InstallmentCalculator.validateSchedule(quotedPrice, installmentSchedule)
                require(err == null) { err ?: "Invalid installment schedule." }
                installmentSchedule
            } else {
                emptyList()
            }

            val quoteRef = db.collection("quotations").document()
            val safeCustomerName = request.customerName.ifBlank { "Customer" }.take(80)
            val safeProviderName = request.providerName.ifBlank { "SmartBuild Partner" }.take(100)
            val safeProjectName = request.projectName.ifBlank { "Project" }.take(100)
            val scheduleMaps = validatedSchedule.mapIndexed { idx, item ->
                mapOf(
                    "index" to (idx + 1),
                    "title" to item.title.ifBlank { "Installment ${idx + 1}" }.take(100),
                    "amount" to MaterialOrderCalculator.roundToPaise(item.amount),
                    "dueDate" to item.dueDate.trim().take(40)
                )
            }
            val payload = mapOf(
                "requestId" to request.id,
                "projectId" to request.projectId,
                "projectName" to safeProjectName,
                "customerUid" to request.customerUid,
                "customerName" to safeCustomerName,
                "providerUid" to uid,
                "providerName" to safeProviderName,
                "providerType" to request.providerType,
                "quotedPrice" to MaterialOrderCalculator.roundToPaise(quotedPrice),
                "description" to description.trim().take(800),
                "validityDate" to validityDate.trim().ifBlank { "30 Days" }.take(40),
                "paymentTerms" to paymentTerms.trim().ifBlank { "Milestone-based" }.take(200),
                "installmentsEnabled" to allowInstallments,
                "installmentCount" to if (validatedSchedule.isNotEmpty()) validatedSchedule.size else 1,
                "installmentSchedule" to scheduleMaps,
                "paidAmount" to 0.0,
                "paidInstallmentsCount" to 0L,
                "status" to QuotationStatus.PENDING.name,
                "participantUids" to listOf(request.customerUid, uid).distinct(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            quoteRef.set(payload).await()

            db.collection("service_requests").document(request.id).update(
                mapOf(
                    "status" to RequestStatus.QUOTED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            sendNotificationInternal(
                recipientUid = request.customerUid,
                title = "New Quotation Received",
                body = "${request.providerName} quoted ${MaterialOrderCalculator.formatInr(quotedPrice)} for ${request.projectName}.",
                category = "QUOTATION",
                targetId = quoteRef.id
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun declineServiceRequest(request: ServiceRequest): Result<Unit> {
        val docPath = "service_requests/${request.id}"
        return try {
            requireUserId()
            db.collection("service_requests").document(request.id).update(
                mapOf(
                    "status" to RequestStatus.REJECTED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            sendNotificationInternal(
                recipientUid = request.customerUid,
                title = "Service Request Declined",
                body = "${request.providerName} could not take up ${request.projectName} at this time.",
                category = "QUOTATION",
                targetId = request.id
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun submitDesignDocument(
        project: ConstructionProject,
        designerName: String,
        title: String,
        versionLabel: String,
        notes: String
    ): Result<Unit> {
        val docPath = "projects/${project.id}/designs"
        return try {
            val uid = requireUserId()
            require(title.trim().length >= 2) { "Design title is required." }
            val designRef = db.collection("projects").document(project.id).collection("designs").document()
            val designParticipants = (listOf(project.customerUid, uid) + project.participantUids).distinct().take(5)
            val cleanVersion = versionLabel.trim().ifBlank { "v1.0" }.take(30)
            val cleanTitle = title.trim().take(120)
            val safeDesignerName = designerName.ifBlank { "Architect" }.take(100)
            designRef.set(
                mapOf(
                    "projectId" to project.id,
                    "title" to cleanTitle,
                    "versionLabel" to cleanVersion,
                    "notes" to notes.trim().take(600),
                    "designerUid" to uid,
                    "designerName" to safeDesignerName,
                    "customerUid" to project.customerUid,
                    "status" to DesignStatus.SUBMITTED.name,
                    "participantUids" to designParticipants,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            db.collection("projects").document(project.id).collection("timeline").document().set(
                mapOf(
                    "projectId" to project.id,
                    "title" to "Design Uploaded ($cleanVersion)",
                    "description" to cleanTitle.take(500),
                    "actorUid" to uid,
                    "actorName" to safeDesignerName.take(80),
                    "actorRole" to UserRole.DESIGNER.name,
                    "participantUids" to designParticipants,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()

            sendNotificationInternal(
                recipientUid = project.customerUid,
                title = "New Design Uploaded",
                body = "$safeDesignerName uploaded $cleanTitle ($cleanVersion) for ${project.name}.",
                category = "DESIGN",
                targetId = project.id
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateProjectProgressAndMilestone(
        project: ConstructionProject,
        actorName: String,
        actorRole: UserRole,
        newStatus: ProjectStatus,
        progressPercent: Long,
        milestoneTitle: String,
        milestoneDescription: String
    ): Result<Unit> {
        val docPath = "projects/${project.id}"
        return try {
            val uid = requireUserId()
            val clampedProgress = progressPercent.coerceIn(0L, 100L)
            db.collection("projects").document(project.id).update(
                mapOf(
                    "status" to newStatus.name,
                    "progressPercent" to clampedProgress,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            if (milestoneTitle.isNotBlank()) {
                val safeParticipants = (project.participantUids + uid).distinct().take(5)
                db.collection("projects").document(project.id).collection("timeline").document().set(
                    mapOf(
                        "projectId" to project.id,
                        "title" to milestoneTitle.trim().take(120),
                        "description" to milestoneDescription.trim().take(500),
                        "actorUid" to uid,
                        "actorName" to actorName.ifBlank { actorRole.displayName }.take(80),
                        "actorRole" to actorRole.name,
                        "participantUids" to safeParticipants,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            sendNotificationInternal(
                recipientUid = project.customerUid,
                title = "Project Progress Updated",
                body = "${project.name}: ${milestoneTitle.ifBlank { newStatus.label }} ($clampedProgress%).",
                category = "PROJECT",
                targetId = project.id
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    // --- SUPPLIER MATERIAL CATALOG ---

    fun reserveMaterialDocumentId(): String = db.collection("materials").document().id

    suspend fun saveMaterialItem(
        materialId: String?,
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
        imageUrl: String = "",
        imageStoragePath: String = "",
        previousImageStoragePath: String = "",
        isCreate: Boolean = materialId.isNullOrBlank()
    ): Result<String> {
        val targetId = materialId?.takeIf { it.isNotBlank() } ?: reserveMaterialDocumentId()
        val docPath = "materials/$targetId"
        return try {
            val uid = requireUserId()
            require(productName.trim().length >= 2) { "Product name is required." }
            require(price >= 0.0) { "Price cannot be negative." }
            require(unit.trim().isNotBlank()) { "Unit is required (e.g. per bag)." }
            val cleanImageUrl = imageUrl.trim()
            require(MaterialImageManager.isValidMaterialImageUrl(cleanImageUrl)) {
                "Product image must be a valid Firebase Storage URL or compressed JPEG/PNG/WebP photo."
            }
            val cleanStoragePath = if (cleanImageUrl.startsWith("https://")) {
                imageStoragePath.trim().take(300)
            } else {
                ""
            }
            require(cleanStoragePath.isEmpty() || cleanStoragePath.startsWith("materials/$uid/")) {
                "Invalid image storage path for supplier."
            }
            val safeStock = stockQuantity.coerceIn(0L, 10_000_000L)
            val safeMinStock = minStockLevel.coerceIn(0L, 10_000_000L)
            val safeMinOrder = minOrderQuantity.coerceIn(1L, 1_000_000L)
            val safeMaxOrder = if (maxOrderQuantity <= 0L) 0L else maxOrderQuantity.coerceIn(safeMinOrder, 10_000_000L)
            val safeBulkMin = bulkMinQuantity.coerceIn(0L, 1_000_000L)
            val safeBulkDiscount = MaterialOrderCalculator.roundToPaise(bulkDiscountPercent.coerceIn(0.0, 50.0))
            val effectiveAvailable = available && safeStock > 0L
            if (isCreate) {
                db.collection("materials").document(targetId).set(
                    mapOf(
                        "supplierUid" to uid,
                        "supplierName" to supplierName.ifBlank { "Verified Supplier" }.take(100),
                        "supplierLocation" to supplierLocation.take(100),
                        "category" to category.name,
                        "productName" to productName.trim().take(120),
                        "price" to price,
                        "unit" to unit.trim().take(40),
                        "stockQuantity" to safeStock,
                        "minStockLevel" to safeMinStock,
                        "minOrderQuantity" to safeMinOrder,
                        "maxOrderQuantity" to safeMaxOrder,
                        "bulkMinQuantity" to safeBulkMin,
                        "bulkDiscountPercent" to safeBulkDiscount,
                        "available" to effectiveAvailable,
                        "specifications" to specifications.trim().take(400),
                        "imageUrl" to cleanImageUrl,
                        "imageStoragePath" to cleanStoragePath,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                db.collection("materials").document(targetId).update(
                    mapOf(
                        "supplierName" to supplierName.ifBlank { "Verified Supplier" }.take(100),
                        "supplierLocation" to supplierLocation.take(100),
                        "category" to category.name,
                        "productName" to productName.trim().take(120),
                        "price" to price,
                        "unit" to unit.trim().take(40),
                        "stockQuantity" to safeStock,
                        "minStockLevel" to safeMinStock,
                        "minOrderQuantity" to safeMinOrder,
                        "maxOrderQuantity" to safeMaxOrder,
                        "bulkMinQuantity" to safeBulkMin,
                        "bulkDiscountPercent" to safeBulkDiscount,
                        "available" to effectiveAvailable,
                        "specifications" to specifications.trim().take(400),
                        "imageUrl" to cleanImageUrl,
                        "imageStoragePath" to cleanStoragePath,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                val oldPath = previousImageStoragePath.trim()
                if (oldPath.isNotEmpty() && oldPath != cleanStoragePath) {
                    MaterialImageManager.deleteStorageObjectByPath(oldPath)
                }
            }
            Result.success(targetId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMaterialItem(materialId: String, imageStoragePath: String = ""): Result<Unit> {
        val docPath = "materials/$materialId"
        return try {
            requireUserId()
            val resolvedPath = imageStoragePath.ifBlank {
                runCatching {
                    db.collection("materials").document(materialId).get().await()
                        .getString("imageStoragePath").orEmpty()
                }.getOrDefault("")
            }
            db.collection("materials").document(materialId).delete().await()
            if (resolvedPath.isNotBlank()) {
                MaterialImageManager.deleteStorageObjectByPath(resolvedPath)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- NOTIFICATIONS & SUPPORT ---

    suspend fun markNotificationRead(notificationId: String): Result<Unit> {
        val docPath = "notifications/$notificationId"
        return try {
            requireUserId()
            db.collection("notifications").document(notificationId).update("read", true).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markAllNotificationsRead(notifications: List<AppNotification>): Result<Unit> {
        return try {
            requireUserId()
            val unread = notifications.filter { !it.read && it.id.isNotBlank() }
            if (unread.isNotEmpty()) {
                val batch = db.batch()
                unread.forEach { n ->
                    batch.update(db.collection("notifications").document(n.id), "read", true)
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "notifications")
            Result.failure(e)
        }
    }

    suspend fun createSupportTicket(
        userName: String,
        userRole: UserRole,
        subject: String,
        category: TicketCategory,
        message: String
    ): Result<Unit> {
        val docPath = "support_tickets"
        return try {
            val uid = requireUserId()
            require(subject.trim().length >= 2) { "Subject is required." }
            require(message.trim().length >= 4) { "Please describe your issue in detail." }
            db.collection("support_tickets").document().set(
                mapOf(
                    "userUid" to uid,
                    "userName" to userName.ifBlank { "SmartBuild User" }.take(80),
                    "userRole" to userRole.name,
                    "subject" to subject.trim().take(120),
                    "category" to category.name,
                    "message" to message.trim().take(1000),
                    "status" to TicketStatus.OPEN.name,
                    "adminReply" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    // --- ADMIN ACCESS CONTROL & DIRECTORY GOVERNANCE ---

    suspend fun adminUpdateUserAccess(
        targetUser: UserAccount,
        newStatus: AccessStatus,
        newRole: UserRole,
        adminNote: String,
        rejectionReason: String = ""
    ): Result<Unit> {
        val docPath = "users/${targetUser.uid}"
        return try {
            requireUserId()
            val isCustomerAccount = targetUser.roleEnum == UserRole.CUSTOMER
            if (isCustomerAccount && newRole != UserRole.CUSTOMER) {
                throw IllegalArgumentException("Customer role is fixed and cannot be changed.")
            }
            if (!isCustomerAccount && newRole == UserRole.CUSTOMER) {
                throw IllegalArgumentException("Admin cannot assign or switch a business account to Customer.")
            }
            val effectiveRole = if (isCustomerAccount) UserRole.CUSTOMER else newRole
            val cleanNote = adminNote.trim().take(300)
            val cleanReason = if (newStatus == AccessStatus.APPROVED) "" else rejectionReason.trim().take(400)
            val updates = mutableMapOf<String, Any>(
                "accessStatus" to newStatus.name,
                "adminNote" to cleanNote,
                "rejectionReason" to cleanReason,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!isCustomerAccount) {
                updates["role"] = effectiveRole.name
            }
            db.collection("users").document(targetUser.uid).update(updates).await()

            // When approving a Designer, Contractor, or Supplier, automatically publish/verify their directory entry
            if (effectiveRole in listOf(UserRole.DESIGNER, UserRole.CONTRACTOR, UserRole.SUPPLIER)) {
                val provRef = db.collection("providers").document(targetUser.uid)
                val provSnap = provRef.get().await()
                val shouldVerify = newStatus == AccessStatus.APPROVED
                if (provSnap.exists()) {
                    provRef.update(
                        mapOf(
                            "verified" to shouldVerify,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } else if (shouldVerify) {
                    provRef.set(
                        mapOf(
                            "ownerUid" to targetUser.uid,
                            "providerType" to effectiveRole.name,
                            "name" to targetUser.businessName.ifBlank { targetUser.fullName }.trim().let { if (it.length < 2) "SmartBuild Provider" else it }.take(100),
                            "location" to targetUser.location.ifBlank { targetUser.businessAddress }.ifBlank { targetUser.address }.trim().let { if (it.length < 2) "India" else it }.take(100),
                            "specialization" to targetUser.specialization.ifBlank { effectiveRole.displayName }.take(120),
                            "services" to listOf(effectiveRole.displayName),
                            "experienceYears" to targetUser.experienceYears.coerceIn(0L, 80L),
                            "startingPrice" to targetUser.startingPrice.coerceAtLeast(0.0),
                            "rating" to 4.8,
                            "reviewCount" to 1L,
                            "completedProjects" to 0L,
                            "bio" to targetUser.bio.ifBlank { "Verified SmartBuild ${effectiveRole.displayName}" }.take(600),
                            "verified" to true,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }

            val notificationTitle = when (newStatus) {
                AccessStatus.APPROVED -> "Business Application Approved"
                AccessStatus.ACTION_REQUIRED -> "Additional Documents / Corrections Required"
                AccessStatus.REJECTED -> "Business Application Rejected"
                AccessStatus.SUSPENDED -> "Account Access Suspended"
                AccessStatus.PENDING -> "Application Under Review"
            }
            val notificationBody = when (newStatus) {
                AccessStatus.APPROVED -> "Admin approved your ${effectiveRole.dashboardLabel} access. Welcome to SmartBuild!"
                AccessStatus.ACTION_REQUIRED -> "Please update your documents or business details and resubmit. ${cleanNote.ifBlank { cleanReason }}"
                AccessStatus.REJECTED -> "Your application was rejected. ${listOf(cleanReason, cleanNote).filter { it.isNotBlank() }.joinToString(" — ")}"
                AccessStatus.SUSPENDED -> "Your access was suspended. $cleanNote"
                AccessStatus.PENDING -> "Your application is under admin review."
            }.trim()

            sendNotificationInternal(
                recipientUid = targetUser.uid,
                title = notificationTitle,
                body = notificationBody,
                category = "ACCESS",
                targetId = targetUser.uid
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun adminReviewBusinessDocument(
        docId: String,
        verificationStatus: String,
        adminRemarks: String
    ): Result<Unit> {
        val docPath = "business_documents/$docId"
        return try {
            requireUserId()
            require(verificationStatus in listOf("SUBMITTED", "VERIFIED", "CORRECTION_NEEDED")) {
                "Invalid document verification status."
            }
            db.collection("business_documents").document(docId).update(
                mapOf(
                    "verificationStatus" to verificationStatus,
                    "adminRemarks" to adminRemarks.trim().take(300),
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

    suspend fun adminToggleProviderVerification(provider: ProviderListing, verified: Boolean): Result<Unit> {
        val docPath = "providers/${provider.id}"
        return try {
            requireUserId()
            db.collection("providers").document(provider.id).update(
                mapOf(
                    "verified" to verified,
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

    suspend fun adminUpdateSupplierDeliveryCharge(
        provider: ProviderListing,
        deliveryCharge: Double,
        freeDeliveryAbove: Double,
        dispatchAddress: String
    ): Result<Unit> {
        val docPath = "providers/${provider.id}"
        return try {
            requireUserId()
            val safeDelivery = deliveryCharge.coerceIn(0.0, 50000.0)
            val safeFreeAbove = freeDeliveryAbove.coerceAtLeast(0.0)
            db.collection("providers").document(provider.id).update(
                mapOf(
                    "deliveryCharge" to safeDelivery,
                    "freeDeliveryAbove" to safeFreeAbove,
                    "dispatchAddress" to dispatchAddress.trim().take(250),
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

    suspend fun adminResolveSupportTicket(
        ticket: SupportTicket,
        status: TicketStatus,
        adminReply: String
    ): Result<Unit> {
        val docPath = "support_tickets/${ticket.id}"
        return try {
            requireUserId()
            db.collection("support_tickets").document(ticket.id).update(
                mapOf(
                    "status" to status.name,
                    "adminReply" to adminReply.trim().take(600),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            sendNotificationInternal(
                recipientUid = ticket.userUid,
                title = "Support Ticket ${status.label}",
                body = "${ticket.subject}: ${adminReply.ifBlank { "Status updated to ${status.label}" }}",
                category = "SUPPORT",
                targetId = ticket.id
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun adminSeedMarketplaceDirectory(): Result<Unit> {
        return try {
            val uid = requireUserId()
            val batch = db.batch()
            val sampleProviders = listOf(
                "seed_designer_1" to mapOf(
                    "ownerUid" to uid,
                    "providerType" to UserRole.DESIGNER.name,
                    "name" to "Aarav Spatial Architects",
                    "location" to "Bengaluru",
                    "specialization" to "Contemporary Villas & Sustainable Homes",
                    "services" to listOf("2D Floor Plans", "3D Elevations", "Interior Detailing", "Vastu Planning"),
                    "experienceYears" to 11L,
                    "startingPrice" to 45000.0,
                    "rating" to 4.9,
                    "reviewCount" to 42L,
                    "completedProjects" to 38L,
                    "bio" to "Award-winning residential architectural practice specializing in passive-cooled modern homes.",
                    "verified" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                "seed_designer_2" to mapOf(
                    "ownerUid" to uid,
                    "providerType" to UserRole.DESIGNER.name,
                    "name" to "Kala & Co. Design Lab",
                    "location" to "Pune",
                    "specialization" to "Duplex & Compact Urban Plots",
                    "services" to listOf("Concept Design", "Structural Drawings", "Walkthrough Renders"),
                    "experienceYears" to 7L,
                    "startingPrice" to 30000.0,
                    "rating" to 4.7,
                    "reviewCount" to 28L,
                    "completedProjects" to 24L,
                    "bio" to "Space-maximizing urban home designers focused on natural daylight and smart layouts.",
                    "verified" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                "seed_contractor_1" to mapOf(
                    "ownerUid" to uid,
                    "providerType" to UserRole.CONTRACTOR.name,
                    "name" to "BuildCore Civil Engineering",
                    "location" to "Pune",
                    "specialization" to "Turnkey Residential Construction",
                    "services" to listOf("RCC Structure", "Turnkey Villa Build", "MEP Execution", "Finishing"),
                    "experienceYears" to 15L,
                    "startingPrice" to 1850.0,
                    "rating" to 4.8,
                    "reviewCount" to 64L,
                    "completedProjects" to 52L,
                    "bio" to "ISO-certified civil contractors delivering transparent milestone-tracked turnkey builds.",
                    "verified" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                "seed_contractor_2" to mapOf(
                    "ownerUid" to uid,
                    "providerType" to UserRole.CONTRACTOR.name,
                    "name" to "IronRidge Builders Pvt Ltd",
                    "location" to "Hyderabad",
                    "specialization" to "Multi-Storey & Commercial Builds",
                    "services" to listOf("Excavation & Foundation", "Superstructure", "Waterproofing"),
                    "experienceYears" to 12L,
                    "startingPrice" to 1750.0,
                    "rating" to 4.6,
                    "reviewCount" to 31L,
                    "completedProjects" to 29L,
                    "bio" to "Precision structural engineering and quality-audited site execution.",
                    "verified" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                "seed_supplier_1" to mapOf(
                    "ownerUid" to uid,
                    "providerType" to UserRole.SUPPLIER.name,
                    "name" to "Deccan Infra Materials",
                    "location" to "Pune",
                    "specialization" to "Cement, TMT Steel & Bulk Aggregates",
                    "services" to listOf("Same-Day Site Delivery", "Bulk Quotations", "Quality Test Certificates"),
                    "experienceYears" to 18L,
                    "startingPrice" to 410.0,
                    "rating" to 4.9,
                    "reviewCount" to 112L,
                    "completedProjects" to 240L,
                    "bio" to "Authorized distributor for Grade-A cement, Fe550D TMT bars, and washed river sand.",
                    "verified" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            sampleProviders.forEach { (id, data) ->
                batch.set(db.collection("providers").document(id), data)
            }

            val sampleMaterials = listOf(
                "seed_mat_cement" to mapOf(
                    "supplierUid" to uid,
                    "supplierName" to "Deccan Infra Materials",
                    "supplierLocation" to "Pune",
                    "category" to MaterialCategory.CEMENT.name,
                    "productName" to "UltraTech OPC 53 Grade Cement",
                    "price" to 415.0,
                    "unit" to "per 50kg bag",
                    "stockQuantity" to 500L,
                    "available" to true,
                    "specifications" to "High early strength IS 12269 certified for RCC structural concrete.",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                "seed_mat_steel" to mapOf(
                    "supplierUid" to uid,
                    "supplierName" to "Deccan Infra Materials",
                    "supplierLocation" to "Pune",
                    "category" to MaterialCategory.STEEL.name,
                    "productName" to "Tata Tiscon Fe550D TMT Rebar (12mm)",
                    "price" to 64500.0,
                    "unit" to "per metric ton",
                    "stockQuantity" to 80L,
                    "available" to true,
                    "specifications" to "Earthquake-resistant ductile TMT bars with mill test certificate.",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                "seed_mat_bricks" to mapOf(
                    "supplierUid" to uid,
                    "supplierName" to "Deccan Infra Materials",
                    "supplierLocation" to "Pune",
                    "category" to MaterialCategory.BRICKS.name,
                    "productName" to "AAC Autoclaved Lightweight Blocks (600x200x150mm)",
                    "price" to 68.0,
                    "unit" to "per block",
                    "stockQuantity" to 2500L,
                    "available" to true,
                    "specifications" to "Thermal insulating, fire-resistant precision masonry blocks.",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                "seed_mat_tiles" to mapOf(
                    "supplierUid" to uid,
                    "supplierName" to "Deccan Infra Materials",
                    "supplierLocation" to "Pune",
                    "category" to MaterialCategory.TILES.name,
                    "productName" to "Kajaria Matte Vitrified Floor Tile (600x1200mm)",
                    "price" to 85.0,
                    "unit" to "per sq. ft.",
                    "stockQuantity" to 1200L,
                    "available" to true,
                    "specifications" to "Low-porosity travertine finish suitable for living and foyer spaces.",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            sampleMaterials.forEach { (id, data) ->
                batch.set(db.collection("materials").document(id), data)
            }

            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "providers")
            Result.failure(e)
        }
    }

    // --- DELIVERY ADDRESS MANAGEMENT ---

    suspend fun saveDeliveryAddress(address: DeliveryAddress): Result<Unit> {
        val docPath = "delivery_addresses"
        return try {
            val uid = requireUserId()
            val err = AddressValidator.validate(address)
            require(err == null) { err ?: "Invalid address details." }

            if (address.isDefault) {
                val existingDefaults = db.collection("delivery_addresses")
                    .whereEqualTo("userUid", uid)
                    .get()
                    .await()
                val batch = db.batch()
                existingDefaults.documents.forEach { doc ->
                    if (doc.id != address.id && doc.getBoolean("isDefault") == true) {
                        batch.update(doc.reference, mapOf("isDefault" to false, "updatedAt" to FieldValue.serverTimestamp()))
                    }
                }
                batch.commit().await()
            }

            if (address.id.isBlank()) {
                db.collection("delivery_addresses").document().set(
                    mapOf(
                        "userUid" to uid,
                        "name" to address.name.trim().take(80),
                        "mobileNumber" to address.mobileNumber.trim().take(18),
                        "houseBuilding" to address.houseBuilding.trim().take(120),
                        "street" to address.street.trim().take(160),
                        "city" to address.city.trim().take(80),
                        "state" to address.state.trim().take(80),
                        "pinCode" to address.pinCode.trim().take(12),
                        "country" to address.country.trim().ifBlank { "India" }.take(80),
                        "isDefault" to address.isDefault,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                db.collection("delivery_addresses").document(address.id).update(
                    mapOf(
                        "name" to address.name.trim().take(80),
                        "mobileNumber" to address.mobileNumber.trim().take(18),
                        "houseBuilding" to address.houseBuilding.trim().take(120),
                        "street" to address.street.trim().take(160),
                        "city" to address.city.trim().take(80),
                        "state" to address.state.trim().take(80),
                        "pinCode" to address.pinCode.trim().take(12),
                        "country" to address.country.trim().ifBlank { "India" }.take(80),
                        "isDefault" to address.isDefault,
                        "updatedAt" to FieldValue.serverTimestamp()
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

    suspend fun deleteDeliveryAddress(addressId: String): Result<Unit> {
        val docPath = "delivery_addresses/$addressId"
        return try {
            requireUserId()
            db.collection("delivery_addresses").document(addressId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- PORTFOLIO PROJECTS (DESIGNER & CONTRACTOR) ---

    suspend fun savePortfolioProject(project: PortfolioProject): Result<Unit> {
        val docPath = "portfolio_projects"
        return try {
            val uid = requireUserId()
            require(project.projectName.trim().length >= 2) { "Project name is required." }
            require(project.location.trim().length >= 2) { "Project location is required." }
            require(project.description.trim().length >= 4) { "Project description is required." }
            require(project.completionDate.trim().length >= 2) { "Completion date is required." }
            require(project.projectType.trim().length >= 2) { "Project type is required." }
            val safeRole = if (project.providerType == UserRole.DESIGNER.name) UserRole.DESIGNER.name else UserRole.CONTRACTOR.name
            val safeImages = project.images.filter { it.isNotBlank() }.take(6)

            if (project.id.isBlank()) {
                db.collection("portfolio_projects").document().set(
                    mapOf(
                        "providerUid" to uid,
                        "providerType" to safeRole,
                        "projectName" to project.projectName.trim().take(120),
                        "location" to project.location.trim().take(100),
                        "description" to project.description.trim().take(800),
                        "completionDate" to project.completionDate.trim().take(40),
                        "projectType" to project.projectType.trim().take(60),
                        "images" to safeImages,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                db.collection("portfolio_projects").document(project.id).update(
                    mapOf(
                        "projectName" to project.projectName.trim().take(120),
                        "location" to project.location.trim().take(100),
                        "description" to project.description.trim().take(800),
                        "completionDate" to project.completionDate.trim().take(40),
                        "projectType" to project.projectType.trim().take(60),
                        "images" to safeImages,
                        "updatedAt" to FieldValue.serverTimestamp()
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

    suspend fun deletePortfolioProject(projectId: String): Result<Unit> {
        val docPath = "portfolio_projects/$projectId"
        return try {
            requireUserId()
            db.collection("portfolio_projects").document(projectId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- VERIFIED CUSTOMER RATINGS & REVIEWS ---

    suspend fun submitVerifiedReview(
        project: ConstructionProject,
        provider: ProviderListing,
        customerName: String,
        rating: Int,
        comment: String
    ): Result<Unit> {
        val docPath = "reviews"
        return try {
            val uid = requireUserId()
            require(project.customerUid == uid) { "Only the project homeowner can submit a review." }
            require(project.statusEnum == ProjectStatus.COMPLETED) {
                "Reviews can only be submitted after the project is marked Completed."
            }
            val matchesProvider = when (provider.providerRole) {
                UserRole.DESIGNER -> project.selectedDesignerUid == provider.ownerUid
                UserRole.CONTRACTOR -> project.selectedContractorUid == provider.ownerUid
                else -> false
            }
            require(matchesProvider) { "You can only review a Designer or Contractor assigned to this completed project." }
            require(rating in 1..5) { "Rating must be between 1 and 5 stars." }

            val reviewId = "${uid}_${project.id}"
            val reviewRef = db.collection("reviews").document(reviewId)
            val existing = reviewRef.get().await()
            if (existing.exists()) {
                throw IllegalStateException("You have already submitted a verified review for ${project.name}.")
            }
            val dateLabel = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            reviewRef.set(
                mapOf(
                    "providerUid" to provider.ownerUid,
                    "providerType" to provider.providerRole.name,
                    "customerUid" to uid,
                    "customerName" to customerName.ifBlank { project.customerName }.ifBlank { "Verified Customer" }.take(80),
                    "projectId" to project.id,
                    "projectName" to project.name.take(100),
                    "rating" to rating,
                    "comment" to comment.trim().take(800),
                    "reviewDate" to dateLabel,
                    "moderatedHidden" to false,
                    "moderationReason" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun adminModerateReview(reviewId: String, hidden: Boolean, reason: String): Result<Unit> {
        val docPath = "reviews/$reviewId"
        return try {
            requireUserId()
            db.collection("reviews").document(reviewId).update(
                mapOf(
                    "moderatedHidden" to hidden,
                    "moderationReason" to reason.trim().take(300),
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

    // --- CUSTOMER COMPLAINTS (SUPPLIER & CONSTRUCTION COMPANY) ---

    suspend fun createComplaint(
        customerName: String,
        targetUid: String,
        targetName: String,
        targetRole: UserRole,
        orderId: String = "",
        projectId: String = "",
        subject: String,
        description: String
    ): Result<Unit> {
        val docPath = "complaints"
        return try {
            val uid = requireUserId()
            require(targetRole in listOf(UserRole.SUPPLIER, UserRole.CONTRACTOR)) {
                "Complaints are routed to Material Suppliers or Construction Companies."
            }
            require(subject.trim().length >= 2) { "Complaint subject is required." }
            require(description.trim().length >= 4) { "Please describe the issue in detail." }
            val ref = db.collection("complaints").document()
            ref.set(
                mapOf(
                    "customerUid" to uid,
                    "customerName" to customerName.ifBlank { "Customer" }.take(80),
                    "targetUid" to targetUid,
                    "targetName" to targetName.ifBlank { targetRole.displayName }.take(100),
                    "targetRole" to targetRole.name,
                    "orderId" to orderId.trim().take(128),
                    "projectId" to projectId.trim().take(128),
                    "subject" to subject.trim().take(140),
                    "description" to description.trim().take(1000),
                    "status" to ComplaintStatus.OPEN.name,
                    "providerResponse" to "",
                    "adminNote" to "",
                    "participantUids" to listOf(uid, targetUid).distinct(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            sendNotificationInternal(
                recipientUid = targetUid,
                title = "New Customer Complaint",
                body = "${subject.trim().take(80)} raised by ${customerName.ifBlank { "Customer" }}.",
                category = "COMPLAINT",
                targetId = ref.id
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun respondToComplaint(
        complaint: ComplaintRecord,
        newStatus: ComplaintStatus,
        providerResponse: String,
        adminNote: String? = null
    ): Result<Unit> {
        val docPath = "complaints/${complaint.id}"
        return try {
            requireUserId()
            val updates = mutableMapOf<String, Any>(
                "status" to newStatus.name,
                "providerResponse" to providerResponse.trim().take(800),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (adminNote != null) {
                updates["adminNote"] = adminNote.trim().take(500)
            }
            db.collection("complaints").document(complaint.id).update(updates).await()
            sendNotificationInternal(
                recipientUid = complaint.customerUid,
                title = "Complaint ${newStatus.label}",
                body = "${complaint.subject}: ${providerResponse.trim().ifBlank { "Status updated to ${newStatus.label}" }}",
                category = "COMPLAINT",
                targetId = complaint.id
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    // --- UNIFIED CUSTOMER MESSAGING & INQUIRY HISTORY ---

    suspend fun sendMessageOrInquiry(
        customerUid: String,
        customerName: String,
        professionalUid: String,
        professionalName: String,
        professionalRole: UserRole,
        senderName: String,
        senderRole: UserRole,
        text: String,
        isInquiry: Boolean = false,
        relatedProjectId: String = "",
        relatedInquiryId: String = ""
    ): Result<String> {
        val convId = MessagingKeyHelper.conversationId(customerUid, professionalUid)
        val docPath = "conversations/$convId"
        return try {
            val uid = requireUserId()
            val cleanText = text.trim().take(1200)
            require(cleanText.isNotEmpty()) { "Message cannot be empty." }
            require(professionalRole in listOf(UserRole.DESIGNER, UserRole.CONTRACTOR)) {
                "Messaging is supported with Designers and Construction Companies."
            }

            val convRef = db.collection("conversations").document(convId)
            val msgRef = convRef.collection("messages").document()
            val participants = listOf(customerUid, professionalUid).distinct()
            val senderIsCustomer = uid == customerUid
            val effectiveInquiryId = relatedInquiryId.ifBlank {
                if (isInquiry) "INQ_${System.currentTimeMillis()}" else ""
            }.take(128)

            db.runTransaction { tx ->
                val convSnap = tx.get(convRef)
                if (!convSnap.exists()) {
                    tx.set(
                        convRef,
                        mapOf(
                            "customerUid" to customerUid,
                            "customerName" to customerName.ifBlank { "Customer" }.take(80),
                            "professionalUid" to professionalUid,
                            "professionalName" to professionalName.ifBlank { professionalRole.displayName }.take(100),
                            "professionalRole" to professionalRole.name,
                            "relatedProjectId" to relatedProjectId.take(128),
                            "relatedInquiryId" to effectiveInquiryId,
                            "lastMessage" to cleanText.take(500),
                            "lastSenderUid" to uid,
                            "unreadByCustomer" to if (senderIsCustomer) 0 else 1,
                            "unreadByProfessional" to if (senderIsCustomer) 1 else 0,
                            "participantUids" to participants,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    val prevCustUnread = convSnap.getLong("unreadByCustomer")?.toInt() ?: 0
                    val prevProfUnread = convSnap.getLong("unreadByProfessional")?.toInt() ?: 0
                    val updates = mutableMapOf<String, Any>(
                        "lastMessage" to cleanText.take(500),
                        "lastSenderUid" to uid,
                        "unreadByCustomer" to if (senderIsCustomer) 0 else (prevCustUnread + 1),
                        "unreadByProfessional" to if (senderIsCustomer) (prevProfUnread + 1) else 0,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (relatedProjectId.isNotBlank()) updates["relatedProjectId"] = relatedProjectId.take(128)
                    if (effectiveInquiryId.isNotBlank()) updates["relatedInquiryId"] = effectiveInquiryId
                    tx.update(convRef, updates)
                }

                tx.set(
                    msgRef,
                    mapOf(
                        "conversationId" to convId,
                        "senderUid" to uid,
                        "senderName" to senderName.ifBlank { senderRole.displayName }.take(100),
                        "senderRole" to senderRole.name,
                        "text" to cleanText,
                        "messageType" to if (isInquiry) "INQUIRY" else "TEXT",
                        "relatedProjectId" to relatedProjectId.take(128),
                        "relatedInquiryId" to effectiveInquiryId,
                        "readByCustomer" to senderIsCustomer,
                        "readByProfessional" to !senderIsCustomer,
                        "participantUids" to participants,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                null
            }.await()

            val recipient = if (senderIsCustomer) professionalUid else customerUid
            sendNotificationInternal(
                recipientUid = recipient,
                title = if (isInquiry) "New Customer Inquiry" else "New Message from ${senderName.ifBlank { senderRole.displayName }}",
                body = cleanText.take(160),
                category = "MESSAGE",
                targetId = convId
            )
            Result.success(convId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markConversationRead(conversationId: String, readerIsCustomer: Boolean) {
        runCatching {
            requireUserId()
            val field = if (readerIsCustomer) "unreadByCustomer" else "unreadByProfessional"
            db.collection("conversations").document(conversationId).update(
                mapOf(field to 0, "updatedAt" to FieldValue.serverTimestamp())
            ).await()
        }
    }

    // --- SUPPLIER SETTLEMENT TRACKING (ADMIN CONTROLLED) ---

    suspend fun adminUpdateSettlementStatus(
        settlement: SettlementRecord,
        newStatus: SettlementStatus,
        settlementReferenceId: String,
        settlementDate: String
    ): Result<Unit> {
        val docPath = "settlements/${settlement.id}"
        return try {
            requireUserId()
            val paySnap = db.collection("payments").document(settlement.orderId).get().await()
            val payStatus = PaymentStatus.fromRaw(paySnap.getString("status").orEmpty())
            if (newStatus == SettlementStatus.SETTLED) {
                val guardError = SettlementCalculator.canMarkSettled(
                    paymentStatus = payStatus,
                    settlementReferenceId = settlementReferenceId,
                    settlementDate = settlementDate
                )
                require(guardError == null) { guardError ?: "Cannot mark settlement Settled." }
            }

            db.collection("settlements").document(settlement.id).update(
                mapOf(
                    "settlementStatus" to newStatus.name,
                    "settlementReferenceId" to settlementReferenceId.trim().take(128),
                    "settlementDate" to settlementDate.trim().take(40),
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
}
