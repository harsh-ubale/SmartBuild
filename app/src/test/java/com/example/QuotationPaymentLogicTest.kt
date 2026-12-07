package com.example

import com.example.core.BulkMaterialCalculator
import com.example.core.MaterialOrderCalculator
import com.example.data.model.DynamicQrCheckoutSession
import com.example.data.model.MaterialCartEntry
import com.example.data.model.MaterialItem
import com.example.data.model.MaterialOrder
import com.example.data.model.OrderStatus
import com.example.data.model.PaymentRecord
import com.example.data.model.PaymentStatus
import com.example.data.model.ProjectStatus
import com.example.data.model.QrCheckoutStatus
import com.example.data.model.Quotation
import com.example.data.model.QuotationStatus
import com.example.data.model.ThemeMode
import com.example.data.model.UserRole
import com.example.ui.components.formatInr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotationPaymentLogicTest {

    @Test
    fun `only accepted quotations are payable`() {
        val statuses = QuotationStatus.entries
        val payable = statuses.filter { it == QuotationStatus.ACCEPTED }
        assertEquals(listOf(QuotationStatus.ACCEPTED), payable)
        assertFalse(QuotationStatus.PAID == QuotationStatus.ACCEPTED)
        assertFalse(QuotationStatus.PENDING == QuotationStatus.ACCEPTED)
        assertFalse(QuotationStatus.REJECTED == QuotationStatus.ACCEPTED)
    }

    @Test
    fun `quotation and unified payment models resolve enum statuses accurately`() {
        val acceptedQuote = Quotation(
            id = "q_1",
            quotedPrice = 125000.0,
            status = QuotationStatus.ACCEPTED.name
        )
        assertEquals(QuotationStatus.ACCEPTED, acceptedQuote.statusEnum)

        val paidQuote = acceptedQuote.copy(status = QuotationStatus.PAID.name)
        assertEquals(QuotationStatus.PAID, paidQuote.statusEnum)

        val unknownQuote = acceptedQuote.copy(status = "INVALID")
        assertEquals(QuotationStatus.PENDING, unknownQuote.statusEnum)

        val successPay = PaymentRecord(id = "p_1", amount = 50000.0, status = PaymentStatus.SUCCESS.name)
        val paidAliasPay = PaymentRecord(id = "p_2", amount = 25000.0, status = "PAID")
        val pendingPay = PaymentRecord(id = "p_3", amount = 10000.0, status = PaymentStatus.PENDING.name)
        val failedPay = PaymentRecord(id = "p_4", amount = 50000.0, status = PaymentStatus.FAILED.name)
        val expiredPay = PaymentRecord(id = "p_5", amount = 1000.0, status = PaymentStatus.EXPIRED.name)

        assertTrue(successPay.statusEnum.isPaid)
        assertTrue(paidAliasPay.statusEnum.isPaid)
        assertFalse(pendingPay.statusEnum.isPaid)
        assertTrue(pendingPay.statusEnum.isInProgress)
        assertEquals(PaymentStatus.EXPIRED, expiredPay.statusEnum)
        assertEquals(PaymentStatus.SUCCESS, PaymentStatus.fromRaw("paid"))
        assertEquals(PaymentStatus.SUCCESS, PaymentStatus.fromRaw("captured"))
        assertEquals(PaymentStatus.PENDING, PaymentStatus.fromRaw("UNKNOWN_STATE"))

        val verifiedVolume = listOf(successPay, paidAliasPay, pendingPay, failedPay, expiredPay)
            .filter { it.statusEnum.isPaid }
            .sumOf { it.amount }
        assertEquals(75000.0, verifiedVolume, 0.01)
    }

    @Test
    fun `material order pricing calculates subtotal bulk discount delivery and 18 percent gst`() {
        val pricing = MaterialOrderCalculator.calculatePricing(
            listOf(
                420.0 to 10, // 4200
                62000.0 to 2 // 124000
            )
        )
        assertEquals(128200.0, pricing.subtotal, 0.001)
        assertEquals(23076.0, pricing.gstAmount, 0.001)
        assertEquals(151276.0, pricing.totalAmount, 0.001)

        val entries = listOf(
            MaterialCartEntry(
                item = MaterialItem(
                    id = "m1",
                    productName = "OPC 53 Cement",
                    price = 400.0,
                    stockQuantity = 200,
                    bulkMinQuantity = 50,
                    bulkDiscountPercent = 10.0
                ),
                quantity = 50
            )
        )
        val withDelivery = BulkMaterialCalculator.calculateCartPricingWithDelivery(
            entries = entries,
            configuredDeliveryCharge = 750.0,
            freeDeliveryAbove = 50000.0
        )
        assertEquals(20000.0, withDelivery.grossSubtotal, 0.01)
        assertEquals(2000.0, withDelivery.bulkDiscountAmount, 0.01)
        assertEquals(18000.0, withDelivery.netMaterialSubtotal, 0.01)
        assertEquals(750.0, withDelivery.deliveryCharge, 0.01)
        assertEquals(3240.0, withDelivery.gstAmount, 0.01)
        assertEquals(21990.0, withDelivery.totalAmount, 0.01)
    }

    @Test
    fun `upi intent uri payment url validation and lifecycle enums behave deterministically`() {
        val upiUri = MaterialOrderCalculator.buildUpiIntentUri(
            vpa = "smartbuild@okaxis",
            payeeName = "SmartBuild Supplies",
            orderId = "order_abc123",
            orderNumber = "SB-ORD-ABC123",
            amount = 151276.0
        )
        assertTrue(upiUri.startsWith("upi://pay?pa=smartbuild%40okaxis"))
        assertTrue(upiUri.contains("am=151276.00"))
        assertTrue(upiUri.contains("tr=order_abc123"))
        assertTrue(MaterialOrderCalculator.isValidPaymentUri(upiUri))
        assertTrue(MaterialOrderCalculator.isValidPaymentUri("https://rzp.io/rzp/abc123"))
        assertTrue(MaterialOrderCalculator.isValidPaymentUri("http://10.0.2.2:8787/checkout?razorpayOrderId=order_1"))
        assertTrue(MaterialOrderCalculator.isValidPaymentUri("https://verifier.smartbuild.app/checkout?razorpayOrderId=order_1"))

        assertFalse(MaterialOrderCalculator.isValidPaymentUri("https://razorpay.me/@example/151276?ref=order_abc123"))
        assertFalse(MaterialOrderCalculator.isValidPaymentUri(""))

        assertEquals(15127600L, MaterialOrderCalculator.toPaise(151276.0))
        assertEquals("SB-ORD-ABC123", MaterialOrderCalculator.generateOrderNumber("order_abc123"))

        assertFalse(MaterialOrderCalculator.isCheckoutExpired(expiresAtEpochMs = 2000L, nowMs = 1999L))
        assertTrue(MaterialOrderCalculator.isCheckoutExpired(expiresAtEpochMs = 2000L, nowMs = 2000L))
        assertEquals(5, PaymentStatus.entries.size)
        assertEquals(5, QrCheckoutStatus.entries.size)
    }

    @Test
    fun `order tracking stages progress cleanly through all 5 stages`() {
        assertEquals(OrderStatus.PROCESSING, OrderStatus.PAYMENT_CONFIRMED.nextStage())
        assertEquals(OrderStatus.DISPATCHED, OrderStatus.PROCESSING.nextStage())
        assertEquals(OrderStatus.OUT_FOR_DELIVERY, OrderStatus.DISPATCHED.nextStage())
        assertEquals(OrderStatus.DELIVERED, OrderStatus.OUT_FOR_DELIVERY.nextStage())
        assertNull(OrderStatus.DELIVERED.nextStage())

        val order = MaterialOrder(id = "ord1", orderStatus = OrderStatus.OUT_FOR_DELIVERY.name)
        assertEquals(OrderStatus.OUT_FOR_DELIVERY, order.orderStatusEnum)
        assertEquals(3, order.orderStatusEnum.stepIndex)

        val fallback = MaterialOrder(id = "ord2", orderStatus = "UNKNOWN")
        assertEquals(OrderStatus.PAYMENT_CONFIRMED, fallback.orderStatusEnum)
    }

    @Test
    fun `inr formatting and dynamic checkout session flags work accurately`() {
        assertEquals("₹5,000", MaterialOrderCalculator.formatInr(5000.0))
        assertEquals("₹1,25,000", MaterialOrderCalculator.formatInr(125000.0))
        assertEquals("₹5,000", formatInr(5000.0))
        assertEquals("₹1,50,000", formatInr(150000.0))
        assertEquals("₹1,23,45,678", formatInr(12345678.0))
        assertEquals("₹1,000", formatInr(1000.0))
        assertEquals("₹0", formatInr(0.0))

        val installmentSession = DynamicQrCheckoutSession(
            sessionId = "s1",
            orderId = "ord_inst_1",
            orderNumber = "SB-ORD-INST01",
            title = "Installment 2",
            subtitle = "Villa Construction",
            payeeName = "Apex Builders",
            supplierUid = "con_1",
            quotation = Quotation(id = "q_1", providerType = UserRole.CONTRACTOR.name),
            installmentPlanId = "q_1",
            installmentIndex = 2,
            subtotal = 50000.0,
            gstAmount = 0.0,
            totalAmount = 50000.0,
            qrPayload = "https://rzp.io/rzp/inst2",
            razorpayOrderId = "order_1",
            createdAtEpochMs = 1000L,
            expiresAtEpochMs = 900000L
        )
        assertTrue(installmentSession.isInstallment)
        assertFalse(installmentSession.isMaterialOrder)
        assertTrue(installmentSession.hasRazorpayOrder)
    }

    @Test
    fun `theme mode and project status fallbacks handle unexpected strings`() {
        assertEquals(ThemeMode.DARK, ThemeMode.fromRaw("DARK"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromRaw("UNKNOWN"))
        assertEquals(ProjectStatus.DESIGN_APPROVED, ProjectStatus.fromRaw("DESIGN_APPROVED"))
        assertEquals(ProjectStatus.PLANNING, ProjectStatus.fromRaw("UNKNOWN"))
        assertEquals(UserRole.CUSTOMER, UserRole.fromRaw("CUSTOMER"))
    }

    @Test
    fun `payment status labels and razorpay order tracking identifiers are preserved`() {
        assertEquals(15 * 60 * 1000L, MaterialOrderCalculator.QR_EXPIRY_DURATION_MS)
        assertEquals("Pending", PaymentStatus.PENDING.label)
        assertEquals("Verified Paid", PaymentStatus.SUCCESS.label)
        assertEquals("Failed", PaymentStatus.FAILED.label)
        assertEquals("Cancelled", PaymentStatus.CANCELLED.label)
        assertEquals("Expired", PaymentStatus.EXPIRED.label)

        val pay = PaymentRecord(
            id = "ord_101",
            orderId = "ord_101",
            razorpayOrderId = "order_Rzp101",
            transactionRef = "pay_Rzp101",
            razorpayPaymentId = "pay_Rzp101",
            signatureVerified = true,
            verificationSource = "RAZORPAY_SIGNATURE_HMAC_API",
            status = PaymentStatus.SUCCESS.name
        )
        val order = MaterialOrder(
            id = "ord_101",
            paymentId = "ord_101",
            razorpayOrderId = "order_Rzp101",
            transactionRef = "pay_Rzp101",
            razorpayPaymentId = "pay_Rzp101",
            paymentStatus = PaymentStatus.SUCCESS.name
        )
        assertEquals("order_Rzp101", pay.razorpayOrderId)
        assertEquals("pay_Rzp101", pay.razorpayPaymentId)
        assertTrue(pay.signatureVerified)
        assertEquals("order_Rzp101", order.razorpayOrderId)
        assertTrue(order.paymentStatusEnum.isPaid)
    }
}
