package com.example.ui.dashboards.customer

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.AddressValidator
import com.example.core.ReviewAggregateHelper
import com.example.core.UiState
import com.example.data.model.*
import com.example.ui.components.*
import com.example.ui.theme.*
import java.util.Locale

@Composable
fun DeliveryAddressManagerDialog(
    addresses: List<DeliveryAddress>,
    defaultPhone: String = "",
    defaultName: String = "",
    isBusy: Boolean,
    initialEditTarget: DeliveryAddress? = null,
    startInAddMode: Boolean = false,
    onDismiss: () -> Unit,
    onSelectAddress: ((DeliveryAddress) -> Unit)? = null,
    onSaveAddress: (DeliveryAddress, (Boolean) -> Unit) -> Unit,
    onDeleteAddress: (String) -> Unit
) {
    var editingAddress by remember {
        mutableStateOf(
            when {
                initialEditTarget != null -> initialEditTarget
                startInAddMode || addresses.isEmpty() -> DeliveryAddress(
                    name = defaultName,
                    mobileNumber = defaultPhone,
                    country = "India",
                    isDefault = addresses.isEmpty()
                )
                else -> null
            }
        )
    }

    if (editingAddress != null) {
        AddressEditorFormDialog(
            initial = editingAddress!!,
            isBusy = isBusy,
            onDismiss = {
                if (startInAddMode || addresses.isEmpty()) onDismiss()
                else editingAddress = null
            },
            onSave = { validated ->
                onSaveAddress(validated) { ok ->
                    if (ok) {
                        onSelectAddress?.invoke(validated)
                        if (startInAddMode) onDismiss() else editingAddress = null
                    }
                }
            }
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Delivery Addresses (${addresses.size})", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        editingAddress = DeliveryAddress(
                            name = defaultName,
                            mobileNumber = defaultPhone,
                            country = "India",
                            isDefault = addresses.isEmpty()
                        )
                    },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("add_new_address_button")
                ) {
                    Icon(Icons.Default.AddLocationAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add New Address")
                }

                if (addresses.isEmpty()) {
                    EmptyStateCard(
                        icon = Icons.Default.LocationOff,
                        title = "No saved delivery addresses",
                        subtitle = "Add your site or home address with recipient name, mobile, city, state, and PIN code."
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(addresses, key = { it.id }) { addr ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
                                border = if (addr.isDefault) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (onSelectAddress != null) {
                                            onSelectAddress(addr)
                                            onDismiss()
                                        }
                                    }
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("${addr.name} • ${addr.mobileNumber}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        if (addr.isDefault) {
                                            StatusPill("Default", VerifiedEmeraldContainer, VerifiedEmerald)
                                        }
                                    }
                                    Text(AddressValidator.formatSingleLine(addr), style = MaterialTheme.typography.bodySmall)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (onSelectAddress != null) {
                                            TextButton(onClick = {
                                                onSelectAddress(addr)
                                                onDismiss()
                                            }) { Text("Use Address") }
                                        }
                                        TextButton(onClick = { editingAddress = addr }) { Text("Edit") }
                                        TextButton(onClick = { onDeleteAddress(addr.id) }) {
                                            Text("Delete", color = DangerCrimson)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun AddressEditorFormDialog(
    initial: DeliveryAddress,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (DeliveryAddress) -> Unit
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var mobile by remember(initial.id) { mutableStateOf(initial.mobileNumber) }
    var house by remember(initial.id) { mutableStateOf(initial.houseBuilding) }
    var street by remember(initial.id) { mutableStateOf(initial.street) }
    var city by remember(initial.id) { mutableStateOf(initial.city) }
    var state by remember(initial.id) { mutableStateOf(initial.state) }
    var pinCode by remember(initial.id) { mutableStateOf(initial.pinCode) }
    var country by remember(initial.id) { mutableStateOf(initial.country.ifBlank { "India" }) }
    var isDefault by remember(initial.id) { mutableStateOf(initial.isDefault) }

    val draft = DeliveryAddress(
        id = initial.id,
        userUid = initial.userUid,
        name = name.trim(),
        mobileNumber = mobile.trim(),
        houseBuilding = house.trim(),
        street = street.trim(),
        city = city.trim(),
        state = state.trim(),
        pinCode = pinCode.trim(),
        country = country.trim(),
        isDefault = isDefault
    )
    val validationError = remember(draft) { AddressValidator.validate(draft) }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text(if (initial.id.isBlank()) "Add Delivery Address" else "Edit Delivery Address", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 450.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Recipient / Site Contact Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("addr_name_input")
                )
                OutlinedTextField(
                    value = mobile,
                    onValueChange = { mobile = it.filter { c -> c.isDigit() || c == '+' }.take(14) },
                    label = { Text("Mobile Number *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("addr_mobile_input")
                )
                OutlinedTextField(
                    value = house,
                    onValueChange = { house = it },
                    label = { Text("House / Plot / Building *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("addr_house_input")
                )
                OutlinedTextField(
                    value = street,
                    onValueChange = { street = it },
                    label = { Text("Street / Road / Locality *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("addr_street_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = city,
                        onValueChange = { city = it },
                        label = { Text("City *") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("addr_city_input")
                    )
                    OutlinedTextField(
                        value = state,
                        onValueChange = { state = it },
                        label = { Text("State *") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("addr_state_input")
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pinCode,
                        onValueChange = { pinCode = it.take(10) },
                        label = { Text("PIN Code *") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("addr_pin_input")
                    )
                    OutlinedTextField(
                        value = country,
                        onValueChange = { country = it },
                        label = { Text("Country *") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("addr_country_input")
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Set as default delivery address", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = isDefault, onCheckedChange = { isDefault = it })
                }
                if (validationError != null) {
                    Text(validationError, style = MaterialTheme.typography.labelSmall, color = DangerCrimson)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(draft) },
                enabled = !isBusy && validationError == null,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_delivery_address_button")
            ) {
                Text("Save Address")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Cancel") }
        }
    )
}

@Composable
fun ProviderProfileDetailDialog(
    provider: ProviderListing,
    portfolioProjects: List<PortfolioProject> = emptyList(),
    portfolioProjectsState: UiState<List<PortfolioProject>> = UiState.Success(portfolioProjects),
    reviews: List<ProviderReview>,
    customerProjects: List<ConstructionProject>,
    currentCustomerUid: String,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onRequestQuote: () -> Unit,
    onSendInquiry: (text: String, relatedProjectId: String, onDone: (Boolean) -> Unit) -> Unit,
    onSubmitReview: (project: ConstructionProject, rating: Int, comment: String, onDone: (Boolean) -> Unit) -> Unit
) {
    val context = LocalContext.current
    val providerTargetUid = provider.ownerUid.ifBlank { provider.id }
    val visibleReviews = remember(reviews, providerTargetUid) {
        reviews.filter { it.providerUid == providerTargetUid && !it.moderatedHidden }
    }
    val portfolioList = (portfolioProjectsState as? UiState.Success)?.data ?: portfolioProjects
    val providerPortfolio = remember(portfolioList, providerTargetUid) {
        portfolioList.filter { it.providerUid == providerTargetUid }
    }
    val (avgRating, totalReviewCount) = remember(visibleReviews, provider.rating) {
        val computed = ReviewAggregateHelper.computeStats(visibleReviews)
        if (computed.second > 0) computed else (provider.rating to provider.reviewCount.toInt())
    }
    val eligibleProjectsForReview = remember(customerProjects, visibleReviews, providerTargetUid, currentCustomerUid) {
        val reviewedProjectIds = visibleReviews.filter { it.customerUid == currentCustomerUid }.map { it.projectId }.toSet()
        customerProjects.filter { p ->
            p.statusEnum == ProjectStatus.COMPLETED &&
                (p.selectedDesignerUid == providerTargetUid || p.selectedContractorUid == providerTargetUid) &&
                p.id !in reviewedProjectIds
        }
    }

    var showContactSection by remember { mutableStateOf(false) }
    var inquiryText by remember { mutableStateOf("") }
    var inquirySentInfo by remember { mutableStateOf<String?>(null) }

    var showReviewForm by remember { mutableStateOf(false) }
    var reviewProject by remember(eligibleProjectsForReview) { mutableStateOf(eligibleProjectsForReview.firstOrNull()) }
    var reviewRating by remember { mutableIntStateOf(5) }
    var reviewComment by remember { mutableStateOf("") }
    var inspectingPortfolioProject by remember { mutableStateOf<PortfolioProject?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (provider.companyLogo.isNotBlank()) {
                    SmartBuildImage(
                        imageSource = provider.companyLogo,
                        contentDescription = "${provider.name} logo",
                        modifier = Modifier.size(44.dp).clip(CircleShape)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(provider.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        if (provider.verified) {
                            Icon(Icons.Default.Verified, contentDescription = "Verified", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        }
                    }
                    Text("${provider.providerRole.displayName} • ${provider.location}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 490.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Default.Star, contentDescription = null, tint = PendingAmber, modifier = Modifier.size(16.dp))
                                Text(
                                    text = if (totalReviewCount > 0) {
                                        "${String.format(Locale.US, "%.1f", avgRating)} ($totalReviewCount reviews)"
                                    } else {
                                        "${String.format(Locale.US, "%.1f", provider.rating)} • New Profile"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (provider.startingPrice > 0) {
                                Text("From ${formatInr(provider.startingPrice)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Text(
                            text = "${provider.experienceYears} yrs exp • ${provider.completedProjects} completed • ${provider.ongoingProjects} ongoing",
                            style = MaterialTheme.typography.labelMedium
                        )
                        if (provider.businessAddress.isNotBlank()) {
                            Text("Office: ${provider.businessAddress}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (provider.contactEmail.isNotBlank() && provider.showContactPublicly) {
                            Text("Email: ${provider.contactEmail}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                Text(provider.bio.ifBlank { provider.specialization }, style = MaterialTheme.typography.bodyMedium)

                if (provider.services.isNotEmpty()) {
                    Text("Services: ${provider.services.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                if (provider.portfolioImages.isNotEmpty()) {
                    Text("Gallery", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        provider.portfolioImages.forEachIndexed { idx, img ->
                            SmartBuildImage(
                                imageSource = img,
                                contentDescription = "${provider.name} gallery ${idx + 1}",
                                modifier = Modifier.size(96.dp).clip(RoundedCornerShape(10.dp))
                            )
                        }
                    }
                }

                // Contact / Inquiry button (strictly for Designer / Contractor, never Admin)
                if (provider.providerRole == UserRole.DESIGNER || provider.providerRole == UserRole.CONTRACTOR) {
                    OutlinedButton(
                        onClick = { showContactSection = !showContactSection },
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("provider_contact_inquiry_button")
                    ) {
                        Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (showContactSection) "Hide Contact & Inquiry" else "Contact / Inquiry")
                    }

                    if (showContactSection) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (provider.showContactPublicly && provider.contactPhone.isNotBlank()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Verified Business Phone", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(provider.contactPhone, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        }
                                        FilledTonalButton(
                                            onClick = {
                                                try {
                                                    val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${provider.contactPhone.trim()}"))
                                                    context.startActivity(dialIntent)
                                                } catch (_: Exception) {
                                                    inquirySentInfo = "No phone dialer available on this device."
                                                }
                                            },
                                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("call_provider_button")
                                        ) {
                                            Icon(Icons.Default.Phone, contentDescription = "Call ${provider.name}", modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Call")
                                        }
                                    }
                                } else {
                                    Text(
                                        text = "Business contact number is hidden per verification/privacy settings. Send a SmartBuild inquiry below.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                OutlinedTextField(
                                    value = inquiryText,
                                    onValueChange = { inquiryText = it },
                                    label = { Text("Send SmartBuild Inquiry *") },
                                    placeholder = { Text("Ask about availability, timelines, or site visit...") },
                                    minLines = 2,
                                    modifier = Modifier.fillMaxWidth().testTag("provider_inquiry_input")
                                )
                                Button(
                                    onClick = {
                                        val msg = inquiryText.trim()
                                        if (msg.isNotEmpty()) {
                                            val projectId = customerProjects.firstOrNull()?.id ?: ""
                                            onSendInquiry(msg, projectId) { ok ->
                                                if (ok) {
                                                    inquiryText = ""
                                                    inquirySentInfo = "Inquiry recorded in Messages."
                                                }
                                            }
                                        }
                                    },
                                    enabled = !isBusy && inquiryText.trim().length >= 3,
                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("send_provider_inquiry_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Send Inquiry")
                                }
                                if (!inquirySentInfo.isNullOrBlank()) {
                                    Text(inquirySentInfo ?: "", style = MaterialTheme.typography.labelSmall, color = VerifiedEmerald)
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
                Text("Previous Completed Work (${providerPortfolio.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                when (portfolioProjectsState) {
                    is UiState.Loading -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Loading completed projects...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    is UiState.Error -> {
                        Text(
                            text = portfolioProjectsState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = DangerCrimson
                        )
                    }
                    is UiState.Success -> {
                        if (providerPortfolio.isEmpty()) {
                            Text(
                                text = "${provider.completedProjects} completed projects • Portfolio case studies updating soon.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            providerPortfolio.forEach { proj ->
                                PortfolioProjectCard(
                                    project = proj,
                                    onClick = { inspectingPortfolioProject = proj }
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Customer Reviews ($totalReviewCount)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (eligibleProjectsForReview.isNotEmpty()) {
                        TextButton(
                            onClick = { showReviewForm = !showReviewForm },
                            modifier = Modifier.testTag("write_verified_review_button")
                        ) {
                            Text(if (showReviewForm) "Cancel" else "+ Rate Work")
                        }
                    }
                }

                if (showReviewForm && eligibleProjectsForReview.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Verified Review (Completed Project Only)", style = MaterialTheme.typography.labelLarge, color = VerifiedEmerald)
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                eligibleProjectsForReview.forEach { proj ->
                                    FilterChip(
                                        selected = reviewProject?.id == proj.id,
                                        onClick = { reviewProject = proj },
                                        label = { Text(proj.name) }
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Rating:", style = MaterialTheme.typography.labelMedium)
                                for (s in 1..5) {
                                    IconButton(onClick = { reviewRating = s }, modifier = Modifier.size(36.dp)) {
                                        Icon(
                                            imageVector = if (s <= reviewRating) Icons.Default.Star else Icons.Default.StarBorder,
                                            contentDescription = "$s stars",
                                            tint = PendingAmber
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = reviewComment,
                                onValueChange = { reviewComment = it },
                                label = { Text("Written Review (Optional)") },
                                minLines = 2,
                                modifier = Modifier.fillMaxWidth().testTag("verified_review_comment_input")
                            )
                            Button(
                                onClick = {
                                    reviewProject?.let { proj ->
                                        onSubmitReview(proj, reviewRating, reviewComment.trim()) { ok ->
                                            if (ok) {
                                                showReviewForm = false
                                                reviewComment = ""
                                            }
                                        }
                                    }
                                },
                                enabled = !isBusy && reviewProject != null,
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("submit_verified_review_button")
                            ) {
                                Text("Publish Verified Review")
                            }
                        }
                    }
                }

                if (visibleReviews.isEmpty()) {
                    Text("No verified customer reviews yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    visibleReviews.forEach { rev ->
                        ProviderReviewCard(review = rev)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onRequestQuote,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("request_quote_from_profile_button")
            ) {
                Text("Request Quotation")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )

    if (inspectingPortfolioProject != null) {
        PortfolioProjectDetailDialog(
            project = inspectingPortfolioProject!!,
            onDismiss = { inspectingPortfolioProject = null }
        )
    }
}

@Composable
fun CustomerComplaintsDialog(
    complaints: List<ComplaintRecord>,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("My Complaints (${complaints.size})", fontWeight = FontWeight.Bold) },
        text = {
            Box(modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp)) {
                if (complaints.isEmpty()) {
                    EmptyStateCard(
                        icon = Icons.Default.Verified,
                        title = "No complaints raised",
                        subtitle = "You can raise a complaint from any material order receipt or active construction project."
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(complaints, key = { it.id }) { complaint ->
                            ComplaintCard(complaint = complaint, showRespondAction = false)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
