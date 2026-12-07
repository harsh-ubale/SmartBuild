package com.example.core

import com.example.data.model.DeliveryAddress
import com.example.data.model.MaterialItem
import com.example.data.model.PaymentStatus
import com.example.data.model.ProviderReview

enum class StockAlertStatus(val label: String) {
    OUT_OF_STOCK("Out of Stock"),
    LOW_STOCK("Low Stock Alert"),
    HEALTHY("In Stock")
}

object LowStockEvaluator {
    fun evaluate(item: MaterialItem): StockAlertStatus {
        if (!item.available || item.stockQuantity <= 0L) return StockAlertStatus.OUT_OF_STOCK
        if (item.minStockLevel > 0L && item.stockQuantity <= item.minStockLevel) return StockAlertStatus.LOW_STOCK
        return StockAlertStatus.HEALTHY
    }

    fun isAlertActive(item: MaterialItem): Boolean =
        evaluate(item) != StockAlertStatus.HEALTHY

    fun alertItems(items: List<MaterialItem>): List<MaterialItem> =
        items.filter { isAlertActive(it) }.sortedBy { it.stockQuantity }
}

object AddressValidator {
    fun validate(address: DeliveryAddress): String? {
        if (address.name.trim().length < 2) return "Recipient name is required."
        val digits = address.mobileNumber.filter { it.isDigit() }
        if (digits.length < 10 || digits.length > 15) return "Enter a valid 10-digit mobile number."
        if (address.houseBuilding.trim().isBlank()) return "House / Building / Plot number is required."
        if (address.street.trim().length < 2) return "Street / Locality is required."
        if (address.city.trim().length < 2) return "City is required."
        if (address.state.trim().length < 2) return "State is required."
        val pin = address.pinCode.trim()
        if (!Regex("""^[0-9A-Za-z\- ]{5,10}$""").matches(pin)) return "Enter a valid PIN / Postal code."
        if (address.country.trim().length < 2) return "Country is required."
        return null
    }

    fun formatSingleLine(address: DeliveryAddress): String {
        val parts = listOf(
            address.name.trim(),
            address.houseBuilding.trim(),
            address.street.trim(),
            address.city.trim(),
            address.state.trim(),
            address.pinCode.trim(),
            address.country.trim()
        ).filter { it.isNotBlank() }
        val phone = address.mobileNumber.trim()
        return if (phone.isNotBlank()) "${parts.joinToString(", ")} (Ph: $phone)" else parts.joinToString(", ")
    }
}

data class SettlementBreakdown(
    val orderAmount: Double,
    val commissionRate: Double,
    val platformCommission: Double,
    val supplierPayableAmount: Double
)

object SettlementCalculator {
    const val DEFAULT_COMMISSION_RATE = 0.05 // 5% platform fee

    fun computeBreakdown(
        orderAmount: Double,
        commissionRate: Double = DEFAULT_COMMISSION_RATE
    ): SettlementBreakdown {
        val safeOrder = MaterialOrderCalculator.roundToPaise(orderAmount.coerceAtLeast(0.0))
        val safeRate = commissionRate.coerceIn(0.0, 0.5)
        val commission = MaterialOrderCalculator.roundToPaise(safeOrder * safeRate)
        val payable = MaterialOrderCalculator.roundToPaise((safeOrder - commission).coerceAtLeast(0.0))
        return SettlementBreakdown(
            orderAmount = safeOrder,
            commissionRate = safeRate,
            platformCommission = commission,
            supplierPayableAmount = payable
        )
    }

    fun canMarkSettled(
        paymentStatus: PaymentStatus,
        settlementReferenceId: String,
        settlementDate: String
    ): String? {
        if (paymentStatus != PaymentStatus.SUCCESS) {
            return "Settlement cannot be marked Settled until the Razorpay payment is verified SUCCESS."
        }
        if (settlementReferenceId.trim().length < 3) {
            return "Enter a valid Settlement / UTR reference ID."
        }
        if (settlementDate.trim().length < 4) {
            return "Enter the settlement date."
        }
        return null
    }
}

object RazorpaySignatureVerifier {
    fun isTestModeKey(keyId: String): Boolean =
        keyId.trim().startsWith("rzp_test_")

    fun isLiveModeKey(keyId: String): Boolean =
        keyId.trim().startsWith("rzp_live_")
}

object MessagingKeyHelper {
    fun conversationId(uidA: String, uidB: String): String {
        val a = uidA.trim()
        val b = uidB.trim()
        return if (a <= b) "${a}_${b}" else "${b}_${a}"
    }
}

object ReviewAggregateHelper {
    fun computeStats(reviews: List<ProviderReview>): Pair<Double, Int> {
        val visible = reviews.filter { !it.moderatedHidden && it.rating in 1..5 }
        if (visible.isEmpty()) return 0.0 to 0
        val avg = visible.sumOf { it.rating }.toDouble() / visible.size.toDouble()
        return MaterialOrderCalculator.roundToPaise(avg) to visible.size
    }
}
