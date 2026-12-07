package com.example

import com.example.core.AddressValidator
import com.example.core.BulkMaterialCalculator
import com.example.core.LowStockEvaluator
import com.example.core.MessagingKeyHelper
import com.example.core.ReviewAggregateHelper
import com.example.core.SettlementCalculator
import com.example.core.StockAlertStatus
import com.example.data.model.ComplaintStatus
import com.example.data.model.DeliveryAddress
import com.example.data.model.MaterialCartEntry
import com.example.data.model.MaterialItem
import com.example.data.model.PaymentStatus
import com.example.data.model.ProviderReview
import com.example.data.model.SettlementStatus
import org.junit.Assert.*
import org.junit.Test

class MarketplaceFeaturesTest {

    @Test
    fun `low stock evaluator detects out of stock low stock and healthy inventory`() {
        val healthy = MaterialItem(id = "1", productName = "Cement", stockQuantity = 100L, minStockLevel = 20L, available = true)
        val low = MaterialItem(id = "2", productName = "TMT Steel", stockQuantity = 15L, minStockLevel = 20L, available = true)
        val atThreshold = MaterialItem(id = "3", productName = "Bricks", stockQuantity = 20L, minStockLevel = 20L, available = true)
        val empty = MaterialItem(id = "4", productName = "Sand", stockQuantity = 0L, minStockLevel = 10L, available = true)

        assertEquals(StockAlertStatus.HEALTHY, LowStockEvaluator.evaluate(healthy))
        assertEquals(StockAlertStatus.LOW_STOCK, LowStockEvaluator.evaluate(low))
        assertEquals(StockAlertStatus.LOW_STOCK, LowStockEvaluator.evaluate(atThreshold))
        assertEquals(StockAlertStatus.OUT_OF_STOCK, LowStockEvaluator.evaluate(empty))

        val alerts = LowStockEvaluator.alertItems(listOf(healthy, low, atThreshold, empty))
        assertEquals(listOf("4", "2", "3"), alerts.map { it.id })
    }

    @Test
    fun `address validator requires complete structured fields and formats single line`() {
        val valid = DeliveryAddress(
            name = "Rohan Sharma",
            mobileNumber = "9876543210",
            houseBuilding = "Plot 14, Green Towers",
            street = "Indiranagar 100ft Rd",
            city = "Bengaluru",
            state = "Karnataka",
            pinCode = "560038",
            country = "India"
        )
        assertNull(AddressValidator.validate(valid))
        val formatted = AddressValidator.formatSingleLine(valid)
        assertTrue(formatted.contains("Rohan Sharma"))
        assertTrue(formatted.contains("560038"))
        assertTrue(formatted.contains("9876543210"))

        assertNotNull(AddressValidator.validate(valid.copy(mobileNumber = "1234")))
        assertNotNull(AddressValidator.validate(valid.copy(pinCode = "12")))
        assertNotNull(AddressValidator.validate(valid.copy(houseBuilding = "")))
        assertNotNull(AddressValidator.validate(valid.copy(city = "")))
    }

    @Test
    fun `cart pricing breakdown includes bulk discount fixed delivery charge and gst`() {
        val cement = MaterialItem(
            id = "m1",
            productName = "OPC 53 Cement",
            price = 400.0,
            unit = "per bag",
            stockQuantity = 500L,
            minOrderQuantity = 1L,
            bulkMinQuantity = 50L,
            bulkDiscountPercent = 10.0,
            available = true
        )

        // 50 bags @ 400 = 20,000 gross; 10% bulk discount = 2,000; net = 18,000; delivery = 750; GST 18% on 18,000 = 3,240; total = 21,990
        val belowFree = BulkMaterialCalculator.calculateCartPricingWithDelivery(
            entries = listOf(MaterialCartEntry(cement, 50)),
            configuredDeliveryCharge = 750.0,
            freeDeliveryAbove = 25000.0
        )
        assertEquals(20000.0, belowFree.grossSubtotal, 0.01)
        assertEquals(2000.0, belowFree.bulkDiscountAmount, 0.01)
        assertEquals(18000.0, belowFree.netMaterialSubtotal, 0.01)
        assertEquals(750.0, belowFree.deliveryCharge, 0.01)
        assertEquals(3240.0, belowFree.gstAmount, 0.01)
        assertEquals(21990.0, belowFree.totalAmount, 0.01)

        // 100 bags @ 400 = 40,000 gross; 10% discount = 4,000; net = 36,000 (>= 25,000 -> free delivery = 0)
        val aboveFree = BulkMaterialCalculator.calculateCartPricingWithDelivery(
            entries = listOf(MaterialCartEntry(cement, 100)),
            configuredDeliveryCharge = 750.0,
            freeDeliveryAbove = 25000.0
        )
        assertEquals(0.0, aboveFree.deliveryCharge, 0.01)
        assertEquals(6480.0, aboveFree.gstAmount, 0.01)
        assertEquals(42480.0, aboveFree.totalAmount, 0.01)
    }

    @Test
    fun `settlement calculator enforces commission math and verified payment guard`() {
        val breakdown = SettlementCalculator.computeBreakdown(10000.0)
        assertEquals(10000.0, breakdown.orderAmount, 0.01)
        assertEquals(500.0, breakdown.platformCommission, 0.01)
        assertEquals(9500.0, breakdown.supplierPayableAmount, 0.01)

        // Must block marking SETTLED if payment is PENDING or FAILED
        assertNotNull(SettlementCalculator.canMarkSettled(PaymentStatus.PENDING, "UTR12345", "2026-11-28"))
        assertNotNull(SettlementCalculator.canMarkSettled(PaymentStatus.FAILED, "UTR12345", "2026-11-28"))
        assertNotNull(SettlementCalculator.canMarkSettled(PaymentStatus.SUCCESS, "", "2026-11-28"))
        assertNull(SettlementCalculator.canMarkSettled(PaymentStatus.SUCCESS, "UTR987654", "2026-11-28"))

        assertEquals(SettlementStatus.SETTLED, SettlementStatus.fromRaw("SETTLED"))
        assertEquals(ComplaintStatus.IN_PROGRESS, ComplaintStatus.fromRaw("IN_PROGRESS"))
    }

    @Test
    fun `messaging key is deterministic and review stats exclude hidden reviews`() {
        assertEquals(
            MessagingKeyHelper.conversationId("cust_b", "pro_a"),
            MessagingKeyHelper.conversationId("pro_a", "cust_b")
        )

        val reviews = listOf(
            ProviderReview(id = "r1", rating = 5, moderatedHidden = false),
            ProviderReview(id = "r2", rating = 4, moderatedHidden = false),
            ProviderReview(id = "r3", rating = 1, moderatedHidden = true)
        )
        val (avg, count) = ReviewAggregateHelper.computeStats(reviews)
        assertEquals(2, count)
        assertEquals(4.5, avg, 0.01)
    }
}
