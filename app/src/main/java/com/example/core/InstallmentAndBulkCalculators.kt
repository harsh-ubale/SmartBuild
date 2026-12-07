package com.example.core

import com.example.data.model.ConstructionInstallment
import com.example.data.model.InstallmentPlan
import com.example.data.model.InstallmentScheduleTemplate
import com.example.data.model.InstallmentStatus
import com.example.data.model.MaterialCartEntry
import com.example.data.model.MaterialItem
import com.example.data.model.Quotation
import com.example.data.model.UserRole
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class InstallmentPlanSummary(
    val totalAmount: Double,
    val paidAmount: Double,
    val remainingAmount: Double,
    val totalCount: Int,
    val paidCount: Int,
    val pendingCount: Int,
    val overdueCount: Int,
    val nextPayable: ConstructionInstallment?,
    val isFullyPaid: Boolean
)

object InstallmentCalculator {
    const val MAX_INSTALLMENTS = 3

    fun isInstallmentEligible(quotation: Quotation): Boolean =
        quotation.providerRole == UserRole.CONTRACTOR && quotation.quotedPrice > 0.0

    fun defaultDueDates(count: Int): List<String> = when (count) {
        1 -> listOf("On Confirmation")
        2 -> listOf("On Confirmation", "Within 45 Days")
        else -> listOf("On Confirmation", "Within 30 Days", "Within 60 Days")
    }

    fun buildEqualSchedule(
        totalAmount: Double,
        count: Int,
        customTitles: List<String> = emptyList(),
        customDueDates: List<String> = emptyList()
    ): List<InstallmentScheduleTemplate> {
        require(totalAmount > 0.0) { "Total amount must be positive." }
        require(count in 1..MAX_INSTALLMENTS) { "Installments must be between 1 and $MAX_INSTALLMENTS." }

        val totalPaise = MaterialOrderCalculator.toPaise(totalAmount)
        val basePaise = totalPaise / count
        val fallbackDates = defaultDueDates(count)
        var allocatedPaise = 0L

        return (1..count).map { idx ->
            val partPaise = if (idx == count) {
                (totalPaise - allocatedPaise).coerceAtLeast(1L)
            } else {
                allocatedPaise += basePaise
                basePaise
            }
            val title = customTitles.getOrNull(idx - 1)?.trim()?.takeIf { it.isNotBlank() }
                ?: "Installment $idx of $count"
            val due = customDueDates.getOrNull(idx - 1)?.trim()?.takeIf { it.isNotBlank() }
                ?: fallbackDates.getOrElse(idx - 1) { "Milestone $idx" }
            InstallmentScheduleTemplate(
                index = idx,
                title = title,
                amount = MaterialOrderCalculator.roundToPaise(partPaise / 100.0),
                dueDate = due
            )
        }
    }

    fun buildPresetConstructionSchedule(
        totalAmount: Double,
        count: Int
    ): List<InstallmentScheduleTemplate> {
        require(totalAmount > 0.0) { "Total amount must be positive." }
        require(count in 1..MAX_INSTALLMENTS) { "Installments must be between 1 and $MAX_INSTALLMENTS." }
        if (count == 1) {
            return buildEqualSchedule(totalAmount, 1, listOf("Full Construction Payment"), listOf("On Confirmation"))
        }
        val totalPaise = MaterialOrderCalculator.toPaise(totalAmount)
        return if (count == 2) {
            val first = (totalPaise * 40L) / 100L
            val second = totalPaise - first
            listOf(
                InstallmentScheduleTemplate(1, "Advance & Mobilization (40%)", MaterialOrderCalculator.roundToPaise(first / 100.0), "On Confirmation"),
                InstallmentScheduleTemplate(2, "Completion & Handover (60%)", MaterialOrderCalculator.roundToPaise(second / 100.0), "Within 45 Days")
            )
        } else {
            val first = (totalPaise * 40L) / 100L
            val second = (totalPaise * 35L) / 100L
            val third = totalPaise - first - second
            listOf(
                InstallmentScheduleTemplate(1, "Advance & Foundation (40%)", MaterialOrderCalculator.roundToPaise(first / 100.0), "On Confirmation"),
                InstallmentScheduleTemplate(2, "Superstructure Stage (35%)", MaterialOrderCalculator.roundToPaise(second / 100.0), "Within 30 Days"),
                InstallmentScheduleTemplate(3, "Finishing & Handover (25%)", MaterialOrderCalculator.roundToPaise(third / 100.0), "Within 60 Days")
            )
        }
    }

    fun validateSchedule(
        totalAmount: Double,
        schedule: List<InstallmentScheduleTemplate>
    ): String? {
        if (totalAmount <= 0.0) return "Quotation total must be positive."
        if (schedule.isEmpty() || schedule.size > MAX_INSTALLMENTS) {
            return "Construction projects allow a maximum of $MAX_INSTALLMENTS installments."
        }
        for ((idx, item) in schedule.withIndex()) {
            if (item.amount <= 0.0) {
                return "Installment #${idx + 1} amount must be greater than ₹0."
            }
            if (item.dueDate.trim().isBlank()) {
                return "Installment #${idx + 1} due date is required."
            }
        }
        val sum = MaterialOrderCalculator.roundToPaise(schedule.sumOf { it.amount })
        val expected = MaterialOrderCalculator.roundToPaise(totalAmount)
        if (abs(sum - expected) > 0.01) {
            return "Installment total (${MaterialOrderCalculator.formatInr(sum)}) must equal total project quote (${MaterialOrderCalculator.formatInr(expected)})."
        }
        return null
    }

    fun effectiveInstallmentStatus(
        item: ConstructionInstallment,
        todayIsoDate: String = currentIsoDate()
    ): InstallmentStatus {
        val raw = item.statusEnum
        if (raw == InstallmentStatus.PAID) return InstallmentStatus.PAID
        if (raw == InstallmentStatus.FAILED) return InstallmentStatus.FAILED
        if (isPastDueDate(item.dueDate, todayIsoDate)) return InstallmentStatus.OVERDUE
        return raw
    }

    fun isPastDueDate(dueDateStr: String, todayIsoDate: String = currentIsoDate()): Boolean {
        val clean = dueDateStr.trim()
        if (!Regex("""^\d{4}-\d{2}-\d{2}$""").matches(clean)) return false
        return clean < todayIsoDate
    }

    fun currentIsoDate(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun summarizePlan(
        plan: InstallmentPlan,
        todayIsoDate: String = currentIsoDate()
    ): InstallmentPlanSummary {
        val total = MaterialOrderCalculator.roundToPaise(plan.totalAmount)
        val paidFromItems = MaterialOrderCalculator.roundToPaise(
            plan.installments.filter { it.statusEnum == InstallmentStatus.PAID }.sumOf { it.amount }
        )
        val paid = maxOf(MaterialOrderCalculator.roundToPaise(plan.paidAmount), paidFromItems).coerceAtMost(total)
        val remaining = MaterialOrderCalculator.roundToPaise((total - paid).coerceAtLeast(0.0))
        val paidCount = plan.installments.count { it.statusEnum == InstallmentStatus.PAID }
        val overdueCount = plan.installments.count {
            effectiveInstallmentStatus(it, todayIsoDate) == InstallmentStatus.OVERDUE
        }
        val pendingCount = (plan.installments.size - paidCount).coerceAtLeast(0)
        val nextPayable = plan.installments
            .sortedBy { it.index }
            .firstOrNull { it.statusEnum != InstallmentStatus.PAID }
        return InstallmentPlanSummary(
            totalAmount = total,
            paidAmount = paid,
            remainingAmount = remaining,
            totalCount = plan.installments.size,
            paidCount = paidCount,
            pendingCount = pendingCount,
            overdueCount = overdueCount,
            nextPayable = nextPayable,
            isFullyPaid = plan.installments.isNotEmpty() && pendingCount == 0 && remaining <= 0.01
        )
    }

    enum class SequentialInstallmentState {
        PAID,
        PAY_NOW,
        LOCKED
    }

    fun installmentState(plan: InstallmentPlan, item: ConstructionInstallment): SequentialInstallmentState {
        if (item.statusEnum == InstallmentStatus.PAID) return SequentialInstallmentState.PAID
        val next = summarizePlan(plan).nextPayable
        return if (next != null && next.index == item.index) {
            SequentialInstallmentState.PAY_NOW
        } else {
            SequentialInstallmentState.LOCKED
        }
    }

    fun canPayInstallment(plan: InstallmentPlan, targetIndex: Int): String? {
        if (plan.providerType != UserRole.CONTRACTOR.name) {
            return "Installment payments are supported only for Construction Company services."
        }
        val ordered = plan.installments.sortedBy { it.index }
        val target = ordered.firstOrNull { it.index == targetIndex }
            ?: return "Installment #$targetIndex was not found."
        if (target.statusEnum == InstallmentStatus.PAID) {
            return "Installment #$targetIndex is already verified and paid."
        }
        val firstUnpaid = ordered.firstOrNull { it.statusEnum != InstallmentStatus.PAID }
            ?: return "All installments in this plan are already paid."
        if (firstUnpaid.index != targetIndex) {
            return "Sequential payment required: pay Installment #${firstUnpaid.index} (${firstUnpaid.title}) first to unlock Installment #$targetIndex."
        }
        return null
    }
}

data class MaterialQuantityValidation(
    val isValid: Boolean,
    val effectiveQuantity: Long,
    val maxAllowed: Long,
    val errorMessage: String? = null
)

data class MaterialLinePricing(
    val baseUnitPrice: Double,
    val effectiveUnitPrice: Double,
    val discountPercent: Double,
    val lineTotal: Double,
    val savings: Double
)

data class DetailedMaterialPricingBreakdown(
    val grossSubtotal: Double,
    val bulkDiscountAmount: Double,
    val netMaterialSubtotal: Double,
    val deliveryCharge: Double,
    val gstAmount: Double,
    val totalAmount: Double
)

object BulkMaterialCalculator {
    fun effectiveMaxAllowed(item: MaterialItem): Long {
        val stockCap = item.stockQuantity.coerceAtLeast(0L)
        return if (item.maxOrderQuantity > 0L) minOf(stockCap, item.maxOrderQuantity) else stockCap
    }

    fun validateQuantity(item: MaterialItem, quantity: Long): MaterialQuantityValidation {
        val maxAllowed = effectiveMaxAllowed(item)
        if (!item.available || item.stockQuantity <= 0L) {
            return MaterialQuantityValidation(
                isValid = false,
                effectiveQuantity = 0L,
                maxAllowed = 0L,
                errorMessage = "${item.productName} is currently out of stock."
            )
        }
        if (quantity < 1L) {
            return MaterialQuantityValidation(
                isValid = false,
                effectiveQuantity = quantity,
                maxAllowed = maxAllowed,
                errorMessage = "Quantity must be at least 1."
            )
        }
        val moq = item.minOrderQuantity.coerceAtLeast(1L)
        if (quantity < moq) {
            return MaterialQuantityValidation(
                isValid = false,
                effectiveQuantity = quantity,
                maxAllowed = maxAllowed,
                errorMessage = "Minimum order quantity is $moq ${item.unit}."
            )
        }
        if (item.maxOrderQuantity > 0L && quantity > item.maxOrderQuantity) {
            return MaterialQuantityValidation(
                isValid = false,
                effectiveQuantity = quantity,
                maxAllowed = maxAllowed,
                errorMessage = "Maximum order limit is ${item.maxOrderQuantity} ${item.unit} per order."
            )
        }
        if (quantity > item.stockQuantity) {
            return MaterialQuantityValidation(
                isValid = false,
                effectiveQuantity = quantity,
                maxAllowed = maxAllowed,
                errorMessage = "Only ${item.stockQuantity} ${item.unit} available in stock."
            )
        }
        return MaterialQuantityValidation(
            isValid = true,
            effectiveQuantity = quantity,
            maxAllowed = maxAllowed,
            errorMessage = null
        )
    }

    fun calculateLinePricing(item: MaterialItem, quantity: Long): MaterialLinePricing {
        val safeQty = quantity.coerceAtLeast(0L)
        val basePrice = MaterialOrderCalculator.roundToPaise(item.price.coerceAtLeast(0.0))
        val discount = if (
            item.bulkMinQuantity > 0L &&
            item.bulkDiscountPercent > 0.0 &&
            safeQty >= item.bulkMinQuantity
        ) {
            item.bulkDiscountPercent.coerceIn(0.0, 50.0)
        } else {
            0.0
        }
        val effectiveUnit = MaterialOrderCalculator.roundToPaise(basePrice * (1.0 - discount / 100.0))
        val lineTotal = MaterialOrderCalculator.roundToPaise(effectiveUnit * safeQty)
        val savings = MaterialOrderCalculator.roundToPaise(((basePrice - effectiveUnit) * safeQty).coerceAtLeast(0.0))
        return MaterialLinePricing(
            baseUnitPrice = basePrice,
            effectiveUnitPrice = effectiveUnit,
            discountPercent = discount,
            lineTotal = lineTotal,
            savings = savings
        )
    }

    fun calculateBulkCartPricing(entries: List<MaterialCartEntry>): OrderPricingBreakdown {
        val pairs = entries.map { entry ->
            val lp = calculateLinePricing(entry.item, entry.quantity.toLong())
            lp.effectiveUnitPrice to entry.quantity.toLong()
        }
        return MaterialOrderCalculator.calculatePricingLong(pairs)
    }

    fun calculateCartPricingWithDelivery(
        entries: List<MaterialCartEntry>,
        configuredDeliveryCharge: Double = 0.0,
        freeDeliveryAbove: Double = 0.0
    ): DetailedMaterialPricingBreakdown {
        var grossRaw = 0.0
        var savingsRaw = 0.0
        var netRaw = 0.0
        for (entry in entries) {
            val lp = calculateLinePricing(entry.item, entry.quantity.toLong())
            grossRaw += lp.baseUnitPrice * entry.quantity.toDouble()
            savingsRaw += lp.savings
            netRaw += lp.lineTotal
        }
        val grossSubtotal = MaterialOrderCalculator.roundToPaise(grossRaw)
        val bulkDiscountAmount = MaterialOrderCalculator.roundToPaise(savingsRaw)
        val netMaterialSubtotal = MaterialOrderCalculator.roundToPaise(netRaw)
        val safeConfigured = MaterialOrderCalculator.roundToPaise(configuredDeliveryCharge.coerceAtLeast(0.0))
        val effectiveDelivery = if (
            netMaterialSubtotal <= 0.0 ||
            (freeDeliveryAbove > 0.0 && netMaterialSubtotal >= freeDeliveryAbove)
        ) {
            0.0
        } else {
            safeConfigured
        }
        val gstAmount = MaterialOrderCalculator.roundToPaise(netMaterialSubtotal * MaterialOrderCalculator.GST_RATE)
        val totalAmount = MaterialOrderCalculator.roundToPaise(netMaterialSubtotal + effectiveDelivery + gstAmount)
        return DetailedMaterialPricingBreakdown(
            grossSubtotal = grossSubtotal,
            bulkDiscountAmount = bulkDiscountAmount,
            netMaterialSubtotal = netMaterialSubtotal,
            deliveryCharge = effectiveDelivery,
            gstAmount = gstAmount,
            totalAmount = totalAmount
        )
    }
}
