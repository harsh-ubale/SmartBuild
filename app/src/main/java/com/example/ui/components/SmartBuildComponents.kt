package com.example.ui.components

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.core.BusinessDocumentHelper
import com.example.core.MaterialOrderCalculator
import com.example.core.QrCodeGenerator
import com.example.data.model.*
import com.example.data.remote.RazorpayBackendConfig
import com.example.ui.theme.*
import com.google.firebase.Timestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatInr(amount: Double): String = MaterialOrderCalculator.formatInr(amount)

fun formatTimestamp(timestamp: Timestamp?): String {
    if (timestamp == null) return "Just now"
    val sdf = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
    return sdf.format(timestamp.toDate())
}

fun formatShortDate(timestamp: Timestamp?): String {
    if (timestamp == null) return "Today"
    val sdf = SimpleDateFormat("dd MMM", Locale.getDefault())
    return sdf.format(timestamp.toDate())
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun SmartBuildLogo(
    size: Dp = 40.dp,
    cornerRadius: Dp = 10.dp,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
    shadowElevation: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(cornerRadius),
        color = BrandLogoOrange,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = shadowElevation,
        modifier = modifier.size(size)
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_smartbuild_fg),
            contentDescription = "SmartBuild logo",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit
        )
    }
}

@Composable
fun SmartBuildBrandBadge(
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SmartBuildLogo(
            size = 40.dp,
            cornerRadius = 10.dp
        )
        Column {
            Text(
                text = "SmartBuild",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(50)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun AccessStatusPill(status: AccessStatus) {
    when (status) {
        AccessStatus.APPROVED -> StatusPill("Approved", VerifiedEmeraldContainer, VerifiedEmerald)
        AccessStatus.PENDING -> StatusPill("Pending Review", PendingAmberContainer, PendingAmber)
        AccessStatus.ACTION_REQUIRED -> StatusPill("Action Required", InfoBlueContainer, InfoBlue)
        AccessStatus.REJECTED -> StatusPill("Rejected", DangerCrimsonContainer, DangerCrimson)
        AccessStatus.SUSPENDED -> StatusPill("Suspended", DangerCrimsonContainer, DangerCrimson)
    }
}

@Composable
fun ProjectStatusPill(status: ProjectStatus) {
    when (status) {
        ProjectStatus.COMPLETED -> StatusPill(status.label, VerifiedEmeraldContainer, VerifiedEmerald)
        ProjectStatus.CANCELLED, ProjectStatus.ON_HOLD -> StatusPill(status.label, DangerCrimsonContainer, DangerCrimson)
        ProjectStatus.CONSTRUCTION_STARTED, ProjectStatus.IN_PROGRESS, ProjectStatus.DESIGN_APPROVED ->
            StatusPill(status.label, InfoBlueContainer, InfoBlue)
        else -> StatusPill(status.label, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@Composable
fun QuotationStatusPill(status: QuotationStatus) {
    when (status) {
        QuotationStatus.PAID -> StatusPill("Paid", VerifiedEmeraldContainer, VerifiedEmerald)
        QuotationStatus.ACCEPTED -> StatusPill("Accepted", InfoBlueContainer, InfoBlue)
        QuotationStatus.REJECTED -> StatusPill("Rejected", DangerCrimsonContainer, DangerCrimson)
        QuotationStatus.PENDING -> StatusPill("Pending", PendingAmberContainer, PendingAmber)
    }
}

@Composable
fun OrderStatusPill(status: OrderStatus) {
    when (status) {
        OrderStatus.PAYMENT_CONFIRMED -> StatusPill(status.label, VerifiedEmeraldContainer, VerifiedEmerald)
        OrderStatus.PROCESSING -> StatusPill(status.label, PendingAmberContainer, PendingAmber)
        OrderStatus.DISPATCHED -> StatusPill(status.label, InfoBlueContainer, InfoBlue)
        OrderStatus.OUT_FOR_DELIVERY -> StatusPill(status.label, SmartOrangeContainerLight, SmartOrangeDark)
        OrderStatus.DELIVERED -> StatusPill(status.label, VerifiedEmeraldContainer, VerifiedEmerald)
    }
}

@Composable
fun SectionHeader(
    title: String,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
        if (actionLabel != null && onActionClick != null) {
            TextButton(
                onClick = onActionClick,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(actionLabel, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
fun MetricStatCard(
    label: String,
    value: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.primary,
    onClick: (() -> Unit)? = null
) {
    Card(
        modifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(18.dp))
            }
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun LoadingPane(message: String = "Loading live workspace...") {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun ErrorPane(message: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.ErrorOutline, contentDescription = "Error", tint = MaterialTheme.colorScheme.error)
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun EmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = title, tint = MaterialTheme.colorScheme.primary)
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Button(onClick = onAction) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
fun NotificationsTabContent(
    notifications: List<AppNotification>,
    onMarkRead: (String) -> Unit,
    onMarkAllRead: (List<AppNotification>) -> Unit
) {
    val unreadCount = notifications.count { !it.read }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Notifications", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = if (unreadCount > 0) "$unreadCount unread updates" else "All caught up",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (unreadCount > 0) {
                    TextButton(
                        onClick = { onMarkAllRead(notifications) },
                        modifier = Modifier.testTag("mark_all_read_button")
                    ) {
                        Text("Mark all read")
                    }
                }
            }
        }
        if (notifications.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Default.NotificationsNone,
                    title = "No notifications yet",
                    subtitle = "Updates on quotations, designs, milestones, and payments will appear here."
                )
            }
        } else {
            items(notifications, key = { it.id }) { notif ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { if (!notif.read) onMarkRead(notif.id) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (notif.read) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            val icon = when (notif.category) {
                                "PAYMENT" -> Icons.Default.Payments
                                "ORDER" -> Icons.Default.LocalShipping
                                "DESIGN" -> Icons.Default.Architecture
                                "QUOTATION" -> Icons.Default.RequestQuote
                                "ACCESS" -> Icons.Default.VerifiedUser
                                else -> Icons.Default.NotificationsActive
                            }
                            Icon(icon, contentDescription = notif.category, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = notif.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (notif.read) FontWeight.Medium else FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!notif.read) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                    )
                                }
                            }
                            Text(notif.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(formatTimestamp(notif.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ThemeAndSettingsSection(
    userAccount: UserAccount,
    currentTheme: ThemeMode,
    onThemeSelected: (ThemeMode) -> Unit,
    onOpenSupport: (() -> Unit)? = null,
    onSignOut: () -> Unit,
    extraContent: @Composable ColumnScope.() -> Unit = {}
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SmartBuildLogo(size = 38.dp, cornerRadius = 10.dp)
                        Column {
                            Text(userAccount.fullName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(userAccount.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (userAccount.phone.isNotBlank()) {
                                Text(userAccount.phone, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    AccessStatusPill(userAccount.accessStatusEnum)
                }
                if (userAccount.address.isNotBlank()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("Address: ${userAccount.address}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        extraContent()

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Appearance Theme", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = currentTheme == mode,
                            onClick = { onThemeSelected(mode) },
                            label = {
                                Text(
                                    when (mode) {
                                        ThemeMode.SYSTEM -> "System"
                                        ThemeMode.LIGHT -> "Light"
                                        ThemeMode.DARK -> "Dark"
                                    }
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("theme_chip_${mode.name.lowercase()}")
                        )
                    }
                }
            }
        }

        if (onOpenSupport != null) {
            OutlinedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSupport)
                    .testTag("open_support_card"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = "Help and Support", tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Help & Support Tickets", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Submit support requests and view responses", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null)
                }
            }
        }

        Button(
            onClick = onSignOut,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("sign_out_button"),
            colors = ButtonDefaults.buttonColors(
                containerColor = DangerCrimsonContainer,
                contentColor = DangerCrimson
            )
        ) {
            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign out")
            Spacer(Modifier.width(8.dp))
            Text("Sign Out", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun SupportTicketsDialog(
    tickets: List<SupportTicket>,
    onDismiss: () -> Unit,
    onCreateTicket: (String, TicketCategory, String) -> Unit
) {
    var subject by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(TicketCategory.ASSISTANCE) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("SmartBuild Support", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = subject,
                    onValueChange = { subject = it },
                    label = { Text("Subject") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(TicketCategory.ASSISTANCE, TicketCategory.COMPLAINT, TicketCategory.PAYMENT_ISSUE).forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.label.split(" ").first(), style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it },
                    label = { Text("Describe your request or issue") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                if (tickets.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Previous Tickets", style = MaterialTheme.typography.labelLarge)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        tickets.take(3).forEach { t ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(t.subject, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Text(t.statusEnum.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                    }
                                    if (t.adminReply.isNotBlank()) {
                                        Text("Admin: ${t.adminReply}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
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
                    if (subject.trim().length >= 2 && message.trim().length >= 4) {
                        onCreateTicket(subject.trim(), category, message.trim())
                        subject = ""
                        message = ""
                    }
                },
                enabled = subject.trim().length >= 2 && message.trim().length >= 4
            ) {
                Text("Submit Ticket")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun SecureDesignViewerDialog(
    design: DesignDocument,
    canReview: Boolean,
    onDismiss: () -> Unit,
    onApprove: (String) -> Unit,
    onRequestRevision: (String) -> Unit
) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    var feedback by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(design.title, fontWeight = FontWeight.Bold)
                Text(
                    "View-Only Protected Preview • ${design.versionLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Box {
                        Image(
                            painter = painterResource(id = R.drawable.img_blueprint_preview),
                            contentDescription = "Protected architectural blueprint preview",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp),
                            contentScale = ContentScale.Crop
                        )
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp),
                            color = Color.Black.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                                Text("SCREEN-CAPTURE GUARDED", style = MaterialTheme.typography.labelSmall, color = Color.White)
                            }
                        }
                    }
                }
                Text("Designer: ${design.designerName}", style = MaterialTheme.typography.labelLarge)
                if (design.notes.isNotBlank()) {
                    Text(design.notes, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Status: ${design.statusEnum.label}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                if (design.customerFeedback.isNotBlank()) {
                    Text("Feedback: ${design.customerFeedback}", style = MaterialTheme.typography.bodySmall)
                }
                if (canReview && design.statusEnum != DesignStatus.APPROVED) {
                    OutlinedTextField(
                        value = feedback,
                        onValueChange = { feedback = it },
                        label = { Text("Approval note or revision feedback") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            if (canReview && design.statusEnum != DesignStatus.APPROVED) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onRequestRevision(feedback.ifBlank { "Please revise layout dimensions." }) }) {
                        Text("Revise")
                    }
                    Button(onClick = { onApprove(feedback.ifBlank { "Approved for construction." }) }) {
                        Text("Approve")
                    }
                }
            } else {
                Button(onClick = onDismiss) { Text("Done") }
            }
        },
        dismissButton = {
            if (canReview && design.statusEnum != DesignStatus.APPROVED) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

@Composable
fun BusinessDocumentPreviewDialog(
    document: BusinessDocument,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pageIndex by remember(document.id) { mutableIntStateOf(0) }
    var totalPdfPages by remember(document.id) { mutableIntStateOf(1) }
    var previewBitmap by remember(document.id) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var isLoadingPreview by remember(document.id) { mutableStateOf(true) }
    var downloadFeedback by remember(document.id) { mutableStateOf<String?>(null) }

    val saveDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(
            document.mimeType.ifBlank { "*/*" }
        )
    ) { destUri ->
        if (destUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                BusinessDocumentHelper.saveDocumentToUri(context, destUri, document.contentBase64)
            }
            res.onSuccess {
                downloadFeedback = "Saved ${document.fileName}"
            }.onFailure { err ->
                downloadFeedback = err.localizedMessage ?: "Failed to save document."
            }
        }
    }

    LaunchedEffect(document.id, document.contentBase64, pageIndex) {
        isLoadingPreview = true
        val result = withContext(Dispatchers.IO) {
            if (document.mimeType.equals("application/pdf", ignoreCase = true)) {
                BusinessDocumentHelper.renderPdfPagePreview(context, document.contentBase64, pageIndex)
            } else {
                BusinessDocumentHelper.decodeImagePreview(document.contentBase64)?.let { it to 1 }
            }
        }
        previewBitmap = result?.first
        totalPdfPages = result?.second ?: 1
        isLoadingPreview = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = document.label.ifBlank { document.docTypeEnum.defaultTitle },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${document.fileName} • ${BusinessDocumentHelper.formatFileSize(document.fileSizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (isLoadingPreview) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                } else if (previewBitmap != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                        color = Color.White
                    ) {
                        Image(
                            bitmap = previewBitmap!!.asImageBitmap(),
                            contentDescription = document.fileName,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 180.dp, max = 340.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                    if (document.mimeType.equals("application/pdf", ignoreCase = true) && totalPdfPages > 1) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedButton(
                                onClick = { if (pageIndex > 0) pageIndex-- },
                                enabled = pageIndex > 0
                            ) {
                                Text("Prev")
                            }
                            Text("Page ${pageIndex + 1} / $totalPdfPages", style = MaterialTheme.typography.labelLarge)
                            OutlinedButton(
                                onClick = { if (pageIndex < totalPdfPages - 1) pageIndex++ },
                                enabled = pageIndex < totalPdfPages - 1
                            ) {
                                Text("Next")
                            }
                        }
                    }
                } else {
                    EmptyStateCard(
                        icon = Icons.Default.Description,
                        title = "Preview unavailable",
                        subtitle = "Could not render ${document.fileName}. You can still download the original file."
                    )
                }
                if (document.adminRemarks.isNotBlank()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Admin Remark: ${document.adminRemarks}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                if (!downloadFeedback.isNullOrBlank()) {
                    Text(
                        text = downloadFeedback ?: "",
                        style = MaterialTheme.typography.labelMedium,
                        color = VerifiedEmerald
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (document.contentBase64.isNotBlank()) {
                    OutlinedButton(
                        onClick = { saveDocLauncher.launch(document.fileName.ifBlank { "document" }) },
                        modifier = Modifier.testTag("download_document_button")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = "Download", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Download")
                    }
                }
                Button(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

@Composable
fun PaymentTransactionsDialog(
    title: String,
    subtitle: String,
    payments: List<PaymentRecord>,
    emptyMessage: String = "No payment transactions recorded yet.",
    showRazorpayLinkButton: Boolean = false,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val verifiedTotal = remember(payments) {
        payments.filter { it.statusEnum == PaymentStatus.SUCCESS }.sumOf { it.amount }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SmartBuildLogo(size = 36.dp, cornerRadius = 9.dp)
                Column {
                    Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (payments.isNotEmpty()) {
                    Surface(
                        color = VerifiedEmeraldContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Verified Volume", style = MaterialTheme.typography.labelLarge, color = VerifiedEmerald)
                            Text(formatInr(verifiedTotal), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = VerifiedEmerald)
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (payments.isEmpty()) {
                        item {
                            Text(emptyMessage, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                    } else {
                        items(payments, key = { it.id }) { pay ->
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(formatInr(pay.amount), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        StatusPill(
                                            pay.statusEnum.label,
                                            if (pay.statusEnum == PaymentStatus.SUCCESS) VerifiedEmeraldContainer else DangerCrimsonContainer,
                                            if (pay.statusEnum == PaymentStatus.SUCCESS) VerifiedEmerald else DangerCrimson
                                        )
                                    }
                                    Text(pay.description, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                    Text("Customer: ${pay.customerName} → ${pay.providerName}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Order: ${pay.orderId} • Ref: ${pay.transactionRef}", style = MaterialTheme.typography.labelSmall)
                                    if (pay.razorpayOrderId.isNotBlank() || pay.razorpayPaymentId.isNotBlank()) {
                                        Text(
                                            text = listOfNotNull(
                                                pay.razorpayOrderId.takeIf { it.isNotBlank() }?.let { "RzpOrder: $it" },
                                                pay.razorpayPaymentId.takeIf { it.isNotBlank() }?.let { "RzpPay: $it" }
                                            ).joinToString(" • "),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = InfoBlue
                                        )
                                    }
                                    Text(
                                        text = "${pay.paymentMethod}${if (pay.signatureVerified) " • HMAC Verified" else ""} • ${formatTimestamp(pay.createdAt)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (pay.signatureVerified) VerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = null
    )
}

fun formatEpochMs(epochMs: Long): String {
    if (epochMs <= 0L) return "Just now"
    val sdf = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
    return sdf.format(Date(epochMs))
}

@Composable
fun RazorpayQrCheckoutDialog(
    session: DynamicQrCheckoutSession,
    isBusy: Boolean,
    isDemoBusy: Boolean = false,
    enableDemoMockPayment: Boolean = com.example.BuildConfig.DEBUG,
    onDismiss: () -> Unit,
    onExpired: () -> Unit,
    onRegenerateQr: () -> Unit,
    onVerifyWithBackend: () -> Unit,
    onRetryCheckout: () -> Unit,
    onPollStatus: (() -> Unit)? = null,
    isBackendUnreachable: Boolean = false,
    onSandboxPay: (((String) -> Unit) -> Unit)? = null,
    onDemoPay: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var actionFeedback by remember(session.sessionId) { mutableStateOf<String?>(null) }

    LaunchedEffect(session.sessionId, session.status, session.expiresAtEpochMs) {
        if (session.status != QrCheckoutStatus.PENDING && session.status != QrCheckoutStatus.CANCELLED) {
            return@LaunchedEffect
        }
        val left = session.expiresAtEpochMs - System.currentTimeMillis()
        if (left <= 0L) {
            onExpired()
        } else {
            delay(left)
            onExpired()
        }
    }

    LaunchedEffect(session.sessionId, session.status, session.isLiveApiBacked, onPollStatus) {
        if (onPollStatus == null || !session.isLiveApiBacked || session.status == QrCheckoutStatus.SUCCESS) {
            return@LaunchedEffect
        }
        while (true) {
            delay(6000L)
            if (!isBusy) {
                onPollStatus()
            }
        }
    }

    val launchUrl = session.paymentLinkUrl.ifBlank { session.qrPayload }
    val showUnreachableState = isBackendUnreachable ||
        session.apiDiagnostic.contains("unreachable", ignoreCase = true) ||
        session.apiDiagnostic.contains("Cannot reach", ignoreCase = true) ||
        session.statusMessage.contains("unreachable", ignoreCase = true) ||
        session.statusMessage.contains("Cannot reach", ignoreCase = true)

    fun launchExternalBrowserUrl(targetUrl: String) {
        val cleaned = targetUrl.trim()
        if (cleaned.isBlank()) {
            actionFeedback = "Payment server is unreachable."
            return
        }
        try {
            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(cleaned)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(browserIntent)
            actionFeedback = null
        } catch (_: ActivityNotFoundException) {
            actionFeedback = "No browser app found to open checkout."
        } catch (e: Exception) {
            actionFeedback = e.localizedMessage ?: "Could not open browser checkout."
        }
    }

    fun triggerSandboxCheckout() {
        actionFeedback = null
        if (onSandboxPay != null) {
            onSandboxPay { resolvedUrl -> launchExternalBrowserUrl(resolvedUrl) }
        } else {
            launchExternalBrowserUrl(launchUrl)
        }
    }

    val anyBusy = isBusy || isDemoBusy

    Dialog(
        onDismissRequest = { if (!anyBusy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = DarkSurface,
            border = BorderStroke(1.dp, DarkOutline),
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 420.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header: SmartBuild / Razorpay Checkout + Test Mode badge
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SmartBuildLogo(
                        size = 36.dp,
                        cornerRadius = 9.dp,
                        borderColor = SmartOrange.copy(alpha = 0.5f)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (session.isTestMode) "Razorpay Test Checkout" else "Razorpay Checkout",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = DarkTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Order ${session.orderNumber}",
                            style = MaterialTheme.typography.labelMedium,
                            color = SmartOrange,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (session.isTestMode) {
                        Surface(
                            color = SmartOrangeContainerDark,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, SmartOrange.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = "TEST",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = SmartOrange,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                // Compact Dark Summary Card: Project / Order + Locked Amount
                Surface(
                    color = DarkCard,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, DarkOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = session.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = DarkTextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (session.subtitle.isNotBlank()) {
                            Text(
                                text = session.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = DarkTextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (session.isInstallment && session.installmentTitle.isNotBlank()) {
                            Text(
                                text = "Installment #${session.installmentIndex}: ${session.installmentTitle}",
                                style = MaterialTheme.typography.labelMedium,
                                color = SmartOrangeLight,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (session.payeeName.isNotBlank()) {
                            Text(
                                text = "Payee: SmartBuild • ${session.payeeName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = DarkTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        HorizontalDivider(
                            color = DarkOutline,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Payable Amount",
                                style = MaterialTheme.typography.labelLarge,
                                color = DarkTextSecondary
                            )
                            Text(
                                text = MaterialOrderCalculator.formatInr(session.totalAmount),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = SmartOrange,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.testTag("qr_locked_amount_text")
                            )
                        }

                        if (session.razorpayOrderId.isNotBlank()) {
                            Text(
                                text = "Razorpay Order: ${session.razorpayOrderId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = DarkTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else if (session.razorpayPaymentLinkId.isNotBlank()) {
                            Text(
                                text = "Payment Link: ${session.razorpayPaymentLinkId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = DarkTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // State Feedback (compact, essential only)
                when (session.status) {
                    QrCheckoutStatus.SUCCESS -> {
                        val receipt = session.receipt
                        val isMockSuccess = receipt?.isMockPayment == true ||
                            session.statusMessage.contains("Demo", ignoreCase = true) ||
                            !receipt?.mockTransactionId.isNullOrBlank()
                        Surface(
                            color = Color(0xFF0F2E1B),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, VerifiedEmerald.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth().testTag("payment_confirmation_receipt_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Payment Verified",
                                        tint = Color(0xFF4ADE80),
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = if (isMockSuccess) "Demo Payment Successful" else "Payment Verified",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF4ADE80)
                                    )
                                }
                                HorizontalDivider(color = VerifiedEmerald.copy(alpha = 0.3f))
                                ReceiptRow(
                                    label = "Amount",
                                    value = MaterialOrderCalculator.formatInr(receipt?.amountInr ?: session.totalAmount),
                                    labelColor = DarkTextSecondary,
                                    valueColor = SmartOrange
                                )
                                ReceiptRow(
                                    label = "Order ID",
                                    value = receipt?.orderNumber?.ifBlank { session.orderNumber } ?: session.orderNumber,
                                    labelColor = DarkTextSecondary,
                                    valueColor = DarkTextPrimary
                                )
                                if (isMockSuccess) {
                                    ReceiptRow(
                                        label = "Mock Txn ID",
                                        value = receipt?.mockTransactionId?.ifBlank { receipt.razorpayPaymentId }
                                            ?: session.razorpayPaymentId,
                                        labelColor = DarkTextSecondary,
                                        valueColor = DarkTextPrimary
                                    )
                                    ReceiptRow(
                                        label = "Mode / Status",
                                        value = "${receipt?.paymentMode?.ifBlank { "MOCK" } ?: "MOCK"} • ${receipt?.paymentStatus?.ifBlank { "SIMULATED_SUCCESS" } ?: "SIMULATED_SUCCESS"}",
                                        labelColor = DarkTextSecondary,
                                        valueColor = Color(0xFF4ADE80)
                                    )
                                } else {
                                    ReceiptRow(
                                        label = "Payment ID",
                                        value = receipt?.razorpayPaymentId?.ifBlank { session.razorpayPaymentId }
                                            ?: session.razorpayPaymentId,
                                        labelColor = DarkTextSecondary,
                                        valueColor = DarkTextPrimary
                                    )
                                    val resolvedOrderRef = receipt?.razorpayOrderId?.ifBlank { session.razorpayOrderId }
                                        ?: session.razorpayOrderId
                                    if (resolvedOrderRef.isNotBlank()) {
                                        ReceiptRow(
                                            label = "Razorpay Order ID",
                                            value = resolvedOrderRef,
                                            labelColor = DarkTextSecondary,
                                            valueColor = DarkTextPrimary
                                        )
                                    }
                                    val resolvedLinkRef = receipt?.razorpayPaymentLinkId?.ifBlank { session.razorpayPaymentLinkId }
                                        ?: session.razorpayPaymentLinkId
                                    if (resolvedLinkRef.isNotBlank()) {
                                        ReceiptRow(
                                            label = "Payment Link ID",
                                            value = resolvedLinkRef,
                                            labelColor = DarkTextSecondary,
                                            valueColor = DarkTextPrimary
                                        )
                                    }
                                }
                                ReceiptRow(
                                    label = "Timestamp",
                                    value = receipt?.paymentDateLabel ?: formatEpochMs(System.currentTimeMillis()),
                                    labelColor = DarkTextSecondary,
                                    valueColor = DarkTextPrimary
                                )
                            }
                        }
                    }

                    QrCheckoutStatus.EXPIRED -> {
                        Surface(
                            color = Color(0xFF2B2012),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, SmartOrange.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Checkout session expired. Tap Retry to continue.",
                                style = MaterialTheme.typography.bodySmall,
                                color = SmartOrangeLight,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    else -> {
                        if (showUnreachableState) {
                            Surface(
                                color = Color(0xFF2B1818),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFF7F1D1D)),
                                modifier = Modifier.fillMaxWidth().testTag("backend_unreachable_banner")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.WifiOff,
                                            contentDescription = "Connection error",
                                            tint = Color(0xFFFCA5A5),
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = session.apiDiagnostic.ifBlank {
                                                session.statusMessage.ifBlank {
                                                    "Payment server is unreachable. Please check your connection and try again."
                                                }
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFFFEE2E2)
                                        )
                                    }
                                }
                            }
                        } else if (session.status == QrCheckoutStatus.FAILED && session.statusMessage.isNotBlank()) {
                            Surface(
                                color = Color(0xFF2B1818),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFF7F1D1D)),
                                modifier = Modifier.fillMaxWidth().testTag("checkout_failed_banner")
                            ) {
                                Text(
                                    text = session.statusMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFFEE2E2),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                )
                            }
                        } else if (session.status == QrCheckoutStatus.CANCELLED && session.statusMessage.isNotBlank()) {
                            Surface(
                                color = Color(0xFF2B2012),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, SmartOrange.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth().testTag("checkout_cancelled_banner")
                            ) {
                                Text(
                                    text = session.statusMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SmartOrangeLight,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                )
                            }
                        } else if (!actionFeedback.isNullOrBlank()) {
                            Text(
                                text = actionFeedback ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFCA5A5)
                            )
                        } else if (session.apiDiagnostic.isNotBlank()) {
                            Surface(
                                color = Color(0xFF2B1818),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFF7F1D1D)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = session.apiDiagnostic,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFFEE2E2),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                )
                            }
                        }

                        if (session.hasGatewaySession) {
                            OutlinedButton(
                                onClick = onVerifyWithBackend,
                                enabled = !isBusy,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, DarkOutline),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = DarkTextPrimary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("verify_razorpay_backend_button")
                            ) {
                                Text(
                                    text = if (isBusy) "Checking Status..." else "Verify Payment Status",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }

                // Primary Demo Pay button (Debug/Demo builds only)
                if (enableDemoMockPayment &&
                    onDemoPay != null &&
                    session.status != QrCheckoutStatus.SUCCESS &&
                    session.status != QrCheckoutStatus.EXPIRED
                ) {
                    Button(
                        onClick = onDemoPay,
                        enabled = !anyBusy,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SmartOrange,
                            contentColor = Color(0xFF1A1209),
                            disabledContainerColor = SmartOrange.copy(alpha = 0.6f),
                            disabledContentColor = Color(0xFF1A1209)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("demo_mock_pay_button")
                    ) {
                        if (isDemoBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFF1A1209)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Processing Demo Payment...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Pay Now (Demo)", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Bottom Cancel / Pay Action Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (session.status != QrCheckoutStatus.SUCCESS) {
                        TextButton(
                            onClick = onDismiss,
                            enabled = !anyBusy,
                            colors = ButtonDefaults.textButtonColors(contentColor = DarkTextSecondary),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Cancel", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    when (session.status) {
                        QrCheckoutStatus.SUCCESS -> {
                            Button(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SmartOrange,
                                    contentColor = Color(0xFF1A1209)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("qr_done_button")
                            ) {
                                Text("Done", fontWeight = FontWeight.Bold)
                            }
                        }

                        QrCheckoutStatus.EXPIRED -> {
                            Button(
                                onClick = onRegenerateQr,
                                enabled = !anyBusy,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SmartOrange,
                                    contentColor = Color(0xFF1A1209)
                                ),
                                modifier = Modifier
                                    .weight(1.4f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("regenerate_qr_button")
                            ) {
                                Text("Retry", fontWeight = FontWeight.Bold)
                            }
                        }

                        QrCheckoutStatus.FAILED, QrCheckoutStatus.CANCELLED -> {
                            val showDemoButton = enableDemoMockPayment && onDemoPay != null
                            Button(
                                onClick = {
                                    onRetryCheckout()
                                    triggerSandboxCheckout()
                                },
                                enabled = !anyBusy,
                                shape = RoundedCornerShape(12.dp),
                                border = if (showDemoButton) BorderStroke(1.dp, DarkOutline) else null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (showDemoButton) DarkCard else SmartOrange,
                                    contentColor = if (showDemoButton) DarkTextPrimary else Color(0xFF1A1209)
                                ),
                                modifier = Modifier
                                    .weight(1.4f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("retry_checkout_same_order_button")
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = if (showDemoButton) DarkTextPrimary else Color(0xFF1A1209)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Connecting...", fontWeight = FontWeight.Bold)
                                } else {
                                    Text("Retry Pay", fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        QrCheckoutStatus.PENDING -> {
                            val showDemoButton = enableDemoMockPayment && onDemoPay != null
                            Button(
                                onClick = { triggerSandboxCheckout() },
                                enabled = !anyBusy,
                                shape = RoundedCornerShape(12.dp),
                                border = if (showDemoButton) BorderStroke(1.dp, DarkOutline) else null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (showDemoButton) DarkCard else SmartOrange,
                                    contentColor = if (showDemoButton) DarkTextPrimary else Color(0xFF1A1209)
                                ),
                                modifier = Modifier
                                    .weight(1.4f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("open_razorpay_test_checkout_button")
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = if (showDemoButton) DarkTextPrimary else Color(0xFF1A1209)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Connecting...", fontWeight = FontWeight.Bold)
                                } else {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Pay Now", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReceiptRow(
    label: String,
    value: String,
    labelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = labelColor)
        Text(
            text = value.ifBlank { "—" },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
    }
}

@Composable
fun MaterialOrderTimelineView(order: MaterialOrder) {
    val currentStep = order.orderStatusEnum.stepIndex
    val historyByStage = remember(order.statusHistory) {
        order.statusHistory.associateBy { it.statusEnum }
    }

    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        OrderStatus.entries.forEachIndexed { idx, stage ->
            val isCompleted = idx < currentStep || (idx == currentStep && order.orderStatusEnum == OrderStatus.DELIVERED)
            val isCurrent = idx == currentStep && order.orderStatusEnum != OrderStatus.DELIVERED
            val historyEntry = historyByStage[stage]
            val dotColor = when {
                isCompleted -> VerifiedEmerald
                isCurrent -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outline
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(24.dp).fillMaxHeight()
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(dotColor.copy(alpha = if (isCompleted || isCurrent) 1f else 0.35f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isCompleted) {
                            Icon(Icons.Default.Check, contentDescription = "Completed", tint = Color.White, modifier = Modifier.size(14.dp))
                        } else if (isCurrent) {
                            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Color.White))
                        }
                    }
                    if (idx < OrderStatus.entries.lastIndex) {
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .weight(1f)
                                .defaultMinSize(minHeight = 26.dp)
                                .background(
                                    if (idx < currentStep) VerifiedEmerald else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                )
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f).padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stage.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (isCompleted || isCurrent) FontWeight.Bold else FontWeight.Medium,
                        color = if (isCompleted || isCurrent) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = historyEntry?.remarks?.ifBlank { stage.summary } ?: stage.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (historyEntry != null && historyEntry.timestampEpochMs > 0L) {
                        Text(
                            text = "${formatEpochMs(historyEntry.timestampEpochMs)} • ${historyEntry.updatedByName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MaterialOrderDetailDialog(
    order: MaterialOrder,
    onRaiseComplaint: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartBuildLogo(size = 34.dp, cornerRadius = 8.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Order ${order.orderNumber}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text(order.supplierName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 470.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(
                        text = "Pay: ${order.paymentStatusEnum.label}",
                        containerColor = if (order.paymentStatusEnum == PaymentStatus.SUCCESS) VerifiedEmeraldContainer else DangerCrimsonContainer,
                        contentColor = if (order.paymentStatusEnum == PaymentStatus.SUCCESS) VerifiedEmerald else DangerCrimson
                    )
                    OrderStatusPill(order.orderStatusEnum)
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Customer: ${order.customerName}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text("Delivery Address: ${order.deliveryAddress}", style = MaterialTheme.typography.bodySmall)
                        if (order.projectName.isNotBlank()) {
                            Text("Project: ${order.projectName}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        if (order.estimatedDeliveryDate.isNotBlank()) {
                            Text("Est. Delivery: ${order.estimatedDeliveryDate}", style = MaterialTheme.typography.labelMedium, color = VerifiedEmerald)
                        }
                        if (order.deliveryPartner.isNotBlank() || order.trackingId.isNotBlank()) {
                            Text(
                                text = "Dispatch: ${order.deliveryPartner.ifBlank { "Assigned Carrier" }} • Tracking: ${order.trackingId.ifBlank { "Pending" }}",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        if (order.dispatchRemarks.isNotBlank()) {
                            Text("Remarks: ${order.dispatchRemarks}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("Payment Ref: ${order.razorpayPaymentId.ifBlank { order.transactionRef }}", style = MaterialTheme.typography.labelSmall)
                        if (order.razorpayOrderId.isNotBlank()) {
                            Text("Razorpay Order: ${order.razorpayOrderId}", style = MaterialTheme.typography.labelSmall, color = InfoBlue)
                        }
                    }
                }

                Text("5-Stage Delivery Progress", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                MaterialOrderTimelineView(order = order)

                HorizontalDivider()
                Text("Order Items (${order.items.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                order.items.forEach { line ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(line.productName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text("${line.quantity} x ${formatInr(line.unitPrice)} (${line.unit})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(formatInr(line.lineTotal), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Material Subtotal", style = MaterialTheme.typography.bodySmall)
                    Text(formatInr(order.subtotal + order.bulkDiscountAmount), style = MaterialTheme.typography.bodySmall)
                }
                if (order.bulkDiscountAmount > 0.0) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Bulk Discount", style = MaterialTheme.typography.bodySmall, color = VerifiedEmerald)
                        Text("- ${formatInr(order.bulkDiscountAmount)}", style = MaterialTheme.typography.bodySmall, color = VerifiedEmerald)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Delivery Charges", style = MaterialTheme.typography.bodySmall)
                    Text(if (order.deliveryCharge <= 0.0) "FREE" else formatInr(order.deliveryCharge), style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("GST (18%)", style = MaterialTheme.typography.bodySmall)
                    Text(formatInr(order.gstAmount), style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Total Paid", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(MaterialOrderCalculator.formatInr(order.totalAmount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Close") }
        },
        dismissButton = if (onRaiseComplaint != null) {
            {
                OutlinedButton(
                    onClick = onRaiseComplaint,
                    modifier = Modifier.testTag("order_raise_complaint_button")
                ) {
                    Text("Raise Complaint", color = DangerCrimson)
                }
            }
        } else null
    )
}

@Composable
fun UpdateOrderStatusDialog(
    order: MaterialOrder,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        newStatus: OrderStatus,
        estimatedDeliveryDate: String,
        deliveryPartner: String,
        trackingId: String,
        remarks: String
    ) -> Unit
) {
    var selectedStatus by remember(order.id) {
        mutableStateOf(order.orderStatusEnum.nextStage() ?: order.orderStatusEnum)
    }
    var eta by remember(order.id) { mutableStateOf(order.estimatedDeliveryDate) }
    var partner by remember(order.id) { mutableStateOf(order.deliveryPartner) }
    var trackingId by remember(order.id) { mutableStateOf(order.trackingId) }
    var remarks by remember(order.id) { mutableStateOf(order.dispatchRemarks) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Update Order ${order.orderNumber}", fontWeight = FontWeight.Bold)
                Text("${order.customerName} • ${order.supplierName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Select Order Stage", style = MaterialTheme.typography.labelLarge)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OrderStatus.entries.forEach { st ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { selectedStatus = st },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = selectedStatus == st, onClick = { selectedStatus = st })
                            Column {
                                Text(st.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(st.summary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = eta,
                    onValueChange = { eta = it },
                    label = { Text("Estimated Delivery Date") },
                    placeholder = { Text("e.g. Tomorrow, 4:00 PM") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = partner,
                    onValueChange = { partner = it },
                    label = { Text("Delivery Partner / Vehicle") },
                    placeholder = { Text("e.g. SmartFleet MH-12-TR-4421") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = trackingId,
                    onValueChange = { trackingId = it },
                    label = { Text("Tracking ID / LR Number") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = remarks,
                    onValueChange = { remarks = it },
                    label = { Text("Dispatch Remarks") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selectedStatus, eta.trim(), partner.trim(), trackingId.trim(), remarks.trim()) },
                enabled = !isBusy,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_order_status_button")
            ) {
                Text("Update & Notify")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Cancel") } }
    )
}
