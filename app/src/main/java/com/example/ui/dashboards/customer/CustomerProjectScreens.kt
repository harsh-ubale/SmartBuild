package com.example.ui.dashboards.customer

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.core.UiState
import com.example.data.model.*
import com.example.ui.components.*
import com.example.ui.theme.VerifiedEmerald
import com.example.viewmodel.CustomerDashboardViewModel

@Composable
fun CustomerProjectsTab(
    projectsState: UiState<List<ConstructionProject>>,
    onCreateProject: () -> Unit,
    onSelectProject: (ConstructionProject) -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        when (projectsState) {
            is UiState.Loading -> LoadingPane("Loading your construction projects...")
            is UiState.Error -> ErrorPane(projectsState.message)
            is UiState.Success -> {
                val projects = projectsState.data
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 88.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        SectionHeader(
                            title = "My Construction Projects (${projects.size})",
                            actionLabel = "+ New",
                            onActionClick = onCreateProject
                        )
                    }
                    if (projects.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = Icons.Default.Apartment,
                                title = "Start planning your build",
                                subtitle = "Add plot details, budget, and preferred style to start receiving verified quotes.",
                                actionLabel = "Create Project",
                                onAction = onCreateProject
                            )
                        }
                    } else {
                        items(projects, key = { it.id }) { project ->
                            ProjectSummaryCard(project = project, onClick = { onSelectProject(project) })
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = onCreateProject,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("fab_create_project"),
            containerColor = MaterialTheme.colorScheme.primary
        ) {
            Icon(Icons.Default.Add, contentDescription = "Create Project")
        }
    }
}

@Composable
fun ProjectSummaryCard(
    project: ConstructionProject,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("project_card_${project.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = project.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${project.location} • ${project.propertyTypeEnum.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                ProjectStatusPill(project.statusEnum)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Area: ${project.plotArea.toLong()} ${project.areaUnitEnum.label}",
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    text = "Budget: ${formatInr(project.budget)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Progress", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${project.progressPercent}%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
                LinearProgressIndicator(
                    progress = { (project.progressPercent.coerceIn(0, 100) / 100f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(CircleShape)
                )
            }
        }
    }
}

@Composable
fun CreateProjectDialog(
    customerName: String,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (
        name: String,
        location: String,
        plotArea: Double,
        areaUnit: AreaUnit,
        propertyType: PropertyType,
        floors: Long,
        budget: Double,
        preferredStyle: String,
        expectedStartDate: String,
        additionalRequirements: String,
        referenceImageUri: String
    ) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var plotArea by remember { mutableStateOf("1800") }
    var areaUnit by remember { mutableStateOf(AreaUnit.SQ_FT) }
    var propertyType by remember { mutableStateOf(PropertyType.INDEPENDENT_HOUSE) }
    var floors by remember { mutableStateOf("2") }
    var budget by remember { mutableStateOf("4500000") }
    var style by remember { mutableStateOf("Modern Contemporary") }
    var startDate by remember { mutableStateOf("Next Month") }
    var requirements by remember { mutableStateOf("") }
    var pickedImageUri by remember { mutableStateOf<Uri?>(null) }
    val context = LocalContext.current

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
        }
        pickedImageUri = uri
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Construction Project", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Project Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("create_project_name")
                )
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("Location / City *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("create_project_location")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = plotArea,
                        onValueChange = { plotArea = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Plot Area *") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = floors,
                        onValueChange = { floors = it.filter { c -> c.isDigit() } },
                        label = { Text("Floors") },
                        singleLine = true,
                        modifier = Modifier.weight(0.7f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AreaUnit.entries.forEach { unit ->
                        FilterChip(
                            selected = areaUnit == unit,
                            onClick = { areaUnit = unit },
                            label = { Text(unit.label) }
                        )
                    }
                }
                Text("Property Type", style = MaterialTheme.typography.labelLarge)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PropertyType.entries.chunked(2).forEach { rowItems ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowItems.forEach { pt ->
                                FilterChip(
                                    selected = propertyType == pt,
                                    onClick = { propertyType = pt },
                                    label = { Text(pt.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = budget,
                    onValueChange = { budget = it.filter { c -> c.isDigit() } },
                    label = { Text("Approximate Budget (₹)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = style,
                    onValueChange = { style = it },
                    label = { Text("Preferred Style") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = startDate,
                    onValueChange = { startDate = it },
                    label = { Text("Expected Start Date") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = requirements,
                    onValueChange = { requirements = it },
                    label = { Text("Additional Requirements") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (pickedImageUri != null) "Reference Image Attached" else "Attach Reference Image (Photo Picker)")
                }
                if (pickedImageUri != null) {
                    AsyncImage(
                        model = pickedImageUri,
                        contentDescription = "Selected reference image",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp)
                            .clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Crop
                    )
                }
            }
        },
        confirmButton = {
            val valid = name.trim().length >= 2 && location.trim().length >= 2 && (plotArea.toDoubleOrNull() ?: 0.0) > 0.0
            Button(
                onClick = {
                    onSubmit(
                        name,
                        location,
                        plotArea.toDoubleOrNull() ?: 1200.0,
                        areaUnit,
                        propertyType,
                        floors.toLongOrNull()?.coerceAtLeast(1L) ?: 1L,
                        budget.toDoubleOrNull() ?: 0.0,
                        style,
                        startDate,
                        requirements,
                        pickedImageUri?.toString() ?: ""
                    )
                },
                enabled = valid && !isBusy,
                modifier = Modifier.testTag("confirm_create_project_button")
            ) {
                Text("Create Project")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomerProjectDetailScreen(
    projectId: String,
    viewModel: CustomerDashboardViewModel,
    projectQuotations: List<Quotation> = emptyList(),
    installmentPlansByQuotation: Map<String, InstallmentPlan> = emptyMap(),
    isBusy: Boolean = false,
    onBack: () -> Unit,
    onFindProviders: (Int) -> Unit,
    onOpenQuotations: () -> Unit,
    onAcceptQuotation: (Quotation) -> Unit = {},
    onRejectQuotation: (Quotation) -> Unit = {},
    onPayQuotation: (Quotation) -> Unit = {},
    onPayInstallment: (InstallmentPlan, ConstructionInstallment) -> Unit = { _, _ -> },
    onRaiseContractorComplaint: ((ConstructionProject) -> Unit)? = null,
    onMessageContractor: ((ConstructionProject) -> Unit)? = null
) {
    val projectState by remember(projectId) { viewModel.observeProjectDetail(projectId) }
        .collectAsStateWithLifecycle(initialValue = UiState.Loading)
    val timelineState by remember(projectId) { viewModel.observeProjectTimeline(projectId) }
        .collectAsStateWithLifecycle(initialValue = UiState.Loading)
    val designsState by remember(projectId) { viewModel.observeProjectDesigns(projectId) }
        .collectAsStateWithLifecycle(initialValue = UiState.Loading)

    var viewingDesign by remember { mutableStateOf<DesignDocument?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Project Dashboard", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("project_detail_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (val state = projectState) {
                is UiState.Loading -> LoadingPane("Loading project dashboard...")
                is UiState.Error -> ErrorPane(state.message)
                is UiState.Success -> {
                    val project = state.data
                    if (project == null) {
                        EmptyStateCard(
                            icon = Icons.Default.SearchOff,
                            title = "Project not found",
                            subtitle = "This project may have been removed.",
                            actionLabel = "Go Back",
                            onAction = onBack
                        )
                    } else {
                        val timeline = (timelineState as? UiState.Success)?.data ?: emptyList()
                        val designs = (designsState as? UiState.Success)?.data ?: emptyList()

                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            item {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                ) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text(project.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                            ProjectStatusPill(project.statusEnum)
                                        }
                                        Text("ID: ${project.id.take(10).uppercase()}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("${project.location} • ${project.propertyTypeEnum.label} • ${project.floors} Floors", style = MaterialTheme.typography.bodyMedium)
                                        Text("Plot: ${project.plotArea.toLong()} ${project.areaUnitEnum.label} • Budget: ${formatInr(project.budget)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.height(4.dp))
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("Verified Progress", style = MaterialTheme.typography.labelMedium)
                                            Text("${project.progressPercent}%", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                        }
                                        LinearProgressIndicator(
                                            progress = { (project.progressPercent.coerceIn(0, 100) / 100f) },
                                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)
                                        )
                                    }
                                }
                            }

                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Card(
                                        modifier = Modifier.weight(1f).clickable { onFindProviders(0) },
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(Icons.Default.Architecture, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                            Text("Designer", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(
                                                project.selectedDesignerName.ifBlank { "Tap to select" },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Card(
                                        modifier = Modifier.weight(1f).clickable { onFindProviders(1) },
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(Icons.Default.Engineering, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                            Text("Contractor", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(
                                                project.selectedContractorName.ifBlank { "Tap to select" },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }

                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedButton(onClick = { onFindProviders(2) }, modifier = Modifier.weight(1f)) {
                                        Text("Order Materials")
                                    }
                                    Button(onClick = onOpenQuotations, modifier = Modifier.weight(1f)) {
                                        Text("All Quotes (${projectQuotations.size})")
                                    }
                                }
                            }
                            if (project.selectedContractorUid.isNotBlank() && (onRaiseContractorComplaint != null || onMessageContractor != null)) {
                                item {
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        if (onMessageContractor != null) {
                                            OutlinedButton(
                                                onClick = { onMessageContractor(project) },
                                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("project_message_contractor_button")
                                            ) {
                                                Icon(Icons.Default.ChatBubbleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Message Contractor")
                                            }
                                        }
                                        if (onRaiseContractorComplaint != null) {
                                            OutlinedButton(
                                                onClick = { onRaiseContractorComplaint(project) },
                                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("project_raise_complaint_button")
                                            ) {
                                                Icon(Icons.Default.ReportProblem, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Raise Complaint")
                                            }
                                        }
                                    }
                                }
                            }

                            item { SectionHeader("Project Quotations & Payments (${projectQuotations.size})") }
                            if (projectQuotations.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        icon = Icons.Default.RequestQuote,
                                        title = "No project quotations yet",
                                        subtitle = "Request quotes from verified designers, contractors, or suppliers to review and pay milestones here."
                                    )
                                }
                            } else {
                                items(projectQuotations, key = { "pq_${it.id}" }) { q ->
                                    val activePlan = if (q.providerRole == UserRole.CONTRACTOR) {
                                        installmentPlansByQuotation[q.id]
                                    } else null
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(q.providerName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                                QuotationStatusPill(q.statusEnum)
                                            }
                                            Text(
                                                text = "${formatInr(q.quotedPrice)} • ${q.paymentTerms}",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            if (q.description.isNotBlank()) {
                                                Text(q.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            if (activePlan != null) {
                                                InstallmentPlanCard(
                                                    plan = activePlan,
                                                    isBusy = isBusy,
                                                    showPayActions = q.statusEnum != QuotationStatus.PAID,
                                                    onPayInstallment = { inst -> onPayInstallment(activePlan, inst) }
                                                )
                                            } else {
                                                when (q.statusEnum) {
                                                    QuotationStatus.PENDING -> {
                                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                            OutlinedButton(
                                                                onClick = { onRejectQuotation(q) },
                                                                enabled = !isBusy,
                                                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                                                            ) {
                                                                Text("Reject")
                                                            }
                                                            Button(
                                                                onClick = { onAcceptQuotation(q) },
                                                                enabled = !isBusy,
                                                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                                                            ) {
                                                                Text("Accept")
                                                            }
                                                        }
                                                    }
                                                    QuotationStatus.ACCEPTED -> {
                                                        Button(
                                                            onClick = { onPayQuotation(q) },
                                                            enabled = !isBusy,
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .defaultMinSize(minHeight = 48.dp)
                                                                .testTag("project_pay_now_${q.id}")
                                                        ) {
                                                            Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                                                            Spacer(Modifier.width(8.dp))
                                                            Text(
                                                                text = if (q.providerRole == UserRole.CONTRACTOR) {
                                                                    "Pay Full or Installments • ${formatInr(q.quotedPrice)}"
                                                                } else {
                                                                    "Pay Now • ${formatInr(q.quotedPrice)}"
                                                                },
                                                                fontWeight = FontWeight.Bold
                                                            )
                                                        }
                                                    }
                                                    QuotationStatus.PAID -> {
                                                        Text(
                                                            text = "Verified Paid ✓",
                                                            style = MaterialTheme.typography.labelLarge,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = VerifiedEmerald
                                                        )
                                                    }
                                                    else -> Unit
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            item { SectionHeader("View-Only House Designs (${designs.size})") }
                            if (designs.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        icon = Icons.Default.Draw,
                                        title = "No designs uploaded yet",
                                        subtitle = "Once you select a verified designer, view-only blueprints & revisions appear here."
                                    )
                                }
                            } else {
                                items(designs, key = { it.id }) { design ->
                                    Card(
                                        modifier = Modifier.fillMaxWidth().clickable { viewingDesign = design },
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Icon(Icons.Default.Lock, contentDescription = "Protected design", tint = MaterialTheme.colorScheme.primary)
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("${design.title} (${design.versionLabel})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                Text("${design.designerName} • ${design.statusEnum.label}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Text("View", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                }
                            }

                            item { SectionHeader("Project Timeline (${timeline.size})") }
                            items(timeline, key = { it.id }) { event ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 6.dp)
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                    )
                                    Column(modifier = Modifier.weight(1f).padding(bottom = 10.dp)) {
                                        Text(event.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        if (event.description.isNotBlank()) {
                                            Text(event.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Text("${event.actorName} • ${formatTimestamp(event.createdAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }

                        if (viewingDesign != null) {
                            SecureDesignViewerDialog(
                                design = viewingDesign!!,
                                canReview = true,
                                onDismiss = { viewingDesign = null },
                                onApprove = { feedback ->
                                    viewModel.reviewDesign(project, viewingDesign!!, true, feedback)
                                    viewingDesign = null
                                },
                                onRequestRevision = { feedback ->
                                    viewModel.reviewDesign(project, viewingDesign!!, false, feedback)
                                    viewingDesign = null
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
