package com.example.ui.dashboards.provider

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.WorkHistory
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.ReviewAggregateHelper
import com.example.core.UiState
import com.example.data.model.PortfolioProject
import com.example.data.model.ProviderListing
import com.example.data.model.ProviderReview
import com.example.data.model.UserAccount
import com.example.ui.components.*
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ExtendedProviderProfileDialog(
    title: String,
    listing: ProviderListing?,
    userAccount: UserAccount,
    isBusy: Boolean,
    isCompany: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        location: String,
        specialization: String,
        experienceYears: Long,
        startingPrice: Double,
        bio: String,
        completedProjects: Long,
        ongoingProjects: Long,
        companyLogo: String,
        businessAddress: String,
        contactPhone: String,
        contactEmail: String,
        showContactPublicly: Boolean,
        portfolioImages: List<String>
    ) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var encodingMedia by remember { mutableStateOf(false) }

    var name by remember { mutableStateOf(listing?.name?.ifBlank { null } ?: userAccount.businessName.ifBlank { userAccount.fullName }) }
    var location by remember { mutableStateOf(listing?.location?.ifBlank { null } ?: userAccount.location) }
    var specialization by remember { mutableStateOf(listing?.specialization?.ifBlank { null } ?: userAccount.specialization) }
    var businessAddress by remember { mutableStateOf(listing?.businessAddress?.ifBlank { null } ?: userAccount.businessAddress.ifBlank { userAccount.address }) }
    var contactPhone by remember { mutableStateOf(listing?.contactPhone?.ifBlank { null } ?: userAccount.phone) }
    var contactEmail by remember { mutableStateOf(listing?.contactEmail?.ifBlank { null } ?: userAccount.businessEmail.ifBlank { userAccount.email }) }
    var showContactPublicly by remember { mutableStateOf(listing?.showContactPublicly ?: true) }
    var exp by remember { mutableStateOf((listing?.experienceYears ?: userAccount.experienceYears).toString()) }
    var price by remember { mutableStateOf((listing?.startingPrice ?: userAccount.startingPrice).toLong().toString()) }
    var completedCount by remember { mutableStateOf((listing?.completedProjects ?: 0L).toString()) }
    var ongoingCount by remember { mutableStateOf((listing?.ongoingProjects ?: 0L).toString()) }
    var bio by remember { mutableStateOf(listing?.bio?.ifBlank { null } ?: userAccount.bio) }
    var companyLogo by remember { mutableStateOf(listing?.companyLogo ?: "") }
    var portfolioImages by remember { mutableStateOf(listing?.portfolioImages ?: emptyList()) }

    val logoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            encodingMedia = true
            val encoded = withContext(Dispatchers.IO) {
                ImagePickerHelper.encodeUriToDataUrl(context, uri, maxDimension = 360, maxBytes = 36_000)
            }
            if (!encoded.isNullOrBlank()) companyLogo = encoded
            encodingMedia = false
        }
    }

    val portfolioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(4)
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            encodingMedia = true
            val encodedList = withContext(Dispatchers.IO) {
                uris.mapNotNull { u ->
                    ImagePickerHelper.encodeUriToDataUrl(context, u, maxDimension = 480, maxBytes = 40_000)
                }
            }
            portfolioImages = (portfolioImages + encodedList).distinct().take(4)
            encodingMedia = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isBusy && !encodingMedia) onDismiss() },
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SmartBuildImage(
                        imageSource = companyLogo,
                        contentDescription = if (isCompany) "Company Logo" else "Studio Profile Image",
                        modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp))
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(
                            onClick = {
                                logoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            enabled = !encodingMedia,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("pick_provider_logo_button")
                        ) {
                            Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isCompany) "Upload Logo" else "Profile Photo")
                        }
                        if (companyLogo.isNotBlank()) {
                            TextButton(onClick = { companyLogo = "" }) {
                                Text("Remove Image", color = DangerCrimson)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(if (isCompany) "Company Name *" else "Studio / Designer Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_profile_name_input")
                )
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("City / Primary Service Area *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = businessAddress,
                    onValueChange = { businessAddress = it },
                    label = { Text("Business / Office Address") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = contactPhone,
                        onValueChange = { contactPhone = it },
                        label = { Text("Business Contact No.") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("provider_contact_phone_input")
                    )
                    OutlinedTextField(
                        value = contactEmail,
                        onValueChange = { contactEmail = it },
                        label = { Text("Business Email") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Show Contact Number to Customers", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text("Required for customer direct call & inquiry", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = showContactPublicly,
                        onCheckedChange = { showContactPublicly = it },
                        modifier = Modifier.testTag("provider_show_contact_switch")
                    )
                }
                OutlinedTextField(
                    value = specialization,
                    onValueChange = { specialization = it },
                    label = { Text("Specialization") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = exp,
                        onValueChange = { exp = it.filter { c -> c.isDigit() } },
                        label = { Text("Exp (yrs)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = price,
                        onValueChange = { price = it.filter { c -> c.isDigit() } },
                        label = { Text("Base Price (₹)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = completedCount,
                        onValueChange = { completedCount = it.filter { c -> c.isDigit() } },
                        label = { Text("Completed Projects") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = ongoingCount,
                        onValueChange = { ongoingCount = it.filter { c -> c.isDigit() } },
                        label = { Text("Ongoing Projects") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = bio,
                    onValueChange = { bio = it },
                    label = { Text("About / Company Description") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Portfolio Showcase Photos (${portfolioImages.size}/4)", style = MaterialTheme.typography.labelLarge)
                OutlinedButton(
                    onClick = {
                        portfolioPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    enabled = !encodingMedia && portfolioImages.size < 4,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                ) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (encodingMedia) "Processing images..." else "Add Portfolio Photos")
                }
                if (portfolioImages.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        portfolioImages.forEachIndexed { idx, img ->
                            Box(modifier = Modifier.size(78.dp)) {
                                SmartBuildImage(
                                    imageSource = img,
                                    contentDescription = "Portfolio photo ${idx + 1}",
                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))
                                )
                                FilledIconButton(
                                    onClick = { portfolioImages = portfolioImages.filterIndexed { i, _ -> i != idx } },
                                    modifier = Modifier.align(Alignment.TopEnd).size(24.dp),
                                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove photo", modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        name.trim(),
                        location.trim(),
                        specialization.trim(),
                        exp.toLongOrNull() ?: 0L,
                        price.toDoubleOrNull() ?: 0.0,
                        bio.trim(),
                        completedCount.toLongOrNull() ?: 0L,
                        ongoingCount.toLongOrNull() ?: 0L,
                        companyLogo,
                        businessAddress.trim(),
                        contactPhone.trim(),
                        contactEmail.trim(),
                        showContactPublicly,
                        portfolioImages
                    )
                },
                enabled = !isBusy && !encodingMedia && name.trim().length >= 2 && location.trim().length >= 2,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_extended_provider_profile_button")
            ) { Text("Save Profile") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy && !encodingMedia) { Text("Cancel") }
        }
    )
}

@Composable
fun EditSupplierStoreDialog(
    listing: ProviderListing?,
    userAccount: UserAccount,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        location: String,
        specialization: String,
        exp: Long,
        price: Double,
        bio: String,
        dispatchAddress: String,
        contactPhone: String,
        contactEmail: String,
        deliveryCharge: Double,
        freeDeliveryAbove: Double
    ) -> Unit
) {
    var name by remember { mutableStateOf(listing?.name?.ifBlank { null } ?: userAccount.businessName.ifBlank { userAccount.fullName }) }
    var location by remember { mutableStateOf(listing?.location?.ifBlank { null } ?: userAccount.location) }
    var dispatchAddress by remember { mutableStateOf(listing?.dispatchAddress?.ifBlank { null } ?: listing?.businessAddress?.ifBlank { null } ?: userAccount.businessAddress.ifBlank { userAccount.address }) }
    var contactPhone by remember { mutableStateOf(listing?.contactPhone?.ifBlank { null } ?: userAccount.phone) }
    var contactEmail by remember { mutableStateOf(listing?.contactEmail?.ifBlank { null } ?: userAccount.businessEmail.ifBlank { userAccount.email }) }
    var specialization by remember { mutableStateOf(listing?.specialization?.ifBlank { null } ?: userAccount.specialization) }
    var exp by remember { mutableStateOf((listing?.experienceYears ?: userAccount.experienceYears).toString()) }
    var price by remember { mutableStateOf((listing?.startingPrice ?: userAccount.startingPrice).toLong().toString()) }
    var deliveryCharge by remember { mutableStateOf((listing?.deliveryCharge ?: 0.0).toLong().toString()) }
    var freeDeliveryAbove by remember { mutableStateOf((listing?.freeDeliveryAbove ?: 0.0).toLong().toString()) }
    var bio by remember { mutableStateOf(listing?.bio?.ifBlank { null } ?: userAccount.bio) }

    val fee = deliveryCharge.toDoubleOrNull() ?: 0.0
    val freeThreshold = freeDeliveryAbove.toDoubleOrNull() ?: 0.0

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("Supplier Store & Delivery Config", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Store Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = location, onValueChange = { location = it }, label = { Text("City / Service Area *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = dispatchAddress,
                    onValueChange = { dispatchAddress = it },
                    label = { Text("Pickup / Dispatch Warehouse Address *") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth().testTag("supplier_dispatch_address_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = contactPhone, onValueChange = { contactPhone = it }, label = { Text("Dispatch Phone") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = contactEmail, onValueChange = { contactEmail = it }, label = { Text("Store Email") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Text("Delivery Charges (Customer Cannot Edit)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = deliveryCharge,
                        onValueChange = { deliveryCharge = it.filter { c -> c.isDigit() } },
                        label = { Text("Delivery Charge (₹)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("supplier_delivery_charge_input")
                    )
                    OutlinedTextField(
                        value = freeDeliveryAbove,
                        onValueChange = { freeDeliveryAbove = it.filter { c -> c.isDigit() } },
                        label = { Text("Free Above (₹, 0=Off)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("supplier_free_delivery_input")
                    )
                }
                OutlinedTextField(value = specialization, onValueChange = { specialization = it }, label = { Text("Material Categories") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = exp, onValueChange = { exp = it.filter { c -> c.isDigit() } }, label = { Text("Exp (yrs)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = price, onValueChange = { price = it.filter { c -> c.isDigit() } }, label = { Text("Min Order Value (₹)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = bio, onValueChange = { bio = it }, label = { Text("Store Overview & Dispatch Terms") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        name.trim(),
                        location.trim(),
                        specialization.trim(),
                        exp.toLongOrNull() ?: 0L,
                        price.toDoubleOrNull() ?: 0.0,
                        bio.trim(),
                        dispatchAddress.trim(),
                        contactPhone.trim(),
                        contactEmail.trim(),
                        fee.coerceAtLeast(0.0),
                        freeThreshold.coerceAtLeast(0.0)
                    )
                },
                enabled = !isBusy && name.trim().length >= 2 && location.trim().length >= 2 && dispatchAddress.trim().length >= 4,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_supplier_store_button")
            ) { Text("Save Store") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Cancel") } }
    )
}

@Composable
fun PortfolioProjectsSection(
    projects: List<PortfolioProject> = emptyList(),
    projectsState: UiState<List<PortfolioProject>>? = null,
    onAddClick: () -> Unit,
    onEditProject: ((PortfolioProject) -> Unit)? = null,
    onProjectClick: ((PortfolioProject) -> Unit)? = null,
    onDeleteProject: (PortfolioProject) -> Unit
) {
    val resolvedList = when (projectsState) {
        is UiState.Success -> projectsState.data
        null -> projects
        else -> emptyList()
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader(
            title = "Previous Completed Work (${resolvedList.size})",
            actionLabel = "+ Add Project",
            onActionClick = onAddClick
        )
        when (projectsState) {
            is UiState.Loading -> LoadingPane("Loading completed projects...")
            is UiState.Error -> ErrorPane(projectsState.message)
            else -> {
                if (resolvedList.isEmpty()) {
                    EmptyStateCard(
                        icon = Icons.Default.WorkHistory,
                        title = "No portfolio projects added",
                        subtitle = "Showcase past completed residential or commercial projects with photos for customers.",
                        actionLabel = "Add Completed Work",
                        onAction = onAddClick
                    )
                } else {
                    resolvedList.forEach { proj ->
                        PortfolioProjectCard(
                            project = proj,
                            onClick = onProjectClick?.let { cb -> { cb(proj) } },
                            onEdit = onEditProject?.let { cb -> { cb(proj) } },
                            onDelete = { onDeleteProject(proj) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PortfolioProjectEditorDialog(
    existing: PortfolioProject? = null,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (PortfolioProject) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var encodingMedia by remember { mutableStateOf(false) }

    var projectName by remember(existing?.id) { mutableStateOf(existing?.projectName ?: "") }
    var location by remember(existing?.id) { mutableStateOf(existing?.location ?: "") }
    var projectType by remember(existing?.id) { mutableStateOf(existing?.projectType?.ifBlank { null } ?: "Residential Villa") }
    var completionDate by remember(existing?.id) { mutableStateOf(existing?.completionDate ?: "") }
    var description by remember(existing?.id) { mutableStateOf(existing?.description ?: "") }
    var images by remember(existing?.id) { mutableStateOf(existing?.images ?: emptyList()) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(4)
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            encodingMedia = true
            val encoded = withContext(Dispatchers.IO) {
                uris.mapNotNull { u ->
                    ImagePickerHelper.encodeUriToDataUrl(context, u, maxDimension = 480, maxBytes = 40_000)
                }
            }
            images = (images + encoded).distinct().take(4)
            encodingMedia = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isBusy && !encodingMedia) onDismiss() },
        title = { Text(if (existing == null) "Add Completed Work" else "Edit Completed Work", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = projectName,
                    onValueChange = { projectName = it },
                    label = { Text("Project Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("portfolio_project_name_input")
                )
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("Location *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = projectType,
                        onValueChange = { projectType = it },
                        label = { Text("Project Type *") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = completionDate,
                        onValueChange = { completionDate = it },
                        label = { Text("Completion Date *") },
                        placeholder = { Text("e.g. Mar 2025") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Project Description *") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    enabled = !encodingMedia && images.size < 4,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                ) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (encodingMedia) "Processing photos..." else "Add Project Photos (${images.size}/4)")
                }
                if (images.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        images.forEachIndexed { idx, img ->
                            Box(modifier = Modifier.size(72.dp)) {
                                SmartBuildImage(
                                    imageSource = img,
                                    contentDescription = "Project photo ${idx + 1}",
                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))
                                )
                                FilledIconButton(
                                    onClick = { images = images.filterIndexed { i, _ -> i != idx } },
                                    modifier = Modifier.align(Alignment.TopEnd).size(22.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove photo", modifier = Modifier.size(12.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        (existing ?: PortfolioProject()).copy(
                            projectName = projectName.trim(),
                            location = location.trim(),
                            projectType = projectType.trim(),
                            completionDate = completionDate.trim(),
                            description = description.trim(),
                            images = images
                        )
                    )
                },
                enabled = !isBusy && !encodingMedia &&
                    projectName.trim().length >= 2 &&
                    location.trim().length >= 2 &&
                    completionDate.trim().length >= 3 &&
                    description.trim().length >= 4,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_portfolio_project_button")
            ) { Text("Save Project") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy && !encodingMedia) { Text("Cancel") }
        }
    )
}

@Composable
fun ProviderReviewsSummarySection(reviews: List<ProviderReview>) {
    val visibleReviews = remember(reviews) { reviews.filter { !it.moderatedHidden } }
    val (avgRating, totalCount) = remember(visibleReviews) { ReviewAggregateHelper.computeStats(visibleReviews) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Verified Customer Reviews ($totalCount)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (totalCount > 0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Default.Star, contentDescription = null, tint = PendingAmber, modifier = Modifier.size(18.dp))
                    Text(formatRatingSummary(avgRating, totalCount), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (visibleReviews.isEmpty()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            ) {
                Text(
                    text = "No verified project reviews yet. Reviews appear once customers complete a project with you.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().padding(14.dp)
                )
            }
        } else {
            visibleReviews.forEach { review ->
                ProviderReviewCard(review = review)
            }
        }
    }
}
