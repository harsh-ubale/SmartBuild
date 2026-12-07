package com.example

import com.example.core.MaterialOrderCalculator
import com.example.core.QrCodeGenerator
import com.example.data.remote.BackendTargetProfile
import com.example.data.remote.PaymentBackendResponseException
import com.example.data.remote.PaymentBackendUnreachableException
import com.example.data.remote.RazorpayApiService
import com.example.data.remote.RazorpayBackendConfig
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RazorpayIntegrationTest {

    private val authoritativeUrl = RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL

    private val mapAdapter = Moshi.Builder().build()
        .adapter<Map<String, Any?>>(Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java))

    private data class RecordedCall(
        val method: String,
        val fullUrl: String,
        val path: String,
        val query: String,
        val authHeader: String?,
        val body: String
    )

    private fun stubClient(
        calls: MutableList<RecordedCall>,
        responder: (method: String, path: String, query: String, body: String) -> Pair<Int, String>
    ): OkHttpClient {
        val interceptor = Interceptor { chain ->
            val request = chain.request()
            val bodyStr = request.body?.let { reqBody ->
                val buffer = Buffer()
                reqBody.writeTo(buffer)
                buffer.readUtf8()
            }.orEmpty()
            val path = request.url.encodedPath
            val query = request.url.encodedQuery.orEmpty()
            calls += RecordedCall(
                method = request.method,
                fullUrl = request.url.toString(),
                path = path,
                query = query,
                authHeader = request.header("Authorization"),
                body = bodyStr
            )
            val (code, json) = responder(request.method, path, query, bodyStr)
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code in 200..299) "OK" else "Error")
                .body(json.toResponseBody("application/json; charset=utf-8".toMediaType()))
                .build()
        }
        return OkHttpClient.Builder().addInterceptor(interceptor).build()
    }

    @Test
    fun `unconfigured or placeholder backend url fails cleanly without insecure fallback`() = runTest {
        val cases = listOf("", "PLACEHOLDER_BACKEND_URL")
        for (url in cases) {
            val api = RazorpayApiService(
                keyId = "rzp_test_123456",
                merchantVpa = "",
                backendUrl = url
            )
            assertFalse(api.hasBackendUrl)
            assertFalse(api.hasValidTestConfig)
            val result = api.createCheckoutResources(
                orderId = "ord_missing_backend",
                orderNumber = "SB-ORD-MISS01",
                amountInr = 2500.0,
                description = "Test Material Order",
                payeeName = "Apex Bricks"
            )
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message?.contains("RAZORPAY_BACKEND_URL") == true)
        }
    }

    @Test
    fun `test mode payment link hits public HTTPS URL, preserves rzp_io shortUrl, and decodes valid qr matrix`() = runTest {
        val calls = mutableListOf<RecordedCall>()
        val client = stubClient(calls) { method, path, _, _ ->
            when {
                method == "POST" && path == "/api/razorpay/payment-links" -> 200 to """
                    {
                      "paymentLinkId": "plink_TestLink123",
                      "paymentLinkUrl": "https://rzp.io/i/TestLink123",
                      "shortUrl": "https://rzp.io/i/TestLink123",
                      "referenceId": "SB-ORD-ABC123",
                      "paymentLinkStatus": "created",
                      "razorpayOrderId": "order_TestOrd123",
                      "qrCodeId": "qr_Test123",
                      "qrImageUrl": "https://rzp.io/qr/qr_Test123.png",
                      "amountPaise": 15127600,
                      "currency": "INR",
                      "keyId": "rzp_test_123456",
                      "testMode": true
                    }
                """.trimIndent()

                else -> 404 to """{"error":"Not found"}"""
            }
        }

        // Even if a stale private IP were passed, RazorpayApiService must route to authoritativeUrl
        val api = RazorpayApiService(
            keyId = "rzp_test_123456",
            merchantVpa = "",
            backendUrl = "http://10.240.151.171:8787",
            client = client,
            idTokenProvider = { "firebase-id-token-123" }
        )

        assertEquals(authoritativeUrl, api.cleanBackendUrl)

        val res = api.createCheckoutResources(
            orderId = "order_abc123",
            orderNumber = "SB-ORD-ABC123",
            amountInr = 151276.0,
            description = "SmartBuild Material Order SB-ORD-ABC123",
            payeeName = "Prime Cement",
            installmentIndex = 2,
            customerName = "Aarav Mehta",
            customerEmail = "aarav@example.com",
            customerPhone = "9876543210"
        ).getOrThrow()

        assertTrue(res.isLiveApiBacked)
        assertTrue(res.isTestMode)
        assertEquals("plink_TestLink123", res.paymentLinkId)
        assertEquals("SB-ORD-ABC123", res.referenceId)
        assertEquals("order_TestOrd123", res.razorpayOrderId)
        assertEquals("qr_Test123", res.qrCodeId)
        assertEquals("https://rzp.io/i/TestLink123", res.paymentLinkUrl)
        assertTrue(MaterialOrderCalculator.isValidPaymentUri(res.paymentLinkUrl))
        assertFalse(res.qrPayload.contains("razorpay.me/@"))

        val matrix = QrCodeGenerator.encodeBitMatrix(res.qrPayload, 400)
        assertNotNull(matrix)
        val decodedPayload = QrCodeGenerator.decodeBitMatrix(matrix!!)
        assertEquals(res.qrPayload, decodedPayload)

        assertEquals(1, calls.size)
        assertEquals("$authoritativeUrl/api/razorpay/payment-links", calls[0].fullUrl)
        assertEquals("Bearer firebase-id-token-123", calls[0].authHeader)
        val reqJson = mapAdapter.fromJson(calls[0].body)!!
        assertEquals(15127600L, (reqJson["amountPaise"] as Number).toLong())
        assertEquals("order_abc123", reqJson["orderId"])
    }

    @Test
    fun `verifyCheckoutPayment sends POST to public verify endpoint for both Order and Payment Link callbacks`() = runTest {
        val calls = mutableListOf<RecordedCall>()
        var mode = "SUCCESS"
        val client = stubClient(calls) { method, path, _, _ ->
            if (method == "POST" && path == "/api/razorpay/verify") {
                when (mode) {
                    "SUCCESS" -> 200 to """
                        {
                          "verified": true,
                          "signatureVerified": true,
                          "status": "SUCCESS",
                          "razorpayPaymentId": "pay_Test001",
                          "razorpayOrderId": "order_Test001",
                          "razorpayPaymentLinkId": "plink_Test001",
                          "smartBuildOrderId": "sb_ord_1",
                          "firestoreUpdated": true,
                          "alreadyRecovered": false,
                          "verificationSource": "RAZORPAY_PAYMENT_LINK_HMAC",
                          "message": "Verified payment"
                        }
                    """.trimIndent()
                    "FAILED_SIG" -> 400 to """
                        {
                          "verified": false,
                          "signatureVerified": false,
                          "status": "FAILED",
                          "message": "Invalid Razorpay signature."
                        }
                    """.trimIndent()
                    "AUTHORIZED" -> 200 to """
                        {
                          "verified": false,
                          "signatureVerified": true,
                          "status": "AUTHORIZED",
                          "razorpayPaymentId": "pay_Auth001",
                          "razorpayOrderId": "order_Test001",
                          "message": "Payment is authorized and awaiting capture."
                        }
                    """.trimIndent()
                    else -> 500 to """{"error":"Verifier backend temporarily unavailable"}"""
                }
            } else {
                404 to """{"error":"Not found"}"""
            }
        }

        val api = RazorpayApiService(
            keyId = "rzp_test_123",
            backendUrl = authoritativeUrl,
            client = client,
            idTokenProvider = { "token-xyz" }
        )

        val ok = api.verifyCheckoutPayment(
            razorpayOrderId = "",
            razorpayPaymentId = "pay_Test001",
            razorpaySignature = "sig_valid",
            expectedAmountPaise = 500000L,
            smartBuildOrderId = "sb_ord_1",
            paymentLinkId = "plink_Test001",
            paymentLinkReferenceId = "SB-ORD-1",
            paymentLinkStatus = "paid"
        ).getOrThrow()
        assertTrue(ok.verified)
        assertTrue(ok.signatureVerified)
        assertTrue(ok.firestoreUpdated)
        assertEquals("SUCCESS", ok.status)
        assertEquals("pay_Test001", ok.paymentId)
        assertEquals("plink_Test001", ok.paymentLinkId)
        assertEquals("$authoritativeUrl/api/razorpay/verify", calls.last().fullUrl)
        assertEquals("Bearer token-xyz", calls.last().authHeader)
        assertTrue(calls.last().body.contains("plink_Test001"))
        assertTrue(calls.last().body.contains("SB-ORD-1"))

        mode = "FAILED_SIG"
        val rejected = api.verifyCheckoutPayment("order_Test001", "pay_Test001", "sig_bad", 500000L, "sb_ord_1").getOrThrow()
        assertFalse(rejected.verified)
        assertEquals("FAILED", rejected.status)

        mode = "AUTHORIZED"
        val authOnly = api.verifyCheckoutPayment("order_Test001", "pay_Auth001", "sig_valid", 500000L, "sb_ord_1").getOrThrow()
        assertFalse(authOnly.verified)
        assertEquals("AUTHORIZED", authOnly.status)

        mode = "SERVER_ERR"
        val serverErr = api.verifyCheckoutPayment("order_Test001", "pay_Test001", "sig_valid", 500000L, "sb_ord_1")
        assertTrue(serverErr.isFailure)
    }

    @Test
    fun `verifyPaymentStatus hits public payment-status GET endpoint and transitions pending to recovered`() = runTest {
        val calls = mutableListOf<RecordedCall>()
        var captured = false
        val client = stubClient(calls) { method, path, _, _ ->
            if (method == "GET" && path == "/api/razorpay/payment-status") {
                if (captured) {
                    200 to """
                        {
                          "verified": true,
                          "signatureVerified": true,
                          "status": "SUCCESS",
                          "razorpayOrderId": "order_Rzp1",
                          "razorpayPaymentId": "pay_Recovered99",
                          "smartBuildOrderId": "sb_ord_1",
                          "firestoreUpdated": true,
                          "alreadyRecovered": true,
                          "verificationSource": "RAZORPAY_ORDER_RECONCILE",
                          "message": "Captured UPI payment confirmed"
                        }
                    """.trimIndent()
                } else {
                    200 to """
                        {
                          "verified": false,
                          "status": "PENDING",
                          "razorpayOrderId": "order_Rzp1",
                          "message": "Awaiting payment completion"
                        }
                    """.trimIndent()
                }
            } else {
                404 to """{"error":"Not found"}"""
            }
        }

        val api = RazorpayApiService(
            keyId = "rzp_test_abc",
            backendUrl = authoritativeUrl,
            client = client,
            idTokenProvider = { "token-status" }
        )

        val pending = api.verifyPaymentStatus(
            razorpayOrderId = "",
            paymentLinkId = "plink_Rzp1",
            qrCodeId = "qr_Rzp1",
            expectedAmountPaise = 500000L,
            smartBuildOrderId = "sb_ord_1"
        ).getOrThrow()
        assertFalse(pending.verified)
        assertEquals("PENDING", pending.status)
        assertTrue(calls.last().fullUrl.startsWith("$authoritativeUrl/api/razorpay/payment-status?"))
        assertTrue(calls.last().query.contains("paymentLinkId=plink_Rzp1"))
        assertTrue(calls.last().query.contains("qrCodeId=qr_Rzp1"))

        captured = true
        val paid = api.verifyPaymentStatus(
            razorpayOrderId = "order_Rzp1",
            paymentLinkId = "plink_Rzp1",
            expectedAmountPaise = 500000L,
            smartBuildOrderId = "sb_ord_1"
        ).getOrThrow()
        assertTrue(paid.verified)
        assertTrue(paid.alreadyRecovered)
        assertEquals("pay_Recovered99", paid.paymentId)
        assertTrue(calls.last().query.contains("smartBuildOrderId=sb_ord_1"))
    }

    @Test
    fun `resolveBackendUrl purges all stale private IP, localhost, and emulator overrides in favor of authoritative public HTTPS URL`() {
        val staleUrls = listOf(
            "http://10.240.151.171:8787",
            "http://10.0.2.2:5000",
            "http://10.0.2.2:8787",
            "http://192.168.50.10:8787",
            "http://127.0.0.1:8787",
            "http://localhost:8787",
            "$authoritativeUrl:8787",
            "$authoritativeUrl:5000",
            "http://public-insecure.example.com",
            "",
            "PLACEHOLDER_BACKEND_URL"
        )

        for (stale in staleUrls) {
            assertTrue("Expected stale: $stale", RazorpayBackendConfig.isStalePrivateOrLocalUrl(stale))
            assertEquals("", RazorpayBackendConfig.sanitizePublicBackendUrl(stale))
            for (profile in BackendTargetProfile.entries) {
                for (emu in listOf(true, false)) {
                    assertEquals(
                        authoritativeUrl,
                        RazorpayBackendConfig.resolveBackendUrl(
                            buildConfigUrl = stale,
                            profile = profile,
                            customUrl = stale,
                            isEmulator = emu
                        )
                    )
                }
            }
        }

        assertFalse(RazorpayBackendConfig.isStalePrivateOrLocalUrl(authoritativeUrl))
        assertEquals(authoritativeUrl, RazorpayBackendConfig.sanitizePublicBackendUrl("$authoritativeUrl/"))
        assertEquals(
            "$authoritativeUrl/checkout?razorpayOrderId=order_Rewritten1",
            RazorpayBackendConfig.rewriteCheckoutUrlToAuthoritativePublic(
                "http://10.0.2.2:8787/checkout?razorpayOrderId=order_Rewritten1"
            )
        )
        assertTrue(MaterialOrderCalculator.isValidPaymentUri("$authoritativeUrl/checkout?razorpayOrderId=order_Pub1"))
        assertFalse(MaterialOrderCalculator.isValidPaymentUri("http://evil-public.example.com/checkout?razorpayOrderId=order_Bad1"))
    }

    @Test
    fun `checkBackendHealth verifies test mode backend, blocks live mode, and throws PaymentBackendUnreachableException on IO or non-JSON failure`() = runTest {
        val calls = mutableListOf<RecordedCall>()
        var mode = "HEALTHY"
        val client = stubClient(calls) { method, path, _, _ ->
            if (method == "GET" && path == "/health") {
                when (mode) {
                    "HEALTHY" -> 200 to """
                        {
                          "ok": true,
                          "status": "RUNNING",
                          "mode": "TEST",
                          "razorpayTestMode": true,
                          "port": 8787,
                          "host": "0.0.0.0",
                          "keyConfigured": true,
                          "firestoreAdminConfigured": true
                        }
                    """.trimIndent()
                    "LIVE" -> 503 to """
                        {
                          "ok": false,
                          "status": "LIVE_BLOCKED",
                          "mode": "LIVE_BLOCKED",
                          "razorpayTestMode": false,
                          "port": 8787
                        }
                    """.trimIndent()
                    "HTML_GATE" -> 200 to "<html><body>Auth gate</body></html>"
                    else -> throw java.net.ConnectException("failed to connect to $authoritativeUrl")
                }
            } else {
                404 to """{"error":"Not found"}"""
            }
        }

        val api = RazorpayApiService(
            keyId = "rzp_test_123",
            backendUrl = authoritativeUrl,
            client = client
        )

        val healthy = api.checkBackendHealth().getOrThrow()
        assertTrue(healthy.ok)
        assertTrue(healthy.razorpayTestMode)
        assertEquals(8787, healthy.port)
        assertEquals(authoritativeUrl, healthy.backendUrl)
        assertEquals("$authoritativeUrl/health", calls.first().fullUrl)

        mode = "LIVE"
        val liveErr = api.checkBackendHealth()
        assertTrue(liveErr.isFailure)

        mode = "HTML_GATE"
        val gateErr = api.checkBackendHealth()
        assertTrue(gateErr.isFailure)
        val gateEx = gateErr.exceptionOrNull()
        assertTrue(gateEx is PaymentBackendResponseException)
        assertTrue(gateEx?.message?.contains("HTML", ignoreCase = true) == true)

        mode = "UNREACHABLE"
        val unreachable = api.checkBackendHealth()
        assertTrue(unreachable.isFailure)
        val ex = unreachable.exceptionOrNull()
        assertTrue(ex is PaymentBackendUnreachableException)
        assertEquals("Payment server is unreachable.", ex?.message)
        assertEquals(authoritativeUrl, (ex as PaymentBackendUnreachableException).configuredUrl)

        val unconfiguredApi = RazorpayApiService(keyId = "rzp_test_123", backendUrl = "", client = client)
        val blankErr = unconfiguredApi.checkBackendHealth().exceptionOrNull()
        assertTrue(blankErr is PaymentBackendUnreachableException)
        assertEquals("", (blankErr as PaymentBackendUnreachableException).configuredUrl)
    }

    @Test
    fun `checkBackendHealth and createCheckoutResources reject HTTP 302 redirects, text_html responses, and incomplete health JSON`() = runTest {
        var scenario = "REDIRECT_302"
        val strictTestClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when (scenario) {
                    "REDIRECT_302" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", "/__cookie_check.html?return_url=https%3A%2F%2Fexample.run.app%2Fhealth")
                        .body("<html><body>302 Found</body></html>".toResponseBody("text/html; charset=utf-8".toMediaType()))
                        .build()

                    "HTML_200" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "text/html; charset=utf-8")
                        .body("<!doctype html><html><title>Cookie check</title></html>".toResponseBody("text/html; charset=utf-8".toMediaType()))
                        .build()

                    "WRONG_CONTENT_TYPE" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "text/plain")
                        .body("""{"ok":true,"status":"RUNNING","razorpayTestMode":true}""".toResponseBody("text/plain".toMediaType()))
                        .build()

                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "application/json; charset=utf-8")
                        .body("""{"ok":true}""".toResponseBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                }
            }
            .build()

        val api = RazorpayApiService(
            keyId = "rzp_test_123",
            backendUrl = authoritativeUrl,
            client = strictTestClient
        )

        val redirectEx = api.checkBackendHealth().exceptionOrNull() as? PaymentBackendResponseException
        assertNotNull(redirectEx)
        assertEquals(302, redirectEx?.httpCode)
        assertTrue(redirectEx?.redirectLocation?.contains("__cookie_check.html") == true)
        assertTrue(redirectEx?.message?.contains("redirected", ignoreCase = true) == true)

        val orderRedirectEx = api.createCheckoutResources(
            orderId = "ord_redir_1",
            orderNumber = "SB-R1",
            amountInr = 500.0,
            description = "Test",
            payeeName = "Vendor"
        ).exceptionOrNull() as? PaymentBackendResponseException
        assertNotNull(orderRedirectEx)
        assertEquals(302, orderRedirectEx?.httpCode)

        scenario = "HTML_200"
        val htmlEx = api.checkBackendHealth().exceptionOrNull() as? PaymentBackendResponseException
        assertNotNull(htmlEx)
        assertEquals(200, htmlEx?.httpCode)
        assertTrue(htmlEx?.message?.contains("text/html", ignoreCase = true) == true)

        scenario = "WRONG_CONTENT_TYPE"
        val ctEx = api.checkBackendHealth().exceptionOrNull() as? PaymentBackendResponseException
        assertNotNull(ctEx)
        assertTrue(ctEx?.message?.contains("Content-Type", ignoreCase = true) == true)

        scenario = "MISSING_FIELDS"
        val schemaEx = api.checkBackendHealth().exceptionOrNull() as? PaymentBackendResponseException
        assertNotNull(schemaEx)
        assertTrue(schemaEx?.message?.contains("required fields", ignoreCase = true) == true)
    }

    @Test
    fun `executeMockPayment and fetchBackendPaymentStatus work without Razorpay credentials and parse MOCK SIMULATED_SUCCESS`() = runTest {
        val calls = mutableListOf<RecordedCall>()
        val client = stubClient(calls) { method, path, _, body ->
            when {
                method == "POST" && path == "/api/payments/mock-success" -> {
                    assertTrue(body.contains("sb_demo_101"))
                    200 to """
                        {
                          "success": true,
                          "verified": true,
                          "orderId": "sb_demo_101",
                          "orderNumber": "SB-DEMO-101",
                          "checkoutType": "MATERIAL",
                          "amountInr": 4500.0,
                          "amountPaise": 450000,
                          "mockTransactionId": "mock_txn_1700000000_abcd1234",
                          "transactionRef": "mock_txn_1700000000_abcd1234",
                          "paymentMode": "MOCK",
                          "paymentStatus": "SIMULATED_SUCCESS",
                          "timestampIso": "2026-11-30T11:30:00Z",
                          "timestampEpochMs": 1796038200000,
                          "firestoreUpdated": true,
                          "alreadyProcessed": false,
                          "duplicatePrevented": false,
                          "message": "Demo payment confirmed."
                        }
                    """.trimIndent()
                }
                method == "GET" && path == "/api/payments/status" -> {
                    200 to """
                        {
                          "success": true,
                          "verified": true,
                          "orderId": "sb_demo_101",
                          "orderNumber": "SB-DEMO-101",
                          "checkoutType": "MATERIAL",
                          "amountInr": 4500.0,
                          "amountPaise": 450000,
                          "paymentMode": "MOCK",
                          "paymentStatus": "SIMULATED_SUCCESS",
                          "status": "SUCCESS",
                          "orderStatus": "PAYMENT_CONFIRMED",
                          "mockTransactionId": "mock_txn_1700000000_abcd1234",
                          "transactionRef": "mock_txn_1700000000_abcd1234",
                          "timestampIso": "2026-11-30T11:30:00Z"
                        }
                    """.trimIndent()
                }
                else -> 404 to """{"error":"Not found"}"""
            }
        }

        // Empty Razorpay keyId must NOT block mock payments
        val api = RazorpayApiService(
            keyId = "",
            backendUrl = authoritativeUrl,
            client = client,
            idTokenProvider = { "token-mock-1" }
        )

        val mockResult = api.executeMockPayment("sb_demo_101").getOrThrow()
        assertTrue(mockResult.success)
        assertTrue(mockResult.verified)
        assertTrue(mockResult.firestoreUpdated)
        assertFalse(mockResult.alreadyProcessed)
        assertEquals("sb_demo_101", mockResult.orderId)
        assertEquals(4500.0, mockResult.amountInr, 0.001)
        assertEquals("mock_txn_1700000000_abcd1234", mockResult.mockTransactionId)
        assertEquals("MOCK", mockResult.paymentMode)
        assertEquals("SIMULATED_SUCCESS", mockResult.paymentStatus)

        val refreshed = api.fetchBackendPaymentStatus("sb_demo_101").getOrThrow()
        assertTrue(refreshed.success)
        assertEquals("MOCK", refreshed.paymentMode)
        assertEquals("SIMULATED_SUCCESS", refreshed.paymentStatus)
        assertEquals("PAYMENT_CONFIRMED", refreshed.orderStatus)
        assertEquals("mock_txn_1700000000_abcd1234", refreshed.mockTransactionId)
        assertEquals(2, calls.size)
        assertTrue(calls[1].query.contains("orderId=sb_demo_101"))

        assertEquals(
            com.example.data.model.PaymentStatus.SUCCESS,
            com.example.data.model.PaymentStatus.fromRaw("SIMULATED_SUCCESS")
        )
    }

    @Test
    fun `checkBackendHealth allowMockOnly permits UNCONFIGURED server with mockPaymentsEnabled`() = runTest {
        val calls = mutableListOf<RecordedCall>()
        val client = stubClient(calls) { method, path, _, _ ->
            if (method == "GET" && path == "/health") {
                200 to """
                    {
                      "ok": true,
                      "status": "RUNNING",
                      "mode": "UNCONFIGURED",
                      "razorpayTestMode": false,
                      "mockPaymentsEnabled": true,
                      "port": 8787,
                      "keyConfigured": false,
                      "firestoreAdminConfigured": true
                    }
                """.trimIndent()
            } else {
                404 to """{"error":"Not found"}"""
            }
        }

        val api = RazorpayApiService(
            keyId = "",
            backendUrl = authoritativeUrl,
            client = client
        )

        val strictRes = api.checkBackendHealth()
        assertTrue(strictRes.isFailure)

        val mockHealth = api.checkBackendHealth(allowMockOnly = true).getOrThrow()
        assertTrue(mockHealth.ok)
        assertTrue(mockHealth.mockPaymentsEnabled)
        assertFalse(mockHealth.keyConfigured)
        assertEquals(8787, mockHealth.port)
    }

    @Test
    fun `large amounts above 1 lakh serialize cleanly as 64-bit paise and parse firestoreAdminConfigured fallback flags`() = runTest {
        val calls = mutableListOf<RecordedCall>()
        val client = stubClient(calls) { method, path, _, _ ->
            when {
                method == "POST" && path == "/api/razorpay/payment-links" -> {
                    200 to """
                        {
                          "paymentLinkId": "plink_LargeTest_150k",
                          "paymentLinkUrl": "https://rzp.io/i/LargeTest150k",
                          "shortUrl": "https://rzp.io/i/LargeTest150k",
                          "referenceId": "SB-LRG-150",
                          "razorpayOrderId": "order_LargeTest_150k",
                          "amountPaise": 15000000,
                          "currency": "INR",
                          "paymentLinkStatus": "created",
                          "testMode": true
                        }
                    """.trimIndent()
                }
                method == "POST" && path == "/api/razorpay/verify" -> {
                    200 to """
                        {
                          "verified": true,
                          "signatureVerified": true,
                          "status": "SUCCESS",
                          "razorpayOrderId": "order_LargeTest_150k",
                          "razorpayPaymentId": "pay_LargeTest_150k",
                          "amountPaidPaise": 15000000,
                          "firestoreAdminConfigured": false,
                          "firestoreUpdated": false,
                          "firestoreError": "FIREBASE_SERVICE_ACCOUNT_JSON is not configured on verifier backend."
                        }
                    """.trimIndent()
                }
                else -> 404 to """{"error":"Not found"}"""
            }
        }

        val api = RazorpayApiService(
            keyId = "rzp_test_large_01",
            backendUrl = "https://verifier.example.com",
            client = client,
            idTokenProvider = { "token-1" }
        )

        val resources = api.createCheckoutResources(
            orderId = "sb_large_150k",
            orderNumber = "SB-LRG-150",
            amountInr = 150000.0,
            description = "Contractor Installment > 1L",
            payeeName = "Prime Builders"
        ).getOrThrow()
        assertEquals(15_000_000L, resources.amountPaise)
        assertEquals("plink_LargeTest_150k", resources.paymentLinkId)
        assertEquals("order_LargeTest_150k", resources.razorpayOrderId)
        assertEquals("https://rzp.io/i/LargeTest150k", resources.paymentLinkUrl)

        val verifyResult = api.verifyCheckoutPayment(
            razorpayOrderId = "order_LargeTest_150k",
            razorpayPaymentId = "pay_LargeTest_150k",
            razorpaySignature = "sig_test",
            expectedAmountPaise = 15_000_000L,
            smartBuildOrderId = "sb_large_150k"
        ).getOrThrow()
        assertTrue(verifyResult.verified)
        assertEquals(15_000_000L, verifyResult.amountPaidPaise)
        assertFalse(verifyResult.firestoreAdminConfigured)
        assertFalse(verifyResult.firestoreUpdated)
    }

    @Test
    fun `isInfrastructureOrProxyFailure separates proxy and infra outages from Express domain errors`() = runTest {
        val proxyRedirect = PaymentBackendResponseException(
            configuredUrl = authoritativeUrl,
            httpCode = 302,
            redirectLocation = "/__cookie_check.html?return_url=https%3A%2F%2Fexample.run.app%2Fhealth",
            contentType = "text/html",
            message = "Backend HTTP 302 redirected to '/__cookie_check.html' (auth/proxy gate)."
        )
        assertTrue(proxyRedirect.isInfrastructureOrProxyFailure())

        val htmlGateway = PaymentBackendResponseException(
            configuredUrl = authoritativeUrl,
            httpCode = 200,
            contentType = "text/html; charset=utf-8",
            message = "Backend HTTP 200 returned HTML instead of JSON."
        )
        assertTrue(htmlGateway.isInfrastructureOrProxyFailure())

        val firestoreMissing = PaymentBackendResponseException(
            configuredUrl = authoritativeUrl,
            httpCode = 503,
            contentType = "application/json",
            message = "Firestore is not configured on backend (FIRESTORE_UNAVAILABLE)."
        )
        assertTrue(firestoreMissing.isInfrastructureOrProxyFailure())

        val notFound = PaymentBackendResponseException(
            configuredUrl = authoritativeUrl,
            httpCode = 404,
            contentType = "application/json",
            message = "Not found"
        )
        assertTrue(notFound.isInfrastructureOrProxyFailure())

        // Domain validation / auth / state conflict errors must NOT be masked as infrastructure failures
        val installmentMismatch = PaymentBackendResponseException(
            configuredUrl = authoritativeUrl,
            httpCode = 400,
            contentType = "application/json",
            message = "Checkout session is bound to installment #1, not #2."
        )
        assertFalse(installmentMismatch.isInfrastructureOrProxyFailure())

        val unauthToken = PaymentBackendResponseException(
            configuredUrl = authoritativeUrl,
            httpCode = 401,
            contentType = "application/json",
            message = "Invalid Firebase Auth token."
        )
        assertFalse(unauthToken.isInfrastructureOrProxyFailure())

        val forbiddenOwner = PaymentBackendResponseException(
            configuredUrl = authoritativeUrl,
            httpCode = 403,
            contentType = "application/json",
            message = "Security mismatch: caller UID does not own this order."
        )
        assertFalse(forbiddenOwner.isInfrastructureOrProxyFailure())

        val alreadyPaidConflict = PaymentBackendResponseException(
            configuredUrl = authoritativeUrl,
            httpCode = 409,
            contentType = "application/json",
            message = "This order has already been paid."
        )
        assertFalse(alreadyPaidConflict.isInfrastructureOrProxyFailure())
    }

    @Test
    fun `fastProbe health check parses valid JSON and flags 302 proxy redirects without leaking secrets`() = runTest {
        val calls = mutableListOf<RecordedCall>()
        var returnRedirect = false
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                calls += RecordedCall(
                    method = req.method,
                    fullUrl = req.url.toString(),
                    path = req.url.encodedPath,
                    query = req.url.encodedQuery.orEmpty(),
                    authHeader = req.header("Authorization"),
                    body = ""
                )
                if (returnRedirect) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", "/__cookie_check.html")
                        .body("".toResponseBody("text/html".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "application/json; charset=utf-8")
                        .body("""{"ok":true,"status":"RUNNING","razorpayTestMode":true,"mockPaymentsEnabled":true,"keyConfigured":true,"firestoreAdminConfigured":true}""".toResponseBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                }
            }
            .build()

        val api = RazorpayApiService(
            keyId = "rzp_test_U3eTZnWrqO2Wf7",
            backendUrl = authoritativeUrl,
            client = client
        )

        val ok = api.checkBackendHealth(fastProbe = true).getOrThrow()
        assertTrue(ok.ok)
        assertTrue(ok.razorpayTestMode)
        assertTrue(ok.mockPaymentsEnabled)

        returnRedirect = true
        val redirEx = api.checkBackendHealth(fastProbe = true).exceptionOrNull() as? PaymentBackendResponseException
        assertNotNull(redirEx)
        assertTrue(redirEx?.isInfrastructureOrProxyFailure() == true)

        // Ensure BuildConfig does not expose secret fields
        val buildConfigFieldNames = BuildConfig::class.java.declaredFields.map { it.name }.toSet()
        assertFalse(buildConfigFieldNames.contains("RAZORPAY_KEY_SECRET"))
        assertFalse(buildConfigFieldNames.contains("RAZORPAY_WEBHOOK_SECRET"))
        assertFalse(buildConfigFieldNames.contains("FIREBASE_SERVICE_ACCOUNT_JSON"))
    }

    @Test
    fun `deployed Cloud Run URL in BuildConfig overrides cached AI Studio preview URL`() {
        val cloudRunUrl = "https://smartbuild-razorpay-verifier-1077016402258.asia-southeast1.run.app"
        assertTrue(RazorpayBackendConfig.isAiStudioPreviewUrl(authoritativeUrl))
        assertFalse(RazorpayBackendConfig.isAiStudioPreviewUrl(cloudRunUrl))

        val resolved = RazorpayBackendConfig.resolveBackendUrl(
            buildConfigUrl = cloudRunUrl,
            profile = BackendTargetProfile.HOSTED,
            customUrl = authoritativeUrl,
            isEmulator = false
        )
        assertEquals(cloudRunUrl, resolved)
    }
}


