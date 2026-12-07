package com.example.ui.dashboards.admin

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.BusinessDocumentHelper
import com.example.core.GstinValidator
import com.example.core.UiState
import com.example.data.model.*
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.AdminDashboardViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AdminTab(val label: String, val icon: ImageVector) {
    ACCESS("Verify", Icons.Default.VerifiedUser),
    DIRECTORY("Directory", Icons.Default.Storefront),
    PROJECTS("Projects", Icons.Default.Apartment),
    AI("AI", Icons.Default.AutoAwesome),
    SUPPORT("Support", Icons.Default.AdminPanelSettings)
}

@Composable
fun AdminDashboard(
    userAccount: UserAccount,
    currentTheme: ThemeMode,
    onThemeSelected: (ThemeMode) -> Unit,
    onSignOut: () -> Unit
) {
    val vm: AdminDashboardViewModel = viewModel(
        key = "admin_${userAccount.uid}",
        factory = AdminDashboardViewModel.factory()
    )

    val usersState by vm.usersState.collectAsStateWithLifecycle()
    val allDocsState by vm.allBusinessDocumentsState.collectAsStateWithLifecycle()
    val providersState by vm.providersState.collectAsStateWithLifecycle()
    val projectsState by vm.projectsState.collectAsStateWithLifecycle()
    val paymentsState by vm.paymentsState.collectAsStateWithLifecycle()
    val materialOrdersState by vm.materialOrdersState.collectAsStateWithLifecycle()
    val ticketsState by vm.ticketsState.collectAsStateWithLifecycle()
    val inspectedDocsState by vm.inspectedUserDocumentsState.collectAsStateWithLifecycle()
    val settlementsState by vm.settlementsState.collectAsStateWithLifecycle()
    val complaintsState by vm.complaintsState.collectAsStateWithLifecycle()
    val conversationsState by vm.conversationsState.collectAsStateWithLifecycle()
    val reviewsState by vm.reviewsState.collectAsStateWithLifecycle()
    val portfolioProjectsState by vm.portfolioProjectsState.collectAsStateWithLifecycle()
    val feedback by vm.feedbackMessage.collectAsStateWithLifecycle()
    val isBusy by vm.isBusy.collectAsStateWithLifecycle()
    val aiMessages by vm.aiMessages.collectAsStateWithLifecycle()
    val isAiGenerating by vm.isAiGenerating.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(AdminTab.ACCESS) }
    var directoryScope by remember { mutableStateOf("BUSINESS") }
    var directorySegment by remember { mutableIntStateOf(0) } // 0=Partners & Delivery, 1=Portfolios & Reviews
    var statusFilter by remember { mutableStateOf<AccessStatus?>(null) }
    var monitorSegment by remember { mutableIntStateOf(0) } // 0=Projects, 1=Orders, 2=Payments, 3=Settlements
    var supportSegment by remember { mutableIntStateOf(0) } // 0=Tickets, 1=Complaints, 2=Messages Audit
    var complaintRoleFilter by remember { mutableStateOf<UserRole?>(null) }
    var inspectingUser by remember { mutableStateOf<UserAccount?>(null) }
    var inspectingOrder by remember { mutableStateOf<MaterialOrder?>(null) }
    var updatingOrder by remember { mutableStateOf<MaterialOrder?>(null) }
    var resolvingTicket by remember { mutableStateOf<SupportTicket?>(null) }
    var managingSettlement by remember { mutableStateOf<SettlementRecord?>(null) }
    var respondingComplaint by remember { mutableStateOf<ComplaintRecord?>(null) }
    var auditingConversation by remember { mutableStateOf<ConversationThread?>(null) }
    var editingSupplierDelivery by remember { mutableStateOf<ProviderListing?>(null) }
    var showPaymentsMonitor by remember { mutableStateOf(false) }

    LaunchedEffect(inspectingUser?.uid) {
        vm.setInspectedUserUid(inspectingUser?.uid)
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(feedback) {
        feedback?.let { snackbarHostState.showSnackbar(it); vm.clearFeedback() }
    }

    val users = (usersState as? UiState.Success)?.data ?: emptyList()
    val allBusinessDocs = (allDocsState as? UiState.Success)?.data ?: emptyList()
    val docsByOwner = remember(allBusinessDocs) { allBusinessDocs.groupBy { it.ownerUid } }
    val businessUsers = remember(users) {
        users.filter { it.roleEnum in listOf(UserRole.DESIGNER, UserRole.CONTRACTOR, UserRole.SUPPLIER) }
    }
    val providers = (providersState as? UiState.Success)?.data ?: emptyList()
    val projects = (projectsState as? UiState.Success)?.data ?: emptyList()
    val payments = (paymentsState as? UiState.Success)?.data ?: emptyList()
    val materialOrders = (materialOrdersState as? UiState.Success)?.data ?: emptyList()
    val tickets = (ticketsState as? UiState.Success)?.data ?: emptyList()
    val settlements = (settlementsState as? UiState.Success)?.data ?: emptyList()
    val complaints = (complaintsState as? UiState.Success)?.data ?: emptyList()
    val conversations = (conversationsState as? UiState.Success)?.data ?: emptyList()
    val reviews = (reviewsState as? UiState.Success)?.data ?: emptyList()
    val portfolioProjects = (portfolioProjectsState as? UiState.Success)?.data ?: emptyList()
    val pendingUsersCount = businessUsers.count {
        it.accessStatusEnum == AccessStatus.PENDING || it.accessStatusEnum == AccessStatus.ACTION_REQUIRED
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(windowInsets = WindowInsets.navigationBars) {
                AdminTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = {
                            if (tab == AdminTab.ACCESS && pendingUsersCount > 0) {
                                BadgedBox(badge = { Badge { Text("$pendingUsersCount") } }) {
                                    Icon(tab.icon, contentDescription = tab.label)
                                }
                            } else {
                                Icon(tab.icon, contentDescription = tab.label)
                            }
                        },
                        label = { Text(tab.label, maxLines = 1) },
                        modifier = Modifier.testTag("admin_nav_${tab.name.lowercase()}")
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (currentTab) {
                AdminTab.ACCESS -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SmartBuildBrandBadge(
                                subtitle = "Business Verification & Access Control",
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = onSignOut,
                                modifier = Modifier.testTag("admin_header_sign_out_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign Out")
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricStatCard("Pending Businesses", "$pendingUsersCount", Icons.Default.HourglassTop, Modifier.weight(1f), PendingAmber)
                            MetricStatCard("Uploaded Docs", "${allBusinessDocs.size}", Icons.Default.Description, Modifier.weight(1f), VerifiedEmerald)
                        }
                    }
                    item {
                        SectionHeader("Business Verification")
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = directoryScope == "BUSINESS",
                                onClick = { directoryScope = "BUSINESS" },
                                label = { Text("Businesses (${businessUsers.size})") },
                                modifier = Modifier.testTag("admin_scope_business")
                            )
                            FilterChip(
                                selected = directoryScope == "ALL",
                                onClick = { directoryScope = "ALL" },
                                label = { Text("All Accounts (${users.size})") },
                                modifier = Modifier.testTag("admin_scope_all")
                            )
                        }
                    }
                    val scopedUsers = if (directoryScope == "BUSINESS") businessUsers else users
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(selected = statusFilter == null, onClick = { statusFilter = null }, label = { Text("All (${scopedUsers.size})") })
                            AccessStatus.entries.forEach { st ->
                                val count = scopedUsers.count { it.accessStatusEnum == st }
                                val chipLabel = when (st) {
                                    AccessStatus.ACTION_REQUIRED -> "Action Req ($count)"
                                    else -> "${st.name.lowercase().replaceFirstChar { it.uppercase() }} ($count)"
                                }
                                FilterChip(
                                    selected = statusFilter == st,
                                    onClick = { statusFilter = st },
                                    label = { Text(chipLabel) }
                                )
                            }
                        }
                    }
                    val filteredUsers = scopedUsers.filter {
                        (statusFilter == null || it.accessStatusEnum == statusFilter)
                    }
                    if (usersState is UiState.Loading) {
                        item { LoadingPane("Loading verification queue...") }
                    } else if (filteredUsers.isEmpty()) {
                        item {
                            EmptyStateCard(
                                Icons.Default.VerifiedUser,
                                "No applications in this filter",
                                "Submitted Construction Company, Architect/Designer, and Material Supplier applications appear here with their GSTIN and uploaded documents."
                            )
                        }
                    } else {
                        items(filteredUsers, key = { it.uid.ifBlank { it.id } }) { u ->
                            val ownerDocs = docsByOwner[u.uid].orEmpty()
                            AdminUserAccessCard(
                                account = u,
                                uploadedDocCount = ownerDocs.size,
                                verifiedDocCount = ownerDocs.count { it.verificationStatus == "VERIFIED" },
                                isSelfAdmin = u.uid == userAccount.uid || u.roleEnum == UserRole.ADMIN,
                                isBusy = isBusy,
                                onApproveQuick = {
                                    vm.updateUserAccess(u, AccessStatus.APPROVED, u.roleEnum, "Approved by Administrator")
                                },
                                onDeclineQuick = {
                                    inspectingUser = u
                                },
                                onManage = { inspectingUser = u }
                            )
                        }
                    }
                }

                AdminTab.DIRECTORY -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        SmartBuildBrandBadge(subtitle = "Marketplace Directory & Moderation")
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = directorySegment == 0,
                                onClick = { directorySegment = 0 },
                                label = { Text("Partners & Delivery (${providers.size})") },
                                modifier = Modifier.testTag("admin_dir_partners")
                            )
                            FilterChip(
                                selected = directorySegment == 1,
                                onClick = { directorySegment = 1 },
                                label = { Text("Portfolios (${portfolioProjects.size}) & Reviews (${reviews.size})") },
                                modifier = Modifier.testTag("admin_dir_moderation")
                            )
                        }
                    }
                    if (directorySegment == 0) {
                        item {
                            SectionHeader("Verified Marketplace Directory (${providers.size})")
                        }
                        item {
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Seed Marketplace Partners & Materials", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text("Populate sample verified Designers, Contractors & Materials for Customer Explore", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Button(
                                        onClick = vm::seedMarketplaceDirectory,
                                        enabled = !isBusy,
                                        modifier = Modifier.testTag("admin_seed_marketplace_button")
                                    ) {
                                        Text("Seed")
                                    }
                                }
                            }
                        }
                        items(providers, key = { it.id }) { prov ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(prov.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text("${prov.providerRole.displayName} • ${prov.location}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (prov.providerRole == UserRole.SUPPLIER) {
                                            Text(
                                                text = buildString {
                                                    append("Delivery: ${if (prov.deliveryCharge > 0.0) formatInr(prov.deliveryCharge) else "Free"}")
                                                    if (prov.freeDeliveryAbove > 0.0) append(" (Free ≥ ${formatInr(prov.freeDeliveryAbove)})")
                                                    if (prov.dispatchAddress.isNotBlank()) append(" • Dispatch: ${prov.dispatchAddress}")
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = InfoBlue
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            OutlinedButton(
                                                onClick = { editingSupplierDelivery = prov },
                                                enabled = !isBusy,
                                                modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("admin_edit_delivery_${prov.id}")
                                            ) {
                                                Icon(Icons.Default.LocalShipping, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Configure Delivery Charge")
                                            }
                                        } else if (prov.completedProjects > 0L || prov.ongoingProjects > 0L || prov.contactPhone.isNotBlank()) {
                                            Text(
                                                text = "Done: ${prov.completedProjects} • Active: ${prov.ongoingProjects} • Ph: ${prov.contactPhone.ifBlank { "N/A" }}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    Switch(
                                        checked = prov.verified,
                                        onCheckedChange = { vm.toggleProviderVerification(prov, it) }
                                    )
                                }
                            }
                        }
                    } else {
                        item { SectionHeader("Customer Reviews Moderation (${reviews.size})") }
                        if (reviews.isEmpty()) {
                            item {
                                EmptyStateCard(
                                    Icons.Default.StarRate,
                                    "No customer reviews yet",
                                    "Verified completed-project customer ratings and reviews appear here for moderation."
                                )
                            }
                        } else {
                            items(reviews, key = { "adm_rev_${it.id}" }) { review ->
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    ProviderReviewCard(review = review, showModerationBadge = true)
                                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                        OutlinedButton(
                                            onClick = {
                                                val nextHidden = !review.moderatedHidden
                                                vm.moderateReview(
                                                    reviewId = review.id,
                                                    hidden = nextHidden,
                                                    reason = if (nextHidden) "Moderated by Admin" else ""
                                                )
                                            },
                                            enabled = !isBusy,
                                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                        ) {
                                            Text(if (review.moderatedHidden) "Restore Review" else "Hide Review")
                                        }
                                    }
                                }
                            }
                        }
                        item { SectionHeader("Provider Portfolios Oversight (${portfolioProjects.size})") }
                        if (portfolioProjects.isEmpty()) {
                            item {
                                EmptyStateCard(
                                    Icons.Default.WorkHistory,
                                    "No portfolio projects uploaded yet",
                                    "Completed projects added by Designers and Construction Companies appear here."
                                )
                            }
                        } else {
                            items(portfolioProjects, key = { "adm_port_${it.id}" }) { proj ->
                                PortfolioProjectCard(project = proj)
                            }
                        }
                    }
                }

                AdminTab.PROJECTS -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        SmartBuildBrandBadge(subtitle = "Projects, Orders & Transaction Monitor")
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricStatCard("Projects", "${projects.size}", Icons.Default.Apartment, Modifier.weight(1f), onClick = { monitorSegment = 0 })
                            MetricStatCard("Material Orders", "${materialOrders.size}", Icons.Default.LocalShipping, Modifier.weight(1f), InfoBlue, onClick = { monitorSegment = 1 })
                        }
                    }
                    item {
                        MetricStatCard(
                            label = "Verified Transaction Volume (${payments.count { it.statusEnum == PaymentStatus.SUCCESS }} payments)",
                            value = formatInr(payments.filter { it.statusEnum == PaymentStatus.SUCCESS }.sumOf { it.amount }),
                            icon = Icons.Default.Payments,
                            modifier = Modifier.fillMaxWidth(),
                            accent = VerifiedEmerald,
                            onClick = { showPaymentsMonitor = true }
                        )
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = monitorSegment == 0,
                                onClick = { monitorSegment = 0 },
                                label = { Text("Projects (${projects.size})") },
                                modifier = Modifier.testTag("admin_monitor_projects")
                            )
                            FilterChip(
                                selected = monitorSegment == 1,
                                onClick = { monitorSegment = 1 },
                                label = { Text("Orders (${materialOrders.size})") },
                                modifier = Modifier.testTag("admin_monitor_orders")
                            )
                            FilterChip(
                                selected = monitorSegment == 2,
                                onClick = { monitorSegment = 2 },
                                label = { Text("Payments (${payments.size})") },
                                modifier = Modifier.testTag("admin_monitor_payments")
                            )
                            FilterChip(
                                selected = monitorSegment == 3,
                                onClick = { monitorSegment = 3 },
                                label = { Text("Settlements (${settlements.size})") },
                                modifier = Modifier.testTag("admin_monitor_settlements")
                            )
                        }
                    }
                    when (monitorSegment) {
                        0 -> {
                            item { SectionHeader("Platform Projects") }
                            if (projects.isEmpty()) {
                                item { EmptyStateCard(Icons.Default.Apartment, "No projects yet", "Customer construction projects will appear here.") }
                            } else {
                                items(projects, key = { it.id }) { proj ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(proj.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                ProjectStatusPill(proj.statusEnum)
                                            }
                                            Text("Owner: ${proj.customerName} • ${proj.location}", style = MaterialTheme.typography.bodySmall)
                                            Text("Budget: ${formatInr(proj.budget)} • Progress: ${proj.progressPercent}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            item { SectionHeader("Material Orders Monitor (${materialOrders.size})") }
                            if (materialOrders.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        Icons.Default.LocalShipping,
                                        "No material orders yet",
                                        "Verified Razorpay Test Mode material orders across all customers and suppliers appear here."
                                    )
                                }
                            } else {
                                items(materialOrders, key = { "admin_ord_${it.id}" }) { order ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Text(order.orderNumber, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                OrderStatusPill(order.orderStatusEnum)
                                            }
                                            Text("${order.customerName} → ${order.supplierName}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                            Text("${formatInr(order.totalAmount)} • ${order.items.size} line(s) • Pay: ${order.paymentStatusEnum.label}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                            Text("Delivery: ${order.deliveryAddress}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedButton(
                                                    onClick = { inspectingOrder = order },
                                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                                                ) {
                                                    Text("Inspect Timeline")
                                                }
                                                Button(
                                                    onClick = { updatingOrder = order },
                                                    enabled = !isBusy,
                                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("admin_update_order_${order.id}")
                                                ) {
                                                    Text("Intervene")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        2 -> {
                            item {
                                SectionHeader(
                                    title = "Razorpay Transactions Audit (${payments.size})",
                                    actionLabel = if (payments.isNotEmpty()) "Summary Modal" else null,
                                    onActionClick = { showPaymentsMonitor = true }
                                )
                            }
                            if (payments.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        Icons.Default.Payments,
                                        "No transactions recorded yet",
                                        "Verified customer payments to designers, contractors, and suppliers appear here for audit."
                                    )
                                }
                            } else {
                                items(payments, key = { "admin_pay_${it.id}" }) { pay ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Text(formatInr(pay.amount), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                StatusPill(
                                                    pay.statusEnum.label,
                                                    if (pay.statusEnum == PaymentStatus.SUCCESS) VerifiedEmeraldContainer else DangerCrimsonContainer,
                                                    if (pay.statusEnum == PaymentStatus.SUCCESS) VerifiedEmerald else DangerCrimson
                                                )
                                            }
                                            Text(pay.description, style = MaterialTheme.typography.bodySmall)
                                            if (pay.razorpayPaymentId.isNotBlank() || pay.razorpayOrderId.isNotBlank()) {
                                                Text(
                                                    text = "RZP Payment: ${pay.razorpayPaymentId.ifBlank { "N/A" }} • RZP Order: ${pay.razorpayOrderId.ifBlank { "N/A" }}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = InfoBlue
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = if (pay.signatureVerified) "HMAC Verified ✓ (${pay.verificationSource.ifBlank { "BACKEND" }})" else "Signature Unverified",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (pay.signatureVerified) VerifiedEmerald else PendingAmber
                                                )
                                                Text(
                                                    text = "• Order: ${pay.orderId}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        else -> {
                            item { SectionHeader("Supplier Payout Settlements (${settlements.size})") }
                            if (settlements.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        Icons.Default.AccountBalance,
                                        "No supplier settlements yet",
                                        "Settlement records are generated automatically for verified supplier orders."
                                    )
                                }
                            } else {
                                items(settlements, key = { "adm_stl_${it.id}" }) { stl ->
                                    val linkedPay = payments.firstOrNull {
                                        it.id == stl.paymentId ||
                                            (stl.razorpayPaymentId.isNotBlank() && it.razorpayPaymentId == stl.razorpayPaymentId)
                                    }
                                    AdminSettlementCard(
                                        settlement = stl,
                                        linkedPayment = linkedPay,
                                        isBusy = isBusy,
                                        onManageSettlement = { managingSettlement = stl }
                                    )
                                }
                            }
                        }
                    }
                }

                AdminTab.AI -> SmartBuildAiPanel(
                    title = "Admin Database AI",
                    subtitle = "Live Gemini insights across users, projects & revenue",
                    quickPrompts = listOf(
                        "Summarize pending approvals",
                        "Revenue & payment breakdown",
                        "Active projects & progress",
                        "Open support tickets"
                    ),
                    messages = aiMessages,
                    isGenerating = isAiGenerating,
                    onSendPrompt = vm::askAi,
                    onClearChat = vm::clearAiChat
                )

                AdminTab.SUPPORT -> LazyColumn(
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
                                selected = supportSegment == 0,
                                onClick = { supportSegment = 0 },
                                label = { Text("Tickets (${tickets.size})") },
                                modifier = Modifier.testTag("admin_support_tickets")
                            )
                            FilterChip(
                                selected = supportSegment == 1,
                                onClick = { supportSegment = 1 },
                                label = { Text("Complaints (${complaints.size})") },
                                modifier = Modifier.testTag("admin_support_complaints")
                            )
                            FilterChip(
                                selected = supportSegment == 2,
                                onClick = { supportSegment = 2 },
                                label = { Text("Inquiries Audit (${conversations.size})") },
                                modifier = Modifier.testTag("admin_support_inquiries")
                            )
                        }
                    }

                    when (supportSegment) {
                        0 -> {
                            item { SectionHeader("Support Tickets (${tickets.size})") }
                            if (tickets.isEmpty()) {
                                item { EmptyStateCard(Icons.Default.SupportAgent, "No support tickets", "User assistance requests appear here.") }
                            } else {
                                items(tickets, key = { it.id }) { ticket ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(ticket.subject, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                Text(ticket.statusEnum.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                            }
                                            Text("${ticket.userName} (${ticket.userRole}) • ${ticket.categoryEnum.label}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(ticket.message, style = MaterialTheme.typography.bodyMedium)
                                            Button(onClick = { resolvingTicket = ticket }) { Text("Respond / Update Status") }
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            item { SectionHeader("Supplier & Construction Complaints (${complaints.size})") }
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = complaintRoleFilter == null,
                                        onClick = { complaintRoleFilter = null },
                                        label = { Text("All") }
                                    )
                                    FilterChip(
                                        selected = complaintRoleFilter == UserRole.SUPPLIER,
                                        onClick = { complaintRoleFilter = UserRole.SUPPLIER },
                                        label = { Text("Suppliers") }
                                    )
                                    FilterChip(
                                        selected = complaintRoleFilter == UserRole.CONTRACTOR,
                                        onClick = { complaintRoleFilter = UserRole.CONTRACTOR },
                                        label = { Text("Companies") }
                                    )
                                }
                            }
                            val filteredComplaints = complaints.filter {
                                complaintRoleFilter == null || UserRole.fromRaw(it.targetRole) == complaintRoleFilter
                            }
                            if (filteredComplaints.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        Icons.Default.ReportProblem,
                                        "No complaints in this view",
                                        "Complaints escalated against Material Suppliers or Construction Companies appear here."
                                    )
                                }
                            } else {
                                items(filteredComplaints, key = { "adm_cmp_${it.id}" }) { cmp ->
                                    ComplaintCard(
                                        complaint = cmp,
                                        showRespondAction = true,
                                        onRespond = { respondingComplaint = cmp }
                                    )
                                }
                            }
                        }

                        else -> {
                            item { SectionHeader("Customer Inquiries & Chat History (${conversations.size})") }
                            item {
                                ConversationListSection(
                                    conversations = conversations,
                                    viewerIsCustomer = false,
                                    isAdminAudit = true,
                                    emptyTitle = "No customer inquiries recorded",
                                    emptySubtitle = "Customer-to-Designer and Customer-to-Contractor inquiry histories appear here.",
                                    onSelectConversation = { auditingConversation = it }
                                )
                            }
                        }
                    }

                    item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }
                    item {
                        ThemeAndSettingsSection(
                            userAccount = userAccount,
                            currentTheme = currentTheme,
                            onThemeSelected = onThemeSelected,
                            onOpenSupport = null,
                            onSignOut = onSignOut
                        )
                    }
                }
            }
        }
    }

    if (inspectingUser != null) {
        AdminAccessDecisionDialog(
            account = inspectingUser!!,
            documentsState = inspectedDocsState,
            isBusy = isBusy,
            onDismiss = { inspectingUser = null },
            onReviewDocument = { docId, docStatus, docRemark ->
                vm.reviewBusinessDocument(docId, docStatus, docRemark)
            },
            onSave = { status, role, note, reason ->
                vm.updateUserAccess(inspectingUser!!, status, role, note, reason)
                inspectingUser = null
            }
        )
    }

    if (resolvingTicket != null) {
        AdminTicketDialog(
            ticket = resolvingTicket!!,
            isBusy = isBusy,
            onDismiss = { resolvingTicket = null },
            onSave = { status, reply ->
                vm.resolveTicket(resolvingTicket!!, status, reply)
                resolvingTicket = null
            }
        )
    }

    if (showPaymentsMonitor) {
        PaymentTransactionsDialog(
            title = "Platform Payment Monitor",
            subtitle = "All Razorpay Transactions & Receipts",
            payments = payments,
            emptyMessage = "No platform transactions recorded yet.",
            showRazorpayLinkButton = false,
            onDismiss = { showPaymentsMonitor = false }
        )
    }

    if (inspectingOrder != null) {
        val snapshot = materialOrders.firstOrNull { it.id == inspectingOrder!!.id } ?: inspectingOrder!!
        MaterialOrderDetailDialog(order = snapshot, onDismiss = { inspectingOrder = null })
    }

    if (updatingOrder != null) {
        val targetOrder = updatingOrder!!
        UpdateOrderStatusDialog(
            order = targetOrder,
            isBusy = isBusy,
            onDismiss = { updatingOrder = null },
            onSave = { newStatus, eta, partner, trackingId, remarks ->
                vm.updateOrderStatus(
                    order = targetOrder,
                    actorName = "Admin (${userAccount.fullName})",
                    newStatus = newStatus,
                    estimatedDeliveryDate = eta,
                    deliveryPartner = partner,
                    trackingId = trackingId,
                    remarks = remarks
                )
                updatingOrder = null
            }
        )
    }

    if (managingSettlement != null) {
        val stl = managingSettlement!!
        val linkedPay = payments.firstOrNull {
            it.id == stl.paymentId ||
                (stl.razorpayPaymentId.isNotBlank() && it.razorpayPaymentId == stl.razorpayPaymentId)
        }
        AdminUpdateSettlementDialog(
            settlement = stl,
            linkedPayment = linkedPay,
            isBusy = isBusy,
            onDismiss = { managingSettlement = null },
            onSave = { newStatus, refId, date ->
                vm.updateSettlementStatus(stl, newStatus, refId, date) { ok ->
                    if (ok) managingSettlement = null
                }
            }
        )
    }

    if (respondingComplaint != null) {
        RespondComplaintDialog(
            complaint = respondingComplaint!!,
            isAdmin = true,
            isBusy = isBusy,
            onDismiss = { respondingComplaint = null },
            onSave = { newStatus, providerResponse, adminNote ->
                vm.respondToComplaint(respondingComplaint!!, newStatus, providerResponse, adminNote)
                respondingComplaint = null
            }
        )
    }

    if (auditingConversation != null) {
        val thread = auditingConversation!!
        ChatThreadDialog(
            thread = thread,
            currentUid = userAccount.uid,
            messagesFlow = remember(thread.id) { vm.observeConversationMessages(thread.id, userAccount.uid) },
            isBusy = isBusy,
            readOnly = true,
            onDismiss = { auditingConversation = null }
        )
    }

    if (editingSupplierDelivery != null) {
        val sup = editingSupplierDelivery!!
        AdminEditSupplierDeliveryDialog(
            provider = sup,
            isBusy = isBusy,
            onDismiss = { editingSupplierDelivery = null },
            onSave = { charge, freeAbove, dispatch ->
                vm.updateSupplierDeliveryCharge(sup, charge, freeAbove, dispatch)
                editingSupplierDelivery = null
            }
        )
    }
}

@Composable
private fun AdminUserAccessCard(
    account: UserAccount,
    uploadedDocCount: Int,
    verifiedDocCount: Int,
    isSelfAdmin: Boolean,
    isBusy: Boolean,
    onApproveQuick: () -> Unit,
    onDeclineQuick: () -> Unit,
    onManage: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(account.businessName.ifBlank { account.fullName }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${account.fullName} • ${account.email}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AccessStatusPill(account.accessStatusEnum)
            }
            Text(
                text = if (account.roleEnum == UserRole.CUSTOMER) {
                    "Dashboard: ${account.roleEnum.dashboardLabel} (Fixed)"
                } else {
                    "Business Type: ${account.roleEnum.displayName}"
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            if (account.roleEnum in listOf(UserRole.DESIGNER, UserRole.CONTRACTOR, UserRole.SUPPLIER)) {
                Text(
                    text = "Documents: $uploadedDocCount/${BusinessDocType.entries.size} uploaded ($verifiedDocCount verified)",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (uploadedDocCount >= BusinessDocType.entries.size) VerifiedEmerald else PendingAmber
                )
            }
            if (account.gstin.isNotBlank()) {
                val gstCheck = remember(account.gstin) { GstinValidator.validate(account.gstin) }
                Text(
                    text = "GSTIN: ${account.gstin} • ${if (gstCheck.isValid) "Checksum Valid (${gstCheck.stateName})" else "Check Format"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (gstCheck.isValid) VerifiedEmerald else PendingAmber
                )
            }
            if (account.businessAddress.isNotBlank() || account.location.isNotBlank()) {
                Text(
                    text = "Location: ${account.location.ifBlank { account.businessAddress }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!isSelfAdmin) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (account.accessStatusEnum != AccessStatus.APPROVED && account.roleEnum != UserRole.CUSTOMER) {
                        Button(onClick = onApproveQuick, enabled = !isBusy, modifier = Modifier.weight(1f).testTag("approve_user_${account.uid}")) {
                            Text("Approve")
                        }
                    }
                    if (account.accessStatusEnum == AccessStatus.PENDING) {
                        OutlinedButton(onClick = onDeclineQuick, enabled = !isBusy, modifier = Modifier.weight(1f).testTag("decline_user_${account.uid}")) {
                            Text("Review / Reject")
                        }
                    }
                    OutlinedButton(onClick = onManage, modifier = Modifier.testTag("manage_user_${account.uid}")) {
                        Text(if (account.roleEnum == UserRole.CUSTOMER) "Details" else "Inspect Docs")
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminAccessDecisionDialog(
    account: UserAccount,
    documentsState: UiState<List<BusinessDocument>>,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onReviewDocument: (docId: String, status: String, remarks: String) -> Unit,
    onSave: (AccessStatus, UserRole, String, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isCustomerAccount = account.roleEnum == UserRole.CUSTOMER
    var status by remember(account.uid) { mutableStateOf(account.accessStatusEnum) }
    var role by remember(account.uid) { mutableStateOf(account.roleEnum) }
    var note by remember(account.uid) { mutableStateOf(account.adminNote) }
    var rejectionReason by remember(account.uid) { mutableStateOf(account.rejectionReason) }
    var previewDoc by remember { mutableStateOf<BusinessDocument?>(null) }
    var pendingDownloadDoc by remember { mutableStateOf<BusinessDocument?>(null) }
    var downloadStatusMessage by remember { mutableStateOf<String?>(null) }

    val saveDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val doc = pendingDownloadDoc ?: return@rememberLauncherForActivityResult
        pendingDownloadDoc = null
        if (destUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                BusinessDocumentHelper.saveDocumentToUri(context, destUri, doc.contentBase64)
            }
            res.onSuccess {
                downloadStatusMessage = "Downloaded ${doc.fileName}"
            }.onFailure { err ->
                downloadStatusMessage = err.localizedMessage ?: "Download failed."
            }
        }
    }

    val gstinResult = remember(account.gstin) {
        if (account.gstin.isNotBlank()) GstinValidator.validate(account.gstin) else null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Verify Application", fontWeight = FontWeight.Bold)
                Text(account.businessName.ifBlank { account.fullName }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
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
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Owner: ${account.fullName}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text("Mobile: ${account.phone.ifBlank { "N/A" }} ${if (account.mobileVerified) "(OTP Verified)" else "(Unverified)"}", style = MaterialTheme.typography.bodySmall)
                        Text("Email: ${account.businessEmail.ifBlank { account.email }}", style = MaterialTheme.typography.bodySmall)
                        if (account.gstin.isNotBlank()) {
                            Text(
                                text = "GSTIN: ${account.gstin} (${if (gstinResult?.isValid == true) "Valid • ${gstinResult.stateName}" else gstinResult?.errorMessage ?: "Invalid"})",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (gstinResult?.isValid == true) VerifiedEmerald else DangerCrimson
                            )
                        }
                        if (account.businessAddress.isNotBlank() || account.address.isNotBlank()) {
                            Text("Address: ${account.businessAddress.ifBlank { account.address }}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                if (!isCustomerAccount) {
                    Text("Uploaded Documents", style = MaterialTheme.typography.labelLarge)
                    if (!downloadStatusMessage.isNullOrBlank()) {
                        Text(
                            text = downloadStatusMessage ?: "",
                            style = MaterialTheme.typography.labelSmall,
                            color = VerifiedEmerald
                        )
                    }
                    when (documentsState) {
                        is UiState.Loading -> CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        is UiState.Error -> Text(documentsState.message, style = MaterialTheme.typography.bodySmall, color = DangerCrimson)
                        is UiState.Success -> {
                            val docs = documentsState.data
                            if (docs.isEmpty()) {
                                Text("No documents uploaded yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                docs.forEach { doc ->
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().clickable { previewDoc = doc },
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(doc.label.ifBlank { doc.docTypeEnum.defaultTitle }, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                                    Text("${doc.fileName} • ${BusinessDocumentHelper.formatFileSize(doc.fileSizeBytes)}", style = MaterialTheme.typography.bodySmall)
                                                }
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    TextButton(onClick = { previewDoc = doc }) { Text("View") }
                                                    if (doc.contentBase64.isNotBlank()) {
                                                        IconButton(
                                                            onClick = {
                                                                pendingDownloadDoc = doc
                                                                saveDocLauncher.launch(doc.fileName.ifBlank { "document" })
                                                            },
                                                            modifier = Modifier.testTag("admin_download_doc_${doc.docType.lowercase()}")
                                                        ) {
                                                            Icon(Icons.Default.Download, contentDescription = "Download ${doc.fileName}", modifier = Modifier.size(18.dp))
                                                        }
                                                    }
                                                }
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                FilterChip(
                                                    selected = doc.verificationStatus == "VERIFIED",
                                                    onClick = { onReviewDocument(doc.id, "VERIFIED", "") },
                                                    label = { Text("Verify") }
                                                )
                                                FilterChip(
                                                    selected = doc.verificationStatus == "CORRECTION_NEEDED",
                                                    onClick = { onReviewDocument(doc.id, "CORRECTION_NEEDED", "Please upload a clearer / valid copy.") },
                                                    label = { Text("Flag Issue") }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Text("Application Decision Status", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AccessStatus.entries.forEach { st ->
                        val label = when (st) {
                            AccessStatus.ACTION_REQUIRED -> "Request Docs"
                            else -> st.name
                        }
                        FilterChip(
                            selected = status == st,
                            onClick = { status = st },
                            label = { Text(label) },
                            modifier = Modifier.testTag("admin_status_chip_${st.name.lowercase()}")
                        )
                    }
                }

                Text("Dashboard Role", style = MaterialTheme.typography.labelLarge)
                if (isCustomerAccount) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(
                            text = "Customer (Fixed — role cannot be changed)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(12.dp)
                        )
                    }
                } else {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(UserRole.DESIGNER, UserRole.CONTRACTOR, UserRole.SUPPLIER).forEach { r ->
                            FilterChip(selected = role == r, onClick = { role = r }, label = { Text(r.name) })
                        }
                    }
                }

                if (status == AccessStatus.REJECTED || status == AccessStatus.ACTION_REQUIRED) {
                    OutlinedTextField(
                        value = rejectionReason,
                        onValueChange = { rejectionReason = it },
                        label = {
                            Text(
                                if (status == AccessStatus.REJECTED) "Rejection Reason *"
                                else "Required Documents / Corrections *"
                            )
                        },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth().testTag("admin_rejection_reason_input")
                    )
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Admin Remarks") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth().testTag("admin_remarks_input")
                )
            }
        },
        confirmButton = {
            val requiresReason = (status == AccessStatus.REJECTED || status == AccessStatus.ACTION_REQUIRED) &&
                rejectionReason.trim().isBlank() && note.trim().isBlank()
            Button(
                onClick = { onSave(status, if (isCustomerAccount) UserRole.CUSTOMER else role, note, rejectionReason) },
                enabled = !isBusy && !requiresReason,
                modifier = Modifier.testTag("admin_apply_decision_button")
            ) {
                Text("Apply")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

    if (previewDoc != null) {
        BusinessDocumentPreviewDialog(
            document = previewDoc!!,
            onDismiss = { previewDoc = null }
        )
    }
}

@Composable
private fun AdminTicketDialog(
    ticket: SupportTicket,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (TicketStatus, String) -> Unit
) {
    var status by remember { mutableStateOf(ticket.statusEnum) }
    var reply by remember { mutableStateOf(ticket.adminReply) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Support Ticket", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(ticket.subject, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(ticket.message, style = MaterialTheme.typography.bodySmall)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TicketStatus.entries.forEach { st ->
                        FilterChip(selected = status == st, onClick = { status = st }, label = { Text(st.label) })
                    }
                }
                OutlinedTextField(
                    value = reply,
                    onValueChange = { reply = it },
                    label = { Text("Admin Reply") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(status, reply) }, enabled = !isBusy) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AdminEditSupplierDeliveryDialog(
    provider: ProviderListing,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (deliveryCharge: Double, freeDeliveryAbove: Double, dispatchAddress: String) -> Unit
) {
    var deliveryChargeText by remember(provider.id) {
        mutableStateOf(if (provider.deliveryCharge > 0.0) provider.deliveryCharge.toLong().toString() else "0")
    }
    var freeAboveText by remember(provider.id) {
        mutableStateOf(if (provider.freeDeliveryAbove > 0.0) provider.freeDeliveryAbove.toLong().toString() else "0")
    }
    var dispatchAddress by remember(provider.id) { mutableStateOf(provider.dispatchAddress) }

    val parsedCharge = deliveryChargeText.toDoubleOrNull()
    val parsedFreeAbove = freeAboveText.toDoubleOrNull() ?: 0.0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Configure Supplier Delivery", fontWeight = FontWeight.Bold)
                Text(provider.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = deliveryChargeText,
                    onValueChange = { raw -> deliveryChargeText = raw.filter { it.isDigit() || it == '.' }.take(8) },
                    label = { Text("Delivery Charge (₹) *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("admin_delivery_charge_input")
                )
                OutlinedTextField(
                    value = freeAboveText,
                    onValueChange = { raw -> freeAboveText = raw.filter { it.isDigit() || it == '.' }.take(10) },
                    label = { Text("Free Delivery Above (₹, 0 = Always Charge)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("admin_free_delivery_above_input")
                )
                OutlinedTextField(
                    value = dispatchAddress,
                    onValueChange = { dispatchAddress = it },
                    label = { Text("Dispatch / Pickup Address") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(parsedCharge ?: 0.0, parsedFreeAbove, dispatchAddress)
                },
                enabled = !isBusy && parsedCharge != null && parsedCharge >= 0.0,
                modifier = Modifier.testTag("admin_save_delivery_button")
            ) {
                Text("Save Delivery Rules")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
