package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.InstallmentCalculator
import com.example.core.MaterialOrderCalculator
import com.example.data.model.*
import com.example.ui.theme.*

@Composable
fun ContractorPaymentOptionsDialog(
    quotation: Quotation,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onPayFull: () -> Unit,
    onConfirmInstallmentPlan: (List<InstallmentScheduleTemplate>) -> Unit
) {
    val eligible = InstallmentCalculator.isInstallmentEligible(quotation)
    val contractorScheduleValid = remember(quotation) {
        quotation.installmentsEnabled &&
            quotation.installmentSchedule.isNotEmpty() &&
            InstallmentCalculator.validateSchedule(quotation.quotedPrice, quotation.installmentSchedule) == null
    }

    var payInInstallments by remember(quotation.id) {
        mutableStateOf(eligible && contractorScheduleValid)
    }
    var selectedCount by remember(quotation.id) {
        mutableIntStateOf(
            if (contractorScheduleValid) quotation.installmentSchedule.size.coerceIn(2, InstallmentCalculator.MAX_INSTALLMENTS)
            else 3
        )
    }
    var useEqualSplit by remember(quotation.id) { mutableStateOf(false) }

    val previewSchedule = remember(quotation, selectedCount, useEqualSplit, contractorScheduleValid) {
        if (!eligible) {
            emptyList()
        } else if (contractorScheduleValid) {
            quotation.installmentSchedule
        } else if (useEqualSplit) {
            InstallmentCalculator.buildEqualSchedule(quotation.quotedPrice, selectedCount)
        } else {
            InstallmentCalculator.buildPresetConstructionSchedule(quotation.quotedPrice, selectedCount)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartBuildLogo(size = 32.dp, cornerRadius = 8.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Construction Payment Options", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("${quotation.providerName} • ${quotation.projectName}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Requested Project Amount", style = MaterialTheme.typography.labelMedium)
                            Text("Locked from verified quotation", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            text = MaterialOrderCalculator.formatInr(quotation.quotedPrice),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                // Option 1: Pay Full Amount
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isBusy) { payInInstallments = false }
                        .testTag("option_pay_full_${quotation.id}"),
                    colors = CardDefaults.cardColors(
                        containerColor = if (!payInInstallments) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        else MaterialTheme.colorScheme.surface
                    ),
                    border = BorderStroke(
                        width = if (!payInInstallments) 2.dp else 1.dp,
                        color = if (!payInInstallments) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RadioButton(selected = !payInInstallments, onClick = { if (!isBusy) payInInstallments = false })
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Pay Full Amount", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text("Single Razorpay payment of ${MaterialOrderCalculator.formatInr(quotation.quotedPrice)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                // Option 2: Pay in Installments (Max 3, Contractor-only)
                if (eligible) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isBusy) { payInInstallments = true }
                            .testTag("option_pay_installments_${quotation.id}"),
                        colors = CardDefaults.cardColors(
                            containerColor = if (payInInstallments) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.surface
                        ),
                        border = BorderStroke(
                            width = if (payInInstallments) 2.dp else 1.dp,
                            color = if (payInInstallments) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RadioButton(selected = payInInstallments, onClick = { if (!isBusy) payInInstallments = true })
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Pay in Installments (Max 3)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = if (contractorScheduleValid) "Using construction company milestone schedule" else "Split into 2 or 3 milestone installments",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (payInInstallments) {
                                if (!contractorScheduleValid) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(2, 3).forEach { count ->
                                            FilterChip(
                                                selected = selectedCount == count,
                                                onClick = { selectedCount = count },
                                                label = { Text("$count Installments") },
                                                modifier = Modifier.testTag("installment_count_$count")
                                            )
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(
                                            selected = !useEqualSplit,
                                            onClick = { useEqualSplit = false },
                                            label = { Text("Milestone Split") }
                                        )
                                        FilterChip(
                                            selected = useEqualSplit,
                                            onClick = { useEqualSplit = true },
                                            label = { Text("Equal Split") }
                                        )
                                    }
                                }

                                HorizontalDivider()
                                Text("Locked Installment Schedule", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                previewSchedule.forEach { step ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("#${step.index} • ${step.title}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                                Text("Due: ${step.dueDate}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Text(
                                                text = MaterialOrderCalculator.formatInr(step.amount),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "Proceeding locks this schedule and launches Razorpay Test Mode Checkout for Installment #1.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (payInInstallments && previewSchedule.isNotEmpty()) {
                        onConfirmInstallmentPlan(previewSchedule)
                    } else {
                        onPayFull()
                    }
                },
                enabled = !isBusy && (!payInInstallments || previewSchedule.isNotEmpty()),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("confirm_payment_option_button")
            ) {
                Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (payInInstallments && previewSchedule.isNotEmpty()) {
                        "Pay Installment #1 • ${MaterialOrderCalculator.formatInr(previewSchedule.first().amount)}"
                    } else {
                        "Pay Full • ${MaterialOrderCalculator.formatInr(quotation.quotedPrice)}"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Cancel") }
        }
    )
}

@Composable
fun InstallmentPlanCard(
    plan: InstallmentPlan,
    isBusy: Boolean,
    showPayActions: Boolean,
    onPayInstallment: (ConstructionInstallment) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val summary = remember(plan) { InstallmentCalculator.summarizePlan(plan) }
    val progress = if (summary.totalAmount > 0.0) {
        (summary.paidAmount / summary.totalAmount).toFloat().coerceIn(0f, 1f)
    } else 0f

    Card(
        modifier = modifier.fillMaxWidth().testTag("installment_plan_card_${plan.quotationId}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (summary.isFullyPaid) VerifiedEmerald.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        )
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${plan.projectName} • Installments",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${plan.contractorName} • ${summary.paidCount}/${summary.totalCount} Paid (${summary.pendingCount} Remaining)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(
                    text = if (summary.isFullyPaid) "Fully Paid" else "${summary.paidCount}/${summary.totalCount} Paid",
                    containerColor = if (summary.isFullyPaid) VerifiedEmeraldContainer else InfoBlueContainer,
                    contentColor = if (summary.isFullyPaid) VerifiedEmerald else InfoBlue
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("Paid", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = MaterialOrderCalculator.formatInr(summary.paidAmount),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = VerifiedEmerald
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Remaining", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = MaterialOrderCalculator.formatInr(summary.remainingAmount),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (summary.remainingAmount > 0.0) PendingAmber else VerifiedEmerald
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Total", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = MaterialOrderCalculator.formatInr(summary.totalAmount),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
                color = VerifiedEmerald
            )

            if (summary.overdueCount > 0) {
                Text(
                    text = "${summary.overdueCount} installment(s) past due date",
                    style = MaterialTheme.typography.labelSmall,
                    color = DangerCrimson,
                    fontWeight = FontWeight.SemiBold
                )
            }

            val orderedInstallments = remember(plan.installments) { plan.installments.sortedBy { it.index } }
            if (summary.nextPayable != null) {
                Surface(
                    color = InfoBlueContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Next Due: #${summary.nextPayable.index} (${summary.nextPayable.dueDate})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = InfoBlue
                        )
                        Text(
                            text = MaterialOrderCalculator.formatInr(summary.nextPayable.amount),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = InfoBlue
                        )
                    }
                }
            }

            orderedInstallments.forEach { inst ->
                val effectiveStatus = InstallmentCalculator.effectiveInstallmentStatus(inst)
                val seqState = InstallmentCalculator.installmentState(plan, inst)
                val statusColors = when (seqState) {
                    InstallmentCalculator.SequentialInstallmentState.PAID -> VerifiedEmeraldContainer to VerifiedEmerald
                    InstallmentCalculator.SequentialInstallmentState.LOCKED -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
                    InstallmentCalculator.SequentialInstallmentState.PAY_NOW -> when (effectiveStatus) {
                        InstallmentStatus.OVERDUE, InstallmentStatus.FAILED -> DangerCrimsonContainer to DangerCrimson
                        else -> PendingAmberContainer to PendingAmber
                    }
                }
                val badgeText = when (seqState) {
                    InstallmentCalculator.SequentialInstallmentState.PAID -> "PAID"
                    InstallmentCalculator.SequentialInstallmentState.LOCKED -> "LOCKED"
                    InstallmentCalculator.SequentialInstallmentState.PAY_NOW ->
                        if (effectiveStatus == InstallmentStatus.FAILED) "FAILED • RETRY"
                        else if (effectiveStatus == InstallmentStatus.OVERDUE) "OVERDUE • PAY NOW"
                        else "PAY NOW"
                }

                Surface(
                    color = if (seqState == InstallmentCalculator.SequentialInstallmentState.LOCKED) {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    },
                    shape = RoundedCornerShape(10.dp),
                    border = if (seqState == InstallmentCalculator.SequentialInstallmentState.PAY_NOW) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Installment ${inst.index} • ${inst.title}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (seqState == InstallmentCalculator.SequentialInstallmentState.LOCKED) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                Text(
                                    text = "Due: ${inst.dueDate} • ${MaterialOrderCalculator.formatInr(inst.amount)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusPill(
                                text = badgeText,
                                containerColor = statusColors.first,
                                contentColor = statusColors.second
                            )
                        }

                        when (seqState) {
                            InstallmentCalculator.SequentialInstallmentState.PAID -> {
                                Text(
                                    text = "Verified Ref: ${inst.transactionRef} • ${formatEpochMs(inst.paidAtEpochMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VerifiedEmerald
                                )
                            }
                            InstallmentCalculator.SequentialInstallmentState.PAY_NOW -> {
                                if (showPayActions) {
                                    val btnLabel = if (inst.index == 1) {
                                        "Pay First Installment • ${MaterialOrderCalculator.formatInr(inst.amount)}"
                                    } else {
                                        "Pay Installment #${inst.index} • ${MaterialOrderCalculator.formatInr(inst.amount)}"
                                    }
                                    Button(
                                        onClick = { onPayInstallment(inst) },
                                        enabled = !isBusy,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("pay_installment_${plan.quotationId}_${inst.index}")
                                    ) {
                                        Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(btnLabel, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            InstallmentCalculator.SequentialInstallmentState.LOCKED -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.testTag("locked_installment_${plan.quotationId}_${inst.index}")
                                ) {
                                    Icon(
                                        Icons.Default.Lock,
                                        contentDescription = "Locked",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Locked until Installment #${inst.index - 1} is verified and paid.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
