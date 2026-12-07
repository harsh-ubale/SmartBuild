package com.example.ui.dashboards.designer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.InstallmentCalculator
import com.example.core.MaterialOrderCalculator
import com.example.core.UiState
import com.example.data.model.*
import com.example.ui.components.*
import com.example.ui.dashboards.provider.ExtendedProviderProfileDialog
import com.example.ui.dashboards.provider.PortfolioProjectEditorDialog
import com.example.ui.dashboards.provider.PortfolioProjectsSection
import com.example.ui.dashboards.provider.ProviderReviewsSummarySection
import com.example.ui.theme.*
import com.example.viewmodel.ProviderDashboardViewModel
import com.example.viewmodel.UserSessionViewModel

private enum class DesignerTab(val label: String, val icon: ImageVector) {
    OVERVIEW("Overview", Icons.Default.Dashboard),
    REQUESTS("Requests", Icons.Default.Inbox),
    DESIGNS("Designs", Icons.Default.Architecture),
    QUOTES("Quotes", Icons.Default.RequestQuote),
    STUDIO("Studio", Icons.Default.Storefront)
}

@Composable
fun DesignerDashboard(
    uid: String,
    userAccount: UserAccount,
    currentTheme: ThemeMode,
    onThemeSelected: (ThemeMode) -> Unit,
    sessionViewModel: UserSessionViewModel,
    onSignOut: () -> Unit
) {
    val vm: ProviderDashboardViewModel = viewModel(
        key = "designer_$uid",
        factory = ProviderDashboardViewModel.factory(uid, UserRole.DESIGNER)
    )

    val listingState by vm.providerListingState.collectAsStateWithLifecycle()
    val projectsState by vm.projectsState.collectAsStateWithLifecycle()
    val requestsState by vm.requestsState.collectAsStateWithLifecycle()
    val quotationsState by vm.quotationsState.collectAsStateWithLifecycle()
    val paymentsState by vm.paymentsState.collectAsStateWithLifecycle()
    val notificationsState by vm.notificationsState.collectAsStateWithLifecycle()
    val ticketsState by vm.ticketsState.collectAsStateWithLifecycle()
    val portfolioProjectsState by vm.portfolioProjectsState.collectAsStateWithLifecycle()
    val reviewsState by vm.reviewsState.collectAsStateWithLifecycle()
    val conversationsState by vm.conversationsState.collectAsStateWithLifecycle()
    val feedback by vm.feedbackMessage.collectAsStateWithLifecycle()
    val isBusy by vm.isBusy.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(DesignerTab.OVERVIEW) }
    var requestsSegment by remember { mutableIntStateOf(0) } // 0=Requests, 1=Messages
    var quoteTargetRequest by remember { mutableStateOf<ServiceRequest?>(null) }
    var uploadTargetProject by remember { mutableStateOf<ConstructionProject?>(null) }
    var activeConversation by remember { mutableStateOf<ConversationThread?>(null) }
    var showAddPortfolioProject by remember { mutableStateOf(false) }
    var editingPortfolioProject by remember { mutableStateOf<PortfolioProject?>(null) }
    var inspectingPortfolioProject by remember { mutableStateOf<PortfolioProject?>(null) }
    var showNotifications by remember { mutableStateOf(false) }
    var showPayments by remember { mutableStateOf(false) }
    var showSupport by remember { mutableStateOf(false) }
    var showEditStudio by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(feedback) {
        feedback?.let { snackbarHostState.showSnackbar(it); vm.clearFeedback() }
    }

    val projects = (projectsState as? UiState.Success)?.data ?: emptyList()
    val requests = (requestsState as? UiState.Success)?.data ?: emptyList()
    val quotations = (quotationsState as? UiState.Success)?.data ?: emptyList()
    val payments = (paymentsState as? UiState.Success)?.data ?: emptyList()
    val notifications = (notificationsState as? UiState.Success)?.data ?: emptyList()
    val tickets = (ticketsState as? UiState.Success)?.data ?: emptyList()
    val portfolioProjects = (portfolioProjectsState as? UiState.Success)?.data ?: emptyList()
    val reviews = (reviewsState as? UiState.Success)?.data ?: emptyList()
    val conversations = (conversationsState as? UiState.Success)?.data ?: emptyList()
    val listing = (listingState as? UiState.Success)?.data
    val unread = notifications.count { !it.read }
    val unreadChats = conversations.sumOf { it.unreadByProfessional }
    val studioName = listing?.name?.ifBlank { null } ?: userAccount.businessName.ifBlank { userAccount.fullName }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(windowInsets = WindowInsets.navigationBars) {
                DesignerTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label, maxLines = 1) },
                        modifier = Modifier.testTag("designer_nav_${tab.name.lowercase()}")
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (currentTab) {
                DesignerTab.OVERVIEW -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            SmartBuildBrandBadge(subtitle = "Designer Studio")
                            IconButton(onClick = { showNotifications = true }) {
                                BadgedBox(badge = { if (unread > 0) Badge { Text("$unread") } }) {
                                    Icon(Icons.Default.Notifications, contentDescription = "Notifications")
                                }
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricStatCard("Pending Requests", "${requests.count { it.statusEnum == RequestStatus.PENDING }}", Icons.Default.Inbox, Modifier.weight(1f))
                            MetricStatCard("Active Projects", "${projects.size}", Icons.Default.Architecture, Modifier.weight(1f), InfoBlue)
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricStatCard("Quotes Sent", "${quotations.size}", Icons.Default.RequestQuote, Modifier.weight(1f), PendingAmber)
                            MetricStatCard(
                                label = "Earnings",
                                value = formatInr(payments.filter { it.statusEnum == PaymentStatus.SUCCESS }.sumOf { it.amount }),
                                icon = Icons.Default.Payments,
                                modifier = Modifier.weight(1f),
                                accent = VerifiedEmerald,
                                onClick = { showPayments = true }
                            )
                        }
                    }
                    item {
                        MetricStatCard(
                            label = "Customer Messages & Inquiries",
                            value = if (unreadChats > 0) "$unreadChats unread (${conversations.size} threads)" else "${conversations.size} conversations",
                            icon = Icons.AutoMirrored.Filled.Chat,
                            modifier = Modifier.fillMaxWidth(),
                            accent = if (unreadChats > 0) InfoBlue else MaterialTheme.colorScheme.primary,
                            onClick = {
                                requestsSegment = 1
                                currentTab = DesignerTab.REQUESTS
                            }
                        )
                    }
                    item { SectionHeader("Recent Design Requests", "View All", onActionClick = { requestsSegment = 0; currentTab = DesignerTab.REQUESTS }) }
                    if (requests.isEmpty()) {
                        item {
                            EmptyStateCard(Icons.Default.Inbox, "No design requests yet", "Customers will send floor plan & 3D elevation enquiries here.")
                        }
                    } else {
                        items(requests.take(3), key = { it.id }) { req ->
                            DesignerRequestCard(req, isBusy = isBusy, onSendQuote = { quoteTargetRequest = req }, onDecline = { vm.declineRequest(req) })
                        }
                    }
                }

                DesignerTab.REQUESTS -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = requestsSegment == 0,
                                onClick = { requestsSegment = 0 },
                                label = { Text("Design Requests (${requests.size})") },
                                modifier = Modifier.testTag("designer_segment_requests")
                            )
                            FilterChip(
                                selected = requestsSegment == 1,
                                onClick = { requestsSegment = 1 },
                                label = { Text("Messages ($unreadChats/${conversations.size})") },
                                modifier = Modifier.testTag("designer_segment_messages")
                            )
                        }
                    }
                    if (requestsSegment == 0) {
                        item { SectionHeader("Incoming Design Requests (${requests.size})") }
                        if (requests.isEmpty()) {
                            item { EmptyStateCard(Icons.Default.Inbox, "Inbox empty", "New architectural enquiries appear here in real time.") }
                        } else {
                            items(requests, key = { it.id }) { req ->
                                DesignerRequestCard(req, isBusy = isBusy, onSendQuote = { quoteTargetRequest = req }, onDecline = { vm.declineRequest(req) })
                            }
                        }
                    } else {
                        item { SectionHeader("Customer Messages & Inquiries (${conversations.size})") }
                        item {
                            ConversationListSection(
                                conversations = conversations,
                                viewerIsCustomer = false,
                                emptyTitle = "No customer inquiries yet",
                                emptySubtitle = "Customer design inquiries and chat history appear here.",
                                onSelectConversation = { activeConversation = it }
                            )
                        }
                    }
                }

                DesignerTab.DESIGNS -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item { SectionHeader("Assigned Design Projects (${projects.size})") }
                    if (projects.isEmpty()) {
                        item { EmptyStateCard(Icons.Default.Architecture, "No assigned projects", "When a customer accepts your quotation, you can upload design versions here.") }
                    } else {
                        items(projects, key = { it.id }) { project ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(project.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        ProjectStatusPill(project.statusEnum)
                                    }
                                    Text("Client: ${project.customerName} • ${project.location}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${project.plotArea.toLong()} ${project.areaUnitEnum.label} • ${project.preferredStyle}", style = MaterialTheme.typography.bodySmall)
                                    Button(onClick = { uploadTargetProject = project }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Upload View-Only Design Version")
                                    }
                                }
                            }
                        }
                    }
                }

                DesignerTab.QUOTES -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item { SectionHeader("Submitted Quotations (${quotations.size})") }
                    if (quotations.isEmpty()) {
                        item { EmptyStateCard(Icons.Default.RequestQuote, "No quotations yet", "Respond to design requests to send quotations.") }
                    } else {
                        items(quotations, key = { it.id }) { q ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(q.projectName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        QuotationStatusPill(q.statusEnum)
                                    }
                                    Text("Client: ${q.customerName} • ${formatInr(q.quotedPrice)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                    Text(q.description, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }

                DesignerTab.STUDIO -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item { Text("Designer Studio & Portfolio", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SmartBuildImage(
                                        imageSource = listing?.companyLogo ?: "",
                                        contentDescription = "$studioName Studio Photo",
                                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(studioName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            text = "${listing?.experienceYears ?: userAccount.experienceYears} yrs exp • Completed: ${listing?.completedProjects ?: 0L} • Ongoing: ${listing?.ongoingProjects ?: 0L}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                val bizAddress = listing?.businessAddress
                                if (!bizAddress.isNullOrBlank()) {
                                    Text("Studio Address: $bizAddress", style = MaterialTheme.typography.bodySmall)
                                }
                                val contactLine = listOfNotNull(
                                    listing?.contactPhone?.takeIf { it.isNotBlank() },
                                    listing?.contactEmail?.takeIf { it.isNotBlank() }
                                ).joinToString(" • ")
                                if (contactLine.isNotBlank()) {
                                    Text(
                                        text = contactLine,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Button(
                                    onClick = { showEditStudio = true },
                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("designer_edit_studio_button")
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Edit Studio Profile, Photo & Contact")
                                }
                            }
                        }
                    }
                    item {
                        PortfolioProjectsSection(
                            projects = portfolioProjects,
                            projectsState = portfolioProjectsState,
                            onAddClick = { showAddPortfolioProject = true },
                            onEditProject = { editingPortfolioProject = it },
                            onProjectClick = { inspectingPortfolioProject = it },
                            onDeleteProject = { vm.deletePortfolioProject(it.id) }
                        )
                    }
                    item {
                        ProviderReviewsSummarySection(reviews = reviews)
                    }
                    item {
                        ThemeAndSettingsSection(
                            userAccount = userAccount,
                            currentTheme = currentTheme,
                            onThemeSelected = onThemeSelected,
                            onOpenSupport = { showSupport = true },
                            onSignOut = onSignOut
                        ) {
                            OutlinedButton(
                                onClick = { showPayments = true },
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.Receipt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Payment Receipts (${payments.count { it.statusEnum == PaymentStatus.SUCCESS }})")
                            }
                        }
                    }
                }
            }
        }
    }

    if (quoteTargetRequest != null) {
        SendProviderQuotationDialog(
            request = quoteTargetRequest!!,
            isBusy = isBusy,
            onDismiss = { quoteTargetRequest = null },
            onSubmit = { price, desc, validity, terms, _, _ ->
                vm.sendQuotation(quoteTargetRequest!!, price, desc, validity, terms, false, emptyList())
                quoteTargetRequest = null
            }
        )
    }

    if (uploadTargetProject != null) {
        UploadDesignDialog(
            project = uploadTargetProject!!,
            isBusy = isBusy,
            onDismiss = { uploadTargetProject = null },
            onSubmit = { title, version, notes ->
                vm.submitDesign(
                    uploadTargetProject!!,
                    listing?.name ?: userAccount.businessName.ifBlank { userAccount.fullName },
                    title,
                    version,
                    notes
                )
                uploadTargetProject = null
            }
        )
    }

    if (showNotifications) {
        AlertDialog(
            onDismissRequest = { showNotifications = false },
            title = { Text("Notifications", fontWeight = FontWeight.Bold) },
            text = {
                Box(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    NotificationsTabContent(notifications, vm::markNotificationRead, vm::markAllNotificationsRead)
                }
            },
            confirmButton = { TextButton(onClick = { showNotifications = false }) { Text("Close") } }
        )
    }

    if (showSupport) {
        SupportTicketsDialog(tickets, { showSupport = false }) { s, c, m -> vm.createSupportTicket(userAccount.fullName, s, c, m) }
    }

    if (showPayments) {
        PaymentTransactionsDialog(
            title = "Designer Payment Receipts",
            subtitle = "Verified Design Fee Settlements",
            payments = payments,
            emptyMessage = "No verified payments received yet.",
            showRazorpayLinkButton = false,
            onDismiss = { showPayments = false }
        )
    }

    if (activeConversation != null) {
        val thread = activeConversation!!
        ChatThreadDialog(
            thread = thread,
            currentUid = uid,
            messagesFlow = remember(thread.id) { vm.observeConversationMessages(thread.id) },
            isBusy = isBusy,
            readOnly = false,
            onMarkRead = { vm.markConversationRead(thread.id) },
            onSendMessage = { text -> vm.sendChatReply(thread, studioName, text) },
            onDismiss = { activeConversation = null }
        )
    }

    if (showAddPortfolioProject || editingPortfolioProject != null) {
        PortfolioProjectEditorDialog(
            existing = editingPortfolioProject,
            isBusy = isBusy,
            onDismiss = {
                showAddPortfolioProject = false
                editingPortfolioProject = null
            },
            onSave = { project ->
                vm.savePortfolioProject(project) { ok ->
                    if (ok) {
                        showAddPortfolioProject = false
                        editingPortfolioProject = null
                    }
                }
            }
        )
    }

    if (inspectingPortfolioProject != null) {
        PortfolioProjectDetailDialog(
            project = inspectingPortfolioProject!!,
            onDismiss = { inspectingPortfolioProject = null }
        )
    }

    if (showEditStudio) {
        ExtendedProviderProfileDialog(
            title = "Edit Designer Studio Profile",
            listing = listing,
            userAccount = userAccount,
            isBusy = isBusy,
            isCompany = false,
            onDismiss = { showEditStudio = false },
            onSave = { name, loc, spec, exp, price, bio, completedCount, ongoingCount, logo, busAddr, phone, email, showContact, portfolioImgs ->
                vm.saveProviderListing(
                    name = name,
                    location = loc,
                    specialization = spec,
                    services = listOf("Architectural Design", "3D Visualization", "Working Drawings"),
                    experienceYears = exp,
                    startingPrice = price,
                    bio = bio,
                    completedProjects = completedCount,
                    ongoingProjects = ongoingCount,
                    companyLogo = logo,
                    businessAddress = busAddr,
                    contactPhone = phone,
                    contactEmail = email,
                    showContactPublicly = showContact,
                    portfolioImages = portfolioImgs
                )
                sessionViewModel.updateProfile(userAccount.fullName, phone, busAddr, name, spec, loc, exp, price, bio)
                showEditStudio = false
            }
        )
    }
}

@Composable
private fun DesignerRequestCard(
    req: ServiceRequest,
    isBusy: Boolean,
    onSendQuote: () -> Unit,
    onDecline: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(req.projectName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(req.statusEnum.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Text("From: ${req.customerName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(req.requirements, style = MaterialTheme.typography.bodyMedium)
            if (req.statusEnum == RequestStatus.PENDING) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDecline, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Decline") }
                    Button(onClick = onSendQuote, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Send Quote") }
                }
            }
        }
    }
}

@Composable
private fun UploadDesignDialog(
    project: ConstructionProject,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String, String, String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var version by remember { mutableStateOf("v1.0") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Publish Design Document", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Project: ${project.name}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Document Title *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = version, onValueChange = { version = it }, label = { Text("Version (e.g. v1.0, v2.1)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Architectural Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(title, version, notes) },
                enabled = title.trim().length >= 2 && !isBusy
            ) { Text("Publish") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun SendProviderQuotationDialog(
    request: ServiceRequest,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (Double, String, String, String, Boolean, List<InstallmentScheduleTemplate>) -> Unit
) {
    val isContractorRequest = request.providerRole == UserRole.CONTRACTOR
    var price by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var validity by remember { mutableStateOf("30 Days") }
    var terms by remember { mutableStateOf("40% Advance, 60% Milestone") }
    var enableInstallments by remember { mutableStateOf(false) }
    var installmentCount by remember { mutableIntStateOf(3) }

    val defaultDates = remember(installmentCount) { InstallmentCalculator.defaultDueDates(installmentCount) }
    var title1 by remember { mutableStateOf("Advance & Mobilization") }
    var title2 by remember { mutableStateOf("Structure Milestone") }
    var title3 by remember { mutableStateOf("Finishing & Handover") }
    var due1 by remember { mutableStateOf(defaultDates.getOrElse(0) { "On Confirmation" }) }
    var due2 by remember { mutableStateOf(defaultDates.getOrElse(1) { "Within 30 Days" }) }
    var due3 by remember { mutableStateOf(defaultDates.getOrElse(2) { "Within 60 Days" }) }
    var amt1 by remember { mutableStateOf("") }
    var amt2 by remember { mutableStateOf("") }
    var amt3 by remember { mutableStateOf("") }

    val totalAmt = price.toDoubleOrNull() ?: 0.0
    LaunchedEffect(totalAmt, installmentCount, enableInstallments) {
        if (isContractorRequest && enableInstallments && totalAmt > 0.0) {
            val preset = InstallmentCalculator.buildPresetConstructionSchedule(totalAmt, installmentCount)
            amt1 = preset.getOrNull(0)?.amount?.toLong()?.toString() ?: ""
            amt2 = preset.getOrNull(1)?.amount?.toLong()?.toString() ?: ""
            amt3 = preset.getOrNull(2)?.amount?.toLong()?.toString() ?: ""
        }
    }

    val schedule = if (isContractorRequest && enableInstallments) {
        val raw = listOf(
            InstallmentScheduleTemplate(1, title1.trim().ifBlank { "Installment 1" }, amt1.toDoubleOrNull() ?: 0.0, due1.trim()),
            InstallmentScheduleTemplate(2, title2.trim().ifBlank { "Installment 2" }, amt2.toDoubleOrNull() ?: 0.0, due2.trim()),
            InstallmentScheduleTemplate(3, title3.trim().ifBlank { "Installment 3" }, amt3.toDoubleOrNull() ?: 0.0, due3.trim())
        ).take(installmentCount)
        raw
    } else {
        emptyList()
    }
    val scheduleError = if (isContractorRequest && enableInstallments && totalAmt > 0.0) {
        InstallmentCalculator.validateSchedule(totalAmt, schedule)
    } else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Send Quotation", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("For ${request.projectName} (${request.customerName})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(
                    value = price,
                    onValueChange = { price = it.filter { c -> c.isDigit() } },
                    label = { Text("Quoted Price (₹) *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("quote_price_input")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Scope & Deliverables *") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(value = validity, onValueChange = { validity = it }, label = { Text("Validity") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = terms, onValueChange = { terms = it }, label = { Text("Payment Terms") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                if (isContractorRequest) {
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Allow Customer Installments", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("Construction projects only (max 3 installments)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = enableInstallments,
                            onCheckedChange = { enableInstallments = it },
                            modifier = Modifier.testTag("contractor_enable_installments_switch")
                        )
                    }

                    if (enableInstallments) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(2, 3).forEach { count ->
                                FilterChip(
                                    selected = installmentCount == count,
                                    onClick = { installmentCount = count },
                                    label = { Text("$count Installments") }
                                )
                            }
                        }

                        OutlinedTextField(value = title1, onValueChange = { title1 = it }, label = { Text("Installment #1 Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = amt1,
                                onValueChange = { amt1 = it.filter { c -> c.isDigit() } },
                                label = { Text("#1 Amount (₹)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = due1,
                                onValueChange = { due1 = it },
                                label = { Text("#1 Due Date") },
                                placeholder = { Text("YYYY-MM-DD") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        OutlinedTextField(value = title2, onValueChange = { title2 = it }, label = { Text("Installment #2 Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = amt2,
                                onValueChange = { amt2 = it.filter { c -> c.isDigit() } },
                                label = { Text("#2 Amount (₹)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = due2,
                                onValueChange = { due2 = it },
                                label = { Text("#2 Due Date") },
                                placeholder = { Text("YYYY-MM-DD") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (installmentCount == 3) {
                            OutlinedTextField(value = title3, onValueChange = { title3 = it }, label = { Text("Installment #3 Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = amt3,
                                    onValueChange = { amt3 = it.filter { c -> c.isDigit() } },
                                    label = { Text("#3 Amount (₹)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = due3,
                                    onValueChange = { due3 = it },
                                    label = { Text("#3 Due Date") },
                                    placeholder = { Text("YYYY-MM-DD") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        if (scheduleError != null) {
                            Text(scheduleError, style = MaterialTheme.typography.bodySmall, color = DangerCrimson)
                        } else if (totalAmt > 0.0) {
                            Text(
                                text = "Schedule matches quote total (${MaterialOrderCalculator.formatInr(totalAmt)}) ✓",
                                style = MaterialTheme.typography.labelSmall,
                                color = VerifiedEmerald
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSubmit(
                        totalAmt,
                        description,
                        validity,
                        terms,
                        isContractorRequest && enableInstallments,
                        schedule
                    )
                },
                enabled = totalAmt > 0.0 && description.trim().length >= 2 && scheduleError == null && !isBusy,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("submit_quotation_button")
            ) { Text("Send Quote") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun EditProviderListingDialog(
    title: String,
    initialName: String,
    initialLocation: String,
    initialSpec: String,
    initialExp: Long,
    initialPrice: Double,
    initialBio: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String, Long, Double, String) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var location by remember { mutableStateOf(initialLocation) }
    var spec by remember { mutableStateOf(initialSpec) }
    var exp by remember { mutableStateOf(initialExp.toString()) }
    var price by remember { mutableStateOf(initialPrice.toLong().toString()) }
    var bio by remember { mutableStateOf(initialBio) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Business Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = location, onValueChange = { location = it }, label = { Text("City / Service Area *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = spec, onValueChange = { spec = it }, label = { Text("Specialization") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = exp, onValueChange = { exp = it.filter { c -> c.isDigit() } }, label = { Text("Exp (yrs)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = price, onValueChange = { price = it.filter { c -> c.isDigit() } }, label = { Text("Base Price (₹)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = bio, onValueChange = { bio = it }, label = { Text("Bio") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, location, spec, exp.toLongOrNull() ?: 0L, price.toDoubleOrNull() ?: 0.0, bio) },
                enabled = name.trim().length >= 2 && location.trim().length >= 2
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
