package com.example.ui.dashboards.customer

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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.AddressValidator
import com.example.core.BulkMaterialCalculator
import com.example.core.MaterialOrderCalculator
import com.example.core.ReviewAggregateHelper
import com.example.core.UiState
import com.example.data.model.*
import com.example.ui.components.*
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.InfoBlueContainer
import com.example.ui.theme.PendingAmber
import com.example.ui.theme.VerifiedEmerald
import java.util.Locale

@Composable
fun CustomerExploreTab(
    selectedSegment: Int,
    onSegmentChanged: (Int) -> Unit,
    providersState: UiState<List<ProviderListing>>,
    materialsState: UiState<List<MaterialItem>>,
    projects: List<ConstructionProject>,
    cart: List<MaterialCartEntry>,
    deliveryAddresses: List<DeliveryAddress> = emptyList(),
    portfolioProjects: List<PortfolioProject> = emptyList(),
    portfolioProjectsState: UiState<List<PortfolioProject>> = UiState.Success(portfolioProjects),
    reviews: List<ProviderReview> = emptyList(),
    currentCustomerUid: String = "",
    customerName: String = "",
    customerPhone: String = "",
    defaultDeliveryAddress: String = "",
    isBusy: Boolean,
    onIncrementCart: (MaterialItem) -> Unit,
    onDecrementCart: (String) -> Unit,
    onSetQuantity: (MaterialItem, Int) -> Unit,
    onRemoveFromCart: (String) -> Unit,
    onSaveDeliveryAddress: (DeliveryAddress, (Boolean) -> Unit) -> Unit = { _, _ -> },
    onDeleteDeliveryAddress: (String) -> Unit = {},
    onSubmitReview: (ConstructionProject, ProviderListing, Int, String, (Boolean) -> Unit) -> Unit = { _, _, _, _, _ -> },
    onSendInquiry: (ProviderListing, String, String, (String?) -> Unit) -> Unit = { _, _, _, _ -> },
    onProceedToMaterialCheckout: (
        entries: List<MaterialCartEntry>,
        deliveryAddress: String,
        project: ConstructionProject?,
        notes: String
    ) -> Unit,
    onSendRequest: (ProviderListing, ConstructionProject, String, String, String) -> Unit,
    onStartProjectFirst: () -> Unit
) {
    val activeSegment = selectedSegment.coerceIn(0, 2)
    var searchQuery by remember { mutableStateOf("") }
    var selectedMaterialCategory by remember { mutableStateOf<MaterialCategory?>(null) }
    var selectedProvider by remember { mutableStateOf<ProviderListing?>(null) }
    var requestTargetProvider by remember { mutableStateOf<ProviderListing?>(null) }
    var inspectingMaterial by remember { mutableStateOf<MaterialItem?>(null) }
    var showCartReviewDialog by remember { mutableStateOf(false) }

    val allProviders = (providersState as? UiState.Success)?.data ?: emptyList()
    val providersByOwnerUid = remember(allProviders) { allProviders.associateBy { it.ownerUid } }
    val reviewsByProvider = remember(reviews) {
        reviews.filter { !it.moderatedHidden }.groupBy { it.providerUid }
    }

    LaunchedEffect(activeSegment) {
        if (activeSegment == 2) {
            selectedProvider = null
            requestTargetProvider = null
        } else {
            showCartReviewDialog = false
        }
    }

    val cartQtyById = remember(cart) { cart.associate { it.item.id to it.quantity } }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = activeSegment) {
            Tab(
                selected = activeSegment == 0,
                onClick = { onSegmentChanged(0) },
                text = { Text("Designers") },
                modifier = Modifier.testTag("explore_tab_designers")
            )
            Tab(
                selected = activeSegment == 1,
                onClick = { onSegmentChanged(1) },
                text = { Text("Contractors") },
                modifier = Modifier.testTag("explore_tab_contractors")
            )
            Tab(
                selected = activeSegment == 2,
                onClick = { onSegmentChanged(2) },
                text = { Text("Materials") },
                modifier = Modifier.testTag("explore_tab_materials")
            )
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = {
                Text(
                    when (activeSegment) {
                        0 -> "Search architects, city, specialization..."
                        1 -> "Search construction companies, city..."
                        else -> "Search cement, steel, tiles, supplier..."
                    }
                )
            },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .testTag("explore_search_input")
        )

        if (activeSegment < 2) {
            when (providersState) {
                is UiState.Loading -> LoadingPane("Loading verified partners...")
                is UiState.Error -> ErrorPane(providersState.message)
                is UiState.Success -> {
                    val targetRole = if (activeSegment == 0) UserRole.DESIGNER else UserRole.CONTRACTOR
                    val filtered = providersState.data.filter { p ->
                        p.providerRole == targetRole &&
                            (searchQuery.isBlank() ||
                                p.name.contains(searchQuery, ignoreCase = true) ||
                                p.location.contains(searchQuery, ignoreCase = true) ||
                                p.specialization.contains(searchQuery, ignoreCase = true))
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (filtered.isEmpty()) {
                            item {
                                EmptyStateCard(
                                    icon = if (activeSegment == 0) Icons.Default.Architecture else Icons.Default.Engineering,
                                    title = "No matching ${targetRole.displayName}s",
                                    subtitle = "Verified partners approved by Admin appear here."
                                )
                            }
                        } else {
                            items(filtered, key = { it.id }) { provider ->
                                val provReviews = reviewsByProvider[provider.ownerUid].orEmpty()
                                val stats = ReviewAggregateHelper.computeStats(provReviews)
                                ProviderCard(
                                    provider = provider,
                                    computedRating = if (stats.second > 0) stats.first else provider.rating,
                                    reviewCount = if (stats.second > 0) stats.second else provider.reviewCount.toInt(),
                                    onClick = { selectedProvider = provider }
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Direct Material Purchasing Tab (no quotation flow)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedMaterialCategory == null,
                    onClick = { selectedMaterialCategory = null },
                    label = { Text("All") }
                )
                MaterialCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selectedMaterialCategory == cat,
                        onClick = { selectedMaterialCategory = cat },
                        label = { Text(cat.label) }
                    )
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (materialsState) {
                    is UiState.Loading -> LoadingPane("Loading materials catalog...")
                    is UiState.Error -> ErrorPane(materialsState.message)
                    is UiState.Success -> {
                        val filtered = materialsState.data.filter { m ->
                            (selectedMaterialCategory == null || m.categoryEnum == selectedMaterialCategory) &&
                                (searchQuery.isBlank() ||
                                    m.productName.contains(searchQuery, ignoreCase = true) ||
                                    m.supplierName.contains(searchQuery, ignoreCase = true) ||
                                    m.supplierLocation.contains(searchQuery, ignoreCase = true))
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                top = 12.dp,
                                end = 16.dp,
                                bottom = if (cart.isNotEmpty()) 96.dp else 16.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (filtered.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        icon = Icons.Default.Inventory2,
                                        title = "No materials match your filter",
                                        subtitle = "Try clearing search or category filters."
                                    )
                                }
                            } else {
                                items(filtered, key = { it.id }) { material ->
                                    val supplierInfo = providersByOwnerUid[material.supplierUid]
                                    MaterialProductCard(
                                        material = material,
                                        supplierListing = supplierInfo,
                                        quantityInCart = cartQtyById[material.id] ?: 0,
                                        onOpenDetails = { inspectingMaterial = material },
                                        onIncrement = { onIncrementCart(material) },
                                        onDecrement = { onDecrementCart(material.id) },
                                        onSetQuantity = { qty -> onSetQuantity(material, qty) }
                                    )
                                }
                            }
                        }
                    }
                }

                if (cart.isNotEmpty()) {
                    val totalUnits = cart.sumOf { it.quantity }
                    val supplierCount = cart.map { it.item.supplierUid }.distinct().size
                    val firstSupplierListing = providersByOwnerUid[cart.first().item.supplierUid]
                    val estimatedPricing = remember(cart, firstSupplierListing) {
                        if (supplierCount == 1) {
                            val d = BulkMaterialCalculator.calculateCartPricingWithDelivery(
                                entries = cart,
                                configuredDeliveryCharge = firstSupplierListing?.deliveryCharge ?: 0.0,
                                freeDeliveryAbove = firstSupplierListing?.freeDeliveryAbove ?: 0.0
                            )
                            d.totalAmount
                        } else {
                            BulkMaterialCalculator.calculateBulkCartPricing(cart).totalAmount
                        }
                    }
                    Surface(
                        tonalElevation = 6.dp,
                        shadowElevation = 6.dp,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "$totalUnits item(s) • ${MaterialOrderCalculator.formatInr(estimatedPricing)}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (supplierCount > 1) {
                                        "Incl. 18% GST • $supplierCount suppliers (checkout per supplier)"
                                    } else {
                                        "Incl. GST & delivery • ${cart.first().item.supplierName}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = { showCartReviewDialog = true },
                                enabled = !isBusy,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("review_material_cart_button")
                            ) {
                                Icon(Icons.Default.ShoppingCartCheckout, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Review & Pay")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCartReviewDialog && cart.isNotEmpty()) {
        MaterialCartReviewDialog(
            cart = cart,
            projects = projects,
            providersByOwnerUid = providersByOwnerUid,
            deliveryAddresses = deliveryAddresses,
            customerName = customerName,
            customerPhone = customerPhone,
            defaultAddress = defaultDeliveryAddress,
            isBusy = isBusy,
            onDismiss = { showCartReviewDialog = false },
            onIncrement = onIncrementCart,
            onDecrement = onDecrementCart,
            onSetQuantity = onSetQuantity,
            onRemove = onRemoveFromCart,
            onSaveAddress = onSaveDeliveryAddress,
            onDeleteAddress = onDeleteDeliveryAddress,
            onProceedToPayment = { selectedEntries, address, project, notes ->
                showCartReviewDialog = false
                onProceedToMaterialCheckout(selectedEntries, address, project, notes)
            }
        )
    }

    if (inspectingMaterial != null) {
        val currentMaterial = (materialsState as? UiState.Success)?.data
            ?.firstOrNull { it.id == inspectingMaterial!!.id } ?: inspectingMaterial!!
        val supplierInfo = providersByOwnerUid[currentMaterial.supplierUid]
        MaterialDetailDialog(
            material = currentMaterial,
            supplierListing = supplierInfo,
            quantityInCart = cartQtyById[currentMaterial.id] ?: 0,
            onIncrement = { onIncrementCart(currentMaterial) },
            onDecrement = { onDecrementCart(currentMaterial.id) },
            onDismiss = { inspectingMaterial = null }
        )
    }

    if (selectedProvider != null) {
        ProviderProfileDetailDialog(
            provider = selectedProvider!!,
            portfolioProjects = portfolioProjects,
            portfolioProjectsState = portfolioProjectsState,
            reviews = reviews,
            customerProjects = projects,
            currentCustomerUid = currentCustomerUid,
            isBusy = isBusy,
            onDismiss = { selectedProvider = null },
            onRequestQuote = {
                requestTargetProvider = selectedProvider
                selectedProvider = null
            },
            onSendInquiry = { msg, relatedProjId, onDone ->
                onSendInquiry(selectedProvider!!, msg, relatedProjId) { convId ->
                    onDone(!convId.isNullOrBlank())
                }
            },
            onSubmitReview = { proj, rating, comment, onDone ->
                onSubmitReview(proj, selectedProvider!!, rating, comment, onDone)
            }
        )
    }

    if (requestTargetProvider != null) {
        SendServiceRequestDialog(
            provider = requestTargetProvider!!,
            projects = projects,
            isBusy = isBusy,
            onDismiss = { requestTargetProvider = null },
            onStartProjectFirst = {
                requestTargetProvider = null
                onStartProjectFirst()
            },
            onSubmit = { project, reqs ->
                onSendRequest(requestTargetProvider!!, project, reqs, "", "")
                requestTargetProvider = null
            }
        )
    }
}

@Composable
fun ProviderCard(
    provider: ProviderListing,
    computedRating: Double = provider.rating,
    reviewCount: Int = provider.reviewCount.toInt(),
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("provider_card_${provider.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (provider.companyLogo.isNotBlank()) {
                        SmartBuildImage(
                            imageSource = provider.companyLogo,
                            contentDescription = "${provider.name} logo",
                            modifier = Modifier.size(44.dp).clip(CircleShape)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(provider.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            if (provider.verified) {
                                Icon(Icons.Default.Verified, contentDescription = "Verified", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            }
                        }
                        Text("${provider.location} • ${provider.experienceYears} yrs exp", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(10.dp)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.Star, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                        Text(formatRatingSummary(computedRating, reviewCount), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            Text(provider.specialization, style = MaterialTheme.typography.bodyMedium)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = buildString {
                        append("${provider.completedProjects} completed")
                        if (provider.ongoingProjects > 0) append(" • ${provider.ongoingProjects} ongoing")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (provider.startingPrice > 0) {
                    Text("From ${formatInr(provider.startingPrice)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun MaterialProductCard(
    material: MaterialItem,
    supplierListing: ProviderListing? = null,
    quantityInCart: Int,
    onOpenDetails: () -> Unit,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onSetQuantity: (Int) -> Unit
) {
    val inStock = material.available && material.stockQuantity > 0L
    val maxAllowed = remember(material) { BulkMaterialCalculator.effectiveMaxAllowed(material) }
    val atMaxStock = quantityInCart.toLong() >= maxAllowed
    var qtyText by remember(material.id, quantityInCart) {
        mutableStateOf(if (quantityInCart > 0) quantityInCart.toString() else "")
    }
    val validation = remember(material, quantityInCart) {
        if (quantityInCart > 0) BulkMaterialCalculator.validateQuantity(material, quantityInCart.toLong())
        else null
    }
    val linePricing = remember(material, quantityInCart) {
        if (quantityInCart > 0) BulkMaterialCalculator.calculateLinePricing(material, quantityInCart.toLong())
        else null
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                validation != null && !validation.isValid -> DangerCrimson.copy(alpha = 0.7f)
                quantityInCart > 0 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
            }
        )
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenDetails)
                    .testTag("material_card_${material.id}")
            ) {
                SmartBuildImage(
                    imageSource = material.imageUrl,
                    contentDescription = material.productName,
                    fallbackIcon = Icons.Default.Inventory2,
                    modifier = Modifier
                        .size(76.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(material.productName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Icon(Icons.Default.ChevronRight, contentDescription = "View product details", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                    Text("${material.supplierName} • ${material.supplierLocation}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${formatInr(material.price)} ${material.unit}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = buildString {
                            append(if (inStock) "Stock: ${material.stockQuantity}" else "Out of stock")
                            append(" • Min: ${material.effectiveMinOrderQty}")
                            if (material.maxOrderQuantity > 0L) append(" • Max: ${material.maxOrderQuantity}")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (inStock) VerifiedEmerald else DangerCrimson
                    )
                    if (material.bulkMinQuantity > 0L && material.bulkDiscountPercent > 0.0) {
                        StatusPill(
                            text = "Bulk Offer: ${material.bulkDiscountPercent.toInt()}% off on ${material.bulkMinQuantity}+",
                            containerColor = InfoBlueContainer,
                            contentColor = InfoBlue
                        )
                    }
                    val deliveryFee = supplierListing?.deliveryCharge ?: 0.0
                    val freeAbove = supplierListing?.freeDeliveryAbove ?: 0.0
                    Text(
                        text = when {
                            deliveryFee <= 0.0 -> "Delivery: Free Dispatch"
                            freeAbove > 0.0 -> "Delivery: ${formatInr(deliveryFee)} (Free above ${formatInr(freeAbove)})"
                            else -> "Delivery Charge: ${formatInr(deliveryFee)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (deliveryFee <= 0.0) VerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (material.specifications.isNotBlank()) {
                        Text(material.specifications, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            if (quantityInCart <= 0) {
                FilledTonalButton(
                    onClick = onIncrement,
                    enabled = inStock,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("add_material_${material.id}")
                ) {
                    Icon(Icons.Default.AddShoppingCart, contentDescription = "Add ${material.productName}", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (material.effectiveMinOrderQty > 1L) "Add Min ${material.effectiveMinOrderQty} ${material.unit}" else "Add to Order")
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = onDecrement,
                        modifier = Modifier.size(48.dp).testTag("dec_material_${material.id}")
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "Decrease ${material.productName}")
                    }
                    OutlinedTextField(
                        value = qtyText,
                        onValueChange = { raw ->
                            val digits = raw.filter { ch -> ch.isDigit() }.take(7)
                            qtyText = digits
                            val parsed = digits.toIntOrNull()
                            if (parsed != null && parsed > 0) {
                                onSetQuantity(parsed)
                            }
                        },
                        label = { Text("Qty") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f).testTag("qty_input_material_${material.id}")
                    )
                    FilledTonalIconButton(
                        onClick = onIncrement,
                        enabled = inStock && !atMaxStock,
                        modifier = Modifier.size(48.dp).testTag("inc_material_${material.id}")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Increase ${material.productName}")
                    }
                    if (linePricing != null) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = formatInr(linePricing.lineTotal),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (linePricing.savings > 0.0) {
                                Text(
                                    text = "Saved ${formatInr(linePricing.savings)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VerifiedEmerald
                                )
                            }
                        }
                    }
                }
                if (validation != null && !validation.isValid && validation.errorMessage != null) {
                    Text(
                        text = validation.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = DangerCrimson
                    )
                }
            }
        }
    }
}

@Composable
private fun MaterialDetailDialog(
    material: MaterialItem,
    supplierListing: ProviderListing?,
    quantityInCart: Int,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onDismiss: () -> Unit
) {
    val inStock = material.available && material.stockQuantity > 0L
    val deliveryFee = supplierListing?.deliveryCharge ?: 0.0
    val freeAbove = supplierListing?.freeDeliveryAbove ?: 0.0
    val maxAllowed = remember(material) { BulkMaterialCalculator.effectiveMaxAllowed(material) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(material.productName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "${material.categoryEnum.label} • ${material.supplierName}",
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
                SmartBuildImage(
                    imageSource = material.imageUrl,
                    contentDescription = "${material.productName} photograph",
                    fallbackIcon = Icons.Default.Inventory2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${formatInr(material.price)} ${material.unit}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Supplier Location: ${material.supplierLocation.ifBlank { "Verified Store" }}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = if (inStock) {
                                "Available Stock: ${material.stockQuantity} • Min Order: ${material.effectiveMinOrderQty}" +
                                    if (material.maxOrderQuantity > 0L) " • Max: ${material.maxOrderQuantity}" else ""
                            } else {
                                "Currently Out of Stock"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (inStock) VerifiedEmerald else DangerCrimson
                        )
                        Text(
                            text = when {
                                deliveryFee <= 0.0 -> "Delivery: Free Dispatch"
                                freeAbove > 0.0 -> "Delivery: ${formatInr(deliveryFee)} (Free above ${formatInr(freeAbove)})"
                                else -> "Delivery Charge: ${formatInr(deliveryFee)}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (deliveryFee <= 0.0) VerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (material.bulkMinQuantity > 0L && material.bulkDiscountPercent > 0.0) {
                            StatusPill(
                                text = "Bulk Offer: ${material.bulkDiscountPercent.toInt()}% off on ${material.bulkMinQuantity}+",
                                containerColor = InfoBlueContainer,
                                contentColor = InfoBlue
                            )
                        }
                    }
                }
                HorizontalDivider()
                Text("Specifications", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(
                    text = material.specifications.ifBlank { "Standard verified construction material supplied by ${material.supplierName}." },
                    style = MaterialTheme.typography.bodyMedium
                )
                if (quantityInCart > 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("In Cart: $quantityInCart", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalIconButton(onClick = onDecrement, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.Default.Remove, contentDescription = "Decrease quantity")
                            }
                            FilledTonalIconButton(
                                onClick = onIncrement,
                                enabled = inStock && quantityInCart.toLong() < maxAllowed,
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Increase quantity")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (quantityInCart <= 0) {
                Button(
                    onClick = {
                        onIncrement()
                        onDismiss()
                    },
                    enabled = inStock,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Icon(Icons.Default.AddShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (material.effectiveMinOrderQty > 1L) "Add Min ${material.effectiveMinOrderQty}" else "Add to Order")
                }
            } else {
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        },
        dismissButton = {
            if (quantityInCart <= 0) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

@Composable
private fun MaterialCartReviewDialog(
    cart: List<MaterialCartEntry>,
    projects: List<ConstructionProject>,
    providersByOwnerUid: Map<String, ProviderListing>,
    deliveryAddresses: List<DeliveryAddress>,
    customerName: String,
    customerPhone: String,
    defaultAddress: String,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onIncrement: (MaterialItem) -> Unit,
    onDecrement: (String) -> Unit,
    onSetQuantity: (MaterialItem, Int) -> Unit,
    onRemove: (String) -> Unit,
    onSaveAddress: (DeliveryAddress, (Boolean) -> Unit) -> Unit,
    onDeleteAddress: (String) -> Unit,
    onProceedToPayment: (
        entries: List<MaterialCartEntry>,
        deliveryAddress: String,
        project: ConstructionProject?,
        notes: String
    ) -> Unit
) {
    val supplierGroups = remember(cart) { cart.groupBy { it.item.supplierUid } }
    val supplierUids = remember(supplierGroups) { supplierGroups.keys.toList() }
    var selectedSupplierUid by remember(supplierUids) {
        mutableStateOf(supplierUids.firstOrNull() ?: "")
    }
    if (selectedSupplierUid !in supplierUids && supplierUids.isNotEmpty()) {
        selectedSupplierUid = supplierUids.first()
    }
    val activeEntries = supplierGroups[selectedSupplierUid] ?: emptyList()
    val supplierListing = providersByOwnerUid[selectedSupplierUid]

    var selectedProject by remember { mutableStateOf(projects.firstOrNull()) }
    var selectedAddressId by remember(deliveryAddresses) {
        mutableStateOf(
            deliveryAddresses.firstOrNull { it.isDefault }?.id
                ?: deliveryAddresses.firstOrNull()?.id
                ?: ""
        )
    }
    var showAddressManager by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }

    val selectedSavedAddress = deliveryAddresses.firstOrNull { it.id == selectedAddressId }
    val resolvedAddressString = remember(selectedSavedAddress, defaultAddress) {
        if (selectedSavedAddress != null) AddressValidator.formatSingleLine(selectedSavedAddress)
        else defaultAddress.trim()
    }

    val validations = remember(activeEntries) {
        activeEntries.associate { it.item.id to BulkMaterialCalculator.validateQuantity(it.item, it.quantity.toLong()) }
    }
    val allEntriesValid = activeEntries.isNotEmpty() && validations.values.all { it.isValid }
    val pricing = remember(activeEntries, supplierListing) {
        if (activeEntries.isEmpty()) null
        else BulkMaterialCalculator.calculateCartPricingWithDelivery(
            entries = activeEntries,
            configuredDeliveryCharge = supplierListing?.deliveryCharge ?: 0.0,
            freeDeliveryAbove = supplierListing?.freeDeliveryAbove ?: 0.0
        )
    }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmartBuildLogo(size = 32.dp, cornerRadius = 8.dp)
                Column {
                    Text("Review Material Order", fontWeight = FontWeight.Bold)
                    Text("Razorpay Test Mode • Verified Price Breakdown", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (supplierUids.size > 1) {
                    Text("Select Supplier Batch (${supplierUids.size} in cart)", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        supplierUids.forEach { supUid ->
                            val entries = supplierGroups[supUid].orEmpty()
                            val label = entries.firstOrNull()?.item?.supplierName ?: "Supplier"
                            FilterChip(
                                selected = selectedSupplierUid == supUid,
                                onClick = { selectedSupplierUid = supUid },
                                label = { Text("$label (${entries.size})") }
                            )
                        }
                    }
                } else if (activeEntries.isNotEmpty()) {
                    Text(
                        text = "Supplier: ${activeEntries.first().item.supplierName} (${activeEntries.first().item.supplierLocation})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                activeEntries.forEach { entry ->
                    val validation = validations[entry.item.id]
                    val linePricing = remember(entry) {
                        BulkMaterialCalculator.calculateLinePricing(entry.item, entry.quantity.toLong())
                    }
                    var entryQtyText by remember(entry.item.id, entry.quantity) {
                        mutableStateOf(entry.quantity.toString())
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(10.dp),
                        border = if (validation != null && !validation.isValid) BorderStroke(1.dp, DangerCrimson) else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.item.productName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = buildString {
                                            append("${formatInr(linePricing.effectiveUnitPrice)} ${entry.item.unit}")
                                            if (linePricing.discountPercent > 0.0) {
                                                append(" (${linePricing.discountPercent.toInt()}% off)")
                                            }
                                            append(" • ${formatInr(linePricing.lineTotal)}")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (linePricing.discountPercent > 0.0) VerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { onRemove(entry.item.id) }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Remove item", tint = DangerCrimson)
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(onClick = { onDecrement(entry.item.id) }, modifier = Modifier.size(44.dp)) {
                                    Icon(Icons.Default.Remove, contentDescription = "Decrease quantity")
                                }
                                OutlinedTextField(
                                    value = entryQtyText,
                                    onValueChange = { raw ->
                                        val digits = raw.filter { c -> c.isDigit() }.take(7)
                                        entryQtyText = digits
                                        val parsed = digits.toIntOrNull()
                                        if (parsed != null && parsed > 0) {
                                            onSetQuantity(entry.item, parsed)
                                        }
                                    },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f).testTag("cart_qty_input_${entry.item.id}")
                                )
                                IconButton(
                                    onClick = { onIncrement(entry.item) },
                                    enabled = entry.quantity.toLong() < BulkMaterialCalculator.effectiveMaxAllowed(entry.item),
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Increase quantity")
                                }
                            }
                            if (validation != null && !validation.isValid && validation.errorMessage != null) {
                                Text(validation.errorMessage, style = MaterialTheme.typography.labelSmall, color = DangerCrimson)
                            }
                        }
                    }
                }

                if (pricing != null) {
                    val configuredDelivery = supplierListing?.deliveryCharge ?: 0.0
                    val freeAbove = supplierListing?.freeDeliveryAbove ?: 0.0
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("material_price_breakdown_card")
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Material Subtotal", style = MaterialTheme.typography.bodySmall)
                                Text(MaterialOrderCalculator.formatInr(pricing.grossSubtotal), style = MaterialTheme.typography.bodySmall)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Bulk Discount", style = MaterialTheme.typography.bodySmall, color = if (pricing.bulkDiscountAmount > 0.0) VerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = if (pricing.bulkDiscountAmount > 0.0) "- ${MaterialOrderCalculator.formatInr(pricing.bulkDiscountAmount)}" else "₹0.00",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (pricing.bulkDiscountAmount > 0.0) FontWeight.Bold else FontWeight.Normal,
                                    color = if (pricing.bulkDiscountAmount > 0.0) VerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    text = if (freeAbove > 0.0 && pricing.deliveryCharge <= 0.0 && configuredDelivery > 0.0) {
                                        "Delivery (Free >= ${formatInr(freeAbove)})"
                                    } else {
                                        "Delivery Charges (Fixed by Supplier)"
                                    },
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = if (pricing.deliveryCharge <= 0.0) "FREE" else MaterialOrderCalculator.formatInr(pricing.deliveryCharge),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (pricing.deliveryCharge <= 0.0) VerifiedEmerald else MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("GST (18%)", style = MaterialTheme.typography.bodySmall)
                                Text(MaterialOrderCalculator.formatInr(pricing.gstAmount), style = MaterialTheme.typography.bodySmall)
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Final Payable Amount", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    text = MaterialOrderCalculator.formatInr(pricing.totalAmount),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                // Structured Delivery Address selection
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Site Delivery Address *", style = MaterialTheme.typography.labelLarge)
                    TextButton(
                        onClick = { showAddressManager = true },
                        modifier = Modifier.testTag("manage_cart_addresses_button")
                    ) {
                        Text(if (deliveryAddresses.isEmpty()) "+ Add Address" else "Manage (${deliveryAddresses.size})")
                    }
                }
                if (deliveryAddresses.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        deliveryAddresses.forEach { addr ->
                            FilterChip(
                                selected = selectedAddressId == addr.id,
                                onClick = { selectedAddressId = addr.id },
                                label = { Text("${addr.name} • ${addr.city} (${addr.pinCode})") }
                            )
                        }
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        if (selectedSavedAddress == null) DangerCrimson.copy(alpha = 0.6f)
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier.fillMaxWidth().clickable { showAddressManager = true }
                ) {
                    Text(
                        text = if (selectedSavedAddress != null) {
                            resolvedAddressString
                        } else {
                            "Tap \"+ Add Address\" to enter recipient name, mobile, house/building, street, city, state, and PIN code."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (selectedSavedAddress == null) DangerCrimson else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                if (projects.isNotEmpty()) {
                    Text("Link to Project (Optional)", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedProject == null,
                            onClick = { selectedProject = null },
                            label = { Text("Standalone") }
                        )
                        projects.forEach { proj ->
                            FilterChip(
                                selected = selectedProject?.id == proj.id,
                                onClick = { selectedProject = proj },
                                label = { Text(proj.name) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Delivery Instructions (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onProceedToPayment(activeEntries, resolvedAddressString, selectedProject, notes.trim())
                },
                enabled = !isBusy && allEntriesValid && selectedSavedAddress != null && AddressValidator.validate(selectedSavedAddress) == null,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("proceed_to_material_payment_button")
            ) {
                Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Pay Now")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Close") }
        }
    )

    if (showAddressManager) {
        DeliveryAddressManagerDialog(
            addresses = deliveryAddresses,
            defaultPhone = customerPhone,
            defaultName = customerName,
            isBusy = isBusy,
            startInAddMode = deliveryAddresses.isEmpty(),
            onDismiss = { showAddressManager = false },
            onSelectAddress = { chosen ->
                if (chosen.id.isNotBlank()) selectedAddressId = chosen.id
            },
            onSaveAddress = onSaveAddress,
            onDeleteAddress = onDeleteAddress
        )
    }
}

@Composable
private fun SendServiceRequestDialog(
    provider: ProviderListing,
    projects: List<ConstructionProject>,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onStartProjectFirst: () -> Unit,
    onSubmit: (ConstructionProject, String) -> Unit
) {
    var selectedProject by remember { mutableStateOf(projects.firstOrNull()) }
    var requirements by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Request ${provider.name}", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (projects.isEmpty()) {
                    Text("Create a construction project first so ${provider.name} can prepare an accurate quotation.")
                } else {
                    Text("Select Project", style = MaterialTheme.typography.labelLarge)
                    projects.forEach { proj ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { selectedProject = proj },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = selectedProject?.id == proj.id, onClick = { selectedProject = proj })
                            Text("${proj.name} (${proj.location})", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    OutlinedTextField(
                        value = requirements,
                        onValueChange = { requirements = it },
                        label = { Text("Requirements & Scope *") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            if (projects.isEmpty()) {
                Button(onClick = onStartProjectFirst) { Text("Create Project") }
            } else {
                Button(
                    onClick = {
                        selectedProject?.let { onSubmit(it, requirements) }
                    },
                    enabled = selectedProject != null && requirements.trim().length >= 2 && !isBusy
                ) {
                    Text("Send Request")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
