package com.example.ui.dashboards.admin

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.SettlementCalculator
import com.example.data.model.*
import com.example.ui.components.*
import com.example.ui.theme.*

@Composable
fun AdminSettlementCard(
    settlement: SettlementRecord,
    linkedPayment: PaymentRecord?,
    isBusy: Boolean,
    onManageSettlement: () -> Unit
) {
    val paymentVerified = linkedPayment?.statusEnum == PaymentStatus.SUCCESS
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().testTag("admin_settlement_card_${settlement.id}")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(settlement.supplierName.ifBlank { "Supplier" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("Supplier ID: ${settlement.supplierUid}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SettlementStatusPill(settlement.settlementStatusEnum)
            }
            Text("Order ID: ${settlement.orderId}", style = MaterialTheme.typography.bodySmall)
            Text(
                text = "Payment ID: ${settlement.razorpayPaymentId.ifBlank { settlement.paymentId.ifBlank { "Pending" } }} • ${if (paymentVerified) "Razorpay Verified" else "Payment Unverified"}",
                style = MaterialTheme.typography.labelSmall,
                color = if (paymentVerified) VerifiedEmerald else PendingAmber
            )
            HorizontalDivider()
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Order Amount", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(formatInr(settlement.orderAmount), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Platform Commission", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("- ${formatInr(settlement.platformCommission)}", style = MaterialTheme.typography.bodySmall, color = PendingAmber)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Supplier Payable", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(formatInr(settlement.supplierPayableAmount), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = VerifiedEmerald)
            }
            if (settlement.settlementReferenceId.isNotBlank() || settlement.settlementDate.isNotBlank()) {
                Text(
                    text = "Settlement Ref: ${settlement.settlementReferenceId.ifBlank { "Pending" }} • Date: ${settlement.settlementDate.ifBlank { "Pending" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = InfoBlue
                )
            }
            OutlinedButton(
                onClick = onManageSettlement,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("admin_manage_settlement_${settlement.id}")
            ) {
                Text("Update Settlement")
            }
        }
    }
}

@Composable
fun AdminUpdateSettlementDialog(
    settlement: SettlementRecord,
    linkedPayment: PaymentRecord?,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (SettlementStatus, String, String) -> Unit
) {
    var status by remember(settlement.id) { mutableStateOf(settlement.settlementStatusEnum) }
    var refId by remember(settlement.id) { mutableStateOf(settlement.settlementReferenceId) }
    var date by remember(settlement.id) { mutableStateOf(settlement.settlementDate) }

    val paymentStatus = linkedPayment?.statusEnum ?: PaymentStatus.PENDING
    val settledGuardError = if (status == SettlementStatus.SETTLED) {
        SettlementCalculator.canMarkSettled(paymentStatus, refId, date)
    } else {
        null
    }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("Update Supplier Settlement", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("${settlement.supplierName} • Order ${settlement.orderId}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(
                    text = "Payable: ${formatInr(settlement.supplierPayableAmount)} (Payment Status: ${paymentStatus.label})",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SettlementStatus.entries.forEach { st ->
                        FilterChip(
                            selected = status == st,
                            onClick = { status = st },
                            label = { Text(st.label) },
                            modifier = Modifier.testTag("admin_settlement_status_${st.name.lowercase()}")
                        )
                    }
                }
                OutlinedTextField(
                    value = refId,
                    onValueChange = { refId = it },
                    label = { Text("Settlement Reference / UTR ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("admin_settlement_ref_input")
                )
                OutlinedTextField(
                    value = date,
                    onValueChange = { date = it },
                    label = { Text("Settlement Date (YYYY-MM-DD)") },
                    placeholder = { Text("2026-11-28") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("admin_settlement_date_input")
                )
                if (settledGuardError != null) {
                    Text(settledGuardError, style = MaterialTheme.typography.bodySmall, color = DangerCrimson)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(status, refId.trim(), date.trim()) },
                enabled = !isBusy && settledGuardError == null,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("admin_save_settlement_button")
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Cancel") }
        }
    )
}
