package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp

const val RAZORPAY_MERCHANT_LINK = "https://razorpay.me/@swapnilshivajisonawane"

enum class ThemeMode(val label: String) {
    SYSTEM("System Default"),
    LIGHT("Light Mode"),
    DARK("Dark Mode");

    companion object {
        fun fromRaw(raw: String): ThemeMode =
            entries.firstOrNull { it.name == raw } ?: SYSTEM
    }
}

enum class UserRole(val displayName: String, val dashboardLabel: String) {
    CUSTOMER("Customer", "Customer Dashboard"),
    DESIGNER("Architect / Designer", "Designer Studio"),
    CONTRACTOR("Construction Company", "Contractor Ops"),
    SUPPLIER("Material Supplier", "Supplier Hub"),
    ADMIN("Platform Admin", "Admin Control");

    companion object {
        fun fromRaw(raw: String): UserRole =
            entries.firstOrNull { it.name == raw } ?: CUSTOMER
    }
}

enum class AccessStatus(val label: String) {
    PENDING("Pending Admin Review"),
    APPROVED("Approved"),
    ACTION_REQUIRED("Corrections Required"),
    REJECTED("Access Declined"),
    SUSPENDED("Suspended");

    companion object {
        fun fromRaw(raw: String): AccessStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class BusinessDocType(
    val defaultTitle: String,
    val description: String
) {
    GST_CERTIFICATE(
        "GST Registration Certificate",
        "Official Form GST REG-06 certificate (PDF, JPG, or PNG)"
    ),
    BUSINESS_LICENSE(
        "Company / Business License",
        "Incorporation certificate, Shop Act, or municipal trade license"
    ),
    OWNER_ID_PROOF(
        "Owner / Authorized ID Proof",
        "PAN card, Aadhaar, or Passport of business owner / authorized signatory"
    ),
    ROLE_SPECIFIC_DOC(
        "Business Supporting Document",
        "COA registration, civil contractor license, or warehouse quality certificate"
    );

    companion object {
        fun fromRaw(raw: String): BusinessDocType =
            entries.firstOrNull { it.name == raw } ?: ROLE_SPECIFIC_DOC

        fun titleForRole(docType: BusinessDocType, role: UserRole): String = when (docType) {
            ROLE_SPECIFIC_DOC -> when (role) {
                UserRole.DESIGNER -> "COA Registration / Architecture Portfolio"
                UserRole.CONTRACTOR -> "Civil Contractor License / Safety Cert"
                UserRole.SUPPLIER -> "Warehouse / Supplier Quality License"
                else -> docType.defaultTitle
            }
            else -> docType.defaultTitle
        }
    }
}

enum class PropertyType(val label: String) {
    INDEPENDENT_HOUSE("Independent House"),
    VILLA("Villa"),
    APARTMENT("Apartment"),
    DUPLEX("Duplex"),
    COMMERCIAL("Commercial Property");

    companion object {
        fun fromRaw(raw: String): PropertyType =
            entries.firstOrNull { it.name == raw } ?: INDEPENDENT_HOUSE
    }
}

enum class AreaUnit(val label: String) {
    SQ_FT("sq. ft."),
    SQ_M("sq. m.");

    companion object {
        fun fromRaw(raw: String): AreaUnit =
            entries.firstOrNull { it.name == raw } ?: SQ_FT
    }
}

enum class ProjectStatus(val label: String) {
    DRAFT("Draft"),
    PLANNING("Planning"),
    DESIGNER_SELECTION("Designer Selection"),
    DESIGN_IN_PROGRESS("Design in Progress"),
    DESIGN_APPROVED("Design Approved"),
    CONTRACTOR_SELECTION("Contractor Selection"),
    QUOTATION_PENDING("Quotation Pending"),
    CONSTRUCTION_STARTED("Construction Started"),
    IN_PROGRESS("In Progress"),
    COMPLETED("Completed"),
    ON_HOLD("On Hold"),
    CANCELLED("Cancelled");

    companion object {
        fun fromRaw(raw: String): ProjectStatus =
            entries.firstOrNull { it.name == raw } ?: PLANNING
    }
}

enum class MaterialCategory(val label: String) {
    CEMENT("Cement"),
    STEEL("Steel"),
    BRICKS("Bricks"),
    SAND("Sand"),
    AGGREGATES("Aggregates"),
    TILES("Tiles"),
    ELECTRICAL("Electrical"),
    PLUMBING("Plumbing"),
    PAINT("Paint"),
    DOORS_WINDOWS("Doors & Windows"),
    OTHER("Other Materials");

    companion object {
        fun fromRaw(raw: String): MaterialCategory =
            entries.firstOrNull { it.name == raw } ?: OTHER
    }
}

enum class RequestStatus(val label: String) {
    PENDING("Pending"),
    QUOTED("Quoted"),
    ACCEPTED("Accepted"),
    REJECTED("Rejected"),
    CANCELLED("Cancelled");

    companion object {
        fun fromRaw(raw: String): RequestStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class QuotationStatus(val label: String) {
    PENDING("Pending Review"),
    ACCEPTED("Accepted"),
    REJECTED("Rejected"),
    PAID("Paid");

    companion object {
        fun fromRaw(raw: String): QuotationStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class DesignStatus(val label: String) {
    SUBMITTED("Submitted for Review"),
    REVISION_REQUESTED("Revision Requested"),
    APPROVED("Approved");

    companion object {
        fun fromRaw(raw: String): DesignStatus =
            entries.firstOrNull { it.name == raw } ?: SUBMITTED
    }
}

enum class PaymentStatus(val label: String) {
    SUCCESS("Verified Paid"),
    PENDING("Pending"),
    FAILED("Failed"),
    EXPIRED("Expired"),
    CANCELLED("Cancelled");

    val isPaid: Boolean get() = this == SUCCESS
    val isInProgress: Boolean get() = this == PENDING

    companion object {
        fun fromRaw(raw: String): PaymentStatus {
            val normalized = raw.trim().uppercase()
            if (normalized == "PAID" || normalized == "CAPTURED" || normalized == "SIMULATED_SUCCESS") return SUCCESS
            return entries.firstOrNull { it.name == normalized } ?: PENDING
        }
    }
}

enum class QrCheckoutStatus(val label: String) {
    PENDING("Awaiting Payment"),
    SUCCESS("Payment Verified"),
    FAILED("Payment Failed"),
    EXPIRED("Checkout Expired"),
    CANCELLED("Checkout Cancelled")
}

enum class ComplaintStatus(val label: String) {
    OPEN("Open"),
    IN_PROGRESS("In Progress"),
    RESOLVED("Resolved"),
    CLOSED("Closed");

    companion object {
        fun fromRaw(raw: String): ComplaintStatus =
            entries.firstOrNull { it.name == raw } ?: OPEN
    }
}

enum class SettlementStatus(val label: String) {
    PENDING("Pending"),
    PROCESSING("Processing"),
    SETTLED("Settled"),
    FAILED("Failed");

    companion object {
        fun fromRaw(raw: String): SettlementStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class OrderStatus(val label: String, val stepIndex: Int, val summary: String) {
    PAYMENT_CONFIRMED("Payment Confirmed", 0, "Verified payment received and order locked"),
    PROCESSING("Order Processing", 1, "Supplier is packing and preparing dispatch"),
    DISPATCHED("Dispatched", 2, "Loaded and handed over to transport partner"),
    OUT_FOR_DELIVERY("Out for Delivery", 3, "Vehicle en route to delivery site"),
    DELIVERED("Delivered", 4, "Materials delivered and received at site");

    fun nextStage(): OrderStatus? = entries.getOrNull(stepIndex + 1)

    companion object {
        fun fromRaw(raw: String): OrderStatus =
            entries.firstOrNull { it.name == raw } ?: PAYMENT_CONFIRMED
    }
}

enum class TicketStatus(val label: String) {
    OPEN("Open"),
    IN_PROGRESS("In Progress"),
    RESOLVED("Resolved");

    companion object {
        fun fromRaw(raw: String): TicketStatus =
            entries.firstOrNull { it.name == raw } ?: OPEN
    }
}

enum class TicketCategory(val label: String) {
    COMPLAINT("Complaint"),
    BUG("Technical Issue"),
    ASSISTANCE("General Assistance"),
    PAYMENT_ISSUE("Payment Support");

    companion object {
        fun fromRaw(raw: String): TicketCategory =
            entries.firstOrNull { it.name == raw } ?: ASSISTANCE
    }
}

@Keep
@IgnoreExtraProperties
data class UserAccount(
    @DocumentId val id: String = "",
    val uid: String = "",
    val fullName: String = "",
    val email: String = "",
    val phone: String = "",
    val address: String = "",
    val photoUrl: String = "",
    val role: String = UserRole.CUSTOMER.name,
    val accessStatus: String = AccessStatus.PENDING.name,
    val businessName: String = "",
    val gstin: String = "",
    val businessEmail: String = "",
    val businessAddress: String = "",
    val mobileVerified: Boolean = false,
    val specialization: String = "",
    val location: String = "",
    val experienceYears: Long = 0L,
    val startingPrice: Double = 0.0,
    val bio: String = "",
    val adminNote: String = "",
    val rejectionReason: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val roleEnum: UserRole get() = UserRole.fromRaw(role)
    val accessStatusEnum: AccessStatus get() = AccessStatus.fromRaw(accessStatus)
}

@Keep
@IgnoreExtraProperties
data class BusinessDocument(
    @DocumentId val id: String = "",
    val ownerUid: String = "",
    val docType: String = BusinessDocType.GST_CERTIFICATE.name,
    val label: String = "",
    val fileName: String = "",
    val mimeType: String = "",
    val fileSizeBytes: Long = 0L,
    val contentBase64: String = "",
    val verificationStatus: String = "SUBMITTED",
    val adminRemarks: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val docTypeEnum: BusinessDocType get() = BusinessDocType.fromRaw(docType)
}

@Keep
@IgnoreExtraProperties
data class GstinRegistryEntry(
    @DocumentId val id: String = "",
    val gstin: String = "",
    val ownerUid: String = "",
    val businessName: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ProviderListing(
    @DocumentId val id: String = "",
    val ownerUid: String = "",
    val providerType: String = UserRole.DESIGNER.name,
    val name: String = "",
    val location: String = "",
    val specialization: String = "",
    val services: List<String> = emptyList(),
    val experienceYears: Long = 0L,
    val startingPrice: Double = 0.0,
    val rating: Double = 4.8,
    val reviewCount: Long = 0L,
    val completedProjects: Long = 0L,
    val ongoingProjects: Long = 0L,
    val bio: String = "",
    val companyLogo: String = "",
    val businessAddress: String = "",
    val contactPhone: String = "",
    val contactEmail: String = "",
    val showContactPublicly: Boolean = true,
    val portfolioImages: List<String> = emptyList(),
    val deliveryCharge: Double = 0.0,
    val freeDeliveryAbove: Double = 0.0,
    val dispatchAddress: String = "",
    val verified: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val providerRole: UserRole get() = UserRole.fromRaw(providerType)
}

@Keep
@IgnoreExtraProperties
data class MaterialItem(
    @DocumentId val id: String = "",
    val supplierUid: String = "",
    val supplierName: String = "",
    val supplierLocation: String = "",
    val category: String = MaterialCategory.CEMENT.name,
    val productName: String = "",
    val price: Double = 0.0,
    val unit: String = "",
    val stockQuantity: Long = 100L,
    val minStockLevel: Long = 10L,
    val minOrderQuantity: Long = 1L,
    val maxOrderQuantity: Long = 0L,
    val bulkMinQuantity: Long = 0L,
    val bulkDiscountPercent: Double = 0.0,
    val available: Boolean = true,
    val specifications: String = "",
    val imageUrl: String = "",
    val imageStoragePath: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val categoryEnum: MaterialCategory get() = MaterialCategory.fromRaw(category)
    val effectiveMinOrderQty: Long get() = minOrderQuantity.coerceAtLeast(1L)
}

data class MaterialCartEntry(
    val item: MaterialItem,
    val quantity: Int = 1
)

@Keep
@IgnoreExtraProperties
data class ConstructionProject(
    @DocumentId val id: String = "",
    val customerUid: String = "",
    val customerName: String = "",
    val name: String = "",
    val location: String = "",
    val plotArea: Double = 0.0,
    val areaUnit: String = AreaUnit.SQ_FT.name,
    val propertyType: String = PropertyType.INDEPENDENT_HOUSE.name,
    val floors: Long = 1L,
    val budget: Double = 0.0,
    val preferredStyle: String = "",
    val expectedStartDate: String = "",
    val additionalRequirements: String = "",
    val referenceImageUri: String = "",
    val status: String = ProjectStatus.PLANNING.name,
    val progressPercent: Long = 0L,
    val selectedDesignerUid: String = "",
    val selectedDesignerName: String = "",
    val selectedContractorUid: String = "",
    val selectedContractorName: String = "",
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val statusEnum: ProjectStatus get() = ProjectStatus.fromRaw(status)
    val propertyTypeEnum: PropertyType get() = PropertyType.fromRaw(propertyType)
    val areaUnitEnum: AreaUnit get() = AreaUnit.fromRaw(areaUnit)
}

@Keep
@IgnoreExtraProperties
data class TimelineEvent(
    @DocumentId val id: String = "",
    val projectId: String = "",
    val title: String = "",
    val description: String = "",
    val actorUid: String = "",
    val actorName: String = "",
    val actorRole: String = UserRole.CUSTOMER.name,
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class DesignDocument(
    @DocumentId val id: String = "",
    val projectId: String = "",
    val title: String = "",
    val versionLabel: String = "",
    val notes: String = "",
    val customerFeedback: String = "",
    val designerUid: String = "",
    val designerName: String = "",
    val customerUid: String = "",
    val status: String = DesignStatus.SUBMITTED.name,
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val statusEnum: DesignStatus get() = DesignStatus.fromRaw(status)
}

@Keep
@IgnoreExtraProperties
data class ServiceRequest(
    @DocumentId val id: String = "",
    val customerUid: String = "",
    val customerName: String = "",
    val providerUid: String = "",
    val providerName: String = "",
    val providerType: String = UserRole.DESIGNER.name,
    val projectId: String = "",
    val projectName: String = "",
    val requirements: String = "",
    val materialItemsSummary: String = "",
    val status: String = RequestStatus.PENDING.name,
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val statusEnum: RequestStatus get() = RequestStatus.fromRaw(status)
    val providerRole: UserRole get() = UserRole.fromRaw(providerType)
}

enum class InstallmentStatus(val label: String) {
    PENDING("Pending"),
    PAID("Paid"),
    OVERDUE("Overdue"),
    FAILED("Failed");

    companion object {
        fun fromRaw(raw: String): InstallmentStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

@Keep
@IgnoreExtraProperties
data class InstallmentScheduleTemplate(
    val index: Int = 1,
    val title: String = "",
    val amount: Double = 0.0,
    val dueDate: String = ""
)

@Keep
@IgnoreExtraProperties
data class ConstructionInstallment(
    val index: Int = 1,
    val title: String = "",
    val amount: Double = 0.0,
    val dueDate: String = "",
    val status: String = InstallmentStatus.PENDING.name,
    val paymentId: String = "",
    val transactionRef: String = "",
    val paidAtEpochMs: Long = 0L
) {
    val statusEnum: InstallmentStatus get() = InstallmentStatus.fromRaw(status)
}

@Keep
@IgnoreExtraProperties
data class InstallmentPlan(
    @DocumentId val id: String = "",
    val quotationId: String = "",
    val projectId: String = "",
    val projectName: String = "",
    val customerUid: String = "",
    val customerName: String = "",
    val contractorUid: String = "",
    val contractorName: String = "",
    val providerType: String = UserRole.CONTRACTOR.name,
    val totalAmount: Double = 0.0,
    val paidAmount: Double = 0.0,
    val installmentCount: Int = 1,
    val paidInstallmentsCount: Int = 0,
    val installments: List<ConstructionInstallment> = emptyList(),
    val paymentMode: String = "",
    val paymentStatus: String = "",
    val mockTransactionId: String = "",
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Quotation(
    @DocumentId val id: String = "",
    val requestId: String = "",
    val projectId: String = "",
    val projectName: String = "",
    val customerUid: String = "",
    val customerName: String = "",
    val providerUid: String = "",
    val providerName: String = "",
    val providerType: String = UserRole.DESIGNER.name,
    val quotedPrice: Double = 0.0,
    val description: String = "",
    val validityDate: String = "",
    val paymentTerms: String = "",
    val status: String = QuotationStatus.PENDING.name,
    val installmentsEnabled: Boolean = false,
    val installmentCount: Int = 1,
    val installmentSchedule: List<InstallmentScheduleTemplate> = emptyList(),
    val paidAmount: Double = 0.0,
    val paidInstallmentsCount: Int = 0,
    val paymentMode: String = "",
    val paymentStatus: String = "",
    val mockTransactionId: String = "",
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val statusEnum: QuotationStatus get() = QuotationStatus.fromRaw(status)
    val providerRole: UserRole get() = UserRole.fromRaw(providerType)
}

@Keep
@IgnoreExtraProperties
data class PaymentRecord(
    @DocumentId val id: String = "",
    val customerUid: String = "",
    val customerName: String = "",
    val providerUid: String = "",
    val providerName: String = "",
    val projectId: String = "",
    val quotationId: String = "",
    val installmentPlanId: String = "",
    val installmentIndex: Int = 0,
    val description: String = "",
    val amount: Double = 0.0,
    val paymentMethod: String = "RAZORPAY_TEST",
    val orderId: String = "",
    val transactionRef: String = "",
    val razorpayOrderId: String = "",
    val razorpayPaymentId: String = "",
    val razorpaySignature: String = "",
    val signatureVerified: Boolean = false,
    val verificationSource: String = "",
    val paymentMode: String = "",
    val paymentStatus: String = "",
    val mockTransactionId: String = "",
    val status: String = PaymentStatus.SUCCESS.name,
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val statusEnum: PaymentStatus get() = PaymentStatus.fromRaw(status)
}

@Keep
@IgnoreExtraProperties
data class AppNotification(
    @DocumentId val id: String = "",
    val recipientUid: String = "",
    val title: String = "",
    val body: String = "",
    val category: String = "PROJECT",
    val targetId: String = "",
    val read: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SupportTicket(
    @DocumentId val id: String = "",
    val userUid: String = "",
    val userName: String = "",
    val userRole: String = UserRole.CUSTOMER.name,
    val subject: String = "",
    val category: String = TicketCategory.ASSISTANCE.name,
    val message: String = "",
    val status: String = TicketStatus.OPEN.name,
    val adminReply: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val statusEnum: TicketStatus get() = TicketStatus.fromRaw(status)
    val categoryEnum: TicketCategory get() = TicketCategory.fromRaw(category)
}

@Keep
@IgnoreExtraProperties
data class MaterialOrderLine(
    val materialId: String = "",
    val productName: String = "",
    val category: String = MaterialCategory.OTHER.name,
    val unit: String = "",
    val unitPrice: Double = 0.0,
    val baseUnitPrice: Double = 0.0,
    val discountPercent: Double = 0.0,
    val quantity: Long = 1L,
    val lineTotal: Double = 0.0
)

@Keep
@IgnoreExtraProperties
data class PendingCheckoutSession(
    @DocumentId val id: String = "",
    val orderId: String = "",
    val orderNumber: String = "",
    val checkoutType: String = "MATERIAL", // MATERIAL | QUOTATION | INSTALLMENT
    val customerUid: String = "",
    val customerName: String = "",
    val payeeUid: String = "",
    val payeeName: String = "",
    val projectId: String = "",
    val projectName: String = "",
    val quotationId: String = "",
    val installmentPlanId: String = "",
    val installmentIndex: Int = 0,
    val installmentTitle: String = "",
    val deliveryAddress: String = "",
    val notes: String = "",
    val lines: List<MaterialOrderLine> = emptyList(),
    val subtotal: Double = 0.0,
    val bulkDiscountAmount: Double = 0.0,
    val deliveryCharge: Double = 0.0,
    val gstAmount: Double = 0.0,
    val totalAmount: Double = 0.0,
    val razorpayOrderId: String = "",
    val razorpayPaymentId: String = "",
    val razorpaySignature: String = "",
    val razorpayPaymentLinkId: String = "",
    val razorpayQrId: String = "",
    val razorpayQrImageUrl: String = "",
    val paymentLinkUrl: String = "",
    val qrPayload: String = "",
    val liveApiBacked: Boolean = false,
    val status: String = "PENDING", // PENDING | PAID | EXPIRED | FAILED | CANCELLED
    val failureReason: String = "",
    val transactionRef: String = "",
    val paymentMode: String = "",
    val paymentStatus: String = "",
    val mockTransactionId: String = "",
    val expiresAtEpochMs: Long = 0L,
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class OrderStatusHistoryEntry(
    val status: String = OrderStatus.PAYMENT_CONFIRMED.name,
    val title: String = "",
    val remarks: String = "",
    val updatedByUid: String = "",
    val updatedByName: String = "",
    val timestampEpochMs: Long = 0L
) {
    val statusEnum: OrderStatus get() = OrderStatus.fromRaw(status)
}

@Keep
@IgnoreExtraProperties
data class MaterialOrder(
    @DocumentId val id: String = "",
    val orderNumber: String = "",
    val customerUid: String = "",
    val customerName: String = "",
    val supplierUid: String = "",
    val supplierName: String = "",
    val projectId: String = "",
    val projectName: String = "",
    val deliveryAddress: String = "",
    val notes: String = "",
    val items: List<MaterialOrderLine> = emptyList(),
    val subtotal: Double = 0.0,
    val bulkDiscountAmount: Double = 0.0,
    val deliveryCharge: Double = 0.0,
    val gstAmount: Double = 0.0,
    val totalAmount: Double = 0.0,
    val paymentId: String = "",
    val transactionRef: String = "",
    val razorpayOrderId: String = "",
    val razorpayPaymentId: String = "",
    val razorpaySignature: String = "",
    val paymentMode: String = "",
    val mockTransactionId: String = "",
    val paymentStatus: String = PaymentStatus.SUCCESS.name,
    val orderStatus: String = OrderStatus.PAYMENT_CONFIRMED.name,
    val estimatedDeliveryDate: String = "",
    val deliveryPartner: String = "",
    val trackingId: String = "",
    val dispatchRemarks: String = "",
    val statusHistory: List<OrderStatusHistoryEntry> = emptyList(),
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val orderStatusEnum: OrderStatus get() = OrderStatus.fromRaw(orderStatus)
    val paymentStatusEnum: PaymentStatus get() = PaymentStatus.fromRaw(paymentStatus)
}

@Keep
@IgnoreExtraProperties
data class DeliveryAddress(
    @DocumentId val id: String = "",
    val userUid: String = "",
    val name: String = "",
    val mobileNumber: String = "",
    val houseBuilding: String = "",
    val street: String = "",
    val city: String = "",
    val state: String = "",
    val pinCode: String = "",
    val country: String = "India",
    @get:PropertyName("isDefault") @PropertyName("isDefault")
    val isDefault: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PortfolioProject(
    @DocumentId val id: String = "",
    val providerUid: String = "",
    val providerType: String = UserRole.CONTRACTOR.name,
    val projectName: String = "",
    val location: String = "",
    val description: String = "",
    val completionDate: String = "",
    val projectType: String = "",
    val images: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ProviderReview(
    @DocumentId val id: String = "",
    val providerUid: String = "",
    val providerType: String = UserRole.CONTRACTOR.name,
    val customerUid: String = "",
    val customerName: String = "",
    val projectId: String = "",
    val projectName: String = "",
    val rating: Int = 5,
    val comment: String = "",
    val reviewDate: String = "",
    val moderatedHidden: Boolean = false,
    val moderationReason: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ComplaintRecord(
    @DocumentId val id: String = "",
    val customerUid: String = "",
    val customerName: String = "",
    val targetUid: String = "",
    val targetName: String = "",
    val targetRole: String = UserRole.SUPPLIER.name,
    val orderId: String = "",
    val projectId: String = "",
    val subject: String = "",
    val description: String = "",
    val status: String = ComplaintStatus.OPEN.name,
    val providerResponse: String = "",
    val adminNote: String = "",
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val statusEnum: ComplaintStatus get() = ComplaintStatus.fromRaw(status)
}

@Keep
@IgnoreExtraProperties
data class ConversationThread(
    @DocumentId val id: String = "",
    val customerUid: String = "",
    val customerName: String = "",
    val professionalUid: String = "",
    val professionalName: String = "",
    val professionalRole: String = UserRole.DESIGNER.name,
    val relatedProjectId: String = "",
    val relatedInquiryId: String = "",
    val lastMessage: String = "",
    val lastSenderUid: String = "",
    val unreadByCustomer: Int = 0,
    val unreadByProfessional: Int = 0,
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessageRecord(
    @DocumentId val id: String = "",
    val conversationId: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val senderRole: String = UserRole.CUSTOMER.name,
    val text: String = "",
    val messageType: String = "TEXT", // TEXT | INQUIRY
    val relatedProjectId: String = "",
    val relatedInquiryId: String = "",
    val readByCustomer: Boolean = false,
    val readByProfessional: Boolean = false,
    val participantUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SettlementRecord(
    @DocumentId val id: String = "",
    val supplierUid: String = "",
    val supplierName: String = "",
    val orderId: String = "",
    val paymentId: String = "",
    val razorpayPaymentId: String = "",
    val orderAmount: Double = 0.0,
    val platformCommission: Double = 0.0,
    val supplierPayableAmount: Double = 0.0,
    val settlementStatus: String = SettlementStatus.PENDING.name,
    val settlementDate: String = "",
    val settlementReferenceId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val settlementStatusEnum: SettlementStatus get() = SettlementStatus.fromRaw(settlementStatus)
}

data class PaymentConfirmationReceipt(
    val smartBuildOrderId: String,
    val orderNumber: String,
    val razorpayOrderId: String,
    val razorpayPaymentId: String,
    val amountInr: Double,
    val paymentDateLabel: String,
    val payeeName: String,
    val description: String,
    val verificationSource: String,
    val paymentMode: String = "RAZORPAY",
    val paymentStatus: String = "SUCCESS",
    val mockTransactionId: String = "",
    val razorpayPaymentLinkId: String = ""
) {
    val isMockPayment: Boolean get() = paymentMode.equals("MOCK", ignoreCase = true)
}

data class DynamicQrCheckoutSession(
    val sessionId: String,
    val orderId: String,
    val orderNumber: String,
    val title: String,
    val subtitle: String,
    val payeeName: String,
    val supplierUid: String,
    val projectId: String = "",
    val projectName: String = "",
    val deliveryAddress: String = "",
    val notes: String = "",
    val lines: List<MaterialOrderLine> = emptyList(),
    val quotation: Quotation? = null,
    val installmentPlanId: String = "",
    val installmentIndex: Int = 0,
    val installmentTitle: String = "",
    val subtotal: Double,
    val bulkDiscountAmount: Double = 0.0,
    val deliveryCharge: Double = 0.0,
    val gstAmount: Double,
    val totalAmount: Double,
    val qrPayload: String,
    val paymentLinkUrl: String = "",
    val razorpayOrderId: String = "",
    val razorpayPaymentId: String = "",
    val razorpaySignature: String = "",
    val razorpayPaymentLinkId: String = "",
    val razorpayPaymentLinkReferenceId: String = "",
    val razorpayQrId: String = "",
    val razorpayQrImageUrl: String = "",
    val isLiveApiBacked: Boolean = false,
    val isTestMode: Boolean = true,
    val apiDiagnostic: String = "",
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val status: QrCheckoutStatus = QrCheckoutStatus.PENDING,
    val statusMessage: String = "",
    val receipt: PaymentConfirmationReceipt? = null
) {
    val isMaterialOrder: Boolean get() = quotation == null && installmentPlanId.isBlank()
    val isInstallment: Boolean get() = installmentPlanId.isNotBlank() && installmentIndex in 1..3
    val hasDirectPaymentUrl: Boolean
        get() = paymentLinkUrl.isNotBlank() &&
            com.example.core.MaterialOrderCalculator.isValidPaymentUri(paymentLinkUrl)
    val hasRazorpayOrder: Boolean get() = razorpayOrderId.startsWith("order_")
    val hasRazorpayPaymentLink: Boolean get() = razorpayPaymentLinkId.startsWith("plink_")
    val hasGatewaySession: Boolean get() = hasRazorpayOrder || hasRazorpayPaymentLink || hasDirectPaymentUrl
}
