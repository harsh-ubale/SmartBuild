package com.example.ui.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.BusinessDocumentHelper
import com.example.core.GstinValidationResult
import com.example.core.GstinValidator
import com.example.core.PickedBusinessDocument
import com.example.data.model.BusinessDocType
import com.example.data.model.BusinessDocument
import com.example.data.model.UserAccount
import com.example.data.model.UserRole
import com.example.ui.components.BusinessDocumentPreviewDialog
import com.example.ui.theme.*
import com.google.firebase.Firebase
import com.google.firebase.FirebaseException
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

@Composable
fun BusinessRegistrationWizard(
    defaultName: String,
    accountEmail: String,
    existingAccount: UserAccount?,
    existingDocuments: List<BusinessDocument>,
    initialStep: Int,
    gstinCheckResult: GstinValidationResult?,
    isCheckingGstin: Boolean,
    isSubmitting: Boolean,
    actionMessage: String?,
    onVerifyGstinUnique: (String) -> Unit,
    onClearGstinCheck: () -> Unit,
    onSubmitBusiness: (
        ownerFullName: String,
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
    ) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stateKey = existingAccount?.uid ?: "new_business"

    var currentStep by rememberSaveable(stateKey, initialStep) { mutableIntStateOf(initialStep.coerceIn(1, 3)) }

    var selectedRoleName by rememberSaveable(stateKey) {
        mutableStateOf(
            existingAccount?.roleEnum?.takeIf {
                it in listOf(UserRole.CONTRACTOR, UserRole.DESIGNER, UserRole.SUPPLIER)
            }?.name ?: UserRole.CONTRACTOR.name
        )
    }
    val selectedRole = runCatching { UserRole.valueOf(selectedRoleName) }.getOrDefault(UserRole.CONTRACTOR)
    var ownerFullName by rememberSaveable(stateKey) {
        mutableStateOf(existingAccount?.fullName?.ifBlank { defaultName } ?: defaultName)
    }
    var businessName by rememberSaveable(stateKey) { mutableStateOf(existingAccount?.businessName ?: "") }
    var gstinInput by rememberSaveable(stateKey) { mutableStateOf(existingAccount?.gstin ?: "") }
    var registeredMobile by rememberSaveable(stateKey) { mutableStateOf(existingAccount?.phone ?: "") }
    var mobileVerified by rememberSaveable(stateKey) { mutableStateOf(existingAccount?.mobileVerified ?: false) }
    var businessEmail by rememberSaveable(stateKey) {
        mutableStateOf(existingAccount?.businessEmail?.ifBlank { accountEmail } ?: accountEmail)
    }
    var businessAddress by rememberSaveable(stateKey) {
        mutableStateOf(existingAccount?.businessAddress?.ifBlank { existingAccount.address } ?: "")
    }
    var serviceCity by rememberSaveable(stateKey) { mutableStateOf(existingAccount?.location ?: "") }
    var specialization by rememberSaveable(stateKey) { mutableStateOf(existingAccount?.specialization ?: "") }
    var experienceYears by rememberSaveable(stateKey) {
        mutableStateOf(existingAccount?.experienceYears?.takeIf { it > 0 }?.toString() ?: "")
    }
    var startingPrice by rememberSaveable(stateKey) {
        mutableStateOf(existingAccount?.startingPrice?.takeIf { it > 0 }?.toLong()?.toString() ?: "")
    }
    var bio by rememberSaveable(stateKey) { mutableStateOf(existingAccount?.bio ?: "") }

    // Firebase Phone Auth OTP state
    var otpVerificationId by remember { mutableStateOf<String?>(null) }
    var otpCodeInput by remember { mutableStateOf("") }
    var isSendingOtp by remember { mutableStateOf(false) }
    var isVerifyingOtp by remember { mutableStateOf(false) }
    var otpStatusMessage by remember { mutableStateOf<String?>(null) }

    // Document uploads state
    val pickedDocuments = remember { mutableStateMapOf<BusinessDocType, PickedBusinessDocument>() }
    var activePickerDocTypeName by rememberSaveable { mutableStateOf<String?>(null) }
    var isProcessingDoc by remember { mutableStateOf(false) }
    var docErrorMessage by remember { mutableStateOf<String?>(null) }
    var previewDocument by remember { mutableStateOf<BusinessDocument?>(null) }

    val existingDocsByType = remember(existingDocuments) {
        existingDocuments.associateBy { it.docTypeEnum }
    }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val targetType = activePickerDocTypeName?.let { name ->
            runCatching { BusinessDocType.valueOf(name) }.getOrNull()
        } ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        docErrorMessage = null
        isProcessingDoc = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                BusinessDocumentHelper.readAndPrepareDocument(context, uri)
            }
            isProcessingDoc = false
            res.onSuccess { picked ->
                pickedDocuments[targetType] = picked
            }.onFailure { err ->
                docErrorMessage = err.localizedMessage ?: "Could not load selected file."
            }
        }
    }

    val localGstinValidation = remember(gstinInput) { GstinValidator.validate(gstinInput) }
    val normalizedGstin = localGstinValidation.normalizedGstin
    val effectiveGstinValid = localGstinValidation.isValid &&
        (gstinCheckResult == null || gstinCheckResult.normalizedGstin != normalizedGstin || gstinCheckResult.isValid)

    val allRequiredDocsReady = remember(pickedDocuments.toMap(), existingDocsByType) {
        BusinessDocType.entries.all { docType ->
            pickedDocuments.containsKey(docType) || existingDocsByType.containsKey(docType)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Step Progress Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                1 to "1. Business",
                2 to "2. Documents",
                3 to "3. Submit"
            ).forEach { (stepNum, title) ->
                val isCurrent = currentStep == stepNum
                val isCompleted = currentStep > stepNum
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    color = when {
                        isCurrent -> MaterialTheme.colorScheme.primaryContainer
                        isCompleted -> VerifiedEmeraldContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    border = if (isCurrent) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isCurrent || isCompleted) FontWeight.Bold else FontWeight.Medium,
                        color = when {
                            isCurrent -> MaterialTheme.colorScheme.onPrimaryContainer
                            isCompleted -> VerifiedEmerald
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }
        }

        if (!actionMessage.isNullOrBlank()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Text(actionMessage, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
            }
        }

        if (existingAccount != null && (existingAccount.adminNote.isNotBlank() || existingAccount.rejectionReason.isNotBlank())) {
            Card(
                colors = CardDefaults.cardColors(containerColor = PendingAmberContainer),
                border = BorderStroke(1.dp, PendingAmber.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Admin Review Feedback", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PendingAmber)
                    if (existingAccount.rejectionReason.isNotBlank()) {
                        Text("Reason: ${existingAccount.rejectionReason}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (existingAccount.adminNote.isNotBlank()) {
                        Text("Remarks: ${existingAccount.adminNote}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        when (currentStep) {
            1 -> {
                Text("Step 1 — Business Details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Business Type *", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        UserRole.CONTRACTOR to "Construction Co.",
                        UserRole.DESIGNER to "Architect / Designer",
                        UserRole.SUPPLIER to "Material Supplier"
                    ).forEach { (role, label) ->
                        FilterChip(
                            selected = selectedRole == role,
                            onClick = { selectedRoleName = role.name },
                            label = { Text(label) },
                            modifier = Modifier.testTag("select_role_${role.name.lowercase()}")
                        )
                    }
                }

                OutlinedTextField(
                    value = ownerFullName,
                    onValueChange = { ownerFullName = it },
                    label = { Text("Business Owner's Full Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("reg_full_name")
                )
                OutlinedTextField(
                    value = businessName,
                    onValueChange = { businessName = it },
                    label = { Text("Company / Business Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("reg_business_name")
                )

                // GSTIN Input + Format/Checksum + Duplicate Check
                OutlinedTextField(
                    value = gstinInput,
                    onValueChange = {
                        val updated = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(15)
                        gstinInput = updated
                        onClearGstinCheck()
                    },
                    label = { Text("15-Character GSTIN Number *") },
                    placeholder = { Text("e.g. 07AAACR5055K1Z7 or 27AABCU9603R1ZN (All States)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    trailingIcon = {
                        if (isCheckingGstin) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else if (localGstinValidation.isValid && effectiveGstinValid) {
                            Icon(Icons.Default.Verified, contentDescription = "Valid GSTIN", tint = VerifiedEmerald)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("reg_gstin")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        when {
                            gstinInput.isBlank() -> Text(
                                "15-char GSTIN validated for format, check-digit & uniqueness.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            !localGstinValidation.isValid -> Text(
                                localGstinValidation.errorMessage ?: "Invalid GSTIN",
                                style = MaterialTheme.typography.bodySmall,
                                color = DangerCrimson
                            )
                            gstinCheckResult != null && gstinCheckResult.normalizedGstin == normalizedGstin && !gstinCheckResult.isValid -> Text(
                                gstinCheckResult.errorMessage ?: "Duplicate GSTIN detected",
                                style = MaterialTheme.typography.bodySmall,
                                color = DangerCrimson
                            )
                            else -> Text(
                                "Valid GSTIN • State: ${localGstinValidation.stateName} • PAN: ${localGstinValidation.panPart}",
                                style = MaterialTheme.typography.bodySmall,
                                color = VerifiedEmerald
                            )
                        }
                    }
                    TextButton(
                        onClick = { onVerifyGstinUnique(gstinInput) },
                        enabled = localGstinValidation.isValid && !isCheckingGstin,
                        modifier = Modifier.testTag("verify_gstin_button")
                    ) {
                        Text("Check GSTIN")
                    }
                }

                // Registered Mobile Number + Firebase Phone OTP verification
                OutlinedTextField(
                    value = registeredMobile,
                    onValueChange = {
                        registeredMobile = it
                        mobileVerified = false
                        otpVerificationId = null
                    },
                    label = { Text("Registered Mobile Number * (with country code, e.g. +91...)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    trailingIcon = {
                        if (mobileVerified) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = "Mobile verified", tint = VerifiedEmerald)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("reg_phone")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (mobileVerified) "Mobile verified via Firebase OTP" else "Optional: Verify mobile via Firebase SMS OTP",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (mobileVerified) VerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (!mobileVerified) {
                        TextButton(
                            onClick = {
                                val activity = context.findHostActivity()
                                val normalizedPhone = registeredMobile.trim().let {
                                    if (it.startsWith("+")) it else "+91${it.filter(Char::isDigit)}"
                                }
                                if (activity == null || normalizedPhone.filter(Char::isDigit).length < 10) {
                                    otpStatusMessage = "Enter a valid mobile number with country code (e.g. +919876543210)."
                                    return@TextButton
                                }
                                isSendingOtp = true
                                otpStatusMessage = null
                                val options = PhoneAuthOptions.newBuilder(Firebase.auth)
                                    .setPhoneNumber(normalizedPhone)
                                    .setTimeout(60L, TimeUnit.SECONDS)
                                    .setActivity(activity)
                                    .setCallbacks(object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
                                        override fun onVerificationCompleted(credential: PhoneAuthCredential) {
                                            isSendingOtp = false
                                            mobileVerified = true
                                            otpStatusMessage = "Mobile number verified automatically."
                                        }

                                        override fun onVerificationFailed(e: FirebaseException) {
                                            isSendingOtp = false
                                            otpStatusMessage = e.localizedMessage
                                                ?: "SMS OTP requires Firebase Phone Authentication to be enabled in Firebase Console."
                                        }

                                        override fun onCodeSent(
                                            verificationId: String,
                                            token: PhoneAuthProvider.ForceResendingToken
                                        ) {
                                            isSendingOtp = false
                                            otpVerificationId = verificationId
                                            otpStatusMessage = "OTP sent to $normalizedPhone. Enter the 6-digit code below."
                                        }
                                    })
                                    .build()
                                PhoneAuthProvider.verifyPhoneNumber(options)
                            },
                            enabled = !isSendingOtp && registeredMobile.filter(Char::isDigit).length >= 10,
                            modifier = Modifier.testTag("send_otp_button")
                        ) {
                            Text(if (isSendingOtp) "Sending..." else "Send OTP")
                        }
                    }
                }
                if (otpVerificationId != null && !mobileVerified) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = otpCodeInput,
                            onValueChange = { otpCodeInput = it.filter(Char::isDigit).take(6) },
                            label = { Text("6-Digit OTP") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val verId = otpVerificationId ?: return@Button
                                isVerifyingOtp = true
                                scope.launch {
                                    try {
                                        val cred = PhoneAuthProvider.getCredential(verId, otpCodeInput)
                                        val user = Firebase.auth.currentUser
                                        if (user != null) {
                                            user.updatePhoneNumber(cred).await()
                                        }
                                        mobileVerified = true
                                        otpStatusMessage = "Mobile number verified via SMS OTP."
                                    } catch (e: Exception) {
                                        otpStatusMessage = e.localizedMessage ?: "OTP verification failed."
                                    } finally {
                                        isVerifyingOtp = false
                                    }
                                }
                            },
                            enabled = otpCodeInput.length == 6 && !isVerifyingOtp
                        ) {
                            Text(if (isVerifyingOtp) "..." else "Verify")
                        }
                    }
                }
                if (!otpStatusMessage.isNullOrBlank()) {
                    Text(
                        text = otpStatusMessage ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (mobileVerified) VerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedTextField(
                    value = businessEmail,
                    onValueChange = { businessEmail = it },
                    label = { Text("Business Email *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth().testTag("reg_business_email")
                )
                OutlinedTextField(
                    value = businessAddress,
                    onValueChange = { businessAddress = it },
                    label = { Text("Registered Business Address *") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth().testTag("reg_business_address")
                )
                OutlinedTextField(
                    value = serviceCity,
                    onValueChange = { serviceCity = it },
                    label = { Text("Primary Service City / Region *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("reg_service_city")
                )
                OutlinedTextField(
                    value = specialization,
                    onValueChange = { specialization = it },
                    label = { Text("Specialization (e.g. Modern Villas, Turnkey Civil, TMT Steel)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = experienceYears,
                        onValueChange = { experienceYears = it.filter(Char::isDigit) },
                        label = { Text("Years Exp.") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = startingPrice,
                        onValueChange = { startingPrice = it.filter(Char::isDigit) },
                        label = { Text("Starting Price (₹)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = bio,
                    onValueChange = { bio = it },
                    label = { Text("Company Overview / Services") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                val step1Valid = ownerFullName.trim().length >= 2 &&
                    businessName.trim().length >= 2 &&
                    effectiveGstinValid &&
                    registeredMobile.filter(Char::isDigit).length >= 10 &&
                    businessEmail.contains("@") &&
                    businessAddress.trim().length >= 4 &&
                    serviceCity.trim().length >= 2

                Button(
                    onClick = {
                        onVerifyGstinUnique(gstinInput)
                        currentStep = 2
                    },
                    enabled = step1Valid,
                    modifier = Modifier.fillMaxWidth().height(52.dp).testTag("wizard_next_to_docs"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Continue to Document Verification")
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                }
            }

            2 -> {
                Text("Step 2 — Document Verification", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Upload clear PDF, JPG, or PNG copies of your business verification documents. All 4 documents are required for admin review.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (isProcessingDoc) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                if (!docErrorMessage.isNullOrBlank()) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Text(
                            text = docErrorMessage ?: "",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                BusinessDocType.entries.forEach { docType ->
                    val newlyPicked = pickedDocuments[docType]
                    val existingDoc = existingDocsByType[docType]
                    val title = BusinessDocType.titleForRole(docType, selectedRole)
                    val isUploaded = newlyPicked != null || existingDoc != null

                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isUploaded) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isUploaded) VerifiedEmerald.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(if (isUploaded) VerifiedEmeraldContainer else MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (isUploaded) Icons.Default.CheckCircle else Icons.Default.UploadFile,
                                            contentDescription = title,
                                            tint = if (isUploaded) VerifiedEmerald else MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Column {
                                        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        Text(docType.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }

                            if (newlyPicked != null) {
                                Text(
                                    text = "Selected: ${newlyPicked.fileName} (${BusinessDocumentHelper.formatFileSize(newlyPicked.fileSizeBytes)})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = VerifiedEmerald
                                )
                            } else if (existingDoc != null) {
                                Text(
                                    text = "On file: ${existingDoc.fileName} • ${existingDoc.verificationStatus}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (existingDoc.verificationStatus == "CORRECTION_NEEDED") DangerCrimson else VerifiedEmerald
                                )
                                if (existingDoc.adminRemarks.isNotBlank()) {
                                    Text(
                                        text = "Admin note: ${existingDoc.adminRemarks}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = DangerCrimson
                                    )
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        activePickerDocTypeName = docType.name
                                        openDocLauncher.launch(BusinessDocumentHelper.ALLOWED_MIME_TYPES)
                                    },
                                    enabled = !isProcessingDoc && !isSubmitting,
                                    modifier = Modifier.weight(1f).testTag("upload_doc_${docType.name.lowercase()}")
                                ) {
                                    Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isUploaded) "Replace File" else "Upload PDF/JPG/PNG")
                                }
                                if (existingDoc != null && newlyPicked == null) {
                                    TextButton(onClick = { previewDocument = existingDoc }) {
                                        Text("Preview")
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { currentStep = 1 },
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) {
                        Text("Back")
                    }
                    Button(
                        onClick = { currentStep = 3 },
                        enabled = allRequiredDocsReady,
                        modifier = Modifier.weight(1f).height(50.dp).testTag("wizard_next_to_review")
                    ) {
                        Text("Review & Submit")
                    }
                }
            }

            3 -> {
                Text("Step 3 — Review & Submit for Admin Approval", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Business Type: ${selectedRole.displayName}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Text("Owner Name: $ownerFullName", style = MaterialTheme.typography.bodyMedium)
                        Text("Company: $businessName", style = MaterialTheme.typography.bodyMedium)
                        Text("GSTIN: $normalizedGstin (${localGstinValidation.stateName ?: "Valid"})", style = MaterialTheme.typography.bodyMedium)
                        Text("Mobile: $registeredMobile ${if (mobileVerified) "(OTP Verified)" else ""}", style = MaterialTheme.typography.bodySmall)
                        Text("Business Email: $businessEmail", style = MaterialTheme.typography.bodySmall)
                        Text("Address: $businessAddress ($serviceCity)", style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                        Text("Uploaded Documents (${BusinessDocType.entries.size}/4)", style = MaterialTheme.typography.labelLarge)
                        BusinessDocType.entries.forEach { docType ->
                            val picked = pickedDocuments[docType]
                            val existing = existingDocsByType[docType]
                            val fileName = picked?.fileName ?: existing?.fileName ?: "Missing"
                            Text("• ${BusinessDocType.titleForRole(docType, selectedRole)}: $fileName", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                if (gstinCheckResult != null && !gstinCheckResult.isValid) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = gstinCheckResult.errorMessage ?: "GSTIN verification failed.",
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { currentStep = 1 }) {
                                Text("Edit GSTIN")
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { currentStep = 2 },
                        enabled = !isSubmitting,
                        modifier = Modifier.weight(1f).height(52.dp)
                    ) {
                        Text("Back")
                    }
                    Button(
                        onClick = {
                            onSubmitBusiness(
                                ownerFullName,
                                registeredMobile,
                                businessAddress,
                                selectedRole,
                                businessName,
                                normalizedGstin,
                                businessEmail,
                                businessAddress,
                                mobileVerified,
                                specialization,
                                serviceCity,
                                experienceYears.toLongOrNull() ?: 0L,
                                startingPrice.toDoubleOrNull() ?: 0.0,
                                bio,
                                pickedDocuments.toMap()
                            )
                        },
                        enabled = allRequiredDocsReady && effectiveGstinValid && !isSubmitting,
                        modifier = Modifier
                            .weight(1.4f)
                            .height(52.dp)
                            .testTag("submit_access_request_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text("Submit Application", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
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
