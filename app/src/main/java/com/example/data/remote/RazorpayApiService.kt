package com.example.data.remote

import android.util.Log
import com.example.BuildConfig
import com.example.core.MaterialOrderCalculator
import com.example.core.RazorpaySignatureVerifier
import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class BackendHealthStatus(
    val ok: Boolean,
    val status: String,
    val mode: String,
    val razorpayTestMode: Boolean,
    val port: Int,
    val firestoreAdminConfigured: Boolean,
    val keyConfigured: Boolean,
    val backendUrl: String,
    val mockPaymentsEnabled: Boolean = false
)

class PaymentBackendUnreachableException(
    val configuredUrl: String,
    cause: Throwable? = null
) : IllegalStateException("Payment server is unreachable.", cause) {

    fun describeUnreachableReason(isEmulator: Boolean = RazorpayBackendConfig.isLikelyEmulator()): String {
        val cleanUrl = configuredUrl.trim()
        if (cleanUrl.isBlank()) {
            val issue = RazorpayBackendConfig.diagnoseResolutionIssue(isEmulator = isEmulator)
            return if (issue.isNotBlank()) "Payment server is unreachable: $issue" else "Payment server is unreachable."
        }
        val causeSummary = cause?.let { c ->
            val name = c.javaClass.simpleName
            val detail = c.message?.trim()?.take(220).orEmpty()
            if (detail.isNotBlank()) "$name: $detail" else name
        }.orEmpty()
        val envHint = RazorpayBackendConfig.diagnoseConnectionContext(cleanUrl, isEmulator = isEmulator)
        return buildString {
            append("Cannot reach ")
            append(cleanUrl)
            if (causeSummary.isNotBlank()) {
                append(" (")
                append(causeSummary)
                append(")")
            }
            append(". ")
            append(envHint)
        }.trim()
    }
}

class PaymentBackendResponseException(
    val configuredUrl: String,
    val httpCode: Int,
    val redirectLocation: String = "",
    val contentType: String = "",
    message: String
) : IllegalStateException(message) {
    /**
     * Returns true when the failure indicates a hosting proxy/auth redirect, HTML gateway page,
     * missing route, or unavailable server infrastructure — NOT an Express domain validation error
     * (400 business error, 401 token error, 403 disabled/forbidden, 409 already paid).
     */
    fun isInfrastructureOrProxyFailure(): Boolean {
        val msg = message.orEmpty()
        return httpCode in 300..399 ||
            httpCode in setOf(404, 502, 503, 504) ||
            redirectLocation.isNotBlank() ||
            contentType.contains("html", ignoreCase = true) ||
            msg.contains("HTML", ignoreCase = true) ||
            msg.contains("proxy", ignoreCase = true) ||
            msg.contains("FIRESTORE_UNAVAILABLE", ignoreCase = true) ||
            msg.contains("Firestore is not configured", ignoreCase = true)
    }
}

data class RazorpayCheckoutResources(
    val razorpayOrderId: String = "",
    val paymentLinkId: String = "",
    val paymentLinkUrl: String = "",
    val paymentLinkStatus: String = "",
    val referenceId: String = "",
    val qrCodeId: String = "",
    val qrStatus: String = "",
    val qrImageUrl: String = "",
    val qrPayload: String = "",
    val amountPaise: Long = 0L,
    val isLiveApiBacked: Boolean = false,
    val isTestMode: Boolean = true,
    val diagnosticMessage: String = ""
)

data class RazorpayVerificationResult(
    val verified: Boolean,
    val status: String,
    val paymentId: String = "",
    val razorpayOrderId: String = "",
    val razorpaySignature: String = "",
    val signatureVerified: Boolean = false,
    val verificationSource: String = "",
    val amountPaidPaise: Long = 0L,
    val method: String = "",
    val message: String = "",
    val firestoreAdminConfigured: Boolean = false,
    val firestoreUpdated: Boolean = false,
    val alreadyRecovered: Boolean = false,
    val firestoreError: String = "",
    val smartBuildOrderId: String = "",
    val paymentLinkId: String = "",
    val paymentLinkStatus: String = ""
)

data class MockPaymentResult(
    val success: Boolean,
    val verified: Boolean,
    val orderId: String,
    val orderNumber: String,
    val checkoutType: String,
    val amountInr: Double,
    val amountPaise: Long,
    val mockTransactionId: String,
    val transactionRef: String,
    val paymentMode: String,
    val paymentStatus: String,
    val timestampIso: String,
    val timestampEpochMs: Long,
    val firestoreUpdated: Boolean,
    val alreadyProcessed: Boolean,
    val duplicatePrevented: Boolean,
    val message: String
)

data class BackendPaymentStatusResult(
    val success: Boolean,
    val verified: Boolean,
    val orderId: String,
    val orderNumber: String,
    val checkoutType: String,
    val amountInr: Double,
    val amountPaise: Long,
    val paymentMode: String,
    val paymentStatus: String,
    val status: String,
    val orderStatus: String,
    val mockTransactionId: String,
    val transactionRef: String,
    val timestampIso: String
)

/**
 * Secret-free Razorpay Test Mode client for SmartBuild Android.
 *
 * Security invariants:
 * - No Razorpay Key Secret or Webhook Secret ever enters the Android app.
 * - All Razorpay Order creation (`POST /api/razorpay/orders`), HMAC-SHA256 verification
 *   (`POST /api/razorpay/verify`), status polling (`GET /api/razorpay/payment-status`),
 *   and Standard Checkout browser pages (`GET /checkout`) run on the SmartBuild verifier backend.
 * - Authenticated requests include the signed-in customer's Firebase ID token (`Authorization: Bearer`).
 * - Blocks Live Mode keys (`rzp_live_*`); enforces Test Mode (`rzp_test_*`) exclusively.
 */
class RazorpayApiService(
    private val keyId: String = BuildConfig.RAZORPAY_KEY_ID,
    @Suppress("unused")
    private val merchantVpa: String = BuildConfig.RAZORPAY_MERCHANT_VPA,
    private val backendUrl: String = RazorpayBackendConfig.resolveBackendUrl(),
    private val client: OkHttpClient = defaultClient(),
    private val idTokenProvider: suspend () -> String? = { null },
    private val backendUrlProvider: (() -> String)? = null
) {
    val cleanKeyId: String get() = keyId.trim()

    val cleanBackendUrl: String
        get() {
            val raw = backendUrlProvider?.invoke() ?: backendUrl
            val normalized = RazorpayBackendConfig.normalizeBackendUrl(raw)
            if (normalized.isBlank()) {
                return if (backendUrlProvider != null) {
                    RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL
                } else {
                    ""
                }
            }
            return RazorpayBackendConfig.sanitizePublicBackendUrl(normalized)
                .ifBlank { RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL }
        }

    val hasBackendUrl: Boolean
        get() = cleanBackendUrl.isNotBlank()

    val isLiveKeyConfigured: Boolean
        get() = RazorpaySignatureVerifier.isLiveModeKey(cleanKeyId)

    val isTestMode: Boolean
        get() = !isLiveKeyConfigured &&
            (cleanKeyId.isBlank() ||
                cleanKeyId.contains("PLACEHOLDER", ignoreCase = true) ||
                RazorpaySignatureVerifier.isTestModeKey(cleanKeyId))

    val hasValidTestKeyId: Boolean
        get() = !isLiveKeyConfigured &&
            !cleanKeyId.contains("PLACEHOLDER", ignoreCase = true) &&
            RazorpaySignatureVerifier.isTestModeKey(cleanKeyId)

    val hasValidTestConfig: Boolean
        get() = hasBackendUrl && isTestMode

    private fun ensureTestModeAllowed(): String? {
        if (isLiveKeyConfigured) {
            return "Live Mode Razorpay keys (rzp_live_*) are blocked. SmartBuild requires Razorpay Test Mode credentials (rzp_test_*) only."
        }
        val clean = cleanKeyId
        if (clean.isNotBlank() &&
            !clean.contains("PLACEHOLDER", ignoreCase = true) &&
            !RazorpaySignatureVerifier.isTestModeKey(clean)
        ) {
            return "Invalid RAZORPAY_KEY_ID format. SmartBuild permits Test Mode keys (rzp_test_*) only."
        }
        return null
    }

    /**
     * Checks verifier server reachability via `GET /health` before creating orders or opening
     * browser checkout. Returns [PaymentBackendUnreachableException] on connection/timeout failures
     * without mislabeling the checkout as payment failed.
     */
    suspend fun checkBackendHealth(
        allowMockOnly: Boolean = false,
        fastProbe: Boolean = false
    ): Result<BackendHealthStatus> = withContext(Dispatchers.IO) {
        try {
            ensureTestModeAllowed()?.let { err ->
                return@withContext Result.failure(IllegalStateException(err))
            }
            val targetUrl = cleanBackendUrl
            if (targetUrl.isBlank()) {
                val diag = RazorpayBackendConfig.diagnoseResolutionIssue()
                logWarn("GET /health aborted: backend URL is blank. $diag")
                return@withContext Result.failure(PaymentBackendUnreachableException(""))
            }
            logInfo("HTTP GET $targetUrl/health")
            val healthClient = client.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(if (fastProbe) 1800L else 8000L, TimeUnit.MILLISECONDS)
                .readTimeout(if (fastProbe) 2500L else 10000L, TimeUnit.MILLISECONDS)
                .callTimeout(if (fastProbe) 3000L else 12000L, TimeUnit.MILLISECONDS)
                .build()
            val req = Request.Builder()
                .url("$targetUrl/health")
                .header("Accept", "application/json")
                .get()
                .build()
            healthClient.newCall(req).execute().use { response ->
                val contentType = (response.header("Content-Type")
                    ?: response.body?.contentType()?.toString())
                    .orEmpty()
                    .trim()

                if (response.isRedirect || response.code in 300..399) {
                    val location = response.header("Location").orEmpty().trim()
                    val reason = buildString {
                        append("Health check HTTP ${response.code} redirected")
                        if (location.isNotBlank()) append(" to '$location'")
                        append(" instead of returning JSON from $targetUrl/health")
                        if (location.contains("cookie_check", ignoreCase = true) ||
                            location.contains("auth", ignoreCase = true) ||
                            RazorpayBackendConfig.isAiStudioPreviewUrl(targetUrl)
                        ) {
                            append(" (blocked by AI Studio preview auth proxy — deploy backend/razorpay-verifier to Cloud Run and set RAZORPAY_BACKEND_URL)")
                        }
                        append(".")
                    }
                    logWarn("GET $targetUrl/health failed: $reason (Content-Type=$contentType)")
                    return@withContext Result.failure(
                        PaymentBackendResponseException(
                            configuredUrl = targetUrl,
                            httpCode = response.code,
                            redirectLocation = location,
                            contentType = contentType,
                            message = reason
                        )
                    )
                }

                val raw = response.body?.string().orEmpty()
                val looksLikeHtml = contentType.contains("html", ignoreCase = true) ||
                    raw.trimStart().startsWith("<")
                if (looksLikeHtml) {
                    val reason = "Health check HTTP ${response.code} returned HTML (${contentType.ifBlank { "text/html" }}) instead of application/json (auth/proxy page reached instead of Razorpay backend)."
                    logWarn("GET $targetUrl/health failed: $reason")
                    return@withContext Result.failure(
                        PaymentBackendResponseException(
                            configuredUrl = targetUrl,
                            httpCode = response.code,
                            contentType = contentType,
                            message = reason
                        )
                    )
                }

                val json = runCatching { mapAdapter.fromJson(raw) }.getOrNull()
                if (!response.isSuccessful) {
                    val backendErr = json?.str("error")?.ifBlank { json.str("message") }.orEmpty()
                    val modeHint = json?.str("mode").orEmpty()
                    if (modeHint.equals("LIVE_BLOCKED", ignoreCase = true)) {
                        return@withContext Result.failure(
                            IllegalStateException(
                                "Payment server blocked: Razorpay Live Mode keys are disabled in SmartBuild."
                            )
                        )
                    }
                    val reason = buildString {
                        append("Health check failed with HTTP ${response.code}")
                        if (contentType.isNotBlank()) append(" ($contentType)")
                        if (backendErr.isNotBlank()) {
                            append(": ")
                            append(backendErr)
                        } else if (raw.isNotBlank()) {
                            append(": ")
                            append(raw.trim().take(160))
                        }
                    }
                    logWarn("GET $targetUrl/health failed: $reason")
                    return@withContext Result.failure(
                        PaymentBackendResponseException(
                            configuredUrl = targetUrl,
                            httpCode = response.code,
                            contentType = contentType,
                            message = reason
                        )
                    )
                }

                if (contentType.isNotBlank() && !contentType.contains("json", ignoreCase = true)) {
                    val reason = "Health check HTTP ${response.code} returned Content-Type '$contentType' instead of application/json."
                    logWarn("GET $targetUrl/health failed: $reason")
                    return@withContext Result.failure(
                        PaymentBackendResponseException(
                            configuredUrl = targetUrl,
                            httpCode = response.code,
                            contentType = contentType,
                            message = reason
                        )
                    )
                }

                if (json == null) {
                    val reason = "Health check HTTP ${response.code} returned non-JSON response (${contentType.ifBlank { "unknown Content-Type" }})."
                    logWarn("GET $targetUrl/health failed: $reason")
                    return@withContext Result.failure(
                        PaymentBackendResponseException(
                            configuredUrl = targetUrl,
                            httpCode = response.code,
                            contentType = contentType,
                            message = reason
                        )
                    )
                }

                val mode = json.str("mode").ifBlank { "TEST" }
                val okField = json["ok"] as? Boolean
                val statusField = json.str("status").trim()
                val testModeField = json["razorpayTestMode"] as? Boolean
                if (mode.equals("LIVE_BLOCKED", ignoreCase = true) || statusField.equals("LIVE_BLOCKED", ignoreCase = true)) {
                    return@withContext Result.failure(
                        IllegalStateException(
                            "Payment server blocked: Razorpay Live Mode keys are disabled in SmartBuild."
                        )
                    )
                }
                if (okField == null || statusField.isBlank() || testModeField == null) {
                    val reason = "Health check HTTP ${response.code} JSON missing required fields (ok, status, razorpayTestMode)."
                    logWarn("GET $targetUrl/health failed: $reason")
                    return@withContext Result.failure(
                        PaymentBackendResponseException(
                            configuredUrl = targetUrl,
                            httpCode = response.code,
                            contentType = contentType,
                            message = reason
                        )
                    )
                }
                if (!okField) {
                    val reason = "Health check reported ok=false (status=$statusField, mode=$mode)."
                    logWarn("GET $targetUrl/health failed: $reason")
                    return@withContext Result.failure(
                        PaymentBackendResponseException(
                            configuredUrl = targetUrl,
                            httpCode = response.code,
                            contentType = contentType,
                            message = reason
                        )
                    )
                }

                val mockEnabled = json["mockPaymentsEnabled"] as? Boolean ?: false
                val status = BackendHealthStatus(
                    ok = okField,
                    status = statusField,
                    mode = mode,
                    razorpayTestMode = testModeField,
                    port = json.long("port", RazorpayBackendConfig.DEFAULT_HTTPS_PORT.toLong()).toInt(),
                    firestoreAdminConfigured = json["firestoreAdminConfigured"] as? Boolean ?: false,
                    keyConfigured = json["keyConfigured"] as? Boolean ?: true,
                    backendUrl = targetUrl,
                    mockPaymentsEnabled = mockEnabled
                )
                if ((mode.equals("UNCONFIGURED", ignoreCase = true) || !status.keyConfigured) &&
                    !(allowMockOnly && status.mockPaymentsEnabled)
                ) {
                    return@withContext Result.failure(
                        IllegalStateException(
                            "Payment server is running at $targetUrl, but Razorpay Test Mode keys (rzp_test_*) are not configured on the backend."
                        )
                    )
                }
                Result.success(status)
            }
        } catch (e: IOException) {
            logWarn("GET ${cleanBackendUrl}/health unreachable: ${e.javaClass.simpleName}: ${e.message}")
            Result.failure(PaymentBackendUnreachableException(cleanBackendUrl, e))
        } catch (e: Exception) {
            logWarn("GET ${cleanBackendUrl}/health error: ${e.javaClass.simpleName}: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun createCheckoutResources(
        orderId: String,
        orderNumber: String,
        amountInr: Double,
        description: String,
        payeeName: String,
        installmentIndex: Int = 0,
        customerName: String = "",
        customerEmail: String = "",
        customerPhone: String = ""
    ): Result<RazorpayCheckoutResources> = withContext(Dispatchers.IO) {
        try {
            ensureTestModeAllowed()?.let { err ->
                return@withContext Result.failure(IllegalStateException(err))
            }

            if (!hasBackendUrl) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Razorpay verification backend URL (RAZORPAY_BACKEND_URL) is not configured in AI Studio Secrets."
                    )
                )
            }

            val amountPaise = MaterialOrderCalculator.toPaise(amountInr)
            require(amountPaise >= 100L) { "Minimum payable amount for Razorpay is ₹1.00." }

            val idToken = idTokenProvider()?.takeIf { it.isNotBlank() }
            val cleanRefId = orderNumber.ifBlank { orderId }
                .replace(Regex("[^a-zA-Z0-9_-]"), "")
                .take(40)
                .ifBlank { orderId.take(40) }
            logInfo("HTTP POST $cleanBackendUrl/api/razorpay/payment-links (amountPaise=$amountPaise, orderId=$orderId)")
            val backendLinkRes = executeBackendPost(
                url = "$cleanBackendUrl/api/razorpay/payment-links",
                idToken = idToken,
                payload = mapOf(
                    "amountPaise" to amountPaise,
                    "orderId" to orderId,
                    "smartBuildOrderId" to orderId,
                    "orderNumber" to orderNumber.ifBlank { orderId }.trim().take(40),
                    "referenceId" to cleanRefId,
                    "description" to description.trim().take(200),
                    "payeeName" to payeeName.trim().take(80),
                    "installmentIndex" to installmentIndex,
                    "customerName" to customerName.trim().take(80),
                    "customerEmail" to customerEmail.trim().take(100),
                    "customerPhone" to customerPhone.trim().take(20),
                    "notes" to mapOf(
                        "order_id" to orderId,
                        "order_number" to orderNumber,
                        "payee_name" to payeeName.take(80),
                        "installment_index" to installmentIndex,
                        "platform" to "SmartBuild"
                    )
                )
            )
            if (backendLinkRes.isFailure) {
                return@withContext Result.failure(
                    backendLinkRes.exceptionOrNull()
                        ?: IllegalStateException("Unable to create Razorpay Test Payment Link on verification backend.")
                )
            }

            val json = backendLinkRes.getOrThrow()
            val backendKeyId = json.str("keyId")
            if (RazorpaySignatureVerifier.isLiveModeKey(backendKeyId)) {
                return@withContext Result.failure(
                    IllegalStateException("Backend returned a Live Mode key (rzp_live_*), which is blocked.")
                )
            }
            val paymentLinkId = json.str("paymentLinkId").ifBlank { json.str("id") }
            val rzpOrderId = json.str("razorpayOrderId").ifBlank { json.str("order_id") }
            val linkStatus = json.str("paymentLinkStatus").ifBlank { json.str("status") }.ifBlank { "created" }
            val returnedRefId = json.str("referenceId").ifBlank { cleanRefId }
            val qrCodeId = json.str("qrCodeId")
            val qrImageUrl = json.str("qrImageUrl")
            val rawLinkUrl = json.str("shortUrl")
                .ifBlank { json.str("paymentLinkUrl") }
                .ifBlank { json.str("checkoutUrl") }
                .ifBlank { json.str("short_url") }
                .trim()
            val rawQrPayload = json.str("qrPayload").trim()

            if (paymentLinkId.isBlank() && rzpOrderId.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Verification backend did not return a Razorpay Payment Link or Order ID.")
                )
            }
            val returnedAmount = json.long("amountPaise", amountPaise)
            if (returnedAmount > 0L && returnedAmount != amountPaise) {
                return@withContext Result.failure(
                    IllegalStateException("Razorpay Payment Link amount mismatch ($returnedAmount vs $amountPaise paise).")
                )
            }

            val resolvedCheckoutUrl = when {
                rawLinkUrl.startsWith("https://rzp.io/", ignoreCase = true) ||
                    rawLinkUrl.startsWith("https://pages.razorpay.com/", ignoreCase = true) ||
                    rawLinkUrl.startsWith("https://api.razorpay.com/", ignoreCase = true) -> rawLinkUrl
                rawLinkUrl.isNotBlank() && !RazorpayBackendConfig.isStalePrivateOrLocalUrl(rawLinkUrl) -> rawLinkUrl
                rzpOrderId.isNotBlank() -> buildHostedCheckoutUrl(
                    baseCheckoutUrl = "$cleanBackendUrl/checkout",
                    razorpayOrderId = rzpOrderId,
                    smartBuildOrderId = orderId,
                    orderNumber = orderNumber,
                    title = description,
                    payeeName = payeeName,
                    installmentIndex = installmentIndex,
                    customerName = customerName,
                    customerEmail = customerEmail,
                    customerPhone = customerPhone
                )
                else -> ""
            }
            if (!MaterialOrderCalculator.isValidPaymentUri(resolvedCheckoutUrl)) {
                return@withContext Result.failure(
                    IllegalStateException("Verification backend returned an invalid Razorpay Payment Link URL.")
                )
            }
            val resolvedQrPayload = rawQrPayload.takeIf {
                it.isNotBlank() && MaterialOrderCalculator.isValidPaymentUri(it)
            } ?: resolvedCheckoutUrl
            logInfo("Razorpay Test Payment Link ready (paymentLinkId=$paymentLinkId, url=${resolvedCheckoutUrl.substringBefore("?")})")

            val effectiveKeyLabel = backendKeyId.ifBlank { cleanKeyId }.ifBlank { "rzp_test" }
            val readyLabel = paymentLinkId.ifBlank { rzpOrderId }
            Result.success(
                RazorpayCheckoutResources(
                    razorpayOrderId = rzpOrderId,
                    paymentLinkId = paymentLinkId,
                    paymentLinkUrl = resolvedCheckoutUrl,
                    paymentLinkStatus = linkStatus,
                    referenceId = returnedRefId,
                    qrCodeId = qrCodeId,
                    qrImageUrl = qrImageUrl,
                    qrPayload = resolvedQrPayload,
                    amountPaise = amountPaise,
                    isLiveApiBacked = true,
                    isTestMode = true,
                    diagnosticMessage = "Razorpay Test Payment Link $readyLabel ready ($effectiveKeyLabel)."
                )
            )
        } catch (e: IOException) {
            Result.failure(PaymentBackendUnreachableException(cleanBackendUrl, e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Verifies Razorpay Checkout or Payment Link callback response (`razorpay_payment_id`,
     * `razorpay_order_id` or `razorpay_payment_link_id` + `razorpay_payment_link_reference_id`,
     * and `razorpay_signature`) strictly on the backend verifier using HMAC-SHA256 + Razorpay API.
     */
    suspend fun verifyCheckoutPayment(
        razorpayOrderId: String = "",
        razorpayPaymentId: String,
        razorpaySignature: String,
        expectedAmountPaise: Long,
        smartBuildOrderId: String = "",
        paymentLinkId: String = "",
        paymentLinkReferenceId: String = "",
        paymentLinkStatus: String = ""
    ): Result<RazorpayVerificationResult> = withContext(Dispatchers.IO) {
        try {
            ensureTestModeAllowed()?.let { err ->
                return@withContext Result.failure(IllegalStateException(err))
            }
            if (!hasBackendUrl) {
                return@withContext Result.failure(
                    IllegalStateException("RAZORPAY_BACKEND_URL is required for server-side signature verification.")
                )
            }

            val orderId = razorpayOrderId.trim()
            val linkId = paymentLinkId.trim()
            val linkRefId = paymentLinkReferenceId.trim()
            val linkStatus = paymentLinkStatus.trim()
            val paymentId = razorpayPaymentId.trim()
            val signature = razorpaySignature.trim()
            val isPaymentLinkCallback = linkId.isNotBlank() && linkRefId.isNotBlank()
            if ((!isPaymentLinkCallback && orderId.isBlank()) || paymentId.isBlank() || signature.isBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Missing Razorpay payment ID, signature, or order/payment-link reference.")
                )
            }

            val idToken = idTokenProvider()?.takeIf { it.isNotBlank() }
            logInfo("HTTP POST $cleanBackendUrl/api/razorpay/verify (orderId=$orderId, linkId=$linkId, paymentId=$paymentId)")
            val payload = linkedMapOf<String, Any?>(
                "razorpayOrderId" to orderId,
                "razorpayPaymentId" to paymentId,
                "razorpaySignature" to signature,
                "smartBuildOrderId" to smartBuildOrderId.trim(),
                "expectedAmountPaise" to expectedAmountPaise
            )
            if (linkId.isNotBlank()) payload["razorpayPaymentLinkId"] = linkId
            if (linkRefId.isNotBlank()) payload["razorpayPaymentLinkReferenceId"] = linkRefId
            if (linkStatus.isNotBlank()) payload["razorpayPaymentLinkStatus"] = linkStatus

            val backendRes = executeVerificationPost(
                url = "$cleanBackendUrl/api/razorpay/verify",
                idToken = idToken,
                payload = payload
            )
            if (backendRes.isFailure) {
                return@withContext Result.failure(backendRes.exceptionOrNull()!!)
            }

            val json = backendRes.getOrThrow()
            Result.success(
                parseVerificationJson(
                    json = json,
                    fallbackOrderId = orderId,
                    fallbackPaymentId = paymentId,
                    fallbackSignature = signature,
                    fallbackSmartBuildOrderId = smartBuildOrderId,
                    fallbackPaymentLinkId = linkId
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Queries backend `GET /api/razorpay/payment-status` to reconcile payment status after app reopen,
     * deep-link cancellation/return, or webhook delivery.
     */
    suspend fun verifyPaymentStatus(
        razorpayOrderId: String = "",
        paymentLinkId: String = "",
        qrCodeId: String = "",
        expectedAmountPaise: Long,
        knownPaymentId: String = "",
        smartBuildOrderId: String = ""
    ): Result<RazorpayVerificationResult> = withContext(Dispatchers.IO) {
        try {
            ensureTestModeAllowed()?.let { err ->
                return@withContext Result.failure(IllegalStateException(err))
            }
            if (!hasBackendUrl) {
                return@withContext Result.failure(
                    IllegalStateException("RAZORPAY_BACKEND_URL is not configured in AI Studio Secrets.")
                )
            }
            val cleanRzpOrderId = razorpayOrderId.trim()
            val cleanPaymentLinkId = paymentLinkId.trim()
            val cleanQrCodeId = qrCodeId.trim()
            val cleanKnownPayId = knownPaymentId.trim()
            val cleanSbOrderId = smartBuildOrderId.trim()
            if (cleanRzpOrderId.isBlank() &&
                cleanPaymentLinkId.isBlank() &&
                cleanQrCodeId.isBlank() &&
                cleanKnownPayId.isBlank()
            ) {
                return@withContext Result.success(
                    RazorpayVerificationResult(
                        verified = false,
                        status = "PENDING",
                        smartBuildOrderId = cleanSbOrderId,
                        message = "Awaiting Razorpay Test Payment Link creation."
                    )
                )
            }

            val query = buildList {
                if (cleanRzpOrderId.isNotBlank()) add("razorpayOrderId=${urlEncode(cleanRzpOrderId)}")
                if (cleanPaymentLinkId.isNotBlank()) add("paymentLinkId=${urlEncode(cleanPaymentLinkId)}")
                if (cleanQrCodeId.isNotBlank()) add("qrCodeId=${urlEncode(cleanQrCodeId)}")
                if (cleanKnownPayId.isNotBlank()) add("razorpayPaymentId=${urlEncode(cleanKnownPayId)}")
                if (cleanSbOrderId.isNotBlank()) add("smartBuildOrderId=${urlEncode(cleanSbOrderId)}")
                if (expectedAmountPaise > 0L) add("expectedAmountPaise=$expectedAmountPaise")
            }.joinToString("&")

            val idToken = idTokenProvider()?.takeIf { it.isNotBlank() }
            logInfo("HTTP GET $cleanBackendUrl/api/razorpay/payment-status (razorpayOrderId=$cleanRzpOrderId, paymentLinkId=$cleanPaymentLinkId, smartBuildOrderId=$cleanSbOrderId)")
            val backendPoll = executeBackendGet("$cleanBackendUrl/api/razorpay/payment-status?$query", idToken)
            if (backendPoll.isFailure) {
                return@withContext Result.failure(backendPoll.exceptionOrNull()!!)
            }

            val json = backendPoll.getOrThrow()
            Result.success(
                parseVerificationJson(
                    json = json,
                    fallbackOrderId = cleanRzpOrderId,
                    fallbackPaymentId = cleanKnownPayId,
                    fallbackSignature = "",
                    fallbackSmartBuildOrderId = cleanSbOrderId,
                    fallbackPaymentLinkId = cleanPaymentLinkId
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseVerificationJson(
        json: Map<String, Any?>,
        fallbackOrderId: String,
        fallbackPaymentId: String,
        fallbackSignature: String,
        fallbackSmartBuildOrderId: String,
        fallbackPaymentLinkId: String = ""
    ): RazorpayVerificationResult {
        val verified = json["verified"] as? Boolean ?: false
        val sigOk = json["signatureVerified"] as? Boolean ?: false
        val rawStatus = json.str("status").trim().uppercase()
        val resolvedStatus = rawStatus.ifBlank { if (verified) "SUCCESS" else "PENDING" }
        val rzpPayId = json.str("razorpayPaymentId").ifBlank { json.str("paymentId") }.ifBlank { fallbackPaymentId }
        val rzpOrderId = json.str("razorpayOrderId").ifBlank { fallbackOrderId }
        val linkId = json.str("paymentLinkId").ifBlank { json.str("razorpayPaymentLinkId") }.ifBlank { fallbackPaymentLinkId }
        val linkStatus = json.str("paymentLinkStatus").ifBlank { json.str("razorpayPaymentLinkStatus") }
        val method = json.str("method").ifBlank { "razorpay_test" }
        val source = json.str("verificationSource").ifBlank { "BACKEND_HMAC_AND_API" }
        val message = json.str("message").ifBlank { json.str("error") }
        val fsUpdated = json["firestoreUpdated"] as? Boolean ?: false
        val alreadyRecovered = json["alreadyRecovered"] as? Boolean ?: false
        val fsError = json.str("firestoreError")
        val fsAdminConfigured = (json["firestoreAdminConfigured"] as? Boolean)
            ?: (!fsError.contains("FIREBASE_SERVICE_ACCOUNT_JSON", ignoreCase = true) &&
                !fsError.contains("not configured on verifier backend", ignoreCase = true))
        val sbOrderId = json.str("smartBuildOrderId").ifBlank { fallbackSmartBuildOrderId.trim() }
        val amountPaidPaise = json.long("amountPaidPaise", 0L)

        return RazorpayVerificationResult(
            verified = verified,
            status = resolvedStatus,
            paymentId = rzpPayId,
            razorpayOrderId = rzpOrderId,
            razorpaySignature = fallbackSignature,
            signatureVerified = sigOk,
            verificationSource = source,
            amountPaidPaise = amountPaidPaise,
            method = method,
            message = message,
            firestoreAdminConfigured = fsAdminConfigured,
            firestoreUpdated = fsUpdated,
            alreadyRecovered = alreadyRecovered,
            firestoreError = fsError,
            smartBuildOrderId = sbOrderId,
            paymentLinkId = linkId,
            paymentLinkStatus = linkStatus
        )
    }

    /**
     * Executes a debug/demo mock payment against `POST /api/payments/mock-success`.
     * Never calls Razorpay APIs and never requires Razorpay credentials on app or server.
     */
    suspend fun executeMockPayment(
        orderId: String,
        installmentIndex: Int = 0
    ): Result<MockPaymentResult> = withContext(Dispatchers.IO) {
        try {
            val cleanOrderId = orderId.trim()
            if (cleanOrderId.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Order ID is required for demo payment."))
            }
            val targetUrl = cleanBackendUrl
            if (targetUrl.isBlank()) {
                val diag = RazorpayBackendConfig.diagnoseResolutionIssue()
                logWarn("POST /api/payments/mock-success aborted: backend URL is blank. $diag")
                return@withContext Result.failure(PaymentBackendUnreachableException(""))
            }
            logDebug("Executing mock payment -> $targetUrl/api/payments/mock-success (orderId=$cleanOrderId, installmentIndex=$installmentIndex)")

            val idToken = idTokenProvider()?.takeIf { it.isNotBlank() }
            val payload = mutableMapOf<String, Any?>(
                "orderId" to cleanOrderId
            )
            if (installmentIndex > 0) {
                payload["installmentIndex"] = installmentIndex
            }

            val fastMockClient = client.newBuilder()
                .connectTimeout(1500, TimeUnit.MILLISECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.SECONDS)
                .build()
            val res = executeBackendPost(
                url = "$targetUrl/api/payments/mock-success",
                idToken = idToken,
                payload = payload,
                httpClient = fastMockClient
            )
            if (res.isFailure) {
                return@withContext Result.failure(res.exceptionOrNull()!!)
            }

            val json = res.getOrThrow()
            val amountPaise = json.long("amountPaise", 0L)
            val amountInr = json.dbl("amountInr", if (amountPaise > 0L) amountPaise / 100.0 else 0.0)
            val mockTxId = json.str("mockTransactionId").ifBlank { json.str("transactionRef") }

            Result.success(
                MockPaymentResult(
                    success = json["success"] as? Boolean ?: false,
                    verified = json["verified"] as? Boolean ?: false,
                    orderId = json.str("orderId").ifBlank { json.str("smartBuildOrderId").ifBlank { cleanOrderId } },
                    orderNumber = json.str("orderNumber").ifBlank { cleanOrderId },
                    checkoutType = json.str("checkoutType").ifBlank { "QUOTATION" },
                    amountInr = MaterialOrderCalculator.roundToPaise(amountInr),
                    amountPaise = amountPaise,
                    mockTransactionId = mockTxId,
                    transactionRef = json.str("transactionRef").ifBlank { mockTxId },
                    paymentMode = json.str("paymentMode").ifBlank { "MOCK" },
                    paymentStatus = json.str("paymentStatus").ifBlank { "SIMULATED_SUCCESS" },
                    timestampIso = json.str("timestampIso"),
                    timestampEpochMs = json.long("timestampEpochMs", System.currentTimeMillis()),
                    firestoreUpdated = json["firestoreUpdated"] as? Boolean ?: false,
                    alreadyProcessed = json["alreadyProcessed"] as? Boolean ?: false,
                    duplicatePrevented = json["duplicatePrevented"] as? Boolean ?: false,
                    message = json.str("message")
                )
            )
        } catch (e: IOException) {
            logWarn("POST $cleanBackendUrl/api/payments/mock-success unreachable: ${e.javaClass.simpleName}: ${e.message}")
            Result.failure(PaymentBackendUnreachableException(cleanBackendUrl, e))
        } catch (e: Exception) {
            logWarn("POST $cleanBackendUrl/api/payments/mock-success error: ${e.javaClass.simpleName}: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Fetches the authoritative payment & order status from `GET /api/payments/status?orderId=...`.
     * Works for both Mock and Razorpay payments without requiring Razorpay credentials.
     */
    suspend fun fetchBackendPaymentStatus(orderId: String): Result<BackendPaymentStatusResult> =
        withContext(Dispatchers.IO) {
            try {
                val cleanOrderId = orderId.trim()
                if (cleanOrderId.isBlank()) {
                    return@withContext Result.failure(IllegalArgumentException("Order ID is required."))
                }
                val targetUrl = cleanBackendUrl
                if (targetUrl.isBlank()) {
                    return@withContext Result.failure(PaymentBackendUnreachableException(""))
                }

                val idToken = idTokenProvider()?.takeIf { it.isNotBlank() }
                val res = executeBackendGet(
                    url = "$targetUrl/api/payments/status?orderId=${urlEncode(cleanOrderId)}",
                    idToken = idToken
                )
                if (res.isFailure) {
                    return@withContext Result.failure(res.exceptionOrNull()!!)
                }

                val json = res.getOrThrow()
                val amountPaise = json.long("amountPaise", 0L)
                val amountInr = json.dbl("amountInr", if (amountPaise > 0L) amountPaise / 100.0 else 0.0)
                val mockTxId = json.str("mockTransactionId")
                Result.success(
                    BackendPaymentStatusResult(
                        success = json["success"] as? Boolean ?: false,
                        verified = json["verified"] as? Boolean ?: false,
                        orderId = json.str("orderId").ifBlank { cleanOrderId },
                        orderNumber = json.str("orderNumber").ifBlank { cleanOrderId },
                        checkoutType = json.str("checkoutType"),
                        amountInr = MaterialOrderCalculator.roundToPaise(amountInr),
                        amountPaise = amountPaise,
                        paymentMode = json.str("paymentMode"),
                        paymentStatus = json.str("paymentStatus"),
                        status = json.str("status"),
                        orderStatus = json.str("orderStatus"),
                        mockTransactionId = mockTxId,
                        transactionRef = json.str("transactionRef").ifBlank { mockTxId },
                        timestampIso = json.str("timestampIso")
                    )
                )
            } catch (e: IOException) {
                Result.failure(PaymentBackendUnreachableException(cleanBackendUrl, e))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    internal fun buildHostedCheckoutUrl(
        baseCheckoutUrl: String,
        razorpayOrderId: String,
        smartBuildOrderId: String,
        orderNumber: String,
        title: String,
        payeeName: String,
        installmentIndex: Int,
        customerName: String,
        customerEmail: String,
        customerPhone: String
    ): String {
        val baseWithoutQuery = baseCheckoutUrl.substringBefore("?")
        val params = linkedMapOf<String, String>()
        params["razorpayOrderId"] = razorpayOrderId.trim()
        if (smartBuildOrderId.isNotBlank()) params["smartBuildOrderId"] = smartBuildOrderId.trim()
        if (orderNumber.isNotBlank()) params["orderNumber"] = orderNumber.trim()
        if (title.isNotBlank()) params["title"] = title.trim().take(120)
        if (payeeName.isNotBlank()) params["payeeName"] = payeeName.trim().take(80)
        if (installmentIndex > 0) params["installmentIndex"] = installmentIndex.toString()
        if (customerName.isNotBlank()) params["customerName"] = customerName.trim().take(80)
        if (customerEmail.isNotBlank()) params["customerEmail"] = customerEmail.trim().take(100)
        if (customerPhone.isNotBlank()) params["customerPhone"] = customerPhone.trim().take(20)

        val qs = params.entries.joinToString("&") { (k, v) -> "${urlEncode(k)}=${urlEncode(v)}" }
        return "$baseWithoutQuery?$qs"
    }

    private fun executeBackendPost(
        url: String,
        idToken: String?,
        payload: Map<String, Any?>,
        httpClient: OkHttpClient = client
    ): Result<Map<String, Any?>> {
        val body = mapAdapter.toJson(payload).toRequestBody(JSON_MEDIA_TYPE)
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(body)
        if (!idToken.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $idToken")
        }
        return executeJsonRequest(builder.build(), treat400VerificationAsSuccess = false, httpClient = httpClient)
    }

    private fun executeVerificationPost(
        url: String,
        idToken: String?,
        payload: Map<String, Any?>
    ): Result<Map<String, Any?>> {
        val body = mapAdapter.toJson(payload).toRequestBody(JSON_MEDIA_TYPE)
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(body)
        if (!idToken.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $idToken")
        }
        return executeJsonRequest(builder.build(), treat400VerificationAsSuccess = true)
    }

    private fun executeBackendGet(url: String, idToken: String?): Result<Map<String, Any?>> {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
        if (!idToken.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $idToken")
        }
        return executeJsonRequest(builder.build(), treat400VerificationAsSuccess = false)
    }

    private fun executeJsonRequest(
        request: Request,
        treat400VerificationAsSuccess: Boolean,
        httpClient: OkHttpClient = client
    ): Result<Map<String, Any?>> {
        val safeTarget = request.url.toString().substringBefore("?")
        val strictClient = httpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        return try {
            strictClient.newCall(request).execute().use { response ->
                val contentType = (response.header("Content-Type")
                    ?: response.body?.contentType()?.toString())
                    .orEmpty()
                    .trim()
                if (response.isRedirect || response.code in 300..399) {
                    val location = response.header("Location").orEmpty().trim()
                    val reason = buildString {
                        append("Backend HTTP ${response.code} redirected")
                        if (location.isNotBlank()) append(" to '$location'")
                        append(" instead of returning JSON (auth/proxy gate).")
                    }
                    logWarn("${request.method} $safeTarget redirect: $reason")
                    return Result.failure(
                        PaymentBackendResponseException(
                            configuredUrl = cleanBackendUrl,
                            httpCode = response.code,
                            redirectLocation = location,
                            contentType = contentType,
                            message = reason
                        )
                    )
                }

                val raw = response.body?.string().orEmpty()
                if (contentType.contains("html", ignoreCase = true) || raw.trimStart().startsWith("<")) {
                    val reason = "Backend HTTP ${response.code} returned HTML (${contentType.ifBlank { "text/html" }}) instead of JSON."
                    logWarn("${request.method} $safeTarget HTML error: $reason")
                    return Result.failure(
                        PaymentBackendResponseException(
                            configuredUrl = cleanBackendUrl,
                            httpCode = response.code,
                            contentType = contentType,
                            message = reason
                        )
                    )
                }

                val json = runCatching { mapAdapter.fromJson(raw) }.getOrNull()
                if (response.isSuccessful && json != null) {
                    Result.success(json)
                } else if (treat400VerificationAsSuccess && response.code == 400 && json != null &&
                    json.str("status").equals("FAILED", ignoreCase = true)
                ) {
                    Result.success(json)
                } else {
                    val errorDesc = json?.obj("error")?.str("description")
                        ?.takeIf { it.isNotBlank() }
                        ?: json?.str("message")?.takeIf { it.isNotBlank() }
                        ?: json?.str("error")?.takeIf { it.isNotBlank() }
                        ?: "Backend HTTP ${response.code}: ${raw.take(180)}"
                    logWarn("${request.method} $safeTarget HTTP ${response.code}: $errorDesc")
                    Result.failure(
                        PaymentBackendResponseException(
                            configuredUrl = cleanBackendUrl,
                            httpCode = response.code,
                            contentType = contentType,
                            message = errorDesc
                        )
                    )
                }
            }
        } catch (e: IOException) {
            logWarn("${request.method} $safeTarget unreachable: ${e.javaClass.simpleName}: ${e.message}")
            Result.failure(PaymentBackendUnreachableException(cleanBackendUrl, e))
        } catch (e: Exception) {
            logWarn("${request.method} $safeTarget exception: ${e.javaClass.simpleName}: ${e.message}")
            Result.failure(e)
        }
    }

    private fun logInfo(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private fun logDebug(message: String) {
        if (BuildConfig.DEBUG) {
            runCatching { Log.d(TAG, message) }
        }
    }

    private fun logWarn(message: String) {
        runCatching { Log.w(TAG, message) }
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun Map<String, Any?>.str(key: String): String =
        (this[key] as? String).orEmpty()

    private fun Map<String, Any?>.long(key: String, defaultValue: Long = 0L): Long =
        when (val v = this[key]) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: defaultValue
            else -> defaultValue
        }

    private fun Map<String, Any?>.dbl(key: String, defaultValue: Double = 0.0): Double =
        when (val v = this[key]) {
            is Number -> v.toDouble()
            is String -> v.toDoubleOrNull() ?: defaultValue
            else -> defaultValue
        }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.obj(key: String): Map<String, Any?>? =
        this[key] as? Map<String, Any?>

    companion object {
        private const val TAG = "RazorpayApiService"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val moshi = Moshi.Builder().build()
        private val mapType = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
        private val mapAdapter: JsonAdapter<Map<String, Any?>> = moshi.adapter(mapType)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
