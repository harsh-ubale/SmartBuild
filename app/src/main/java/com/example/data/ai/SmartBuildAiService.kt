package com.example.data.ai

import android.content.Context
import android.util.Log
import com.example.core.AiErrorCategory
import com.example.core.formatFriendlyAiError
import com.example.core.isAppCheckError
import com.example.core.refreshOrRecoverAppCheckToken
import com.example.data.model.*
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

private const val TAG = "SmartBuildAiService"
private const val FAST_MODEL = "gemini-3.5-flash-lite"

class SmartBuildAiException(
    val category: AiErrorCategory,
    override val message: String,
    cause: Throwable? = null
) : IllegalStateException(message, cause)

data class AiChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val isStreaming: Boolean = false,
    val isError: Boolean = false,
    val errorCategory: AiErrorCategory? = null,
    val failedPrompt: String? = null
)

object SmartBuildDatabaseContextBuilder {

    fun buildCustomerContext(
        account: UserAccount,
        projects: List<ConstructionProject>,
        providers: List<ProviderListing>,
        materials: List<MaterialItem>,
        requests: List<ServiceRequest>,
        quotations: List<Quotation>,
        payments: List<PaymentRecord>,
        materialOrders: List<MaterialOrder> = emptyList()
    ): String = buildString {
        appendLine("ROLE: CUSTOMER (${account.fullName}, City: ${account.address.ifBlank { "India" }})")
        appendLine("=== CUSTOMER PROJECTS (${projects.size}) ===")
        if (projects.isEmpty()) {
            appendLine("No projects created yet.")
        } else {
            projects.take(15).forEach { p ->
                appendLine("- ${p.name} | Loc: ${p.location} | Type: ${p.propertyTypeEnum.label} | Area: ${p.plotArea.toLong()} ${p.areaUnitEnum.label} | Floors: ${p.floors} | Budget: ₹${p.budget.toLong()} | Status: ${p.statusEnum.label} (${p.progressPercent}%) | Designer: ${p.selectedDesignerName.ifBlank { "None" }} | Contractor: ${p.selectedContractorName.ifBlank { "None" }}")
            }
        }
        appendLine("=== MATERIAL ORDERS (${materialOrders.size}) ===")
        materialOrders.take(15).forEach { o ->
            appendLine("- ${o.orderNumber} from ${o.supplierName}: ₹${o.totalAmount.toLong()} | Order: ${o.orderStatusEnum.label} | Payment: ${o.paymentStatusEnum.label} | ETA: ${o.estimatedDeliveryDate.ifBlank { "TBD" }}")
        }
        appendLine("=== SERVICE REQUESTS (${requests.size}) ===")
        requests.take(15).forEach { r ->
            appendLine("- Project: ${r.projectName} -> ${r.providerName} (${r.providerType}) | Status: ${r.statusEnum.label} | Req: ${r.requirements.take(120)}")
        }
        appendLine("=== QUOTATIONS (${quotations.size}) ===")
        quotations.take(20).forEach { q ->
            appendLine("- ${q.projectName} from ${q.providerName} (${q.providerType}): ₹${q.quotedPrice.toLong()} | Status: ${q.statusEnum.label} | Terms: ${q.paymentTerms} | Scope: ${q.description.take(120)}")
        }
        appendLine("=== PAYMENTS (${payments.size}) ===")
        val paidTotal = payments.filter { it.statusEnum.isPaid }.sumOf { it.amount }.toLong()
        appendLine("Total Paid: ₹$paidTotal across ${payments.size} transactions.")
        payments.take(10).forEach { pay ->
            appendLine("- ₹${pay.amount.toLong()} to ${pay.providerName} | ${pay.statusEnum.label} | Ref: ${pay.transactionRef}")
        }
        appendLine("=== VERIFIED PROVIDERS DIRECTORY (${providers.size}) ===")
        providers.take(25).forEach { pr ->
            appendLine("- ${pr.name} (${pr.providerRole.displayName}) | City: ${pr.location} | Exp: ${pr.experienceYears}y | Rating: ${pr.rating} | Starting: ₹${pr.startingPrice.toLong()} | Spec: ${pr.specialization}")
        }
        appendLine("=== AVAILABLE MATERIALS CATALOG (${materials.size}) ===")
        materials.take(30).forEach { m ->
            appendLine("- ${m.productName} [${m.categoryEnum.label}] | ₹${m.price.toLong()} ${m.unit} | Stock: ${m.stockQuantity} | Supplier: ${m.supplierName} (${m.supplierLocation})")
        }
    }

    fun buildAdminContext(
        users: List<UserAccount>,
        providers: List<ProviderListing>,
        projects: List<ConstructionProject>,
        payments: List<PaymentRecord>,
        tickets: List<SupportTicket>,
        materialOrders: List<MaterialOrder> = emptyList()
    ): String = buildString {
        appendLine("ROLE: PLATFORM ADMIN — FULL DATABASE SNAPSHOT")
        appendLine("=== USERS (${users.size}) ===")
        val byRole = users.groupBy { it.roleEnum }
        byRole.forEach { (r, list) ->
            appendLine("- ${r.name}: ${list.size} total (Approved=${list.count { it.accessStatusEnum == AccessStatus.APPROVED }}, Pending=${list.count { it.accessStatusEnum == AccessStatus.PENDING }}, ActionRequired=${list.count { it.accessStatusEnum == AccessStatus.ACTION_REQUIRED }}, Rejected=${list.count { it.accessStatusEnum == AccessStatus.REJECTED }}, Suspended=${list.count { it.accessStatusEnum == AccessStatus.SUSPENDED }})")
        }
        val reviewQueue = users.filter { it.accessStatusEnum == AccessStatus.PENDING || it.accessStatusEnum == AccessStatus.ACTION_REQUIRED }
        if (reviewQueue.isNotEmpty()) {
            appendLine("Business Verification Queue:")
            reviewQueue.take(20).forEach { u ->
                appendLine("  * ${u.fullName} (${u.email}) | Status: ${u.accessStatusEnum.label} | Role: ${u.roleEnum.displayName} | Business: ${u.businessName} | GSTIN: ${u.gstin.ifBlank { "N/A" }} | City: ${u.location}")
            }
        }
        appendLine("=== PROVIDERS DIRECTORY (${providers.size}) ===")
        appendLine("Verified: ${providers.count { it.verified }}, Unverified: ${providers.count { !it.verified }}")
        providers.take(20).forEach { p ->
            appendLine("- ${p.name} (${p.providerRole.displayName}) | ${p.location} | Verified=${p.verified} | Starting ₹${p.startingPrice.toLong()}")
        }
        appendLine("=== PLATFORM PROJECTS (${projects.size}) ===")
        val totalBudgets = projects.sumOf { it.budget }.toLong()
        appendLine("Total Combined Project Budgets: ₹$totalBudgets")
        projects.take(20).forEach { pr ->
            appendLine("- ${pr.name} | Owner: ${pr.customerName} | ${pr.location} | Budget: ₹${pr.budget.toLong()} | Status: ${pr.statusEnum.label} (${pr.progressPercent}%) | Designer=${pr.selectedDesignerName.ifBlank { "None" }} | Contractor=${pr.selectedContractorName.ifBlank { "None" }}")
        }
        appendLine("=== MATERIAL ORDERS (${materialOrders.size}) ===")
        materialOrders.take(20).forEach { o ->
            appendLine("- ${o.orderNumber} | ${o.customerName} -> ${o.supplierName} | ₹${o.totalAmount.toLong()} | Status: ${o.orderStatusEnum.label} | Pay: ${o.paymentStatusEnum.label}")
        }
        appendLine("=== PAYMENTS (${payments.size}) ===")
        val successVol = payments.filter { it.statusEnum.isPaid }.sumOf { it.amount }.toLong()
        appendLine("Total Verified Paid Volume: ₹$successVol (${payments.count { it.statusEnum.isPaid }} succeeded, ${payments.count { it.statusEnum == PaymentStatus.FAILED }} failed)")
        payments.take(15).forEach { pay ->
            appendLine("- ${pay.customerName} -> ${pay.providerName}: ₹${pay.amount.toLong()} (${pay.statusEnum.label}, ${pay.paymentMethod})")
        }
        appendLine("=== SUPPORT TICKETS (${tickets.size}) ===")
        tickets.take(15).forEach { t ->
            appendLine("- [${t.statusEnum.label}] ${t.subject} by ${t.userName} (${t.userRole}): ${t.message.take(120)}")
        }
    }
}

class SmartBuildAiService(
    private val appContext: Context? = null
) {

    private val fastModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FAST_MODEL,
            generationConfig = generationConfig {
                temperature = 0.35f
                maxOutputTokens = 750
            },
            systemInstruction = content {
                text(
                    "You are SmartBuild AI, a fast and concise construction database analyst. " +
                        "Always answer using ONLY the live Firestore database snapshot provided in the prompt for metrics, names, prices, counts, and statuses. " +
                        "Use crisp bullet points, Indian Rupee (₹) formatting, and clear actionable recommendations. " +
                        "If a requested record is not present in the snapshot, state that clearly instead of guessing."
                )
            }
        )
    }

    fun streamAnalysis(
        question: String,
        databaseSnapshot: String,
        recentHistory: List<AiChatMessage>
    ): Flow<String> = flow {
        val conversationContext = recentHistory
            .filter { !it.isError && it.text.isNotBlank() }
            .takeLast(6)
            .joinToString("\n") { msg ->
                if (msg.isUser) "User: ${msg.text}" else "Assistant: ${msg.text}"
            }

        val groundedPrompt = buildString {
            appendLine("LIVE FIRESTORE DATABASE SNAPSHOT:")
            appendLine(databaseSnapshot)
            if (conversationContext.isNotBlank()) {
                appendLine()
                appendLine("RECENT CONVERSATION:")
                appendLine(conversationContext)
            }
            appendLine()
            appendLine("CURRENT QUESTION:")
            appendLine(question)
        }

        var attempt = 0
        while (true) {
            val accumulated = StringBuilder()
            try {
                withTimeout(60_000L) {
                    fastModel.generateContentStream(groundedPrompt).collect { chunk ->
                        val piece = chunk.text.orEmpty()
                        if (piece.isNotEmpty()) {
                            accumulated.append(piece)
                            emit(accumulated.toString())
                        }
                    }
                }
                if (accumulated.isBlank()) {
                    throw IllegalStateException("Gemini returned an empty response. Please try again.")
                }
                return@flow
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Gemini AI streaming timed out", e)
                val (category, friendly) = formatFriendlyAiError(e, appContext)
                throw SmartBuildAiException(category, friendly, e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == 0 && accumulated.isEmpty() && isAppCheckError(e)) {
                    attempt++
                    Log.w(TAG, "App Check error during AI request; attempting token recovery and retrying once...", e)
                    val recovered = refreshOrRecoverAppCheckToken(appContext)
                    if (recovered) {
                        continue
                    }
                }
                Log.e(TAG, "Gemini AI inference failed", e)
                val (category, friendly) = formatFriendlyAiError(e, appContext)
                throw SmartBuildAiException(category, friendly, e)
            }
        }
    }
}
