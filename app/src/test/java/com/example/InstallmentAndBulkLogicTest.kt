package com.example

import com.example.core.BulkMaterialCalculator
import com.example.core.InstallmentCalculator
import com.example.core.MaterialOrderCalculator
import com.example.data.model.ConstructionInstallment
import com.example.data.model.InstallmentPlan
import com.example.data.model.InstallmentScheduleTemplate
import com.example.data.model.InstallmentStatus
import com.example.data.model.MaterialCartEntry
import com.example.data.model.MaterialItem
import com.example.data.model.Quotation
import com.example.data.model.QuotationStatus
import com.example.data.model.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallmentAndBulkLogicTest {

    @Test
    fun `installments are strictly restricted to contractor quotations`() {
        val contractorQuote = Quotation(
            id = "q_con",
            providerType = UserRole.CONTRACTOR.name,
            quotedPrice = 1500000.0,
            status = QuotationStatus.ACCEPTED.name
        )
        val designerQuote = contractorQuote.copy(id = "q_des", providerType = UserRole.DESIGNER.name)
        val supplierQuote = contractorQuote.copy(id = "q_sup", providerType = UserRole.SUPPLIER.name)
        val zeroQuote = contractorQuote.copy(id = "q_zero", quotedPrice = 0.0)

        assertTrue(InstallmentCalculator.isInstallmentEligible(contractorQuote))
        assertFalse(InstallmentCalculator.isInstallmentEligible(designerQuote))
        assertFalse(InstallmentCalculator.isInstallmentEligible(supplierQuote))
        assertFalse(InstallmentCalculator.isInstallmentEligible(zeroQuote))
    }

    @Test
    fun `equal and preset schedules split totals accurately up to 3 installments`() {
        val equal3 = InstallmentCalculator.buildEqualSchedule(100000.0, 3)
        assertEquals(3, equal3.size)
        assertNull(InstallmentCalculator.validateSchedule(100000.0, equal3))
        assertEquals(100000.0, equal3.sumOf { it.amount }, 0.01)

        val preset3 = InstallmentCalculator.buildPresetConstructionSchedule(250000.0, 3)
        assertEquals(3, preset3.size)
        assertNull(InstallmentCalculator.validateSchedule(250000.0, preset3))
        assertEquals(100000.0, preset3[0].amount, 0.01)
        assertEquals(87500.0, preset3[1].amount, 0.01)
        assertEquals(62500.0, preset3[2].amount, 0.01)

        val tooMany = listOf(
            InstallmentScheduleTemplate(1, "1", 2500.0, "2026-12-01"),
            InstallmentScheduleTemplate(2, "2", 2500.0, "2026-12-10"),
            InstallmentScheduleTemplate(3, "3", 2500.0, "2026-12-20"),
            InstallmentScheduleTemplate(4, "4", 2500.0, "2026-12-30")
        )
        assertNotNull(InstallmentCalculator.validateSchedule(10000.0, tooMany))
        assertNotNull(
            InstallmentCalculator.validateSchedule(
                10000.0,
                listOf(
                    InstallmentScheduleTemplate(1, "1", 4000.0, "2026-12-01"),
                    InstallmentScheduleTemplate(2, "2", 5000.0, "2026-12-10")
                )
            )
        )
    }

    @Test
    fun `installment plan summary tracks paid balance overdue and completion accurately`() {
        val plan = InstallmentPlan(
            id = "q_1",
            quotationId = "q_1",
            totalAmount = 300000.0,
            paidAmount = 100000.0,
            installmentCount = 3,
            paidInstallmentsCount = 1,
            installments = listOf(
                ConstructionInstallment(
                    index = 1,
                    title = "Advance",
                    amount = 100000.0,
                    dueDate = "2026-10-01",
                    status = InstallmentStatus.PAID.name,
                    transactionRef = "pay_1"
                ),
                ConstructionInstallment(
                    index = 2,
                    title = "Superstructure",
                    amount = 100000.0,
                    dueDate = "2026-11-01",
                    status = InstallmentStatus.PENDING.name
                ),
                ConstructionInstallment(
                    index = 3,
                    title = "Handover",
                    amount = 100000.0,
                    dueDate = "2026-12-15",
                    status = InstallmentStatus.PENDING.name
                )
            )
        )
        val summary = InstallmentCalculator.summarizePlan(plan, todayIsoDate = "2026-11-26")
        assertEquals(300000.0, summary.totalAmount, 0.01)
        assertEquals(100000.0, summary.paidAmount, 0.01)
        assertEquals(200000.0, summary.remainingAmount, 0.01)
        assertEquals(1, summary.paidCount)
        assertEquals(2, summary.pendingCount)
        assertEquals(1, summary.overdueCount)
        assertEquals(2, summary.nextPayable?.index)
        assertFalse(summary.isFullyPaid)
        assertEquals(InstallmentStatus.PAID, InstallmentCalculator.effectiveInstallmentStatus(plan.installments[0], "2026-11-26"))
        assertEquals(InstallmentStatus.OVERDUE, InstallmentCalculator.effectiveInstallmentStatus(plan.installments[1], "2026-11-26"))
        assertEquals(InstallmentStatus.PENDING, InstallmentCalculator.effectiveInstallmentStatus(plan.installments[2], "2026-11-26"))
    }

    @Test
    fun `bulk material validation enforces moq max limit and stock`() {
        val cement = MaterialItem(
            id = "m_cement",
            productName = "OPC 53 Cement",
            unit = "per bag",
            price = 400.0,
            stockQuantity = 1000L,
            minOrderQuantity = 50L,
            maxOrderQuantity = 500L,
            bulkMinQuantity = 100L,
            bulkDiscountPercent = 10.0,
            available = true
        )

        assertEquals(500L, BulkMaterialCalculator.effectiveMaxAllowed(cement))
        assertFalse(BulkMaterialCalculator.validateQuantity(cement, 20L).isValid)
        assertTrue(BulkMaterialCalculator.validateQuantity(cement, 50L).isValid)
        assertTrue(BulkMaterialCalculator.validateQuantity(cement, 250L).isValid)
        assertFalse(BulkMaterialCalculator.validateQuantity(cement, 600L).isValid)

        val unlimitedMaxCement = cement.copy(maxOrderQuantity = 0L)
        assertEquals(1000L, BulkMaterialCalculator.effectiveMaxAllowed(unlimitedMaxCement))
        assertTrue(BulkMaterialCalculator.validateQuantity(unlimitedMaxCement, 900L).isValid)
        assertFalse(BulkMaterialCalculator.validateQuantity(unlimitedMaxCement, 1001L).isValid)
    }

    @Test
    fun `bulk material discount and long pricing calculate gst accurately`() {
        val steel = MaterialItem(
            id = "m_steel",
            productName = "TMT Bar 12mm",
            unit = "per kg",
            price = 70.0,
            stockQuantity = 5000L,
            minOrderQuantity = 10L,
            maxOrderQuantity = 0L,
            bulkMinQuantity = 200L,
            bulkDiscountPercent = 5.0,
            available = true
        )

        val noDiscount = BulkMaterialCalculator.calculateLinePricing(steel, 100L)
        assertEquals(70.0, noDiscount.effectiveUnitPrice, 0.01)
        assertEquals(7000.0, noDiscount.lineTotal, 0.01)
        assertEquals(0.0, noDiscount.savings, 0.01)

        val withDiscount = BulkMaterialCalculator.calculateLinePricing(steel, 200L)
        assertEquals(66.5, withDiscount.effectiveUnitPrice, 0.01)
        assertEquals(13300.0, withDiscount.lineTotal, 0.01)
        assertEquals(700.0, withDiscount.savings, 0.01)

        val cartPricing = BulkMaterialCalculator.calculateBulkCartPricing(listOf(MaterialCartEntry(steel, 200)))
        assertEquals(13300.0, cartPricing.subtotal, 0.01)
        assertEquals(2394.0, cartPricing.gstAmount, 0.01)
        assertEquals(15694.0, cartPricing.totalAmount, 0.01)

        val longPricing = MaterialOrderCalculator.calculatePricingLong(listOf(400.0 to 1000L))
        assertEquals(400000.0, longPricing.subtotal, 0.01)
        assertEquals(72000.0, longPricing.gstAmount, 0.01)
        assertEquals(472000.0, longPricing.totalAmount, 0.01)
    }
}
