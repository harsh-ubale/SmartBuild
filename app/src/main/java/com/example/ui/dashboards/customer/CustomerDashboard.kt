package com.example.ui.dashboards.customer

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.PaymentCallbackBus
import com.example.R
import com.example.core.UiState
import com.example.data.model.*
import com.example.data.remote.BackendTargetProfile
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.CustomerDashboardViewModel
import com.example.viewmodel.UserSessionViewModel

private enum class CustomerTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.Home),
    PROJECTS("Projects", Icons.Default.Apartment),
    EXPLORE("Explore", Icons.Default.Explore),
    AI("AI", Icons.Default.AutoAwesome),
    PROFILE("Profile", Icons.Default.Person)
}

private data class ComplaintTarget(
    val targetUid: String,
    val targetName: String,
    val targetRole: UserRole,
    val orderId: String = "",
    val projectId: String = "",
    val referenceLabel: String = ""
)

@Composable
fun CustomerDashboard(
    uid: String,
    userAccount: UserAccount,
    currentTheme: ThemeMode,
    onThemeSelected: (ThemeMode) -> Unit,
    sessionViewModel: UserSessionViewModel,
    onSignOut: () -> Unit
) {
    val vm: CustomerDashboardViewModel = viewModel(
        key = "customer_$uid",
        factory = CustomerDashboardViewModel.factory(uid)
    )

    val projectsState by vm.projectsState.collectAsStateWithLifecycle()
    val providersState by vm.providersState.collectAsStateWithLifecycle()
    val materialsState by vm.materialsState.collectAsStateWithLifecycle()
    val requestsState by vm.requestsState.collectAsStateWithLifecycle()
    val quotationsState by vm.quotationsState.collectAsStateWithLifecycle()
    val paymentsState by vm.paymentsState.collectAsStateWithLifecycle()
    val materialOrdersState by vm.materialOrdersState.collectAsStateWithLifecycle()
    val notificationsState by vm.notificationsState.collectAsStateWithLifecycle()
    val ticketsState by vm.ticketsState.collectAsStateWithLifecycle()
    val installmentPlansState by vm.installmentPlansState.collectAsStateWithLifecycle()
    val pendingCheckoutsState by vm.pendingCheckoutsState.collectAsStateWithLifecycle()
    val deliveryAddressesState by vm.deliveryAddressesState.collectAsStateWithLifecycle()
    val portfolioProjectsState by vm.portfolioProjectsState.collectAsStateWithLifecycle()
    val reviewsState by vm.reviewsState.collectAsStateWithLifecycle()
    val complaintsState by vm.complaintsState.collectAsStateWithLifecycle()
    val conversationsState by vm.conversationsState.collectAsStateWithLifecycle()
    val selectedTabIndex by vm.selectedTabIndex.collectAsStateWithLifecycle()
    val persistedProjectId by vm.selectedProjectId.collectAsStateWithLifecycle()
    val cart by vm.materialRequirementCart.collectAsStateWithLifecycle()
    val activeQrCheckout by vm.activeQrCheckout.collectAsStateWithLifecycle()
    val latestOrderResult by vm.latestOrderResult.collectAsStateWithLifecycle()
    val feedback by vm.feedbackMessage.collectAsStateWithLifecycle()
    val latestPayment by vm.latestPaymentResult.collectAsStateWithLifecycle()
    val isBusy by vm.isBusy.collectAsStateWithLifecycle()
    val isDemoProcessing by vm.isDemoProcessing.collectAsStateWithLifecycle()
    val isSyncingPayments by vm.isSyncingPayments.collectAsStateWithLifecycle()
    val isBackendUnreachable by vm.isBackendUnreachable.collectAsStateWithLifecycle()
    val activeBackendUrl by vm.activeBackendUrl.collectAsStateWithLifecycle()
    val aiMessages by vm.aiMessages.collectAsStateWithLifecycle()
    val isAiGenerating by vm.isAiGenerating.collectAsStateWithLifecycle()
    val deepLinkPayload by PaymentCallbackBus.latestCallback.collectAsStateWithLifecycle()

    val currentTab = CustomerTab.entries.getOrElse(selectedTabIndex) { CustomerTab.HOME }
    val selectedProjectId = persistedProjectId.takeIf { it.isNotBlank() }
    val exploreSegment by vm.selectedExploreSegment.collectAsStateWithLifecycle() // 0=Designers, 1=Contractors, 2=Materials
    var showCreateProject by remember { mutableStateOf(false) }
    var showQuotationsModal by remember { mutableStateOf(false) }
    var showPaymentsModal by remember { mutableStateOf(false) }
    var showOrdersModal by remember { mutableStateOf(false) }
    var showNotificationsModal by remember { mutableStateOf(false) }
    var showSupportModal by remember { mutableStateOf(false) }
    var showEditProfileModal by remember { mutableStateOf(false) }
    var showAddressesModal by remember { mutableStateOf(false) }
    var showMessagesModal by remember { mutableStateOf(false) }
    var showComplaintsModal by remember { mutableStateOf(false) }
    var activeChatThread by remember { mutableStateOf<ConversationThread?>(null) }
    var complaintTarget by remember { mutableStateOf<ComplaintTarget?>(null) }
    var inspectingOrder by remember { mutableStateOf<MaterialOrder?>(null) }
    var lastAttemptedQuotation by remember { mutableStateOf<Quotation?>(null) }
    var contractorPaymentOptionsTarget by remember { mutableStateOf<Quotation?>(null) }

    fun navigateToExplore(segment: Int) {
        vm.selectProjectId("")
        showCreateProject = false
        showQuotationsModal = false
        showPaymentsModal = false
        showOrdersModal = false
        showNotificationsModal = false
        showSupportModal = false
        showEditProfileModal = false
        showAddressesModal = false
        showMessagesModal = false
        showComplaintsModal = false
        vm.selectExploreSegment(segment)
        vm.selectTab(CustomerTab.EXPLORE.ordinal)
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(feedback) {
        feedback?.let {
            snackbarHostState.showSnackbar(it)
            vm.clearFeedback()
        }
    }

    LaunchedEffect(uid) {
        vm.syncPendingPayments(userAccount.fullName, silentIfNone = true)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.onAppResumeSyncActiveCheckout(userAccount.fullName)
    }

    LaunchedEffect(deepLinkPayload) {
        val payload = deepLinkPayload ?: return@LaunchedEffect
        vm.onAppResumeSyncActiveCheckout(
            customerName = userAccount.fullName,
            deepLinkPaymentId = payload.razorpayPaymentId,
            deepLinkOrderId = payload.razorpayOrderId,
            deepLinkPaymentLinkId = payload.razorpayPaymentLinkId,
            deepLinkPaymentLinkReferenceId = payload.razorpayPaymentLinkReferenceId,
            deepLinkPaymentLinkStatus = payload.razorpayPaymentLinkStatus,
            deepLinkSignature = payload.razorpaySignature,
            deepLinkStatus = payload.status,
            deepLinkSmartBuildOrderId = payload.smartBuildOrderId,
            deepLinkErrorCode = payload.errorCode,
            deepLinkErrorDescription = payload.errorDescription
        )
        PaymentCallbackBus.consume()
    }

    val projects = (projectsState as? UiState.Success)?.data ?: emptyList()
    val providers = (providersState as? UiState.Success)?.data ?: emptyList()
    val requests = (requestsState as? UiState.Success)?.data ?: emptyList()
    val quotations = (quotationsState as? UiState.Success)?.data ?: emptyList()
    val installmentPlans = (installmentPlansState as? UiState.Success)?.data ?: emptyList()
    val plansByQuotation = remember(installmentPlans) { installmentPlans.associateBy { it.quotationId } }
    val pendingCheckouts = (pendingCheckoutsState as? UiState.Success)?.data ?: emptyList()
    val pendingCheckoutsCount = remember(pendingCheckouts) {
        pendingCheckouts.count { it.status == "PENDING" }
    }
    val payments = (paymentsState as? UiState.Success)?.data ?: emptyList()
    val materialOrders = (materialOrdersState as? UiState.Success)?.data ?: emptyList()
    val notifications = (notificationsState as? UiState.Success)?.data ?: emptyList()
    val tickets = (ticketsState as? UiState.Success)?.data ?: emptyList()
    val deliveryAddresses = (deliveryAddressesState as? UiState.Success)?.data ?: emptyList()
    val portfolioProjects = (portfolioProjectsState as? UiState.Success)?.data ?: emptyList()
    val reviews = (reviewsState as? UiState.Success)?.data ?: emptyList()
    val complaints = (complaintsState as? UiState.Success)?.data ?: emptyList()
    val conversations = (conversationsState as? UiState.Success)?.data ?: emptyList()
    val unreadNotifications = notifications.count { !it.read }
    val unreadMessages = conversations.sumOf { it.unreadByCustomer }

    fun handleQuotationPayClick(quote: Quotation) {
        lastAttemptedQuotation = quote
        if (quote.providerRole == UserRole.CONTRACTOR) {
            val existingPlan = plansByQuotation[quote.id]
            if (existingPlan != null) {
                val next = com.example.core.InstallmentCalculator.summarizePlan(existingPlan).nextPayable
                if (next != null) {
                    vm.startInstallmentQrCheckout(existingPlan, next.index)
                }
            } else {
                contractorPaymentOptionsTarget = quote
            }
        } else {
            vm.startQuotationQrCheckout(quote)
        }
    }

    if (selectedProjectId != null) {
        val currentProjectId = selectedProjectId
        val projectQuotes = remember(quotations, currentProjectId) {
            quotations.filter { it.projectId == currentProjectId }
        }
        BackHandler { vm.selectProjectId("") }
        Box(modifier = Modifier.fillMaxSize()) {
            CustomerProjectDetailScreen(
                projectId = currentProjectId,
                viewModel = vm,
                projectQuotations = projectQuotes,
                installmentPlansByQuotation = plansByQuotation,
                isBusy = isBusy,
                onBack = { vm.selectProjectId("") },
                onFindProviders = { segment -> navigateToExplore(segment) },
                onOpenQuotations = { showQuotationsModal = true },
                onAcceptQuotation = { vm.respondToQuotation(it, true) },
                onRejectQuotation = { vm.respondToQuotation(it, false) },
                onPayQuotation = { quote -> handleQuotationPayClick(quote) },
                onPayInstallment = { plan, inst ->
                    vm.startInstallmentQrCheckout(plan, inst.index)
                },
                onRaiseContractorComplaint = { proj ->
                    complaintTarget = ComplaintTarget(
                        targetUid = proj.selectedContractorUid,
                        targetName = proj.selectedContractorName.ifBlank { "Construction Company" },
                        targetRole = UserRole.CONTRACTOR,
                        projectId = proj.id,
                        referenceLabel = "Project: ${proj.name}"
                    )
                },
                onMessageContractor = { proj ->
                    val existingThread = conversations.firstOrNull { it.professionalUid == proj.selectedContractorUid }
                    if (existingThread != null) {
                        activeChatThread = existingThread
                    } else {
                        vm.sendMessageOrInquiry(
                            customerName = userAccount.fullName,
                            professionalUid = proj.selectedContractorUid,
                            professionalName = proj.selectedContractorName.ifBlank { "Construction Company" },
                            professionalRole = UserRole.CONTRACTOR,
                            text = "Hello, reaching out regarding project ${proj.name}.",
                            isInquiry = true,
                            relatedProjectId = proj.id
                        ) { showMessagesModal = true }
                    }
                }
            )
            if (contractorPaymentOptionsTarget != null) {
                ContractorPaymentOptionsDialog(
                    quotation = contractorPaymentOptionsTarget!!,
                    isBusy = isBusy,
                    onDismiss = { contractorPaymentOptionsTarget = null },
                    onPayFull = {
                        val target = contractorPaymentOptionsTarget!!
                        contractorPaymentOptionsTarget = null
                        vm.startQuotationQrCheckout(target)
                    },
                    onConfirmInstallmentPlan = { schedule ->
                        val target = contractorPaymentOptionsTarget!!
                        contractorPaymentOptionsTarget = null
                        vm.createAndPayInstallmentPlan(target, schedule, installmentIndexToPay = 1)
                    }
                )
            }
            if (activeQrCheckout != null) {
                RazorpayQrCheckoutDialog(
                    session = activeQrCheckout!!,
                    isBusy = isBusy,
                    isDemoBusy = isDemoProcessing,
                    onDismiss = {
                        vm.dismissQrCheckout()
                        if (latestOrderResult != null) {
                            inspectingOrder = latestOrderResult
                            vm.clearOrderResult()
                            vm.clearPaymentResult()
                        }
                    },
                    onExpired = vm::markQrCheckoutExpired,
                    onRegenerateQr = vm::regenerateExpiredQrCheckout,
                    onVerifyWithBackend = { vm.verifyActiveCheckoutWithBackend(userAccount.fullName) },
                    onRetryCheckout = vm::retryActiveCheckout,
                    onPollStatus = { vm.pollActiveQrStatusSilently(userAccount.fullName) },
                    isBackendUnreachable = isBackendUnreachable,
                    onSandboxPay = vm::launchSandboxPaymentCheckout,
                    onDemoPay = { vm.payNowDemo(userAccount.fullName) }
                )
            }
            if (complaintTarget != null) {
                RaiseComplaintDialog(
                    targetName = complaintTarget!!.targetName,
                    targetRole = complaintTarget!!.targetRole,
                    referenceLabel = complaintTarget!!.referenceLabel,
                    isBusy = isBusy,
                    onDismiss = { complaintTarget = null },
                    onSubmit = { subject, desc ->
                        val t = complaintTarget!!
                        vm.raiseComplaint(
                            customerName = userAccount.fullName,
                            targetUid = t.targetUid,
                            targetName = t.targetName,
                            targetRole = t.targetRole,
                            orderId = t.orderId,
                            projectId = t.projectId,
                            subject = subject,
                            description = desc
                        ) { ok -> if (ok) complaintTarget = null }
                    }
                )
            }
            if (activeChatThread != null) {
                val thread = activeChatThread!!
                ChatThreadDialog(
                    thread = thread,
                    currentUid = uid,
                    messagesFlow = remember(thread.id) { vm.observeConversationMessages(thread.id) },
                    isBusy = isBusy,
                    onMarkRead = { vm.markConversationRead(thread.id) },
                    onSendMessage = { text ->
                        vm.sendMessageOrInquiry(
                            customerName = userAccount.fullName,
                            professionalUid = thread.professionalUid,
                            professionalName = thread.professionalName,
                            professionalRole = UserRole.fromRaw(thread.professionalRole),
                            text = text,
                            isInquiry = false,
                            relatedProjectId = thread.relatedProjectId
                        )
                    },
                    onDismiss = { activeChatThread = null }
                )
            }
        }
        return
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(windowInsets = WindowInsets.navigationBars) {
                CustomerTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = {
                            vm.selectProjectId("")
                            vm.selectTab(tab.ordinal)
                        },
                        icon = {
                            Icon(tab.icon, contentDescription = tab.label)
                        },
                        label = { Text(tab.label, maxLines = 1) },
                        modifier = Modifier.testTag("customer_nav_${tab.name.lowercase()}")
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentTab) {
                CustomerTab.HOME -> CustomerHomeTab(
                    userAccount = userAccount,
                    projects = projects,
                    providers = providers,
                    quotations = quotations,
                    installmentPlansByQuotation = plansByQuotation,
                    requests = requests,
                    materialOrders = materialOrders,
                    pendingCheckoutsCount = pendingCheckoutsCount,
                    unreadMessages = unreadMessages,
                    complaintsCount = complaints.size,
                    isSyncingPayments = isSyncingPayments,
                    unreadAlerts = unreadNotifications,
                    onStartProject = { showCreateProject = true },
                    onFindDesigners = { navigateToExplore(0) },
                    onFindContractors = { navigateToExplore(1) },
                    onFindMaterials = { navigateToExplore(2) },
                    onViewQuotations = { showQuotationsModal = true },
                    onViewOrders = { showOrdersModal = true },
                    onInspectOrder = { inspectingOrder = it },
                    onViewPayments = { showPaymentsModal = true },
                    onOpenMessages = { showMessagesModal = true },
                    onOpenComplaints = { showComplaintsModal = true },
                    onSyncPayments = { vm.syncPendingPayments(userAccount.fullName) },
                    onPayQuotation = { quote -> handleQuotationPayClick(quote) },
                    onPayInstallment = { plan, inst -> vm.startInstallmentQrCheckout(plan, inst.index) },
                    onOpenAlerts = { showNotificationsModal = true },
                    onOpenProject = { vm.selectProjectId(it.id) }
                )

                CustomerTab.PROJECTS -> CustomerProjectsTab(
                    projectsState = projectsState,
                    onCreateProject = { showCreateProject = true },
                    onSelectProject = { vm.selectProjectId(it.id) }
                )

                CustomerTab.EXPLORE -> CustomerExploreTab(
                    selectedSegment = exploreSegment,
                    onSegmentChanged = vm::selectExploreSegment,
                    providersState = providersState,
                    materialsState = materialsState,
                    projects = projects,
                    cart = cart,
                    deliveryAddresses = deliveryAddresses,
                    portfolioProjects = portfolioProjects,
                    portfolioProjectsState = portfolioProjectsState,
                    reviews = reviews,
                    currentCustomerUid = uid,
                    customerName = userAccount.fullName,
                    customerPhone = userAccount.phone,
                    defaultDeliveryAddress = userAccount.address,
                    isBusy = isBusy,
                    onIncrementCart = vm::addOrIncrementMaterial,
                    onDecrementCart = vm::decrementMaterial,
                    onSetQuantity = vm::setMaterialQuantity,
                    onRemoveFromCart = vm::removeMaterialFromCart,
                    onSaveDeliveryAddress = vm::saveDeliveryAddress,
                    onDeleteDeliveryAddress = vm::deleteDeliveryAddress,
                    onSubmitReview = { proj, prov, rating, comment, onDone ->
                        vm.submitVerifiedReview(proj, prov, userAccount.fullName, rating, comment, onDone)
                    },
                    onSendInquiry = { provider, text, relatedProjId, onSent ->
                        vm.sendMessageOrInquiry(
                            customerName = userAccount.fullName,
                            professionalUid = provider.ownerUid,
                            professionalName = provider.name,
                            professionalRole = provider.providerRole,
                            text = text,
                            isInquiry = true,
                            relatedProjectId = relatedProjId,
                            onSent = onSent
                        )
                    },
                    onProceedToMaterialCheckout = { entries, deliveryAddress, project, notes ->
                        vm.startMaterialQrCheckout(entries, deliveryAddress, project, notes)
                    },
                    onSendRequest = { provider, project, reqs, matSummary, matSupplierUid ->
                        vm.sendServiceRequest(userAccount.fullName, provider, project, reqs, matSummary, matSupplierUid)
                    },
                    onStartProjectFirst = { showCreateProject = true }
                )

                CustomerTab.AI -> SmartBuildAiPanel(
                    title = "SmartBuild AI Advisor",
                    subtitle = "Fast Gemini analysis of your live projects & quotes",
                    quickPrompts = listOf(
                        "Analyze my project budget",
                        "Compare my pending quotes",
                        "Recommend verified architects",
                        "Estimate material prices"
                    ),
                    messages = aiMessages,
                    isGenerating = isAiGenerating,
                    onSendPrompt = { vm.askAi(it, userAccount) },
                    onClearChat = vm::clearAiChat
                )

                CustomerTab.PROFILE -> CustomerProfileTab(
                    userAccount = userAccount,
                    currentTheme = currentTheme,
                    quotationsCount = quotations.size,
                    ordersCount = materialOrders.size,
                    paymentsCount = payments.size,
                    addressesCount = deliveryAddresses.size,
                    unreadMessages = unreadMessages,
                    complaintsCount = complaints.size,
                    unreadNotifications = unreadNotifications,
                    onThemeSelected = onThemeSelected,
                    onEditProfile = { showEditProfileModal = true },
                    onOpenQuotations = { showQuotationsModal = true },
                    onOpenOrders = { showOrdersModal = true },
                    onOpenPayments = { showPaymentsModal = true },
                    onOpenAddresses = { showAddressesModal = true },
                    onOpenMessages = { showMessagesModal = true },
                    onOpenComplaints = { showComplaintsModal = true },
                    onOpenNotifications = { showNotificationsModal = true },
                    onOpenSupport = { showSupportModal = true },
                    onSignOut = onSignOut
                )
            }
        }
    }

    if (showCreateProject) {
        CreateProjectDialog(
            customerName = userAccount.fullName,
            isBusy = isBusy,
            onDismiss = { showCreateProject = false },
            onSubmit = { name, location, area, unit, type, floors, budget, style, date, reqs, imgUri ->
                vm.createProject(
                    customerName = userAccount.fullName,
                    name = name,
                    location = location,
                    plotArea = area,
                    areaUnit = unit,
                    propertyType = type,
                    floors = floors,
                    budget = budget,
                    preferredStyle = style,
                    expectedStartDate = date,
                    additionalRequirements = reqs,
                    referenceImageUri = imgUri
                ) {
                    showCreateProject = false
                }
            }
        )
    }

    if (showQuotationsModal) {
        QuotationsAndRequestsDialog(
            requests = requests,
            quotations = quotations,
            installmentPlansByQuotation = plansByQuotation,
            isBusy = isBusy,
            onDismiss = { showQuotationsModal = false },
            onAccept = { vm.respondToQuotation(it, true) },
            onReject = { vm.respondToQuotation(it, false) },
            onPay = { quote ->
                showQuotationsModal = false
                handleQuotationPayClick(quote)
            },
            onPayInstallment = { plan, inst ->
                showQuotationsModal = false
                vm.startInstallmentQrCheckout(plan, inst.index)
            }
        )
    }

    if (contractorPaymentOptionsTarget != null) {
        ContractorPaymentOptionsDialog(
            quotation = contractorPaymentOptionsTarget!!,
            isBusy = isBusy,
            onDismiss = { contractorPaymentOptionsTarget = null },
            onPayFull = {
                val target = contractorPaymentOptionsTarget!!
                contractorPaymentOptionsTarget = null
                vm.startQuotationQrCheckout(target)
            },
            onConfirmInstallmentPlan = { schedule ->
                val target = contractorPaymentOptionsTarget!!
                contractorPaymentOptionsTarget = null
                vm.createAndPayInstallmentPlan(target, schedule, installmentIndexToPay = 1)
            }
        )
    }

    if (activeQrCheckout != null) {
        RazorpayQrCheckoutDialog(
            session = activeQrCheckout!!,
            isBusy = isBusy,
            isDemoBusy = isDemoProcessing,
            onDismiss = {
                vm.dismissQrCheckout()
                if (latestOrderResult != null) {
                    inspectingOrder = latestOrderResult
                    vm.clearOrderResult()
                    vm.clearPaymentResult()
                }
            },
            onExpired = vm::markQrCheckoutExpired,
            onRegenerateQr = vm::regenerateExpiredQrCheckout,
            onVerifyWithBackend = { vm.verifyActiveCheckoutWithBackend(userAccount.fullName) },
            onRetryCheckout = vm::retryActiveCheckout,
            onPollStatus = { vm.pollActiveQrStatusSilently(userAccount.fullName) },
            isBackendUnreachable = isBackendUnreachable,
            onSandboxPay = vm::launchSandboxPaymentCheckout,
            onDemoPay = { vm.payNowDemo(userAccount.fullName) }
        )
    }

    if (latestPayment != null && activeQrCheckout == null && latestOrderResult == null) {
        val failedRetryTarget = if (latestPayment?.statusEnum == PaymentStatus.FAILED) lastAttemptedQuotation else null
        PaymentResultDialog(
            payment = latestPayment!!,
            onRetry = if (failedRetryTarget != null) {
                {
                    vm.clearPaymentResult()
                    handleQuotationPayClick(failedRetryTarget)
                }
            } else {
                null
            },
            onDismiss = vm::clearPaymentResult
        )
    }

    if (showOrdersModal) {
        CustomerOrdersDialog(
            orders = materialOrders,
            pendingCheckoutsCount = pendingCheckoutsCount,
            isSyncingPayments = isSyncingPayments,
            onSyncPayments = { vm.syncPendingPayments(userAccount.fullName) },
            onDismiss = { showOrdersModal = false },
            onSelectOrder = { inspectingOrder = it }
        )
    }

    if (inspectingOrder != null) {
        val latestSnapshot = materialOrders.firstOrNull { it.id == inspectingOrder!!.id } ?: inspectingOrder!!
        MaterialOrderDetailDialog(
            order = latestSnapshot,
            onRaiseComplaint = {
                inspectingOrder = null
                complaintTarget = ComplaintTarget(
                    targetUid = latestSnapshot.supplierUid,
                    targetName = latestSnapshot.supplierName,
                    targetRole = UserRole.SUPPLIER,
                    orderId = latestSnapshot.id,
                    projectId = latestSnapshot.projectId,
                    referenceLabel = "Material Order: ${latestSnapshot.orderNumber}"
                )
            },
            onDismiss = { inspectingOrder = null }
        )
    }

    if (showAddressesModal) {
        DeliveryAddressManagerDialog(
            addresses = deliveryAddresses,
            defaultPhone = userAccount.phone,
            defaultName = userAccount.fullName,
            isBusy = isBusy,
            onDismiss = { showAddressesModal = false },
            onSaveAddress = vm::saveDeliveryAddress,
            onDeleteAddress = vm::deleteDeliveryAddress
        )
    }

    if (showMessagesModal) {
        AlertDialog(
            onDismissRequest = { showMessagesModal = false },
            title = { Text("Messages & Inquiries (${conversations.size})", fontWeight = FontWeight.Bold) },
            text = {
                Box(modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                    ConversationListSection(
                        conversations = conversations,
                        viewerIsCustomer = true,
                        onSelectConversation = { thread ->
                            showMessagesModal = false
                            activeChatThread = thread
                        }
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showMessagesModal = false }) { Text("Close") } }
        )
    }

    if (activeChatThread != null) {
        val thread = activeChatThread!!
        ChatThreadDialog(
            thread = thread,
            currentUid = uid,
            messagesFlow = remember(thread.id) { vm.observeConversationMessages(thread.id) },
            isBusy = isBusy,
            onMarkRead = { vm.markConversationRead(thread.id) },
            onSendMessage = { text ->
                vm.sendMessageOrInquiry(
                    customerName = userAccount.fullName,
                    professionalUid = thread.professionalUid,
                    professionalName = thread.professionalName,
                    professionalRole = UserRole.fromRaw(thread.professionalRole),
                    text = text,
                    isInquiry = false,
                    relatedProjectId = thread.relatedProjectId
                )
            },
            onDismiss = { activeChatThread = null }
        )
    }

    if (showComplaintsModal) {
        CustomerComplaintsDialog(
            complaints = complaints,
            onDismiss = { showComplaintsModal = false }
        )
    }

    if (complaintTarget != null) {
        RaiseComplaintDialog(
            targetName = complaintTarget!!.targetName,
            targetRole = complaintTarget!!.targetRole,
            referenceLabel = complaintTarget!!.referenceLabel,
            isBusy = isBusy,
            onDismiss = { complaintTarget = null },
            onSubmit = { subject, desc ->
                val t = complaintTarget!!
                vm.raiseComplaint(
                    customerName = userAccount.fullName,
                    targetUid = t.targetUid,
                    targetName = t.targetName,
                    targetRole = t.targetRole,
                    orderId = t.orderId,
                    projectId = t.projectId,
                    subject = subject,
                    description = desc
                ) { ok -> if (ok) complaintTarget = null }
            }
        )
    }

    if (showPaymentsModal) {
        PaymentTransactionsDialog(
            title = "Payment History & Receipts",
            subtitle = "Razorpay Verified Transactions",
            payments = payments,
            emptyMessage = "No payments recorded yet.",
            showRazorpayLinkButton = false,
            onDismiss = { showPaymentsModal = false }
        )
    }

    if (showNotificationsModal) {
        AlertDialog(
            onDismissRequest = { showNotificationsModal = false },
            title = { Text("Notifications", fontWeight = FontWeight.Bold) },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp)
                ) {
                    NotificationsTabContent(
                        notifications = notifications,
                        onMarkRead = vm::markNotificationRead,
                        onMarkAllRead = vm::markAllNotificationsRead
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showNotificationsModal = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (showSupportModal) {
        SupportTicketsDialog(
            tickets = tickets,
            onDismiss = { showSupportModal = false },
            onCreateTicket = { sub, cat, msg ->
                vm.createSupportTicket(userAccount.fullName, sub, cat, msg)
            }
        )
    }

    if (showEditProfileModal) {
        EditCustomerProfileDialog(
            userAccount = userAccount,
            onDismiss = { showEditProfileModal = false },
            onSave = { name, phone, address ->
                sessionViewModel.updateProfile(fullName = name, phone = phone, address = address)
                showEditProfileModal = false
            }
        )
    }
}

@Composable
private fun CustomerHomeTab(
    userAccount: UserAccount,
    projects: List<ConstructionProject>,
    providers: List<ProviderListing>,
    quotations: List<Quotation>,
    installmentPlansByQuotation: Map<String, InstallmentPlan>,
    requests: List<ServiceRequest>,
    materialOrders: List<MaterialOrder>,
    pendingCheckoutsCount: Int,
    unreadMessages: Int,
    complaintsCount: Int,
    isSyncingPayments: Boolean,
    unreadAlerts: Int,
    onStartProject: () -> Unit,
    onFindDesigners: () -> Unit,
    onFindContractors: () -> Unit,
    onFindMaterials: () -> Unit,
    onViewQuotations: () -> Unit,
    onViewOrders: () -> Unit,
    onInspectOrder: (MaterialOrder) -> Unit,
    onViewPayments: () -> Unit,
    onOpenMessages: () -> Unit,
    onOpenComplaints: () -> Unit,
    onSyncPayments: () -> Unit,
    onPayQuotation: (Quotation) -> Unit,
    onPayInstallment: (InstallmentPlan, ConstructionInstallment) -> Unit,
    onOpenAlerts: () -> Unit,
    onOpenProject: (ConstructionProject) -> Unit
) {
    val pendingQuotes = quotations.filter { it.statusEnum == QuotationStatus.PENDING || it.statusEnum == QuotationStatus.ACCEPTED }
    val acceptedUnpaidQuotes = quotations.filter { it.statusEnum == QuotationStatus.ACCEPTED }
    val activeOrders = remember(materialOrders) {
        materialOrders.filter { it.orderStatusEnum != OrderStatus.DELIVERED }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SmartBuildBrandBadge(subtitle = "Welcome, ${userAccount.fullName.substringBefore(" ")}")
                IconButton(onClick = onOpenAlerts, modifier = Modifier.testTag("home_notifications_button")) {
                    BadgedBox(
                        badge = {
                            if (unreadAlerts > 0) Badge { Text("$unreadAlerts") }
                        }
                    ) {
                        Icon(Icons.Default.Notifications, contentDescription = "Notifications")
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = SmartOrangeDark)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Project Overview",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "${projects.size} active projects • ${materialOrders.size} material orders • ${pendingQuotes.size} quotes ready",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.94f)
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = onStartProject,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = SmartOrangeDark
                            ),
                            modifier = Modifier.testTag("home_start_project_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Start a Project", fontWeight = FontWeight.Bold)
                        }
                    }
                    Image(
                        painter = painterResource(id = R.drawable.img_hero_construction),
                        contentDescription = "Construction showcase",
                        modifier = Modifier
                            .size(92.dp)
                            .clip(RoundedCornerShape(16.dp)),
                        contentScale = ContentScale.Crop
                    )
                }
            }
        }

        item {
            SectionHeader("Quick Actions")
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickActionChip("Find Designer", Icons.Default.Architecture, onFindDesigners)
                QuickActionChip("Find Contractor", Icons.Default.Engineering, onFindContractors)
                QuickActionChip("Order Materials", Icons.Default.Inventory2, onFindMaterials)
                QuickActionChip(
                    if (unreadMessages > 0) "Messages ($unreadMessages)" else "Messages",
                    Icons.Default.ChatBubbleOutline,
                    onOpenMessages
                )
                QuickActionChip("Track Orders (${materialOrders.size})", Icons.Default.LocalShipping, onViewOrders)
                QuickActionChip("Quotations (${quotations.size})", Icons.Default.RequestQuote, onViewQuotations)
                QuickActionChip("Complaints ($complaintsCount)", Icons.Default.ReportProblem, onOpenComplaints)
                QuickActionChip("View Payments", Icons.Default.Payments, onViewPayments)
            }
        }

        if (activeOrders.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Active Material Orders (${activeOrders.size})",
                    actionLabel = "Track All",
                    onActionClick = onViewOrders
                )
            }
            items(activeOrders.take(3), key = { "home_ord_${it.id}" }) { order ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { onInspectOrder(order) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("${order.orderNumber} • ${order.supplierName}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            OrderStatusPill(order.orderStatusEnum)
                        }
                        Text(
                            text = "${order.items.sumOf { it.quantity }} unit(s) • ${formatInr(order.totalAmount)} • ${order.orderStatusEnum.summary}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (order.estimatedDeliveryDate.isNotBlank()) {
                            Text("Est. Delivery: ${order.estimatedDeliveryDate}", style = MaterialTheme.typography.labelSmall, color = VerifiedEmerald)
                        }
                    }
                }
            }
        }

        if (pendingCheckoutsCount > 0) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = PendingAmberContainer),
                    border = BorderStroke(1.dp, PendingAmber.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null, tint = PendingAmber)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "$pendingCheckoutsCount Pending Payment Checkout(s)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Completed UPI payment externally? Sync to verify & create your order.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        FilledTonalButton(
                            onClick = onSyncPayments,
                            enabled = !isSyncingPayments,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(if (isSyncingPayments) "Syncing..." else "Sync")
                        }
                    }
                }
            }
        }

        if (acceptedUnpaidQuotes.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Payments Due (${acceptedUnpaidQuotes.size})",
                    actionLabel = "All Quotes",
                    onActionClick = onViewQuotations
                )
            }
            items(acceptedUnpaidQuotes, key = { "due_${it.id}" }) { quote ->
                val activePlan = if (quote.providerRole == UserRole.CONTRACTOR) {
                    installmentPlansByQuotation[quote.id]
                } else null
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(quote.providerName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(quote.projectName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            QuotationStatusPill(quote.statusEnum)
                        }
                        if (quote.description.isNotBlank()) {
                            Text(
                                text = quote.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (activePlan != null) {
                            InstallmentPlanCard(
                                plan = activePlan,
                                isBusy = isSyncingPayments,
                                showPayActions = true,
                                onPayInstallment = { inst -> onPayInstallment(activePlan, inst) }
                            )
                        } else {
                            Button(
                                onClick = { onPayQuotation(quote) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("home_pay_now_${quote.id}")
                            ) {
                                Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (quote.providerRole == UserRole.CONTRACTOR) {
                                        "Pay Full or Installments • ${formatInr(quote.quotedPrice)}"
                                    } else {
                                        "Pay Now • ${formatInr(quote.quotedPrice)}"
                                    },
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        } else if (pendingQuotes.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onViewQuotations),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${pendingQuotes.size} Active Quotation(s)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text("Review pricing, accept offers, or pay verified milestones", style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null)
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "My Projects",
                actionLabel = "New Project",
                onActionClick = onStartProject
            )
        }

        if (projects.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Default.HomeWork,
                    title = "No construction projects yet",
                    subtitle = "Create your first home project to invite verified architects, contractors, and material suppliers.",
                    actionLabel = "Create Project",
                    onAction = onStartProject
                )
            }
        } else {
            items(projects.take(3), key = { it.id }) { project ->
                ProjectSummaryCard(project = project, onClick = { onOpenProject(project) })
            }
        }

        item {
            SectionHeader(
                title = "Verified Professionals",
                actionLabel = "Explore All",
                onActionClick = onFindDesigners
            )
        }

        if (providers.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Default.Verified,
                    title = "Directory awaiting verified partners",
                    subtitle = "Verified designers, construction companies, and suppliers approved by Admin will appear here."
                )
            }
        } else {
            items(providers.take(4), key = { it.id }) { provider ->
                ProviderCard(provider = provider, onClick = {
                    when (provider.providerRole) {
                        UserRole.DESIGNER -> onFindDesigners()
                        UserRole.CONTRACTOR -> onFindContractors()
                        else -> onFindMaterials()
                    }
                })
            }
        }
    }
}

@Composable
private fun QuickActionChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier
            .clickable(onClick = onClick)
            .defaultMinSize(minHeight = 48.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun CustomerProfileTab(
    userAccount: UserAccount,
    currentTheme: ThemeMode,
    quotationsCount: Int,
    ordersCount: Int,
    paymentsCount: Int,
    addressesCount: Int,
    unreadMessages: Int,
    complaintsCount: Int,
    unreadNotifications: Int,
    onThemeSelected: (ThemeMode) -> Unit,
    onEditProfile: () -> Unit,
    onOpenQuotations: () -> Unit,
    onOpenOrders: () -> Unit,
    onOpenPayments: () -> Unit,
    onOpenAddresses: () -> Unit,
    onOpenMessages: () -> Unit,
    onOpenComplaints: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenSupport: () -> Unit,
    onSignOut: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Customer Profile & Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        item {
            ThemeAndSettingsSection(
                userAccount = userAccount,
                currentTheme = currentTheme,
                onThemeSelected = onThemeSelected,
                onOpenSupport = onOpenSupport,
                onSignOut = onSignOut
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onEditProfile,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Edit Profile")
                    }
                    OutlinedButton(
                        onClick = onOpenQuotations,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                    ) {
                        Icon(Icons.Default.RequestQuote, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Quotes ($quotationsCount)")
                    }
                }
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenMessages).testTag("profile_messages_card"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.ChatBubbleOutline, contentDescription = "Messages", tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Messages & Inquiries", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("Chat history with Architects & Construction Companies", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (unreadMessages > 0) {
                            Badge { Text("$unreadMessages") }
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null)
                    }
                }
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenAddresses).testTag("profile_addresses_card"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.LocationOn, contentDescription = "Addresses", tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Delivery Addresses ($addressesCount)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("Manage saved site & home delivery addresses", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null)
                    }
                }
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenComplaints).testTag("profile_complaints_card"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.ReportProblem, contentDescription = "Complaints", tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Order & Project Complaints ($complaintsCount)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("Track supplier & construction company complaint updates", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null)
                    }
                }
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenOrders).testTag("profile_orders_card"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.LocalShipping, contentDescription = "Orders", tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Material Orders & Tracking ($ordersCount)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("Live 5-stage delivery timeline & dispatch tracking", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null)
                    }
                }
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenPayments),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.Receipt, contentDescription = "Payments", tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Payment History & Invoices ($paymentsCount)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("Razorpay transactions & verified receipts", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null)
                    }
                }
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenNotifications),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.Notifications, contentDescription = "Notifications", tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Notifications & Alerts", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (unreadNotifications > 0) "$unreadNotifications unread updates" else "View quote, design & payment updates",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (unreadNotifications > 0) {
                            Badge { Text("$unreadNotifications") }
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuotationsAndRequestsDialog(
    requests: List<ServiceRequest>,
    quotations: List<Quotation>,
    installmentPlansByQuotation: Map<String, InstallmentPlan>,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onAccept: (Quotation) -> Unit,
    onReject: (Quotation) -> Unit,
    onPay: (Quotation) -> Unit,
    onPayInstallment: (InstallmentPlan, ConstructionInstallment) -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Requests & Quotations", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Quotes (${quotations.size})") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Requests (${requests.size})") })
                }
                Spacer(Modifier.height(10.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (tab == 0) {
                        if (quotations.isEmpty()) {
                            item { Text("No quotations received yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        } else {
                            items(quotations, key = { it.id }) { q ->
                                val activePlan = if (q.providerRole == UserRole.CONTRACTOR) {
                                    installmentPlansByQuotation[q.id]
                                } else null
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(q.providerName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                            QuotationStatusPill(q.statusEnum)
                                        }
                                        Text("${q.projectName} • ${formatInr(q.quotedPrice)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                        Text(q.description, style = MaterialTheme.typography.bodySmall)
                                        Text("Valid till: ${q.validityDate} • ${q.paymentTerms}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                                        OutlinedButton(onClick = { onReject(q) }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Reject") }
                                                        Button(onClick = { onAccept(q) }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Accept") }
                                                    }
                                                }
                                                QuotationStatus.ACCEPTED -> {
                                                    Button(
                                                        onClick = { onPay(q) },
                                                        enabled = !isBusy,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .defaultMinSize(minHeight = 48.dp)
                                                            .testTag("pay_now_quotation_${q.id}")
                                                    ) {
                                                        Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(16.dp))
                                                        Spacer(Modifier.width(6.dp))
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
                    } else {
                        if (requests.isEmpty()) {
                            item { Text("No service requests sent yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        } else {
                            items(requests, key = { it.id }) { r ->
                                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(r.providerName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                            Text(r.statusEnum.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        }
                                        Text("Project: ${r.projectName}", style = MaterialTheme.typography.labelMedium)
                                        Text(r.requirements, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                        if (r.materialItemsSummary.isNotBlank()) {
                                            Text("Items: ${r.materialItemsSummary}", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun CustomerOrdersDialog(
    orders: List<MaterialOrder>,
    pendingCheckoutsCount: Int,
    isSyncingPayments: Boolean,
    onSyncPayments: () -> Unit,
    onDismiss: () -> Unit,
    onSelectOrder: (MaterialOrder) -> Unit
) {
    var filterTab by remember { mutableIntStateOf(0) } // 0=All, 1=Active, 2=Delivered
    val filtered = remember(orders, filterTab) {
        when (filterTab) {
            1 -> orders.filter { it.orderStatusEnum != OrderStatus.DELIVERED }
            2 -> orders.filter { it.orderStatusEnum == OrderStatus.DELIVERED }
            else -> orders
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartBuildLogo(size = 32.dp, cornerRadius = 8.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Material Orders (${orders.size})", fontWeight = FontWeight.Bold)
                    Text("Live delivery tracking & dispatch updates", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 450.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onSyncPayments,
                    enabled = !isSyncingPayments,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("sync_payments_button")
                ) {
                    if (isSyncingPayments) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Syncing Razorpay Payments...")
                    } else {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (pendingCheckoutsCount > 0) "Sync Pending Payments ($pendingCheckoutsCount)"
                            else "Sync Payments"
                        )
                    }
                }
                TabRow(selectedTabIndex = filterTab) {
                    Tab(selected = filterTab == 0, onClick = { filterTab = 0 }, text = { Text("All (${orders.size})") })
                    Tab(selected = filterTab == 1, onClick = { filterTab = 1 }, text = { Text("Active") })
                    Tab(selected = filterTab == 2, onClick = { filterTab = 2 }, text = { Text("Delivered") })
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (filtered.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = Icons.Default.LocalShipping,
                                title = "No orders in this tab",
                                subtitle = "Add materials in Explore → Materials and complete Razorpay QR checkout to track deliveries here."
                            )
                        }
                    } else {
                        items(filtered, key = { it.id }) { order ->
                            Card(
                                modifier = Modifier.fillMaxWidth().clickable { onSelectOrder(order) },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(order.orderNumber, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        OrderStatusPill(order.orderStatusEnum)
                                    }
                                    Text("${order.supplierName} • ${formatInr(order.totalAmount)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                    Text(
                                        text = order.items.joinToString(", ") { "${it.productName} x${it.quantity}" },
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (order.estimatedDeliveryDate.isNotBlank()) {
                                        Text("Est. Delivery: ${order.estimatedDeliveryDate}", style = MaterialTheme.typography.labelSmall, color = VerifiedEmerald)
                                    }
                                    OutlinedButton(
                                        onClick = { onSelectOrder(order) },
                                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp)
                                    ) {
                                        Icon(Icons.Default.Timeline, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Track 5-Stage Progress")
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
private fun PaymentResultDialog(
    payment: PaymentRecord,
    onRetry: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val isSuccess = payment.statusEnum == PaymentStatus.SUCCESS
    val isMockPayment = payment.paymentMode.equals("MOCK", ignoreCase = true) ||
        payment.mockTransactionId.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SmartBuildLogo(size = 32.dp, cornerRadius = 8.dp)
                Text(
                    when {
                        !isSuccess -> "Payment Failed"
                        isMockPayment -> "Demo Payment Confirmed"
                        else -> "Payment Verified"
                    },
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    if (isSuccess) Icons.Default.CheckCircle else Icons.Default.Cancel,
                    contentDescription = null,
                    tint = if (isSuccess) VerifiedEmerald else DangerCrimson,
                    modifier = Modifier.size(48.dp)
                )
                Text(formatInr(payment.amount), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(payment.description, style = MaterialTheme.typography.bodyMedium)
                Text("Order ID: ${payment.orderId}", style = MaterialTheme.typography.labelSmall)
                if (isMockPayment) {
                    Text(
                        "Mock Txn ID: ${payment.mockTransactionId.ifBlank { payment.transactionRef }}",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(
                        "Mode: MOCK • ${payment.paymentStatus.ifBlank { "SIMULATED_SUCCESS" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = VerifiedEmerald
                    )
                } else {
                    Text("Ref: ${payment.transactionRef}", style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Done") } },
        dismissButton = if (onRetry != null) {
            {
                OutlinedButton(
                    onClick = onRetry,
                    modifier = Modifier.testTag("retry_payment_button")
                ) {
                    Text("Retry Payment")
                }
            }
        } else {
            null
        }
    )
}

@Composable
private fun EditCustomerProfileDialog(
    userAccount: UserAccount,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit
) {
    var name by remember { mutableStateOf(userAccount.fullName) }
    var phone by remember { mutableStateOf(userAccount.phone) }
    var address by remember { mutableStateOf(userAccount.address) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Profile", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Full Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Mobile Number") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text("Address") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(onClick = { onSave(name, phone, address) }, enabled = name.trim().isNotBlank()) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
