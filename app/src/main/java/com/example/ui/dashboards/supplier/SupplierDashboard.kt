package com.example.ui.dashboards.supplier

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.LowStockEvaluator
import com.example.core.MaterialImageManager
import com.example.core.StockAlertStatus
import com.example.core.UiState
import com.example.data.model.*
import com.example.ui.components.*
import com.example.ui.dashboards.designer.SendProviderQuotationDialog
import com.example.ui.dashboards.provider.EditSupplierStoreDialog
import com.example.ui.theme.*
import com.example.viewmodel.ProviderDashboardViewModel
import com.example.viewmodel.UserSessionViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SupplierTab(val label: String, val icon: ImageVector) {
    OVERVIEW("Overview", Icons.Default.Dashboard),
    CATALOG("Catalog", Icons.Default.Inventory2),
    ENQUIRIES("Enquiries", Icons.Default.Inbox),
    ORDERS("Orders", Icons.Default.LocalShipping),
    STORE("Store", Icons.Default.Store)
}

@Composable
fun SupplierDashboard(
    uid: String,
    userAccount: UserAccount,
    currentTheme: ThemeMode,
    onThemeSelected: (ThemeMode) -> Unit,
    sessionViewModel: UserSessionViewModel,
    onSignOut: () -> Unit
) {
    val vm: ProviderDashboardViewModel = viewModel(
        key = "supplier_$uid",
        factory = ProviderDashboardViewModel.factory(uid, UserRole.SUPPLIER)
    )

    val listingState by vm.providerListingState.collectAsStateWithLifecycle()
    val materialsState by vm.materialsState.collectAsStateWithLifecycle()
    val requestsState by vm.requestsState.collectAsStateWithLifecycle()
    val quotationsState by vm.quotationsState.collectAsStateWithLifecycle()
    val materialOrdersState by vm.materialOrdersState.collectAsStateWithLifecycle()
    val paymentsState by vm.paymentsState.collectAsStateWithLifecycle()
    val notificationsState by vm.notificationsState.collectAsStateWithLifecycle()
    val ticketsState by vm.ticketsState.collectAsStateWithLifecycle()
    val complaintsState by vm.complaintsState.collectAsStateWithLifecycle()
    val settlementsState by vm.settlementsState.collectAsStateWithLifecycle()
    val feedback by vm.feedbackMessage.collectAsStateWithLifecycle()
    val materialSaveError by vm.materialSaveError.collectAsStateWithLifecycle()
    val isUploadingMaterialImage by vm.isUploadingMaterialImage.collectAsStateWithLifecycle()
    val isBusy by vm.isBusy.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var currentTab by remember { mutableStateOf(SupplierTab.OVERVIEW) }
    var ordersSegment by remember { mutableIntStateOf(0) } // 0=Orders, 1=Complaints, 2=Settlements
    var editingMaterial by remember { mutableStateOf<MaterialItem?>(null) }
    var showAddMaterial by remember { mutableStateOf(false) }
    var quoteTargetRequest by remember { mutableStateOf<ServiceRequest?>(null) }
    var inspectingOrder by remember { mutableStateOf<MaterialOrder?>(null) }
    var updatingOrder by remember { mutableStateOf<MaterialOrder?>(null) }
    var respondingComplaint by remember { mutableStateOf<ComplaintRecord?>(null) }
    var showNotifications by remember { mutableStateOf(false) }
    var showPayments by remember { mutableStateOf(false) }
    var showSupport by remember { mutableStateOf(false) }
    var showEditStore by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(feedback) {
        feedback?.let { snackbarHostState.showSnackbar(it); vm.clearFeedback() }
    }

    val materials = (materialsState as? UiState.Success)?.data ?: emptyList()
    val lowStockAlerts = remember(materials) { LowStockEvaluator.alertItems(materials) }
    val requests = (requestsState as? UiState.Success)?.data ?: emptyList()
    val quotations = (quotationsState as? UiState.Success)?.data ?: emptyList()
    val materialOrders = (materialOrdersState as? UiState.Success)?.data ?: emptyList()
    val payments = (paymentsState as? UiState.Success)?.data ?: emptyList()
    val notifications = (notificationsState as? UiState.Success)?.data ?: emptyList()
    val tickets = (ticketsState as? UiState.Success)?.data ?: emptyList()
    val complaints = (complaintsState as? UiState.Success)?.data ?: emptyList()
    val settlements = (settlementsState as? UiState.Success)?.data ?: emptyList()
    val listing = (listingState as? UiState.Success)?.data
    val unread = notifications.count { !it.read }
    val activeOrdersCount = materialOrders.count { it.orderStatusEnum != OrderStatus.DELIVERED }
    val openComplaintsCount = complaints.count {
        it.statusEnum == ComplaintStatus.OPEN || it.statusEnum == ComplaintStatus.IN_PROGRESS
    }

    val storeName = listing?.name ?: userAccount.businessName.ifBlank { userAccount.fullName }
    val storeLoc = listing?.location ?: userAccount.location.ifBlank { userAccount.address }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(windowInsets = WindowInsets.navigationBars) {
                SupplierTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = {
                            if (tab == SupplierTab.ORDERS && activeOrdersCount > 0) {
                                BadgedBox(badge = { Badge { Text("$activeOrdersCount") } }) {
                                    Icon(tab.icon, contentDescription = tab.label)
                                }
                            } else {
                                Icon(tab.icon, contentDescription = tab.label)
                            }
                        },
                        label = { Text(tab.label, maxLines = 1) },
                        modifier = Modifier.testTag("supplier_nav_${tab.name.lowercase()}")
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (currentTab) {
                SupplierTab.OVERVIEW -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            SmartBuildBrandBadge(subtitle = "Material Supplier Hub")
                            IconButton(onClick = { showNotifications = true }) {
                                BadgedBox(badge = { if (unread > 0) Badge { Text("$unread") } }) {
                                    Icon(Icons.Default.Notifications, contentDescription = "Notifications")
                                }
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricStatCard("Catalog Items", "${materials.size}", Icons.Default.Inventory2, Modifier.weight(1f))
                            MetricStatCard("Pending Enquiries", "${requests.count { it.statusEnum == RequestStatus.PENDING }}", Icons.Default.Inbox, Modifier.weight(1f), PendingAmber)
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricStatCard("Paid Orders", "${materialOrders.size + quotations.count { it.statusEnum == QuotationStatus.PAID }}", Icons.Default.LocalShipping, Modifier.weight(1f), InfoBlue)
                            MetricStatCard(
                                label = "Sales",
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
                                label = "Low-Stock Alerts",
                                value = "${lowStockAlerts.size}",
                                icon = Icons.Default.WarningAmber,
                                modifier = Modifier.weight(1f),
                                accent = if (lowStockAlerts.isNotEmpty()) DangerCrimson else VerifiedEmerald,
                                onClick = { currentTab = SupplierTab.CATALOG }
                            )
                            MetricStatCard(
                                label = "Open Complaints",
                                value = "$openComplaintsCount",
                                icon = Icons.Default.ReportProblem,
                                modifier = Modifier.weight(1f),
                                accent = if (openComplaintsCount > 0) PendingAmber else VerifiedEmerald,
                                onClick = {
                                    ordersSegment = 1
                                    currentTab = SupplierTab.ORDERS
                                }
                            )
                        }
                    }
                    if (lowStockAlerts.isNotEmpty()) {
                        item {
                            SupplierLowStockAlertBanner(
                                alertItems = lowStockAlerts,
                                onAdjustStock = { editingMaterial = it }
                            )
                        }
                    }
                    item {
                        Button(onClick = { showAddMaterial = true }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Add Material Product")
                        }
                    }
                }

                SupplierTab.CATALOG -> Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 88.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item { SectionHeader("Material Catalog (${materials.size})", "+ Add", onActionClick = { showAddMaterial = true }) }
                        if (lowStockAlerts.isNotEmpty()) {
                            item {
                                SupplierLowStockAlertBanner(
                                    alertItems = lowStockAlerts,
                                    onAdjustStock = { editingMaterial = it }
                                )
                            }
                        }
                        if (materials.isEmpty()) {
                            item {
                                EmptyStateCard(
                                    Icons.Default.Inventory2,
                                    "No materials listed yet",
                                    "Add cement, steel, bricks, tiles, and other supplies for customers to discover.",
                                    "Add Product"
                                ) { showAddMaterial = true }
                            }
                        } else {
                            items(materials, key = { it.id }) { mat ->
                                val alertStatus = LowStockEvaluator.evaluate(mat)
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = when (alertStatus) {
                                            StockAlertStatus.OUT_OF_STOCK -> DangerCrimson.copy(alpha = 0.7f)
                                            StockAlertStatus.LOW_STOCK -> PendingAmber.copy(alpha = 0.7f)
                                            StockAlertStatus.HEALTHY -> MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                        }
                                    )
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            SmartBuildImage(
                                                imageSource = mat.imageUrl,
                                                contentDescription = "${mat.productName} photo",
                                                fallbackIcon = Icons.Default.Inventory2,
                                                modifier = Modifier
                                                    .size(64.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                            )
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                    Text(mat.productName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                                    when (alertStatus) {
                                                        StockAlertStatus.OUT_OF_STOCK -> StatusPill("Out of Stock", DangerCrimsonContainer, DangerCrimson)
                                                        StockAlertStatus.LOW_STOCK -> StatusPill("Low Stock: ${mat.stockQuantity}", PendingAmberContainer, PendingAmber)
                                                        StockAlertStatus.HEALTHY -> StatusPill("Stock: ${mat.stockQuantity}", VerifiedEmeraldContainer, VerifiedEmerald)
                                                    }
                                                }
                                                Text("${mat.categoryEnum.label} • ${formatInr(mat.price)} ${mat.unit}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                            }
                                        }
                                        Text(
                                            text = "Current: ${mat.stockQuantity} • Alert threshold: ${mat.minStockLevel}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (alertStatus == StockAlertStatus.HEALTHY) MaterialTheme.colorScheme.onSurfaceVariant else PendingAmber
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = buildString {
                                                    append("Min Qty: ${mat.effectiveMinOrderQty}")
                                                    if (mat.maxOrderQuantity > 0L) append(" • Max: ${mat.maxOrderQuantity}")
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (mat.bulkMinQuantity > 0L && mat.bulkDiscountPercent > 0.0) {
                                                StatusPill(
                                                    text = "${mat.bulkDiscountPercent.toInt()}% off ${mat.bulkMinQuantity}+",
                                                    containerColor = InfoBlueContainer,
                                                    contentColor = InfoBlue
                                                )
                                            }
                                        }
                                        if (mat.specifications.isNotBlank()) Text(mat.specifications, style = MaterialTheme.typography.bodySmall)
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = {
                                                    vm.clearMaterialSaveError()
                                                    editingMaterial = mat
                                                },
                                                enabled = !isBusy,
                                                modifier = Modifier.weight(1f)
                                            ) { Text("Edit") }
                                            TextButton(
                                                onClick = { vm.deleteMaterial(mat.id, mat.imageStoragePath) },
                                                enabled = !isBusy
                                            ) { Text("Delete", color = DangerCrimson) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    FloatingActionButton(
                        onClick = { showAddMaterial = true },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                        containerColor = MaterialTheme.colorScheme.primary
                    ) { Icon(Icons.Default.Add, contentDescription = "Add Material") }
                }

                SupplierTab.ENQUIRIES -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item { SectionHeader("Material Enquiries (${requests.size})") }
                    if (requests.isEmpty()) {
                        item { EmptyStateCard(Icons.Default.Inbox, "No enquiries yet", "Customer material quote enquiries appear here.") }
                    } else {
                        items(requests, key = { it.id }) { req ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(req.projectName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text(req.statusEnum.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Text("Client: ${req.customerName}", style = MaterialTheme.typography.bodySmall)
                                    if (req.materialItemsSummary.isNotBlank()) Text("Items: ${req.materialItemsSummary}", style = MaterialTheme.typography.labelMedium)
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

                SupplierTab.ORDERS -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = ordersSegment == 0,
                                onClick = { ordersSegment = 0 },
                                label = { Text("Orders (${materialOrders.size})") },
                                modifier = Modifier.testTag("supplier_segment_orders")
                            )
                            FilterChip(
                                selected = ordersSegment == 1,
                                onClick = { ordersSegment = 1 },
                                label = { Text("Complaints ($openComplaintsCount/${complaints.size})") },
                                modifier = Modifier.testTag("supplier_segment_complaints")
                            )
                            FilterChip(
                                selected = ordersSegment == 2,
                                onClick = { ordersSegment = 2 },
                                label = { Text("Settlements (${settlements.size})") },
                                modifier = Modifier.testTag("supplier_segment_settlements")
                            )
                        }
                    }

                    when (ordersSegment) {
                        0 -> {
                            item { SectionHeader("Incoming Paid Material Orders (${materialOrders.size})") }
                            if (materialOrders.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        Icons.Default.LocalShipping,
                                        "No paid material orders yet",
                                        "Customer material purchases verified via Razorpay Test Mode appear here for dispatch and 5-stage tracking."
                                    )
                                }
                            } else {
                                items(materialOrders, key = { "sup_ord_${it.id}" }) { order ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(
                                            width = 1.dp,
                                            color = if (order.orderStatusEnum == OrderStatus.PAYMENT_CONFIRMED) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                        )
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(order.orderNumber, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                    Text("Customer: ${order.customerName}", style = MaterialTheme.typography.bodySmall)
                                                }
                                                OrderStatusPill(order.orderStatusEnum)
                                            }
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = "Total Paid: ${formatInr(order.totalAmount)} (incl. GST)",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                                StatusPill(order.paymentStatusEnum.label, VerifiedEmeraldContainer, VerifiedEmerald)
                                            }
                                            Text(
                                                text = order.items.joinToString("; ") { "${it.productName} x${it.quantity}" },
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            Text("Delivery: ${order.deliveryAddress}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            if (order.estimatedDeliveryDate.isNotBlank() || order.trackingId.isNotBlank()) {
                                                Text(
                                                    text = "ETA: ${order.estimatedDeliveryDate.ifBlank { "TBD" }} • Tracking: ${order.trackingId.ifBlank { "Pending" }}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = VerifiedEmerald
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedButton(
                                                    onClick = { inspectingOrder = order },
                                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                                                ) {
                                                    Text("Details")
                                                }
                                                Button(
                                                    onClick = { updatingOrder = order },
                                                    enabled = !isBusy,
                                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("supplier_update_order_${order.id}")
                                                ) {
                                                    Text("Update Status")
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (quotations.isNotEmpty()) {
                                item {
                                    Spacer(Modifier.height(6.dp))
                                    SectionHeader("Quotation History (${quotations.size})")
                                }
                                items(quotations, key = { "sup_q_${it.id}" }) { q ->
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
                                            Text(q.description, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            item { SectionHeader("Customer Complaints (${complaints.size})") }
                            if (complaints.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        Icons.Default.ReportProblem,
                                        "No order complaints",
                                        "Customer complaints related to your material orders appear here for resolution."
                                    )
                                }
                            } else {
                                items(complaints, key = { "sup_cmp_${it.id}" }) { complaint ->
                                    ComplaintCard(
                                        complaint = complaint,
                                        showRespondAction = true,
                                        onRespond = { respondingComplaint = complaint }
                                    )
                                }
                            }
                        }

                        else -> {
                            item { SectionHeader("Supplier Payout Settlements (${settlements.size})") }
                            if (settlements.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        Icons.Default.AccountBalance,
                                        "No settlement records yet",
                                        "Verified order payouts, platform commissions, and UTR settlement references appear here."
                                    )
                                }
                            } else {
                                items(settlements, key = { "sup_stl_${it.id}" }) { stl ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Text("Order: ${stl.orderId}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                SettlementStatusPill(stl.settlementStatusEnum)
                                            }
                                            Text(
                                                text = "Order Amount: ${formatInr(stl.orderAmount)} • Platform Fee: ${formatInr(stl.platformCommission)}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "Supplier Payable: ${formatInr(stl.supplierPayableAmount)}",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = VerifiedEmerald,
                                                fontWeight = FontWeight.Bold
                                            )
                                            if (stl.razorpayPaymentId.isNotBlank()) {
                                                Text("Razorpay ID: ${stl.razorpayPaymentId}", style = MaterialTheme.typography.labelSmall)
                                            }
                                            if (stl.settlementReferenceId.isNotBlank() || stl.settlementDate.isNotBlank()) {
                                                Text(
                                                    text = "UTR/Ref: ${stl.settlementReferenceId.ifBlank { "Pending" }} • Date: ${stl.settlementDate.ifBlank { "Pending" }}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = InfoBlue
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SupplierTab.STORE -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item { Text("Supplier Store & Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Dispatch & Delivery Settings", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "Pickup / Dispatch Address: ${listing?.dispatchAddress?.ifBlank { null } ?: userAccount.businessAddress.ifBlank { "Not configured yet" }}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = buildString {
                                        val fee = listing?.deliveryCharge ?: 0.0
                                        val freeAbove = listing?.freeDeliveryAbove ?: 0.0
                                        append("Delivery Charge: ${if (fee > 0.0) formatInr(fee) else "Free"}")
                                        if (freeAbove > 0.0) append(" • Free above ${formatInr(freeAbove)}")
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Delivery charges are locked at checkout so customers cannot modify them.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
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
                                onClick = { showEditStore = true },
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("supplier_edit_store_button")
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Edit Dispatch Address & Delivery Fees")
                            }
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

    if (showAddMaterial || editingMaterial != null) {
        MaterialEditorDialog(
            existing = editingMaterial,
            isBusy = isBusy,
            isUploadingImage = isUploadingMaterialImage,
            saveError = materialSaveError,
            onClearError = { vm.clearMaterialSaveError() },
            onDismiss = {
                vm.clearMaterialSaveError()
                showAddMaterial = false
                editingMaterial = null
            },
            onSave = { cat, name, price, unit, stockQty, minStockLevel, minOrderQty, maxOrderQty, bulkMinQty, bulkDiscountPct, available, specs, selectedImageUri, removeExistingImage ->
                vm.saveMaterial(
                    appContext = context.applicationContext,
                    existing = editingMaterial,
                    supplierName = storeName,
                    supplierLocation = storeLoc,
                    category = cat,
                    productName = name,
                    price = price,
                    unit = unit,
                    stockQuantity = stockQty,
                    available = available,
                    specifications = specs,
                    minStockLevel = minStockLevel,
                    minOrderQuantity = minOrderQty,
                    maxOrderQuantity = maxOrderQty,
                    bulkMinQuantity = bulkMinQty,
                    bulkDiscountPercent = bulkDiscountPct,
                    selectedImageUri = selectedImageUri,
                    removeExistingImage = removeExistingImage
                ) { ok ->
                    if (ok) {
                        showAddMaterial = false
                        editingMaterial = null
                    }
                }
            }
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
                    actorName = storeName,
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
            title = "Supplier Payment Receipts",
            subtitle = "Verified Order Settlements",
            payments = payments,
            emptyMessage = "No verified order payments received yet.",
            showRazorpayLinkButton = false,
            onDismiss = { showPayments = false }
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

    if (showEditStore) {
        EditSupplierStoreDialog(
            listing = listing,
            userAccount = userAccount,
            isBusy = isBusy,
            onDismiss = { showEditStore = false },
            onSave = { name, loc, spec, exp, price, bio, dispatchAddr, phone, email, deliveryCharge, freeAbove ->
                vm.saveProviderListing(
                    name = name,
                    location = loc,
                    specialization = spec,
                    services = listOf("Bulk Supply", "Site Delivery"),
                    experienceYears = exp,
                    startingPrice = price,
                    bio = bio,
                    businessAddress = dispatchAddr,
                    contactPhone = phone,
                    contactEmail = email,
                    deliveryCharge = deliveryCharge,
                    freeDeliveryAbove = freeAbove,
                    dispatchAddress = dispatchAddr
                )
                sessionViewModel.updateProfile(userAccount.fullName, phone, dispatchAddr, name, spec, loc, exp, price, bio)
                showEditStore = false
            }
        )
    }
}

@Composable
private fun SupplierLowStockAlertBanner(
    alertItems: List<MaterialItem>,
    onAdjustStock: (MaterialItem) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = DangerCrimsonContainer.copy(alpha = 0.5f)),
        border = BorderStroke(1.dp, DangerCrimson.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth().testTag("supplier_low_stock_banner")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.WarningAmber, contentDescription = null, tint = DangerCrimson)
                Text(
                    text = "Low-Stock Alerts (${alertItems.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = DangerCrimson
                )
            }
            alertItems.forEach { item ->
                val status = LowStockEvaluator.evaluate(item)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.productName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Current: ${item.stockQuantity} • Minimum: ${item.minStockLevel} (${status.label})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { onAdjustStock(item) }) { Text("Restock") }
                }
            }
        }
    }
}

@Composable
private fun MaterialEditorDialog(
    existing: MaterialItem?,
    isBusy: Boolean,
    isUploadingImage: Boolean = false,
    saveError: String? = null,
    onClearError: () -> Unit = {},
    onDismiss: () -> Unit,
    onSave: (
        category: MaterialCategory,
        productName: String,
        price: Double,
        unit: String,
        stockQuantity: Long,
        minStockLevel: Long,
        minOrderQuantity: Long,
        maxOrderQuantity: Long,
        bulkMinQuantity: Long,
        bulkDiscountPercent: Double,
        available: Boolean,
        specifications: String,
        selectedImageUri: Uri?,
        removeExistingImage: Boolean
    ) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var category by remember(existing?.id) { mutableStateOf(existing?.categoryEnum ?: MaterialCategory.CEMENT) }
    var productName by remember(existing?.id) { mutableStateOf(existing?.productName ?: "") }
    var price by remember(existing?.id) { mutableStateOf(existing?.price?.toLong()?.toString() ?: "") }
    var unit by remember(existing?.id) { mutableStateOf(existing?.unit ?: "per bag") }
    var stockQty by remember(existing?.id) { mutableStateOf((existing?.stockQuantity ?: 500L).toString()) }
    var minStockLevel by remember(existing?.id) { mutableStateOf((existing?.minStockLevel ?: 20L).toString()) }
    var minOrderQty by remember(existing?.id) { mutableStateOf((existing?.effectiveMinOrderQty ?: 1L).toString()) }
    var maxOrderQty by remember(existing?.id) { mutableStateOf((existing?.maxOrderQuantity ?: 0L).toString()) }
    var bulkMinQty by remember(existing?.id) { mutableStateOf((existing?.bulkMinQuantity ?: 0L).toString()) }
    var bulkDiscountPct by remember(existing?.id) {
        mutableStateOf(
            if ((existing?.bulkDiscountPercent ?: 0.0) > 0.0) existing!!.bulkDiscountPercent.toString() else "0"
        )
    }
    var available by remember(existing?.id) { mutableStateOf(existing?.available ?: true) }
    var specs by remember(existing?.id) { mutableStateOf(existing?.specifications ?: "") }

    var pendingImageUri by remember(existing?.id) { mutableStateOf<Uri?>(null) }
    var removeExistingImage by remember(existing?.id) { mutableStateOf(false) }
    var localImageError by remember(existing?.id) { mutableStateOf<String?>(null) }
    var validatingImage by remember { mutableStateOf(false) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    val validatePickedUri: (Uri) -> Unit = { uri ->
        onClearError()
        localImageError = null
        scope.launch {
            validatingImage = true
            val check = withContext(Dispatchers.IO) {
                MaterialImageManager.validateAndPrepareUri(context, uri)
            }
            validatingImage = false
            check.onSuccess {
                pendingImageUri = uri
                removeExistingImage = false
                localImageError = null
            }.onFailure { err ->
                localImageError = err.message ?: "Selected image is invalid."
            }
        }
    }

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) validatePickedUri(uri)
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { captured ->
        val capturedUri = pendingCameraUri
        if (captured && capturedUri != null) {
            validatePickedUri(capturedUri)
        }
    }

    val launchCamera: () -> Unit = {
        onClearError()
        localImageError = null
        try {
            val outUri = MaterialImageManager.createCameraCaptureUri(context)
            pendingCameraUri = outUri
            takePictureLauncher.launch(outUri)
        } catch (e: Exception) {
            localImageError = e.message ?: "Unable to launch device camera."
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCamera()
        } else {
            localImageError = "Camera permission denied. Allow camera access or choose a photo from Gallery."
        }
    }

    val effectivePreviewSource = remember(pendingImageUri, removeExistingImage, existing?.imageUrl) {
        when {
            pendingImageUri != null -> pendingImageUri.toString()
            removeExistingImage -> ""
            else -> existing?.imageUrl.orEmpty()
        }
    }
    val hasAnyImage = effectivePreviewSource.isNotBlank()

    val p = price.toDoubleOrNull() ?: -1.0
    val stock = stockQty.toLongOrNull() ?: -1L
    val minStockVal = minStockLevel.toLongOrNull() ?: 10L
    val minQtyVal = minOrderQty.toLongOrNull() ?: 0L
    val maxQtyVal = maxOrderQty.toLongOrNull() ?: 0L
    val bulkMinVal = bulkMinQty.toLongOrNull() ?: 0L
    val bulkDiscountVal = bulkDiscountPct.toDoubleOrNull() ?: 0.0
    val validationError = when {
        minQtyVal < 1L -> "Minimum order quantity must be at least 1."
        maxQtyVal > 0L && maxQtyVal < minQtyVal -> "Max order limit must be 0 (unlimited) or >= Min Order Qty."
        bulkDiscountVal < 0.0 || bulkDiscountVal > 50.0 -> "Bulk discount must be between 0% and 50%."
        bulkDiscountVal > 0.0 && bulkMinVal < minQtyVal -> "Bulk threshold quantity should be >= Min Order Qty."
        else -> null
    }
    val displayedError = localImageError ?: saveError

    AlertDialog(
        onDismissRequest = { if (!isBusy && !validatingImage) onDismiss() },
        title = { Text(if (existing == null) "Add Material" else "Edit Material", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 470.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Product Photograph (JPG, PNG, WebP • Max 5 MB)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SmartBuildImage(
                        imageSource = effectivePreviewSource,
                        contentDescription = "Selected product photograph",
                        fallbackIcon = Icons.Default.Inventory2,
                        modifier = Modifier
                            .size(84.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            enabled = !isBusy && !validatingImage,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("pick_material_gallery_button")
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (hasAnyImage) "Replace Photo" else "Choose Gallery", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                if (granted) launchCamera() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            },
                            enabled = !isBusy && !validatingImage,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("pick_material_camera_button")
                        ) {
                            Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Take Photo", maxLines = 1)
                        }
                        if (hasAnyImage) {
                            TextButton(
                                onClick = {
                                    onClearError()
                                    localImageError = null
                                    pendingImageUri = null
                                    removeExistingImage = true
                                },
                                enabled = !isBusy && !validatingImage,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("remove_material_image_button")
                            ) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = DangerCrimson, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Remove Photo", color = DangerCrimson)
                            }
                        }
                    }
                }
                if (validatingImage || isUploadingImage) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = if (validatingImage) "Validating selected photo..." else "Saving product photograph...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (!displayedError.isNullOrBlank()) {
                    Surface(
                        color = DangerCrimsonContainer.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, DangerCrimson.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = displayedError,
                            style = MaterialTheme.typography.labelSmall,
                            color = DangerCrimson,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MaterialCategory.entries.forEach { cat ->
                        FilterChip(selected = category == cat, onClick = { category = cat }, label = { Text(cat.label) })
                    }
                }
                OutlinedTextField(value = productName, onValueChange = { productName = it }, label = { Text("Product Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = price, onValueChange = { price = it.filter { c -> c.isDigit() } }, label = { Text("Price (₹) *") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = unit, onValueChange = { unit = it }, label = { Text("Unit *") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = stockQty,
                        onValueChange = { stockQty = it.filter { c -> c.isDigit() } },
                        label = { Text("Available Stock *") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("supplier_stock_input")
                    )
                    OutlinedTextField(
                        value = minStockLevel,
                        onValueChange = { minStockLevel = it.filter { c -> c.isDigit() } },
                        label = { Text("Low-Stock Alert At") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("supplier_min_stock_input")
                    )
                }
                Text("Bulk & Order Limits", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = minOrderQty,
                        onValueChange = { minOrderQty = it.filter { c -> c.isDigit() } },
                        label = { Text("Min Order Qty *") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("supplier_moq_input")
                    )
                    OutlinedTextField(
                        value = maxOrderQty,
                        onValueChange = { maxOrderQty = it.filter { c -> c.isDigit() } },
                        label = { Text("Max Limit (0=None)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("supplier_max_order_input")
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = bulkMinQty,
                        onValueChange = { bulkMinQty = it.filter { c -> c.isDigit() } },
                        label = { Text("Bulk Tier Qty") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = bulkDiscountPct,
                        onValueChange = { bulkDiscountPct = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Discount % (0-50)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (validationError != null) {
                    Text(validationError, style = MaterialTheme.typography.bodySmall, color = DangerCrimson)
                }
                OutlinedTextField(value = specs, onValueChange = { specs = it }, label = { Text("Specifications") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Available for Order")
                    Switch(checked = available, onCheckedChange = { available = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    localImageError = null
                    onSave(
                        category,
                        productName,
                        p,
                        unit,
                        stock,
                        minStockVal.coerceAtLeast(0L),
                        minQtyVal,
                        maxQtyVal,
                        bulkMinVal,
                        bulkDiscountVal,
                        available,
                        specs,
                        pendingImageUri,
                        removeExistingImage
                    )
                },
                enabled = productName.trim().length >= 2 &&
                    p >= 0.0 &&
                    stock >= 0L &&
                    unit.trim().isNotBlank() &&
                    validationError == null &&
                    !validatingImage &&
                    !isBusy,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_material_button")
            ) {
                Text(
                    when {
                        isUploadingImage -> "Uploading..."
                        saveError != null -> "Retry Save"
                        else -> "Save"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy && !validatingImage) { Text("Cancel") }
        }
    )
}
