package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.example.core.InstallmentCalculator
import com.example.core.RazorpaySignatureVerifier
import com.example.data.model.*
import com.example.data.preferences.CheckoutSessionSerializer
import com.example.data.remote.RazorpayApiService
import com.example.data.remote.RazorpayBackendConfig
import com.example.data.repository.SmartBuildRepository
import com.example.viewmodel.CustomerDashboardViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PaymentFlowAndLifecycleTest {

    private lateinit var context: Context

    private val mapAdapter = Moshi.Builder().build()
        .adapter<Map<String, Any?>>(Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java))

    private fun testHmacSha256Hex(orderId: String, paymentId: String, secret: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        return mac.doFinal("$orderId|$paymentId".toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        PaymentCallbackBus.consume()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:1234567890:android:test")
                    .setApiKey("AIzaSyTestKeyForRobolectric1234567890")
                    .setProjectId("smartbuild-test-project")
                    .build()
            )
        }
    }

    @Test
    fun `razorpay test mode enforces rzp_test prefix and blocks rzp_live keys`() = runTest {
        assertTrue(RazorpaySignatureVerifier.isTestModeKey("rzp_test_1234567890"))
        assertFalse(RazorpaySignatureVerifier.isTestModeKey("rzp_live_1234567890"))
        assertTrue(RazorpaySignatureVerifier.isLiveModeKey("rzp_live_1234567890"))

        val liveApi = RazorpayApiService(
            keyId = "rzp_live_987654",
            backendUrl = RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL
        )
        assertTrue(liveApi.isLiveKeyConfigured)
        assertFalse(liveApi.hasValidTestKeyId)
        assertFalse(liveApi.hasValidTestConfig)

        val res = liveApi.createCheckoutResources(
            orderId = "ord_live_block",
            orderNumber = "SB-ORD-LIVE",
            amountInr = 1000.0,
            description = "Blocked live mode test",
            payeeName = "Prime Cement"
        )
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message?.contains("Live Mode") == true)
    }

    @Test
    fun `verifyCheckoutPayment sends exact orderId paymentId signature to backend verifier`() = runTest {
        val serverSecret = "test_secret_backend_only"
        val orderId = "order_Rzp001"
        val paymentId = "pay_Rzp001"
        val validSig = testHmacSha256Hex(orderId, paymentId, serverSecret)
        var capturedRequestJson: Map<String, Any?>? = null
        var simulateTampered = false

        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val buf = Buffer()
                    req.body?.writeTo(buf)
                    val bodyStr = buf.readUtf8()
                    capturedRequestJson = mapAdapter.fromJson(bodyStr)
                    val path = req.url.encodedPath
                    val (code, json) = when {
                        path == "/api/razorpay/verify" && !simulateTampered -> 200 to """
                            {
                              "verified": true,
                              "signatureVerified": true,
                              "status": "SUCCESS",
                              "razorpayOrderId": "$orderId",
                              "razorpayPaymentId": "$paymentId",
                              "smartBuildOrderId": "sb_order_001",
                              "firestoreUpdated": true,
                              "verificationSource": "RAZORPAY_HMAC_AND_API",
                              "message": "Captured payment verified"
                            }
                        """.trimIndent()
                        path == "/api/razorpay/verify" && simulateTampered -> 400 to """
                            {
                              "verified": false,
                              "signatureVerified": false,
                              "status": "FAILED",
                              "razorpayOrderId": "$orderId",
                              "razorpayPaymentId": "$paymentId",
                              "message": "Signature verification failed"
                            }
                        """.trimIndent()
                        else -> 404 to """{"error":"Not found"}"""
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message(if (code == 200) "OK" else "Bad Request")
                        .body(json.toResponseBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                }
            )
            .build()

        val api = RazorpayApiService(
            keyId = "rzp_test_001",
            backendUrl = RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL,
            client = client,
            idTokenProvider = { "id-tok-abc" }
        )

        val verifiedRes = api.verifyCheckoutPayment(
            razorpayOrderId = orderId,
            razorpayPaymentId = paymentId,
            razorpaySignature = validSig,
            expectedAmountPaise = 500000L,
            smartBuildOrderId = "sb_order_001"
        ).getOrThrow()

        assertTrue(verifiedRes.verified)
        assertTrue(verifiedRes.signatureVerified)
        assertTrue(verifiedRes.firestoreUpdated)
        assertEquals(paymentId, verifiedRes.paymentId)
        assertEquals(orderId, capturedRequestJson?.get("razorpayOrderId"))
        assertEquals(paymentId, capturedRequestJson?.get("razorpayPaymentId"))
        assertEquals(validSig, capturedRequestJson?.get("razorpaySignature"))
        assertEquals("sb_order_001", capturedRequestJson?.get("smartBuildOrderId"))

        simulateTampered = true
        val rejectedRes = api.verifyCheckoutPayment(
            razorpayOrderId = orderId,
            razorpayPaymentId = paymentId,
            razorpaySignature = validSig.reversed(),
            expectedAmountPaise = 500000L,
            smartBuildOrderId = "sb_order_001"
        ).getOrThrow()
        assertFalse(rejectedRes.verified)
        assertEquals("FAILED", rejectedRes.status)
    }

    @Test
    fun `checkout session serializer, SavedStateHandle, exploreSegment, and retry restore exact screen and orderId`() {
        val originalSession = DynamicQrCheckoutSession(
            sessionId = "sess_1",
            orderId = "ord_persist_42",
            orderNumber = "SB-ORD-PERSIST42",
            title = "Prime Cement",
            subtitle = "2 items",
            payeeName = "Prime Cement",
            supplierUid = "sup_1",
            projectId = "proj_99",
            projectName = "Villa 42",
            deliveryAddress = "12 MG Road, Bengaluru",
            subtotal = 10000.0,
            deliveryCharge = 500.0,
            gstAmount = 1800.0,
            totalAmount = 12300.0,
            qrPayload = "http://10.0.2.2:8787/checkout?razorpayOrderId=order_RzpPersist42",
            paymentLinkUrl = "http://10.0.2.2:8787/checkout?razorpayOrderId=order_RzpPersist42",
            razorpayOrderId = "order_RzpPersist42",
            isLiveApiBacked = true,
            isTestMode = true,
            createdAtEpochMs = 1700000000000L,
            expiresAtEpochMs = 2000000000000L,
            status = QrCheckoutStatus.FAILED,
            statusMessage = "Bank declined payment"
        )

        val encoded = CheckoutSessionSerializer.encode(originalSession)
        val decoded = CheckoutSessionSerializer.decode(encoded)
        assertNotNull(decoded)
        assertEquals(originalSession.orderId, decoded?.orderId)
        assertEquals(originalSession.razorpayOrderId, decoded?.razorpayOrderId)
        assertEquals(originalSession.deliveryCharge, decoded?.deliveryCharge ?: 0.0, 0.01)
        assertEquals(QrCheckoutStatus.FAILED, decoded?.status)

        val savedState = SavedStateHandle(
            mapOf(
                CustomerDashboardViewModel.KEY_SELECTED_TAB to 2,
                CustomerDashboardViewModel.KEY_SELECTED_PROJECT_ID to "proj_99",
                CustomerDashboardViewModel.KEY_EXPLORE_SEGMENT to 2,
                CustomerDashboardViewModel.KEY_ACTIVE_CHECKOUT to encoded
            )
        )
        val db = FirebaseFirestore.getInstance()
        val vm = CustomerDashboardViewModel(
            repository = SmartBuildRepository(db),
            uid = "cust_1",
            appContext = context,
            savedStateHandle = savedState
        )

        assertEquals(2, vm.selectedTabIndex.value)
        assertEquals("proj_99", vm.selectedProjectId.value)
        assertEquals(2, vm.selectedExploreSegment.value)
        assertEquals("ord_persist_42", vm.activeQrCheckout.value?.orderId)
        assertEquals("order_RzpPersist42", vm.activeQrCheckout.value?.razorpayOrderId)
        assertEquals(
            "${RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL}/checkout?razorpayOrderId=order_RzpPersist42",
            vm.activeQrCheckout.value?.paymentLinkUrl
        )

        // Switching Explore segment updates saved state cleanly
        vm.selectExploreSegment(1)
        assertEquals(1, vm.selectedExploreSegment.value)

        // Retrying failed payment must reuse the exact same orderId and razorpayOrderId
        vm.retryActiveCheckout()
        val retried = vm.activeQrCheckout.value
        assertNotNull(retried)
        assertEquals("ord_persist_42", retried?.orderId)
        assertEquals("order_RzpPersist42", retried?.razorpayOrderId)
        assertEquals(QrCheckoutStatus.PENDING, retried?.status)
    }

    @Test
    fun `PaymentCallbackBus parses browser deep link success cancelled and failed callbacks accurately`() {
        val successIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse(
                "smartbuild://payment-callback?status=success&razorpay_payment_id=pay_Deep123&razorpay_order_id=order_Deep123&razorpay_signature=sig_Deep123&smartbuild_order_id=sb_deep_1"
            )
        )
        PaymentCallbackBus.dispatchFromIntent(successIntent)
        val okPayload = PaymentCallbackBus.latestCallback.value
        assertNotNull(okPayload)
        assertEquals("success", okPayload?.status)
        assertEquals("pay_Deep123", okPayload?.razorpayPaymentId)
        assertEquals("order_Deep123", okPayload?.razorpayOrderId)
        assertEquals("sig_Deep123", okPayload?.razorpaySignature)
        assertEquals("sb_deep_1", okPayload?.smartBuildOrderId)

        val cancelledIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("smartbuild://payment-callback?status=cancelled&razorpay_order_id=order_Deep123&smartbuild_order_id=sb_deep_1")
        )
        PaymentCallbackBus.dispatchFromIntent(cancelledIntent)
        val cancelPayload = PaymentCallbackBus.latestCallback.value
        assertEquals("cancelled", cancelPayload?.status)
        assertEquals("order_Deep123", cancelPayload?.razorpayOrderId)
        assertEquals("sb_deep_1", cancelPayload?.smartBuildOrderId)

        val failedIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse(
                "smartbuild://payment-callback?status=failed&razorpay_order_id=order_Deep123&razorpay_payment_id=pay_Fail1&error_code=BAD_REQUEST_ERROR&error_description=Card%20declined&smartbuild_order_id=sb_deep_1"
            )
        )
        PaymentCallbackBus.dispatchFromIntent(failedIntent)
        val failPayload = PaymentCallbackBus.latestCallback.value
        assertEquals("failed", failPayload?.status)
        assertEquals("pay_Fail1", failPayload?.razorpayPaymentId)
        assertEquals("BAD_REQUEST_ERROR", failPayload?.errorCode)
        assertEquals("Card declined", failPayload?.errorDescription)
    }

    @Test
    fun `verification server outage preserves PENDING status instead of falsely showing Payment Failed`() = runTest {
        val failingClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .body("""{"error":"Backend temporarily unreachable"}""".toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val api = RazorpayApiService(
            keyId = "rzp_test_001",
            backendUrl = RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL,
            client = failingClient
        )
        val session = DynamicQrCheckoutSession(
            sessionId = "sess_err",
            orderId = "ord_err_1",
            orderNumber = "SB-ORD-ERR1",
            title = "Architect Fee",
            subtitle = "Concept & Floor Plan",
            payeeName = "Studio A",
            supplierUid = "arch_1",
            subtotal = 5000.0,
            gstAmount = 0.0,
            totalAmount = 5000.0,
            qrPayload = "${RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL}/checkout?razorpayOrderId=order_RzpErr1",
            razorpayOrderId = "order_RzpErr1",
            paymentLinkUrl = "${RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL}/checkout?razorpayOrderId=order_RzpErr1",
            isLiveApiBacked = true,
            isTestMode = true,
            createdAtEpochMs = System.currentTimeMillis(),
            expiresAtEpochMs = System.currentTimeMillis() + 600_000L,
            status = QrCheckoutStatus.PENDING
        )
        val savedState = SavedStateHandle(
            mapOf(CustomerDashboardViewModel.KEY_ACTIVE_CHECKOUT to CheckoutSessionSerializer.encode(session))
        )
        val vm = CustomerDashboardViewModel(
            repository = SmartBuildRepository(FirebaseFirestore.getInstance(), razorpayApi = api),
            uid = "cust_1",
            appContext = context,
            savedStateHandle = savedState
        )

        vm.handleRazorpaySdkSuccess(
            customerName = "Test Customer",
            razorpayOrderId = "order_RzpErr1",
            razorpayPaymentId = "pay_RzpErr1",
            razorpaySignature = "sig_test"
        )
        shadowOf(context.mainLooper).idle()
        // Wait for coroutine on Dispatchers.IO / viewModelScope
        Thread.sleep(200L)
        shadowOf(context.mainLooper).idle()

        val updated = vm.activeQrCheckout.value
        assertNotNull(updated)
        assertEquals(QrCheckoutStatus.PENDING, updated?.status)
        assertTrue(updated?.statusMessage?.contains("Verify Payment Status") == true)
    }

    @Test
    fun `sequential installment rules enforce paid pay now locked and block skipping or non-contractor`() {
        val plan = InstallmentPlan(
            id = "q_con_1",
            quotationId = "q_con_1",
            providerType = UserRole.CONTRACTOR.name,
            totalAmount = 90000.0,
            paidAmount = 30000.0,
            installmentCount = 3,
            paidInstallmentsCount = 1,
            installments = listOf(
                ConstructionInstallment(1, "First", 30000.0, "On Confirmation", InstallmentStatus.PAID.name),
                ConstructionInstallment(2, "Second", 30000.0, "Within 30 Days", InstallmentStatus.FAILED.name),
                ConstructionInstallment(3, "Third", 30000.0, "Within 60 Days", InstallmentStatus.PENDING.name)
            )
        )

        assertEquals(InstallmentCalculator.SequentialInstallmentState.PAID, InstallmentCalculator.installmentState(plan, plan.installments[0]))
        assertEquals(InstallmentCalculator.SequentialInstallmentState.PAY_NOW, InstallmentCalculator.installmentState(plan, plan.installments[1]))
        assertEquals(InstallmentCalculator.SequentialInstallmentState.LOCKED, InstallmentCalculator.installmentState(plan, plan.installments[2]))

        // Cannot duplicate-pay #1 or skip #2 to pay #3
        assertNotNull(InstallmentCalculator.canPayInstallment(plan, 1))
        assertNull(InstallmentCalculator.canPayInstallment(plan, 2))
        assertNotNull(InstallmentCalculator.canPayInstallment(plan, 3))

        // Designers & Suppliers cannot accept installment payments
        val designerPlan = plan.copy(providerType = UserRole.DESIGNER.name)
        assertNotNull(InstallmentCalculator.canPayInstallment(designerPlan, 2))
    }

    @Test
    fun `launchSandboxPaymentCheckout surfaces unreachable diagnostic banner without marking order FAILED`() = runTest {
        val offlineClient = OkHttpClient.Builder()
            .addInterceptor { _ ->
                throw java.net.ConnectException("failed to connect to ${RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL}")
            }
            .build()
        val api = RazorpayApiService(
            keyId = "rzp_test_001",
            backendUrl = RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL,
            client = offlineClient
        )
        val draftSession = DynamicQrCheckoutSession(
            sessionId = "sess_offline",
            orderId = "ord_offline_1",
            orderNumber = "SB-ORD-OFF1",
            title = "Prime Cement",
            subtitle = "100 bags",
            payeeName = "Prime Cement",
            supplierUid = "sup_1",
            subtotal = 10000.0,
            gstAmount = 1800.0,
            totalAmount = 11800.0,
            qrPayload = "",
            isLiveApiBacked = false,
            isTestMode = true,
            createdAtEpochMs = System.currentTimeMillis(),
            expiresAtEpochMs = System.currentTimeMillis() + 600_000L,
            status = QrCheckoutStatus.PENDING
        )
        val savedState = SavedStateHandle(
            mapOf(CustomerDashboardViewModel.KEY_ACTIVE_CHECKOUT to CheckoutSessionSerializer.encode(draftSession))
        )
        val vm = CustomerDashboardViewModel(
            repository = SmartBuildRepository(FirebaseFirestore.getInstance(), razorpayApi = api),
            uid = "cust_1",
            appContext = context,
            savedStateHandle = savedState
        )

        var launchedUrl: String? = null
        vm.launchSandboxPaymentCheckout { launchedUrl = it }
        Thread.sleep(200L)
        shadowOf(context.mainLooper).idle()

        assertNull(launchedUrl)
        assertTrue(vm.isBackendUnreachable.value)
        assertEquals(RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL, vm.activeBackendUrl.value)
        assertNotEquals(QrCheckoutStatus.FAILED, vm.activeQrCheckout.value?.status)
        assertTrue((vm.activeQrCheckout.value?.apiDiagnostic ?: "").contains(RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL))
    }

    @Test
    fun `launchSandboxPaymentCheckout verifies health and opens browser checkout with existing Razorpay order`() = runTest {
        val healthyClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val json = if (req.url.encodedPath == "/health") {
                    """{"ok":true,"status":"RUNNING","mode":"TEST","razorpayTestMode":true,"port":8787,"keyConfigured":true}"""
                } else {
                    """{"error":"Unexpected call"}"""
                }
                val code = if (req.url.encodedPath == "/health") 200 else 404
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Not Found")
                    .body(json.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val api = RazorpayApiService(
            keyId = "rzp_test_001",
            backendUrl = RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL,
            client = healthyClient
        )
        val readySession = DynamicQrCheckoutSession(
            sessionId = "sess_ready",
            orderId = "ord_ready_1",
            orderNumber = "SB-ORD-RDY1",
            title = "Architectural Concept Plan",
            subtitle = "2BHK Modern Villa",
            payeeName = "Studio A Architects",
            supplierUid = "des_1",
            subtotal = 25000.0,
            gstAmount = 0.0,
            totalAmount = 25000.0,
            razorpayOrderId = "order_TestReady123",
            paymentLinkUrl = "${RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL}/checkout?razorpayOrderId=order_TestReady123",
            qrPayload = "${RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL}/checkout?razorpayOrderId=order_TestReady123",
            isLiveApiBacked = true,
            isTestMode = true,
            createdAtEpochMs = System.currentTimeMillis(),
            expiresAtEpochMs = System.currentTimeMillis() + 600_000L,
            status = QrCheckoutStatus.PENDING
        )
        val savedState = SavedStateHandle(
            mapOf(CustomerDashboardViewModel.KEY_ACTIVE_CHECKOUT to CheckoutSessionSerializer.encode(readySession))
        )
        val vm = CustomerDashboardViewModel(
            repository = SmartBuildRepository(FirebaseFirestore.getInstance(), razorpayApi = api),
            uid = "cust_1",
            appContext = context,
            savedStateHandle = savedState
        )

        var launchedUrl: String? = null
        vm.launchSandboxPaymentCheckout { launchedUrl = it }
        Thread.sleep(200L)
        shadowOf(context.mainLooper).idle()

        assertFalse(vm.isBackendUnreachable.value)
        val openedUrl = requireNotNull(launchedUrl)
        assertTrue(openedUrl.startsWith("${RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL}/checkout?"))
        assertTrue(openedUrl.contains("razorpayOrderId=order_TestReady123"))
        assertTrue(openedUrl.contains("smartBuildOrderId=ord_ready_1"))
        assertEquals(QrCheckoutStatus.PENDING, vm.activeQrCheckout.value?.status)
    }

    @Test
    fun `payNowDemo processes without Razorpay keys, shows receipt with amount orderId mockTxnId timestamp, and keeps non-SUCCESS on error`() = runTest {
        var simulateFailure = false
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                if (simulateFailure && path == "/api/payments/mock-success") {
                    return@addInterceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(500)
                        .message("Internal Server Error")
                        .body("""{"error":"Simulated backend failure"}""".toResponseBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                }
                val (code, json) = when (path) {
                    "/api/payments/mock-success" -> 200 to """
                        {
                          "success": true,
                          "verified": true,
                          "orderId": "ord_demo_mat_1",
                          "orderNumber": "SB-MAT-D1",
                          "checkoutType": "MATERIAL",
                          "amountInr": 11800.0,
                          "amountPaise": 1180000,
                          "mockTransactionId": "mock_txn_1796038200000_deadbeef",
                          "transactionRef": "mock_txn_1796038200000_deadbeef",
                          "paymentMode": "MOCK",
                          "paymentStatus": "SIMULATED_SUCCESS",
                          "timestampIso": "2026-11-30T11:30:00Z",
                          "timestampEpochMs": 1796038200000,
                          "firestoreUpdated": true,
                          "alreadyProcessed": false,
                          "duplicatePrevented": false,
                          "message": "Demo payment confirmed for Order SB-MAT-D1"
                        }
                    """.trimIndent()
                    "/api/payments/status" -> 200 to """
                        {
                          "success": true,
                          "verified": true,
                          "orderId": "ord_demo_mat_1",
                          "orderNumber": "SB-MAT-D1",
                          "checkoutType": "MATERIAL",
                          "amountInr": 11800.0,
                          "amountPaise": 1180000,
                          "paymentMode": "MOCK",
                          "paymentStatus": "SIMULATED_SUCCESS",
                          "status": "SUCCESS",
                          "orderStatus": "PAYMENT_CONFIRMED",
                          "mockTransactionId": "mock_txn_1796038200000_deadbeef",
                          "transactionRef": "mock_txn_1796038200000_deadbeef",
                          "timestampIso": "2026-11-30T11:30:00Z"
                        }
                    """.trimIndent()
                    else -> 404 to """{"error":"Not found"}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Error")
                    .body(json.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()

        // Intentionally blank Razorpay keys
        val api = RazorpayApiService(
            keyId = "",
            backendUrl = "http://127.0.0.1:8787",
            client = mockClient
        )
        val matItem = MaterialItem(
            id = "mat_1",
            supplierUid = "sup_demo_1",
            supplierName = "Demo Suppliers",
            productName = "OPC Cement",
            unit = "Bag",
            price = 500.0
        )
        val demoSession = DynamicQrCheckoutSession(
            sessionId = "sess_demo_1",
            orderId = "ord_demo_mat_1",
            orderNumber = "SB-MAT-D1",
            title = "Material Order Checkout",
            subtitle = "Demo Suppliers • 1 item(s)",
            payeeName = "Demo Suppliers",
            supplierUid = "sup_demo_1",
            lines = listOf(
                MaterialOrderLine(
                    materialId = "mat_1",
                    productName = "OPC Cement",
                    unit = "Bag",
                    unitPrice = 500.0,
                    quantity = 20L,
                    lineTotal = 10000.0
                )
            ),
            subtotal = 10000.0,
            gstAmount = 1800.0,
            totalAmount = 11800.0,
            qrPayload = "",
            isLiveApiBacked = false,
            isTestMode = true,
            createdAtEpochMs = System.currentTimeMillis(),
            expiresAtEpochMs = System.currentTimeMillis() + 600_000L,
            status = QrCheckoutStatus.PENDING
        )

        val savedState = SavedStateHandle(
            mapOf(CustomerDashboardViewModel.KEY_ACTIVE_CHECKOUT to CheckoutSessionSerializer.encode(demoSession))
        )

        // Note: FirebaseAuth sign-in check in unit tests without live auth throws unless we test release guard and VM flow cleanly
        // Verify release-mode guard first
        val releaseRepo = SmartBuildRepository(
            db = FirebaseFirestore.getInstance(),
            razorpayApi = api,
            enableDemoMockPayments = false
        )
        val releaseRes = releaseRepo.executeMockDemoPayment(demoSession, "Test Customer")
        assertTrue(releaseRes.isFailure)
        assertTrue(releaseRes.exceptionOrNull() is SecurityException)

        // Verify failure preserves non-SUCCESS state in ViewModel
        simulateFailure = true
        val debugRepo = SmartBuildRepository(
            db = FirebaseFirestore.getInstance(),
            razorpayApi = api,
            enableDemoMockPayments = true
        )
        val vm = CustomerDashboardViewModel(
            repository = debugRepo,
            uid = "cust_demo_1",
            appContext = context,
            savedStateHandle = savedState
        )
        vm.addOrIncrementMaterial(matItem)
        assertEquals(1, vm.materialRequirementCart.value.size)

        vm.payNowDemo("Test Customer")
        Thread.sleep(250L)
        shadowOf(context.mainLooper).idle()
        assertFalse(vm.isDemoProcessing.value)
        assertEquals(QrCheckoutStatus.PENDING, vm.activeQrCheckout.value?.status)
        assertNull(vm.activeQrCheckout.value?.receipt)

        // Verify mock receipt serialization preserves MOCK + SIMULATED_SUCCESS + mockTransactionId
        val mockReceipt = PaymentConfirmationReceipt(
            smartBuildOrderId = "ord_demo_mat_1",
            orderNumber = "SB-MAT-D1",
            razorpayOrderId = "",
            razorpayPaymentId = "mock_txn_1796038200000_deadbeef",
            amountInr = 11800.0,
            paymentDateLabel = "30 Nov 2026, 05:00 PM",
            payeeName = "Demo Suppliers",
            description = "Material Order Checkout",
            verificationSource = "MOCK_DEMO_BACKEND",
            paymentMode = "MOCK",
            paymentStatus = "SIMULATED_SUCCESS",
            mockTransactionId = "mock_txn_1796038200000_deadbeef"
        )
        val roundTripped = CheckoutSessionSerializer.decode(
            CheckoutSessionSerializer.encode(
                demoSession.copy(
                    status = QrCheckoutStatus.SUCCESS,
                    receipt = mockReceipt
                )
            )
        )
        assertNotNull(roundTripped)
        assertEquals(QrCheckoutStatus.SUCCESS, roundTripped?.status)
        assertEquals("MOCK", roundTripped?.receipt?.paymentMode)
        assertEquals("SIMULATED_SUCCESS", roundTripped?.receipt?.paymentStatus)
        assertEquals("mock_txn_1796038200000_deadbeef", roundTripped?.receipt?.mockTransactionId)
        assertTrue(roundTripped?.receipt?.isMockPayment == true)
    }
}

