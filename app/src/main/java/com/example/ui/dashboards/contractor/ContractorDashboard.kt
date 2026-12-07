package com.example.ui.dashboards.contractor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.example.core.UiState
import com.example.data.model.*
import com.example.ui.components.*
import com.example.ui.dashboards.designer.SendProviderQuotationDialog
import com.example.ui.dashboards.provider.ExtendedProviderProfileDialog
import com.example.ui.dashboards.provider.PortfolioProjectEditorDialog
import com.example.ui.dashboards.provider.PortfolioProjectsSection
import com.example.ui.dashboards.provider.ProviderReviewsSummarySection
import com.example.ui.theme.*
import com.example.viewmodel.ProviderDashboardViewModel
import com.example.viewmodel.UserSessionViewModel

private enum class ContractorTab(val label: String, val icon: ImageVector) {
    OVERVIEW("Overview", Icons.Default.Dashboard),
    REQUESTS("Requests", Icons.Default.Inbox),
    SITES("Sites", Icons.Default.Engineering),
    QUOTES("Quotes", Icons.Default.RequestQuote),
    COMPANY("Company", Icons.Default.Business)
}

@Composable
fun ContractorDashboard(
    uid: String,
    userAccount: UserAccount,
    currentTheme: ThemeMode,
    onThemeSelected: (ThemeMode) -> Unit,
    sessionViewModel: UserSessionViewModel,
    onSignOut: () -> Unit
) {
    val vm: ProviderDashboardViewModel = viewModel(
        key = "contractor_$uid",
        factory = ProviderDashboardViewModel.factory(uid, UserRole.CONTRACTOR)
    )

    val listingState by vm.providerListingState.collectAsStateWithLifecycle()
    val projectsState by vm.projectsState.collectAsStateWithLifecycle()
    val requestsState by vm.requestsState.collectAsStateWithLifecycle()
    val quotationsState by vm.quotationsState.collectAsStateWithLifecycle()
    val installmentPlansState by vm.installmentPlansState.collectAsStateWithLifecycle()
    val paymentsState by vm.paymentsState.collectAsStateWithLifecycle()
    val notificationsState by vm.notificationsState.collectAsStateWithLifecycle()
    val ticketsState by vm.ticketsState.collectAsStateWithLifecycle()
    val portfolioProjectsState by vm.portfolioProjectsState.collectAsStateWithLifecycle()
    val reviewsState by vm.reviewsState.collectAsStateWithLifecycle()
    val complaintsState by vm.complaintsState.collectAsStateWithLifecycle()
    val conversationsState by vm.conversationsState.collectAsStateWithLifecycle()
    val feedback by vm.feedbackMessage.collectAsStateWithLifecycle()
    val isBusy by vm.isBusy.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(ContractorTab.OVERVIEW) }
    var requestsSegment by remember { mutableIntStateOf(0) } // 0=Requests, 1=Messages, 2=Complaints
    var quoteTargetRequest by remember { mutableStateOf<ServiceRequest?>(null) }
    var milestoneTargetProject by remember { mutableStateOf<ConstructionProject?>(null) }
    var activeConversation by remember { mutableStateOf<ConversationThread?>(null) }
    var respondingComplaint by remember { mutableStateOf<ComplaintRecord?>(null) }
    var showAddPortfolioProject by remember { mutableStateOf(false) }
    var editingPortfolioProject by remember { mutableStateOf<PortfolioProject?>(null) }
    var inspectingPortfolioProject by remember { mutableStateOf<PortfolioProject?>(null) }
    var showNotifications by remember { mutableStateOf(false) }
    var showPayments by remember { mutableStateOf(false) }
    var showSupport by remember { mutableStateOf(false) }
    var showEditCompany by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(feedback) {
        feedback?.let { snackbarHostState.showSnackbar(it); vm.clearFeedback() }
    }

    val projects = (projectsState as? UiState.Success)?.data ?: emptyList()
    val requests = (requestsState as? UiState.Success)?.data ?: emptyList()
    val quotations = (quotationsState as? UiState.Success)?.data ?: emptyList()
    val installmentPlans = (installmentPlansState as? UiState.Success)?.data ?: emptyList()
    val plansByQuotation = remember(installmentPlans) { installmentPlans.associateBy { it.quotationId } }
    val payments = (paymentsState as? UiState.Success)?.data ?: emptyList()
    val notifications = (notificationsState as? UiState.Success)?.data ?: emptyList()
    val tickets = (ticketsState as? UiState.Success)?.data ?: emptyList()
    val portfolioProjects = (portfolioProjectsState as? UiState.Success)?.data ?: emptyList()
    val reviews = (reviewsState as? UiState.Success)?.data ?: emptyList()
    val complaints = (complaintsState as? UiState.Success)?.data ?: emptyList()
    val conversations = (conversationsState as? UiState.Success)?.data ?: emptyList()
    val listing = (listingState as? UiState.Success)?.data
    val unread = notifications.count { !it.read }
    val unreadChats = conversations.sumOf { it.unreadByProfessional }
    val openComplaints = complaints.count {
        it.statusEnum == ComplaintStatus.OPEN || it.statusEnum == ComplaintStatus.IN_PROGRESS
    }
    val companyName = listing?.name?.ifBlank { null } ?: userAccount.businessName.ifBlank { userAccount.fullName }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(windowInsets = WindowInsets.navigationBars) {
                ContractorTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label, maxLines = 1) },
                        modifier = Modifier.testTag("contractor_nav_${tab.name.lowercase()}")
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (currentTab) {
                ContractorTab.OVERVIEW -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            SmartBuildBrandBadge(subtitle = "Construction Ops")
                            IconButton(onClick = { showNotifications = true }) {
                                BadgedBox(badge = { if (unread > 0) Badge { Text("$unread") } }) {
                                    Icon(Icons.Default.Notifications, contentDescription = "Notifications")
                                }
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricStatCard("New Enquiries", "${requests.count { it.statusEnum == RequestStatus.PENDING }}", Icons.Default.Inbox, Modifier.weight(1f))
                            MetricStatCard("Active Sites", "${projects.size}", Icons.Default.Engineering, Modifier.weight(1f), InfoBlue)
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricStatCard("Quotes Sent", "${quotations.size}", Icons.Default.RequestQuote, Modifier.weight(1f), PendingAmber)
                            MetricStatCard(
                                label = "Received",
                                value = formatInr(payments.filter { it.statusEnum == PaymentStatus.SUCCESS }.sumOf { it.amount }),
                                icon = Icons.Default.Payments,
                                modifier = Modifier.weight(1f),
                                accent = VerifiedEmerald,
                                onClick = { showPayments = true }
                            )
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricStatCard(
                                label = "Messages",
                                value = if (unreadChats > 0) "$unreadChats new" else "${conversations.size}",
                                icon = Icons.AutoMirrored.Filled.Chat,
                                modifier = Modifier.weight(1f),
                                accent = if (unreadChats > 0) InfoBlue else MaterialTheme.colorScheme.primary,
                                onClick = {
                                    requestsSegment = 1
                                    currentTab = ContractorTab.REQUESTS
                                }
                            )
                            MetricStatCard(
                                label = "Complaints",
                                value = "$openComplaints open",
                                icon = Icons.Default.ReportProblem,
                                modifier = Modifier.weight(1f),
                                accent = if (openComplaints > 0) DangerCrimson else VerifiedEmerald,
                                onClick = {
                                    requestsSegment = 2
                                    currentTab = ContractorTab.REQUESTS
                                }
                            )
                        }
                    }
                    item { SectionHeader("Active Construction Sites", "All Sites", onActionClick = { currentTab = ContractorTab.SITES }) }
                    if (projects.isEmpty()) {
                        item { EmptyStateCard(Icons.Default.Engineering, "No active sites", "Once a homeowner selects your quotation, manage site milestones here.") }
                    } else {
                        items(projects.take(3), key = { it.id }) { proj ->
                            SiteProjectCard(proj) { milestoneTargetProject = proj }
                        }
                    }
                }

                ContractorTab.REQUESTS -> LazyColumn(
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
                                label = { Text("Quotes (${requests.size})") },
                                modifier = Modifier.testTag("contractor_segment_quotes")
                            )
                            FilterChip(
                                selected = requestsSegment == 1,
                                onClick = { requestsSegment = 1 },
                                label = { Text("Messages ($unreadChats/${conversations.size})") },
                                modifier = Modifier.testTag("contractor_segment_messages")
                            )
                            FilterChip(
                                selected = requestsSegment == 2,
                                onClick = { requestsSegment = 2 },
                                label = { Text("Complaints ($openComplaints/${complaints.size})") },
                                modifier = Modifier.testTag("contractor_segment_complaints")
                            )
                        }
                    }
                    when (requestsSegment) {
                        0 -> {
                            item { SectionHeader("Construction Quote Requests (${requests.size})") }
                            if (requests.isEmpty()) {
                                item { EmptyStateCard(Icons.Default.Inbox, "No requests yet", "Customer requests for civil & turnkey construction appear here.") }
                            } else {
                                items(requests, key = { it.id }) { req ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(req.projectName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                Text(req.statusEnum.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                            }
                                            Text("Client: ${req.customerName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(req.requirements, style = MaterialTheme.typography.bodyMedium)
                                            if (req.statusEnum == RequestStatus.PENDING) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    OutlinedButton(onClick = { vm.declineRequest(req) }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Decline") }
                                                    Button(onClick = { quoteTargetRequest = req }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Send Quote") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            item { SectionHeader("Customer Messages & Inquiries (${conversations.size})") }
                            item {
                                ConversationListSection(
                                    conversations = conversations,
                                    viewerIsCustomer = false,
                                    emptyTitle = "No customer inquiries yet",
                                    emptySubtitle = "Customer project inquiries and chat messages appear here.",
                                    onSelectConversation = { activeConversation = it }
                                )
                            }
                        }

                        else -> {
                            item { SectionHeader("Customer Complaints (${complaints.size})") }
                            if (complaints.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        Icons.Default.ReportProblem,
                                        "No complaints logged",
                                        "Customer complaints regarding construction projects appear here for resolution."
                                    )
                                }
                            } else {
                                items(complaints, key = { "con_cmp_${it.id}" }) { complaint ->
                                    ComplaintCard(
                                        complaint = complaint,
                                        showRespondAction = true,
                                        onRespond = { respondingComplaint = complaint }
                                    )
                                }
                            }
                        }
                    }
                }

                ContractorTab.SITES -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item { SectionHeader("Assigned Construction Sites (${projects.size})") }
                    if (projects.isEmpty()) {
                        item { EmptyStateCard(Icons.Default.Engineering, "No assigned sites yet", "Accepted construction projects appear here.") }
                    } else {
                        items(projects, key = { it.id }) { proj ->
                            SiteProjectCard(proj) { milestoneTargetProject = proj }
                        }
                    }
                }

                ContractorTab.QUOTES -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item { SectionHeader("Construction Quotations (${quotations.size})") }
                    if (quotations.isEmpty()) {
                        item {
                            EmptyStateCard(
                                Icons.Default.RequestQuote,
                                "No quotations sent yet",
                                "Respond to customer construction enquiries to submit milestone quotes."
                            )
                        }
                    } else {
                        items(quotations, key = { it.id }) { q ->
                            val plan = plansByQuotation[q.id]
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(q.projectName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        QuotationStatusPill(q.statusEnum)
                                    }
                                    Text("${q.customerName} • ${formatInr(q.quotedPrice)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                    if (q.installmentsEnabled && plan == null) {
                                        Text(
                                            text = "Installments enabled: up to ${q.installmentCount} milestones",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = InfoBlue
                                        )
                                    }
                                    Text(q.description, style = MaterialTheme.typography.bodySmall)
                                    if (plan != null) {
                                        Spacer(Modifier.height(4.dp))
                                        InstallmentPlanCard(plan = plan, isBusy = isBusy, showPayActions = false)
                                    }
                                }
                            }
                        }
                    }
                }

                ContractorTab.COMPANY -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item { Text("Construction Company Profile", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SmartBuildImage(
                                        imageSource = listing?.companyLogo ?: "",
                                        contentDescription = "$companyName Logo",
                                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(companyName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            text = "${listing?.experienceYears ?: userAccount.experienceYears} yrs exp • Completed: ${listing?.completedProjects ?: 0L} • Ongoing: ${listing?.ongoingProjects ?: 0L}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                val bizAddress = listing?.businessAddress
                                if (!bizAddress.isNullOrBlank()) {
                                    Text("Address: $bizAddress", style = MaterialTheme.typography.bodySmall)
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
                                    onClick = { showEditCompany = true },
                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("contractor_edit_company_button")
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Edit Company Logo, Bio & Contact")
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
            onSubmit = { price, desc, validity, terms, installmentsEnabled, schedule ->
                vm.sendQuotation(quoteTargetRequest!!, price, desc, validity, terms, installmentsEnabled, schedule)
                quoteTargetRequest = null
            }
        )
    }

    if (milestoneTargetProject != null) {
        UpdateMilestoneDialog(
            project = milestoneTargetProject!!,
            isBusy = isBusy,
            onDismiss = { milestoneTargetProject = null },
            onSubmit = { status, progress, title, desc ->
                vm.updateProjectMilestone(
                    milestoneTargetProject!!,
                    listing?.name ?: userAccount.businessName.ifBlank { userAccount.fullName },
                    status,
                    progress,
                    title,
                    desc
                )
                milestoneTargetProject = null
            }
        )
    }

    if (showNotifications) {
        AlertDialog(
            onDismissRequest = { showNotifications = false },
            title = { Text("Notifications", fontWeight = FontWeight.Bold) },
            text = { Box(Modifier.fillMaxWidth().heightIn(max = 420.dp)) { NotificationsTabContent(notifications, vm::markNotificationRead, vm::markAllNotificationsRead) } },
            confirmButton = { TextButton(onClick = { showNotifications = false }) { Text("Close") } }
        )
    }

    if (showSupport) {
        SupportTicketsDialog(tickets, { showSupport = false }) { s, c, m -> vm.createSupportTicket(userAccount.fullName, s, c, m) }
    }

    if (showPayments) {
        PaymentTransactionsDialog(
            title = "Contractor Payment Receipts",
            subtitle = "Verified Milestone Settlements",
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
            onSendMessage = { text -> vm.sendChatReply(thread, companyName, text) },
            onDismiss = { activeConversation = null }
        )
    }

    if (respondingComplaint != null) {
        RespondComplaintDialog(
            complaint = respondingComplaint!!,
            isAdmin = false,
            isBusy = isBusy,
            onDismiss = { respondingComplaint = null },
            onSave = { newStatus, response, _ ->
                vm.respondToComplaint(respondingComplaint!!, newStatus, response)
                respondingComplaint = null
            }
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

    if (showEditCompany) {
        ExtendedProviderProfileDialog(
            title = "Edit Construction Company Profile",
            listing = listing,
            userAccount = userAccount,
            isBusy = isBusy,
            isCompany = true,
            onDismiss = { showEditCompany = false },
            onSave = { name, loc, spec, exp, price, bio, completedCount, ongoingCount, logo, busAddr, phone, email, showContact, portfolioImgs ->
                vm.saveProviderListing(
                    name = name,
                    location = loc,
                    specialization = spec,
                    services = listOf("Civil Construction", "Turnkey Build", "Finishing"),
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
                showEditCompany = false
            }
        )
    }
}

@Composable
private fun SiteProjectCard(
    project: ConstructionProject,
    onUpdateMilestone: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(project.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                ProjectStatusPill(project.statusEnum)
            }
            Text("${project.location} • Client: ${project.customerName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Progress: ${project.progressPercent.coerceIn(0, 100)}%", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            LinearProgressIndicator(progress = { project.progressPercent.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth().height(7.dp))
            if (project.statusEnum != ProjectStatus.COMPLETED && project.statusEnum != ProjectStatus.CANCELLED) {
                Button(onClick = onUpdateMilestone, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Update, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Log Milestone & Progress")
                }
            }
        }
    }
}

@Composable
private fun UpdateMilestoneDialog(
    project: ConstructionProject,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (ProjectStatus, Long, String, String) -> Unit
) {
    var status by remember { mutableStateOf(project.statusEnum) }
    var progress by remember { mutableFloatStateOf(project.progressPercent.toFloat()) }
    var title by remember { mutableStateOf("Structure Milestone") }
    var description by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update Site Progress", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Project: ${project.name}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(ProjectStatus.CONSTRUCTION_STARTED, ProjectStatus.IN_PROGRESS, ProjectStatus.COMPLETED).forEach { st ->
                        FilterChip(
                            selected = status == st,
                            onClick = {
                                status = st
                                if (st == ProjectStatus.COMPLETED) progress = 100f
                            },
                            label = { Text(st.label, maxLines = 1) }
                        )
                    }
                }
                Text("Progress: ${progress.toInt()}%", style = MaterialTheme.typography.labelLarge)
                Slider(value = progress, onValueChange = { progress = it }, valueRange = 0f..100f)
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Milestone Title *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Site Inspection Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(status, progress.toLong(), title, description) },
                enabled = title.trim().length >= 2 && !isBusy
            ) { Text("Update Site") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
