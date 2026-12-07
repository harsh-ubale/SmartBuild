package com.example.data.remote

import android.os.Build
import com.example.BuildConfig
import java.net.URI
import java.util.Locale

enum class BackendTargetProfile(val label: String) {
    AUTO("Auto"),
    EMULATOR("Android Emulator"),
    PHYSICAL_DEVICE("Physical Device (Wi-Fi LAN)"),
    HOSTED("Hosted HTTPS Backend");

    companion object {
        fun fromRaw(raw: String): BackendTargetProfile =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: AUTO
    }
}

/**
 * Central configuration for the SmartBuild Razorpay Verifier backend.
 *
 * Enforces the single authoritative public HTTPS backend URL across all devices and builds,
 * rejecting any stale private LAN, localhost, `:5000`, or emulator `10.0.2.2` overrides.
 */
object RazorpayBackendConfig {
    const val AUTHORITATIVE_PUBLIC_BACKEND_URL: String =
        "https://ais-dev-dosgmqxnctqmu2crtc5pcw-179762800439.asia-southeast1.run.app"
    const val DEFAULT_HTTPS_PORT: Int = 443

    @Volatile
    var runtimeProfile: BackendTargetProfile = BackendTargetProfile.HOSTED

    @Volatile
    var runtimeCustomBackendUrl: String = ""

    fun updateRuntimeOverride(
        @Suppress("UNUSED_PARAMETER") profile: BackendTargetProfile = BackendTargetProfile.HOSTED,
        customUrl: String = ""
    ) {
        runtimeProfile = BackendTargetProfile.HOSTED
        val sanitized = sanitizePublicBackendUrl(customUrl)
        runtimeCustomBackendUrl = if (sanitized.isNotBlank() && !isAiStudioPreviewUrl(sanitized)) {
            sanitized
        } else {
            ""
        }
    }

    fun isLikelyEmulator(): Boolean {
        val fingerprint = Build.FINGERPRINT.orEmpty().lowercase(Locale.US)
        val model = Build.MODEL.orEmpty().lowercase(Locale.US)
        val brand = Build.BRAND.orEmpty().lowercase(Locale.US)
        val device = Build.DEVICE.orEmpty().lowercase(Locale.US)
        val product = Build.PRODUCT.orEmpty().lowercase(Locale.US)
        val hardware = Build.HARDWARE.orEmpty().lowercase(Locale.US)
        return fingerprint.startsWith("generic") ||
            fingerprint.startsWith("unknown") ||
            fingerprint.contains("emulator") ||
            model.contains("google_sdk") ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            hardware.contains("goldfish") ||
            hardware.contains("ranchu") ||
            product.contains("sdk") ||
            product.contains("emulator") ||
            (brand.startsWith("generic") && device.startsWith("generic"))
    }

    /**
     * Normalizes configured backend URLs: trims whitespace, strips trailing slashes,
     * and rejects empty or PLACEHOLDER strings.
     */
    fun normalizeBackendUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank() || trimmed.contains("PLACEHOLDER", ignoreCase = true)) {
            return ""
        }
        return trimmed.trimEnd('/')
    }

    /**
     * Returns true for blank/placeholder strings, non-HTTPS URLs, emulator loopbacks (`10.0.2.2`),
     * localhost/loopback hosts, legacy `:5000` URLs, or private LAN/VPN IPs (`10.*`, `192.168.*`, `172.16-31.*`).
     */
    fun isStalePrivateOrLocalUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim().lowercase(Locale.US)
        if (trimmed.isBlank() || trimmed.contains("placeholder", ignoreCase = true)) return true
        if (trimmed.contains("10.240.151.171") ||
            trimmed.contains("10.0.2.2") ||
            trimmed.contains("localhost") ||
            trimmed.contains("127.0.0.1") ||
            trimmed.contains("[::1]") ||
            trimmed.contains(":5000") ||
            trimmed.contains(":8787") ||
            isPrivateLanIp(trimmed)
        ) {
            return true
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return true
        val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        val port = uri.port
        if (scheme != "https" || host.isBlank() || isLocalOrLanHost(host) || (port != -1 && port != DEFAULT_HTTPS_PORT)) {
            return true
        }
        return false
    }

    /**
     * Returns the sanitized public HTTPS URL (without trailing slash), or empty string if
     * the candidate is stale, local, private-IP, HTTP-only, or malformed.
     */
    fun sanitizePublicBackendUrl(rawUrl: String): String {
        val normalized = normalizeBackendUrl(rawUrl)
        if (normalized.isBlank() || isStalePrivateOrLocalUrl(normalized)) {
            return ""
        }
        return normalized
    }

    /**
     * Rewrites a stale private/local `/checkout?...` URL to point to the authoritative public HTTPS origin,
     * or returns [sanitizePublicBackendUrl] if not a checkout URL.
     */
    fun rewriteCheckoutUrlToAuthoritativePublic(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        if (!isStalePrivateOrLocalUrl(trimmed)) return trimmed
        val qIdx = trimmed.indexOf('?')
        val querySuffix = if (qIdx >= 0) trimmed.substring(qIdx) else ""
        return if (trimmed.contains("/checkout", ignoreCase = true) && querySuffix.contains("razorpayOrderId=")) {
            "$AUTHORITATIVE_PUBLIC_BACKEND_URL/checkout$querySuffix"
        } else {
            ""
        }
    }

    /**
     * Returns true when [rawUrl] points to an AI Studio authenticated dev/pre preview proxy host,
     * which redirects unauthenticated API requests to `/__cookie_check.html`.
     */
    fun isAiStudioPreviewUrl(rawUrl: String): Boolean {
        val host = runCatching { URI(rawUrl.trim()).host?.lowercase(Locale.US) }.getOrNull().orEmpty()
        return host.startsWith("ais-dev-") || host.startsWith("ais-pre-")
    }

    /**
     * Resolves the active HTTPS backend URL.
     * Priority:
     * 1. Valid non-preview `BuildConfig.RAZORPAY_BACKEND_URL` (set from AI Studio Secrets / Cloud Run deploy)
     * 2. Valid non-preview runtime override
     * 3. Any valid public HTTPS `BuildConfig.RAZORPAY_BACKEND_URL` or runtime override
     * 4. Fallback `AUTHORITATIVE_PUBLIC_BACKEND_URL`
     */
    fun resolveBackendUrl(
        buildConfigUrl: String = BuildConfig.RAZORPAY_BACKEND_URL,
        @Suppress("UNUSED_PARAMETER") profile: BackendTargetProfile = runtimeProfile,
        customUrl: String = runtimeCustomBackendUrl,
        @Suppress("UNUSED_PARAMETER") isEmulator: Boolean = isLikelyEmulator()
    ): String {
        val validBuildConfig = sanitizePublicBackendUrl(buildConfigUrl)
        val validCustom = sanitizePublicBackendUrl(customUrl)

        if (validBuildConfig.isNotBlank() && !isAiStudioPreviewUrl(validBuildConfig)) {
            return validBuildConfig
        }
        if (validCustom.isNotBlank() && !isAiStudioPreviewUrl(validCustom)) {
            return validCustom
        }
        if (validBuildConfig.isNotBlank()) return validBuildConfig
        if (validCustom.isNotBlank()) return validCustom

        return AUTHORITATIVE_PUBLIC_BACKEND_URL
    }

    fun diagnoseResolutionIssue(
        buildConfigUrl: String = BuildConfig.RAZORPAY_BACKEND_URL,
        profile: BackendTargetProfile = runtimeProfile,
        customUrl: String = runtimeCustomBackendUrl,
        isEmulator: Boolean = isLikelyEmulator()
    ): String {
        val resolved = resolveBackendUrl(buildConfigUrl, profile, customUrl, isEmulator)
        return if (resolved.isNotBlank()) "" else "Public Razorpay HTTPS backend URL is not configured."
    }

    fun diagnoseConnectionContext(
        targetUrl: String,
        @Suppress("UNUSED_PARAMETER") isEmulator: Boolean = isLikelyEmulator()
    ): String {
        val clean = sanitizePublicBackendUrl(targetUrl).ifBlank { AUTHORITATIVE_PUBLIC_BACKEND_URL }
        return if (isAiStudioPreviewUrl(clean)) {
            "Current URL ($clean) is an AI Studio auth-gated preview proxy. Deploy backend/razorpay-verifier to Cloud Run (smartbuild-razorpay-verifier, asia-southeast1) and set RAZORPAY_BACKEND_URL."
        } else {
            "Verify the public Razorpay verifier at $clean serves GET /health as HTTP 200 application/json without auth redirects."
        }
    }

    fun isEmulatorAliasUrl(url: String): Boolean {
        val host = runCatching { URI(url.trim()).host?.lowercase(Locale.US) }.getOrNull().orEmpty()
        return host == "10.0.2.2"
    }

    fun isPrivateLanIp(hostOrUrl: String): Boolean {
        val trimmed = hostOrUrl.trim().lowercase(Locale.US)
        if (trimmed.isBlank()) return false
        val host = if (trimmed.contains("://")) {
            runCatching { URI(trimmed).host?.lowercase(Locale.US) }.getOrNull().orEmpty()
        } else {
            trimmed.substringBefore("/").substringBefore(":")
        }
        if (host.isBlank() || host == "10.0.2.2") return false
        if (host.startsWith("192.168.") || host.startsWith("10.")) return true
        val octets = host.split(".")
        if (octets.size == 4 && octets[0] == "172") {
            val second = octets[1].toIntOrNull()
            if (second != null && second in 16..31) return true
        }
        return false
    }

    private fun isLocalOrLanHost(host: String): Boolean {
        if (host.isBlank()) return false
        if (host == "10.0.2.2" || host == "127.0.0.1" || host == "localhost" || host == "::1" || host.endsWith(".local")) {
            return true
        }
        if (host.startsWith("192.168.") || host.startsWith("10.")) return true
        val octets = host.split(".")
        if (octets.size == 4 && octets[0] == "172") {
            val second = octets[1].toIntOrNull()
            if (second != null && second in 16..31) return true
        }
        return false
    }
}
