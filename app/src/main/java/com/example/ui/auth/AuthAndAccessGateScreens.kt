package com.example.ui.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.core.GstinValidationResult
import com.example.core.PickedBusinessDocument
import com.example.data.model.AccessStatus
import com.example.data.model.BusinessDocType
import com.example.data.model.BusinessDocument
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import com.example.data.repository.onGoogleSignInClicked
import com.example.ui.components.AccessStatusPill
import com.example.ui.components.BusinessDocumentPreviewDialog
import com.example.ui.components.SmartBuildBrandBadge
import com.example.ui.theme.*

enum class RegistrationStartPath {
    CUSTOMER,
    BUSINESS
}

@Composable
fun AuthScreen(
    onAuthSuccess: (RegistrationStartPath?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun launchGoogleAuth(path: RegistrationStartPath?) {
        errorMessage = null
        isLoading = true
        onGoogleSignInClicked(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = {
                isLoading = false
                onAuthSuccess(path)
            },
            onAuthError = { msg ->
                isLoading = false
                errorMessage = msg
            },
            scope = scope,
            onAuthCancelled = { isLoading = false }
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SmartBuildBrandBadge(subtitle = "Account Registration & Sign In")

            Spacer(Modifier.height(4.dp))

            Text(
                text = "Create an Account",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )

            // Option 1: Register as Customer
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isLoading) { launchGoogleAuth(RegistrationStartPath.CUSTOMER) }
                    .testTag("start_register_customer_card"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(VerifiedEmeraldContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Home, contentDescription = "Register as Customer", tint = VerifiedEmerald)
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Register as Customer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Full name, mobile number & email for immediate Customer Dashboard access.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null)
                }
            }

            // Option 2: Register as Business
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isLoading) { launchGoogleAuth(RegistrationStartPath.BUSINESS) }
                    .testTag("start_register_business_card"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(PendingAmberContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.BusinessCenter, contentDescription = "Register as Business", tint = PendingAmber)
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Register as Business", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Business profile, GSTIN & verification documents for Construction Companies, Architects & Suppliers.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null)
                }
            }

            if (errorMessage != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Text(
                        text = errorMessage ?: "",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Text(
                text = "Already registered?",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = { launchGoogleAuth(null) },
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("google_sign_in_button"),
                shape = RoundedCornerShape(16.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Default.AccountCircle, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text("Sign In with Google", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
            }

            Text(
                text = "Secured by Google Identity & Firebase Security Rules",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun RoleApplicationScreen(
    defaultName: String,
    email: String,
    initialPath: RegistrationStartPath?,
    existingAccount: UserAccount?,
    existingDocuments: List<BusinessDocument>,
    initialBusinessStep: Int,
    gstinCheckResult: GstinValidationResult?,
    isCheckingGstin: Boolean,
    isSubmitting: Boolean,
    actionMessage: String?,
    onVerifyGstinUnique: (String) -> Unit,
    onClearGstinCheck: () -> Unit,
    onSubmit: (
        fullName: String,
        phone: String,
        address: String,
        role: UserRole,
        businessName: String,
        gstin: String,
        businessEmail: String,
        businessAddress: String,
        mobileVerified: Boolean,
        specialization: String,
        location: String,
        experienceYears: Long,
        startingPrice: Double,
        bio: String,
        uploadedDocuments: Map<BusinessDocType, PickedBusinessDocument>
    ) -> Unit,
    onBack: (() -> Unit)? = null,
    onSignOut: () -> Unit
) {
    var isolatedPath by remember(existingAccount?.uid, initialPath) {
        mutableStateOf(
            when {
                existingAccount != null && existingAccount.roleEnum != UserRole.CUSTOMER && existingAccount.roleEnum != UserRole.ADMIN ->
                    RegistrationStartPath.BUSINESS
                existingAccount != null && existingAccount.roleEnum == UserRole.CUSTOMER ->
                    RegistrationStartPath.CUSTOMER
                else -> initialPath
            }
        )
    }

    var customerFullName by remember(existingAccount?.uid) {
        mutableStateOf(existingAccount?.fullName?.ifBlank { defaultName } ?: defaultName)
    }
    var customerPhone by remember(existingAccount?.uid) { mutableStateOf(existingAccount?.phone ?: "") }
    var customerAddress by remember(existingAccount?.uid) { mutableStateOf(existingAccount?.address ?: "") }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val canGoBackToChooser = onBack != null || (existingAccount == null && initialPath == null && isolatedPath != null)
                    if (canGoBackToChooser) {
                        IconButton(
                            onClick = {
                                if (onBack != null) onBack() else isolatedPath = null
                            },
                            modifier = Modifier.testTag("registration_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                    SmartBuildBrandBadge(
                        subtitle = when (isolatedPath) {
                            RegistrationStartPath.CUSTOMER -> "Customer Sign Up"
                            RegistrationStartPath.BUSINESS -> "Business Sign Up"
                            null -> "Select Registration Type"
                        }
                    )
                }
                IconButton(onClick = onSignOut, modifier = Modifier.testTag("app_sign_out_button")) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign out")
                }
            }

            when (isolatedPath) {
                null -> {
                    Text(
                        text = "Complete Registration",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Signed in as $email. Choose how you want to register:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { isolatedPath = RegistrationStartPath.CUSTOMER }
                            .testTag("choose_customer_registration_card"),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.Home, contentDescription = null, tint = VerifiedEmerald)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Register as Customer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("Customer Sign Up form", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null)
                        }
                    }
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { isolatedPath = RegistrationStartPath.BUSINESS }
                            .testTag("choose_business_registration_card"),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.BusinessCenter, contentDescription = null, tint = PendingAmber)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Register as Business", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("Business details & document verification", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null)
                        }
                    }
                }

                RegistrationStartPath.CUSTOMER -> {
                    Text(
                        text = "Customer Sign Up",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Enter your contact details below to complete registration.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (!actionMessage.isNullOrBlank()) {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                            Text(actionMessage, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    OutlinedTextField(
                        value = customerFullName,
                        onValueChange = { customerFullName = it },
                        label = { Text("Full Name *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("reg_full_name")
                    )
                    OutlinedTextField(
                        value = customerPhone,
                        onValueChange = { customerPhone = it },
                        label = { Text("Mobile Number *") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth().testTag("reg_phone")
                    )
                    OutlinedTextField(
                        value = email,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Verified Email Address") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("reg_email_readonly")
                    )
                    OutlinedTextField(
                        value = customerAddress,
                        onValueChange = { customerAddress = it },
                        label = { Text("City / Address") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("reg_address")
                    )

                    val customerValid = customerFullName.trim().length >= 2 &&
                        customerPhone.filter(Char::isDigit).length >= 10

                    Button(
                        onClick = {
                            onSubmit(
                                customerFullName,
                                customerPhone,
                                customerAddress,
                                UserRole.CUSTOMER,
                                "",
                                "",
                                email,
                                customerAddress,
                                false,
                                "",
                                "",
                                0L,
                                0.0,
                                "",
                                emptyMap()
                            )
                        },
                        enabled = customerValid && !isSubmitting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("submit_access_request_button"),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text(
                                text = "Complete Customer Registration",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                RegistrationStartPath.BUSINESS -> {
                    BusinessRegistrationWizard(
                        defaultName = defaultName,
                        accountEmail = email,
                        existingAccount = existingAccount,
                        existingDocuments = existingDocuments,
                        initialStep = initialBusinessStep,
                        gstinCheckResult = gstinCheckResult,
                        isCheckingGstin = isCheckingGstin,
                        isSubmitting = isSubmitting,
                        actionMessage = actionMessage,
                        onVerifyGstinUnique = onVerifyGstinUnique,
                        onClearGstinCheck = onClearGstinCheck,
                        onSubmitBusiness = { ownerName, phone, addr, role, bizName, gstin, bizEmail, bizAddr, mobVerified, spec, loc, exp, price, bio, docs ->
                            onSubmit(
                                ownerName,
                                phone,
                                addr,
                                role,
                                bizName,
                                gstin,
                                bizEmail,
                                bizAddr,
                                mobVerified,
                                spec,
                                loc,
                                exp,
                                price,
                                bio,
                                docs
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun PendingAccessScreen(
    account: UserAccount,
    documents: List<BusinessDocument>,
    onResubmitClick: (startStep: Int) -> Unit,
    onSignOut: () -> Unit
) {
    val status = account.accessStatusEnum
    var previewDocument by remember { mutableStateOf<BusinessDocument?>(null) }

    val icon: ImageVector
    val tint: Color
    val title: String
    val subtitle: String
    when (status) {
        AccessStatus.PENDING -> {
            icon = Icons.Default.HourglassTop
            tint = PendingAmber
            title = "Application Under Review"
            subtitle = "Your ${account.roleEnum.displayName} registration and verification documents are under review by the administrator. Your dashboard will unlock automatically once approved."
        }
        AccessStatus.ACTION_REQUIRED -> {
            icon = Icons.Default.EditNote
            tint = InfoBlue
            title = "Corrections / Additional Documents Required"
            subtitle = "The administrator requested updates to your business details or documents before approving dashboard access."
        }
        AccessStatus.REJECTED -> {
            icon = Icons.Default.Block
            tint = DangerCrimson
            title = "Business Application Rejected"
            subtitle = "Your application could not be approved as submitted. Review the rejection reason below and update your details to resubmit."
        }
        else -> {
            icon = Icons.Default.PauseCircle
            tint = DangerCrimson
            title = "Account Access Suspended"
            subtitle = "Your dashboard access is currently suspended by the administrator."
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start
            ) {
                SmartBuildBrandBadge(subtitle = "Business Verification Status")
            }
            Spacer(Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(42.dp))
            }
            AccessStatusPill(status)
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Business: ${account.businessName.ifBlank { account.fullName }}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("Owner: ${account.fullName} • ${account.email}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (account.gstin.isNotBlank()) {
                        Text("GSTIN: ${account.gstin}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    if (account.rejectionReason.isNotBlank()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text("Rejection / Correction Reason: ${account.rejectionReason}", style = MaterialTheme.typography.bodyMedium, color = DangerCrimson)
                    }
                    if (account.adminNote.isNotBlank()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text("Admin Remarks: ${account.adminNote}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            if (documents.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Submitted Verification Documents (${documents.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        documents.forEach { doc ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { previewDocument = doc }
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(doc.label.ifBlank { doc.docTypeEnum.defaultTitle }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text("${doc.fileName} • ${doc.verificationStatus}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (doc.adminRemarks.isNotBlank()) {
                                        Text("Note: ${doc.adminRemarks}", style = MaterialTheme.typography.labelSmall, color = DangerCrimson)
                                    }
                                }
                                Text("View", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }

            if (status == AccessStatus.ACTION_REQUIRED || status == AccessStatus.REJECTED) {
                Button(
                    onClick = {
                        onResubmitClick(if (status == AccessStatus.ACTION_REQUIRED) 2 else 1)
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("resubmit_application_button")
                ) {
                    Text(
                        if (status == AccessStatus.ACTION_REQUIRED) "Update Documents & Resubmit"
                        else "Edit & Resubmit Application"
                    )
                }
            }

            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("pending_sign_out_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Sign Out")
            }
        }
    }

    if (previewDocument != null) {
        BusinessDocumentPreviewDialog(
            document = previewDocument!!,
            onDismiss = { previewDocument = null }
        )
    }
}
