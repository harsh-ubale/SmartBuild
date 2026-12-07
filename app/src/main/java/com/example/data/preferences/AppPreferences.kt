package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.DynamicQrCheckoutSession
import com.example.data.model.MaterialOrderLine
import com.example.data.model.PaymentConfirmationReceipt
import com.example.data.model.QrCheckoutStatus
import com.example.data.model.Quotation
import com.example.data.model.ThemeMode
import com.example.data.remote.BackendTargetProfile
import com.example.data.remote.RazorpayBackendConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.smartBuildDataStore: DataStore<Preferences> by preferencesDataStore(name = "smartbuild_prefs")

class AppPreferences(context: Context) {
    private val dataStore = context.applicationContext.smartBuildDataStore

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val ACTIVE_CHECKOUT_JSON = stringPreferencesKey("active_checkout_json")
        val LAST_CUSTOMER_TAB = intPreferencesKey("last_customer_tab")
        val LAST_SELECTED_PROJECT_ID = stringPreferencesKey("last_selected_project_id")
        val LAST_EXPLORE_SEGMENT = intPreferencesKey("last_explore_segment")
        val BACKEND_TARGET_PROFILE = stringPreferencesKey("backend_target_profile")
        val CUSTOM_BACKEND_URL = stringPreferencesKey("custom_backend_url")
    }

    val themeMode: Flow<ThemeMode> = dataStore.data.map { prefs ->
        val raw = prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name
        ThemeMode.fromRaw(raw)
    }

    val onboardingCompleted: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[Keys.ONBOARDING_COMPLETED] ?: false
    }

    val activeCheckoutJson: Flow<String> = dataStore.data.map { prefs ->
        prefs[Keys.ACTIVE_CHECKOUT_JSON] ?: ""
    }

    val lastCustomerTab: Flow<Int> = dataStore.data.map { prefs ->
        prefs[Keys.LAST_CUSTOMER_TAB] ?: 0
    }

    val lastSelectedProjectId: Flow<String> = dataStore.data.map { prefs ->
        prefs[Keys.LAST_SELECTED_PROJECT_ID] ?: ""
    }

    val lastExploreSegment: Flow<Int> = dataStore.data.map { prefs ->
        prefs[Keys.LAST_EXPLORE_SEGMENT] ?: 0
    }

    val backendTargetProfile: Flow<BackendTargetProfile> = dataStore.data.map {
        BackendTargetProfile.HOSTED
    }

    val customBackendUrl: Flow<String> = dataStore.data.map { prefs ->
        val raw = prefs[Keys.CUSTOM_BACKEND_URL] ?: ""
        RazorpayBackendConfig.resolveBackendUrl(customUrl = raw)
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] = completed
        }
    }

    suspend fun saveActiveCheckoutSession(session: DynamicQrCheckoutSession?) {
        dataStore.edit { prefs ->
            if (session == null) {
                prefs.remove(Keys.ACTIVE_CHECKOUT_JSON)
            } else {
                prefs[Keys.ACTIVE_CHECKOUT_JSON] = CheckoutSessionSerializer.encode(session)
            }
        }
    }

    suspend fun saveCustomerNavState(tabIndex: Int, selectedProjectId: String, exploreSegment: Int = 0) {
        dataStore.edit { prefs ->
            prefs[Keys.LAST_CUSTOMER_TAB] = tabIndex
            prefs[Keys.LAST_SELECTED_PROJECT_ID] = selectedProjectId
            prefs[Keys.LAST_EXPLORE_SEGMENT] = exploreSegment
        }
    }

    suspend fun saveBackendConnectionConfig(
        @Suppress("UNUSED_PARAMETER") profile: BackendTargetProfile = BackendTargetProfile.HOSTED,
        customUrl: String = ""
    ) {
        val sanitized = RazorpayBackendConfig.resolveBackendUrl(customUrl = customUrl)
        dataStore.edit { prefs ->
            prefs[Keys.BACKEND_TARGET_PROFILE] = BackendTargetProfile.HOSTED.name
            prefs[Keys.CUSTOM_BACKEND_URL] = sanitized
        }
    }
}

object CheckoutSessionSerializer {
    fun encode(session: DynamicQrCheckoutSession): String {
        val root = JSONObject().apply {
            put("sessionId", session.sessionId)
            put("orderId", session.orderId)
            put("orderNumber", session.orderNumber)
            put("title", session.title)
            put("subtitle", session.subtitle)
            put("payeeName", session.payeeName)
            put("supplierUid", session.supplierUid)
            put("projectId", session.projectId)
            put("projectName", session.projectName)
            put("deliveryAddress", session.deliveryAddress)
            put("notes", session.notes)
            put("installmentPlanId", session.installmentPlanId)
            put("installmentIndex", session.installmentIndex)
            put("installmentTitle", session.installmentTitle)
            put("subtotal", session.subtotal)
            put("bulkDiscountAmount", session.bulkDiscountAmount)
            put("deliveryCharge", session.deliveryCharge)
            put("gstAmount", session.gstAmount)
            put("totalAmount", session.totalAmount)
            put("qrPayload", session.qrPayload)
            put("paymentLinkUrl", session.paymentLinkUrl)
            put("razorpayOrderId", session.razorpayOrderId)
            put("razorpayPaymentId", session.razorpayPaymentId)
            put("razorpaySignature", session.razorpaySignature)
            put("razorpayPaymentLinkId", session.razorpayPaymentLinkId)
            put("razorpayPaymentLinkReferenceId", session.razorpayPaymentLinkReferenceId)
            put("razorpayQrId", session.razorpayQrId)
            put("razorpayQrImageUrl", session.razorpayQrImageUrl)
            put("isLiveApiBacked", session.isLiveApiBacked)
            put("isTestMode", session.isTestMode)
            put("apiDiagnostic", session.apiDiagnostic)
            put("createdAtEpochMs", session.createdAtEpochMs)
            put("expiresAtEpochMs", session.expiresAtEpochMs)
            put("status", session.status.name)
            put("statusMessage", session.statusMessage)

            val linesArr = JSONArray()
            session.lines.forEach { line ->
                linesArr.put(
                    JSONObject().apply {
                        put("materialId", line.materialId)
                        put("productName", line.productName)
                        put("category", line.category)
                        put("unit", line.unit)
                        put("unitPrice", line.unitPrice)
                        put("baseUnitPrice", line.baseUnitPrice)
                        put("discountPercent", line.discountPercent)
                        put("quantity", line.quantity)
                        put("lineTotal", line.lineTotal)
                    }
                )
            }
            put("lines", linesArr)

            session.quotation?.let { q ->
                put(
                    "quotation",
                    JSONObject().apply {
                        put("id", q.id)
                        put("requestId", q.requestId)
                        put("projectId", q.projectId)
                        put("projectName", q.projectName)
                        put("customerUid", q.customerUid)
                        put("customerName", q.customerName)
                        put("providerUid", q.providerUid)
                        put("providerName", q.providerName)
                        put("providerType", q.providerType)
                        put("quotedPrice", q.quotedPrice)
                        put("description", q.description)
                        put("status", q.status)
                    }
                )
            }

            session.receipt?.let { r ->
                put(
                    "receipt",
                    JSONObject().apply {
                        put("smartBuildOrderId", r.smartBuildOrderId)
                        put("orderNumber", r.orderNumber)
                        put("razorpayOrderId", r.razorpayOrderId)
                        put("razorpayPaymentId", r.razorpayPaymentId)
                        put("amountInr", r.amountInr)
                        put("paymentDateLabel", r.paymentDateLabel)
                        put("payeeName", r.payeeName)
                        put("description", r.description)
                        put("verificationSource", r.verificationSource)
                        put("paymentMode", r.paymentMode)
                        put("paymentStatus", r.paymentStatus)
                        put("mockTransactionId", r.mockTransactionId)
                        put("razorpayPaymentLinkId", r.razorpayPaymentLinkId)
                    }
                )
            }
        }
        return root.toString()
    }

    fun decode(raw: String): DynamicQrCheckoutSession? {
        if (raw.isBlank()) return null
        return runCatching {
            val root = JSONObject(raw)
            val linesArr = root.optJSONArray("lines") ?: JSONArray()
            val lines = buildList {
                for (i in 0 until linesArr.length()) {
                    val obj = linesArr.optJSONObject(i) ?: continue
                    add(
                        MaterialOrderLine(
                            materialId = obj.optString("materialId"),
                            productName = obj.optString("productName"),
                            category = obj.optString("category"),
                            unit = obj.optString("unit"),
                            unitPrice = obj.optDouble("unitPrice", 0.0),
                            baseUnitPrice = obj.optDouble("baseUnitPrice", 0.0),
                            discountPercent = obj.optDouble("discountPercent", 0.0),
                            quantity = obj.optLong("quantity", 1L),
                            lineTotal = obj.optDouble("lineTotal", 0.0)
                        )
                    )
                }
            }
            val qObj = root.optJSONObject("quotation")
            val quotation = qObj?.let {
                Quotation(
                    id = it.optString("id"),
                    requestId = it.optString("requestId"),
                    projectId = it.optString("projectId"),
                    projectName = it.optString("projectName"),
                    customerUid = it.optString("customerUid"),
                    customerName = it.optString("customerName"),
                    providerUid = it.optString("providerUid"),
                    providerName = it.optString("providerName"),
                    providerType = it.optString("providerType"),
                    quotedPrice = it.optDouble("quotedPrice", 0.0),
                    description = it.optString("description"),
                    status = it.optString("status")
                )
            }
            val rObj = root.optJSONObject("receipt")
            val receipt = rObj?.let {
                PaymentConfirmationReceipt(
                    smartBuildOrderId = it.optString("smartBuildOrderId"),
                    orderNumber = it.optString("orderNumber"),
                    razorpayOrderId = it.optString("razorpayOrderId"),
                    razorpayPaymentId = it.optString("razorpayPaymentId"),
                    amountInr = it.optDouble("amountInr", 0.0),
                    paymentDateLabel = it.optString("paymentDateLabel"),
                    payeeName = it.optString("payeeName"),
                    description = it.optString("description"),
                    verificationSource = it.optString("verificationSource"),
                    paymentMode = it.optString("paymentMode", "RAZORPAY"),
                    paymentStatus = it.optString("paymentStatus", "SUCCESS"),
                    mockTransactionId = it.optString("mockTransactionId"),
                    razorpayPaymentLinkId = it.optString("razorpayPaymentLinkId")
                )
            }
            val statusRaw = root.optString("status", QrCheckoutStatus.PENDING.name)
            val status = QrCheckoutStatus.entries.firstOrNull { it.name == statusRaw } ?: QrCheckoutStatus.PENDING
            DynamicQrCheckoutSession(
                sessionId = root.optString("sessionId"),
                orderId = root.optString("orderId"),
                orderNumber = root.optString("orderNumber"),
                title = root.optString("title"),
                subtitle = root.optString("subtitle"),
                payeeName = root.optString("payeeName"),
                supplierUid = root.optString("supplierUid"),
                projectId = root.optString("projectId"),
                projectName = root.optString("projectName"),
                deliveryAddress = root.optString("deliveryAddress"),
                notes = root.optString("notes"),
                lines = lines,
                quotation = quotation,
                installmentPlanId = root.optString("installmentPlanId"),
                installmentIndex = root.optInt("installmentIndex", 0),
                installmentTitle = root.optString("installmentTitle"),
                subtotal = root.optDouble("subtotal", 0.0),
                bulkDiscountAmount = root.optDouble("bulkDiscountAmount", 0.0),
                deliveryCharge = root.optDouble("deliveryCharge", 0.0),
                gstAmount = root.optDouble("gstAmount", 0.0),
                totalAmount = root.optDouble("totalAmount", 0.0),
                qrPayload = root.optString("qrPayload"),
                paymentLinkUrl = root.optString("paymentLinkUrl"),
                razorpayOrderId = root.optString("razorpayOrderId"),
                razorpayPaymentId = root.optString("razorpayPaymentId"),
                razorpaySignature = root.optString("razorpaySignature"),
                razorpayPaymentLinkId = root.optString("razorpayPaymentLinkId"),
                razorpayPaymentLinkReferenceId = root.optString("razorpayPaymentLinkReferenceId"),
                razorpayQrId = root.optString("razorpayQrId"),
                razorpayQrImageUrl = root.optString("razorpayQrImageUrl"),
                isLiveApiBacked = root.optBoolean("isLiveApiBacked", false),
                isTestMode = root.optBoolean("isTestMode", true),
                apiDiagnostic = root.optString("apiDiagnostic"),
                createdAtEpochMs = root.optLong("createdAtEpochMs", 0L),
                expiresAtEpochMs = root.optLong("expiresAtEpochMs", 0L),
                status = status,
                statusMessage = root.optString("statusMessage"),
                receipt = receipt
            )
        }.getOrNull()
    }
}
