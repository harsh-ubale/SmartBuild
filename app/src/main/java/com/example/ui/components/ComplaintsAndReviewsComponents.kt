package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.ComplaintRecord
import com.example.data.model.ComplaintStatus
import com.example.data.model.PortfolioProject
import com.example.data.model.ProviderReview
import com.example.data.model.UserRole
import com.example.ui.theme.*
import java.util.Locale

@Composable
fun ComplaintStatusPill(status: ComplaintStatus) {
    when (status) {
        ComplaintStatus.OPEN -> StatusPill(status.label, DangerCrimsonContainer, DangerCrimson)
        ComplaintStatus.IN_PROGRESS -> StatusPill(status.label, PendingAmberContainer, PendingAmber)
        ComplaintStatus.RESOLVED -> StatusPill(status.label, VerifiedEmeraldContainer, VerifiedEmerald)
        ComplaintStatus.CLOSED -> StatusPill(status.label, InfoBlueContainer, InfoBlue)
    }
}

@Composable
fun SettlementStatusPill(status: com.example.data.model.SettlementStatus) {
    when (status) {
        com.example.data.model.SettlementStatus.SETTLED -> StatusPill(status.label, VerifiedEmeraldContainer, VerifiedEmerald)
        com.example.data.model.SettlementStatus.PROCESSING -> StatusPill(status.label, InfoBlueContainer, InfoBlue)
        com.example.data.model.SettlementStatus.PENDING -> StatusPill(status.label, PendingAmberContainer, PendingAmber)
        com.example.data.model.SettlementStatus.FAILED -> StatusPill(status.label, DangerCrimsonContainer, DangerCrimson)
    }
}

@Composable
fun ComplaintCard(
    complaint: ComplaintRecord,
    showRespondAction: Boolean = false,
    onRespond: (() -> Unit)? = null
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().testTag("complaint_card_${complaint.id}")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(complaint.subject, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                ComplaintStatusPill(complaint.statusEnum)
            }
            Text(
                text = "Customer: ${complaint.customerName} → ${complaint.targetName} (${UserRole.fromRaw(complaint.targetRole).displayName})",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            if (complaint.orderId.isNotBlank()) {
                Text("Order Ref: ${complaint.orderId}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (complaint.projectId.isNotBlank()) {
                Text("Project Ref: ${complaint.projectId}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(complaint.description, style = MaterialTheme.typography.bodySmall)
            if (complaint.providerResponse.isNotBlank()) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f), shape = RoundedCornerShape(8.dp)) {
                    Text(
                        text = "Response: ${complaint.providerResponse}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(8.dp)
                    )
                }
            }
            if (complaint.adminNote.isNotBlank()) {
                Text("Admin Note: ${complaint.adminNote}", style = MaterialTheme.typography.labelSmall, color = InfoBlue)
            }
            Text(formatTimestamp(complaint.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (showRespondAction && onRespond != null) {
                OutlinedButton(
                    onClick = onRespond,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("respond_complaint_${complaint.id}")
                ) {
                    Text("Respond / Update Status")
                }
            }
        }
    }
}

@Composable
fun RaiseComplaintDialog(
    targetName: String,
    targetRole: UserRole,
    referenceLabel: String,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (subject: String, description: String) -> Unit
) {
    var subject by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.ReportProblem, contentDescription = null, tint = DangerCrimson)
                Column {
                    Text("Raise Complaint", fontWeight = FontWeight.Bold)
                    Text("$targetName (${targetRole.displayName})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (referenceLabel.isNotBlank()) {
                    Text(referenceLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    value = subject,
                    onValueChange = { subject = it },
                    label = { Text("Issue Summary *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("complaint_subject_input")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Describe the issue in detail *") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("complaint_description_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(subject.trim(), description.trim()) },
                enabled = !isBusy && subject.trim().length >= 2 && description.trim().length >= 4,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("submit_complaint_button")
            ) { Text("Submit Complaint") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Cancel") }
        }
    )
}

@Composable
fun RespondComplaintDialog(
    complaint: ComplaintRecord,
    isAdmin: Boolean,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (newStatus: ComplaintStatus, providerResponse: String, adminNote: String) -> Unit
) {
    var selectedStatus by remember(complaint.id) { mutableStateOf(complaint.statusEnum) }
    var response by remember(complaint.id) { mutableStateOf(complaint.providerResponse) }
    var adminNote by remember(complaint.id) { mutableStateOf(complaint.adminNote) }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("Update Complaint", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(complaint.subject, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(complaint.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Complaint Status", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ComplaintStatus.entries.forEach { st ->
                        FilterChip(
                            selected = selectedStatus == st,
                            onClick = { selectedStatus = st },
                            label = { Text(st.label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = response,
                    onValueChange = { response = it },
                    label = { Text("Response to Customer *") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("complaint_response_input")
                )
                if (isAdmin) {
                    OutlinedTextField(
                        value = adminNote,
                        onValueChange = { adminNote = it },
                        label = { Text("Admin Internal / Resolution Note") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selectedStatus, response.trim(), adminNote.trim()) },
                enabled = !isBusy,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_complaint_response_button")
            ) { Text("Save Update") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Cancel") }
        }
    )
}

@Composable
fun PortfolioProjectCard(
    project: PortfolioProject,
    onClick: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .testTag("portfolio_card_${project.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(project.projectName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("${project.location} • ${project.projectType}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                StatusPill("Done ${project.completionDate}", VerifiedEmeraldContainer, VerifiedEmerald)
            }
            Text(project.description, style = MaterialTheme.typography.bodySmall)
            if (project.images.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    project.images.forEachIndexed { idx, img ->
                        SmartBuildImage(
                            imageSource = img,
                            contentDescription = "${project.projectName} photo ${idx + 1}",
                            modifier = Modifier.size(88.dp).clip(RoundedCornerShape(10.dp))
                        )
                    }
                }
            }
            if (onClick != null && onEdit == null && onDelete == null) {
                Text(
                    text = "Tap to view full project details${if (project.images.isNotEmpty()) " & photos" else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (onEdit != null || onDelete != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (onEdit != null) {
                        OutlinedButton(
                            onClick = onEdit,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Edit Project")
                        }
                    }
                    if (onDelete != null) {
                        TextButton(
                            onClick = onDelete,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Remove", color = DangerCrimson)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PortfolioProjectDetailDialog(
    project: PortfolioProject,
    onDismiss: () -> Unit
) {
    var selectedImageIndex by remember(project.id) { mutableIntStateOf(0) }
    val validImages = remember(project.images) { project.images.filter { it.isNotBlank() } }
    if (selectedImageIndex >= validImages.size && validImages.isNotEmpty()) {
        selectedImageIndex = 0
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(project.projectName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "${project.projectType} • Completed ${project.completionDate}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 470.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (validImages.isNotEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        SmartBuildImage(
                            imageSource = validImages[selectedImageIndex],
                            contentDescription = "${project.projectName} photo ${selectedImageIndex + 1}",
                            fallbackIcon = Icons.Default.Apartment,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(210.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        if (validImages.size > 1) {
                            FilledTonalIconButton(
                                onClick = {
                                    selectedImageIndex = if (selectedImageIndex > 0) selectedImageIndex - 1 else validImages.lastIndex
                                },
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .padding(start = 6.dp)
                                    .size(40.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous photo")
                            }
                            FilledTonalIconButton(
                                onClick = {
                                    selectedImageIndex = (selectedImageIndex + 1) % validImages.size
                                },
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = 6.dp)
                                    .size(40.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next photo")
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = "${selectedImageIndex + 1} / ${validImages.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    if (validImages.size > 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            validImages.forEachIndexed { idx, img ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    border = if (idx == selectedImageIndex) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                                    modifier = Modifier.clickable { selectedImageIndex = idx }
                                ) {
                                    SmartBuildImage(
                                        imageSource = img,
                                        contentDescription = "Thumbnail ${idx + 1}",
                                        modifier = Modifier.size(60.dp).clip(RoundedCornerShape(8.dp))
                                    )
                                }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Text(project.location, style = MaterialTheme.typography.labelLarge)
                }
                HorizontalDivider()
                Text("Project Scope & Details", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(project.description, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun StarRatingRow(rating: Int, maxStars: Int = 5) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        for (star in 1..maxStars) {
            Icon(
                imageVector = if (star <= rating) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = null,
                tint = PendingAmber,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun ProviderReviewCard(
    review: ProviderReview,
    showModerationBadge: Boolean = false
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(review.customerName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                StarRatingRow(review.rating)
            }
            Text(
                text = "Verified Project: ${review.projectName} • ${review.reviewDate}",
                style = MaterialTheme.typography.labelSmall,
                color = VerifiedEmerald
            )
            if (review.comment.isNotBlank()) {
                Text(review.comment, style = MaterialTheme.typography.bodySmall)
            }
            if (showModerationBadge && review.moderatedHidden) {
                StatusPill("Hidden by Admin", DangerCrimsonContainer, DangerCrimson)
            }
        }
    }
}

fun formatRatingSummary(averageRating: Double, reviewCount: Int): String =
    if (reviewCount <= 0) "New"
    else "${String.format(Locale.US, "%.1f", averageRating)} ($reviewCount)"
