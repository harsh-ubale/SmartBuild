package com.example.core

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToLong

data class OrderPricingBreakdown(
    val subtotal: Double,
    val gstAmount: Double,
    val totalAmount: Double
)

object MaterialOrderCalculator {
    const val GST_RATE = 0.18
    const val QR_EXPIRY_DURATION_MS = 15 * 60 * 1000L

    fun roundToPaise(value: Double): Double =
        (value * 100.0).roundToLong() / 100.0

    fun toPaise(amount: Double): Long =
        (roundToPaise(amount.coerceAtLeast(0.0)) * 100.0).roundToLong()

    fun calculatePricing(lineItems: List<Pair<Double, Int>>): OrderPricingBreakdown =
        calculatePricingLong(lineItems.map { it.first to it.second.toLong() })

    fun calculatePricingLong(lineItems: List<Pair<Double, Long>>): OrderPricingBreakdown {
        val subtotalRaw = lineItems.sumOf { (unitPrice, quantity) ->
            require(unitPrice >= 0.0) { "Unit price cannot be negative." }
            require(quantity > 0L) { "Quantity must be at least 1." }
            unitPrice * quantity.toDouble()
        }
        val subtotal = roundToPaise(subtotalRaw)
        val gstAmount = roundToPaise(subtotal * GST_RATE)
        val totalAmount = roundToPaise(subtotal + gstAmount)
        return OrderPricingBreakdown(
            subtotal = subtotal,
            gstAmount = gstAmount,
            totalAmount = totalAmount
        )
    }

    fun formatAmountForUrl(amount: Double): String {
        val rounded = roundToPaise(amount.coerceAtLeast(1.0))
        return String.format(Locale.US, "%.2f", rounded)
    }

    /**
     * Formats an NPCI `upi://pay` URI when explicit caller parameters are supplied.
     * SmartBuild customer checkouts now use server-created Razorpay Orders (`order_id`) with
     * the official Razorpay Android Standard Checkout SDK without hardcoded merchant VPA IDs.
     */
    fun buildUpiIntentUri(
        vpa: String,
        payeeName: String,
        orderId: String,
        orderNumber: String,
        amount: Double
    ): String {
        val cleanVpa = vpa.trim()
        require(cleanVpa.contains("@")) { "Valid merchant VPA is required to build a UPI QR URI." }
        val encodedVpa = encodeQueryParam(cleanVpa)
        val encodedName = encodeQueryParam(payeeName.ifBlank { "SmartBuild" }.take(40))
        val encodedRef = encodeQueryParam(orderId.trim().take(35))
        val encodedNote = encodeQueryParam("SmartBuild $orderNumber".take(50))
        val formattedAmount = formatAmountForUrl(amount)
        return "upi://pay?pa=$encodedVpa&pn=$encodedName&tr=$encodedRef&tn=$encodedNote&am=$formattedAmount&cu=INR"
    }

    private fun encodeQueryParam(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun isValidPaymentUri(uri: String): Boolean {
        val trimmed = uri.trim()
        if (trimmed.isBlank()) return false
        val lower = trimmed.lowercase(Locale.US)
        // Explicitly reject the invalid razorpay.me/@handle/<amount> pattern that causes HTTP 404 NOT_FOUND
        if (lower.contains("razorpay.me/@") && Regex("""razorpay\.me/@[^/?]+/\d""").containsMatchIn(lower)) {
            return false
        }
        if (lower.startsWith("upi://pay?")) {
            return lower.contains("pa=") && lower.contains("am=")
        }
        val host = extractLowerHost(lower)
        val isHttps = lower.startsWith("https://")
        val isAllowedLocalHttp = lower.startsWith("http://") && isLocalDevHost(host)
        if (isHttps || isAllowedLocalHttp) {
            if (lower.startsWith("https://rzp.io/") ||
                lower.startsWith("https://api.razorpay.com/") ||
                lower.startsWith("https://pages.razorpay.com/") ||
                lower.contains("/checkout?") ||
                lower.endsWith("/checkout")
            ) {
                return true
            }
        }
        return false
    }

    private fun extractLowerHost(lowerUrl: String): String {
        val afterScheme = lowerUrl.substringAfter("://", "")
        val authority = afterScheme.substringBefore("/").substringBefore("?").substringAfterLast("@")
        return authority.substringBefore(":")
    }

    private fun isLocalDevHost(host: String): Boolean {
        if (host.isBlank()) return false
        if (host == "10.0.2.2" || host == "127.0.0.1" || host == "localhost" || host.endsWith(".local")) {
            return true
        }
        if (host.startsWith("192.168.") || host.startsWith("10.")) {
            return true
        }
        val octets = host.split(".")
        if (octets.size == 4 && octets[0] == "172") {
            val second = octets[1].toIntOrNull()
            if (second != null && second in 16..31) return true
        }
        return false
    }

    fun generateOrderNumber(orderId: String): String {
        val suffix = orderId.takeLast(6).uppercase(Locale.US).padStart(6, '0')
        return "SB-ORD-$suffix"
    }

    fun isCheckoutExpired(expiresAtEpochMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs >= expiresAtEpochMs

    fun formatInr(amount: Double): String {
        val rounded = roundToPaise(amount)
        val sign = if (rounded < 0.0) "-" else ""
        val absVal = kotlin.math.abs(rounded)
        val whole = absVal.toLong()
        val paise = ((absVal - whole.toDouble()) * 100.0).roundToLong()
        val adjustedWhole = if (paise >= 100L) whole + 1L else whole
        val adjustedPaise = if (paise >= 100L) 0L else paise

        val digits = adjustedWhole.toString()
        val grouped = if (digits.length <= 3) {
            digits
        } else {
            val lastThree = digits.takeLast(3)
            val remaining = digits.dropLast(3)
            val pairs = remaining.reversed().chunked(2).joinToString(",").reversed()
            "$pairs,$lastThree"
        }
        val fraction = if (adjustedPaise > 0L) String.format(Locale.US, ".%02d", adjustedPaise) else ""
        return "${sign}₹$grouped$fraction"
    }
}

object QrCodeGenerator {
    fun encodeBitMatrix(payload: String, sizePx: Int = 512): BitMatrix? {
        if (payload.isBlank() || sizePx <= 0) return null
        return try {
            val hints = mapOf(
                EncodeHintType.MARGIN to 2,
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        } catch (_: Exception) {
            null
        }
    }

    fun generateQrBitmap(payload: String, sizePx: Int = 512): Bitmap? {
        val matrix = encodeBitMatrix(payload, sizePx) ?: return null
        return try {
            val width = matrix.width
            val height = matrix.height
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val offset = y * width
                for (x in 0 until width) {
                    pixels[offset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, width, 0, 0, width, height)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun decodeQrBitmap(bitmap: Bitmap): String? {
        return try {
            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val source = RGBLuminanceSource(width, height, pixels)
            val binaryBitmap = BinaryBitmap(HybridBinarizer(source))
            QRCodeReader().decode(binaryBitmap).text
        } catch (_: Exception) {
            null
        }
    }

    fun decodeBitMatrix(matrix: BitMatrix): String? {
        return try {
            val width = matrix.width
            val height = matrix.height
            val luminances = ByteArray(width * height) { idx ->
                val x = idx % width
                val y = idx / width
                if (matrix[x, y]) 0 else 255.toByte()
            }
            val source = object : LuminanceSource(width, height) {
                override fun getRow(y: Int, row: ByteArray?): ByteArray {
                    val target = if (row == null || row.size < width) ByteArray(width) else row
                    System.arraycopy(luminances, y * width, target, 0, width)
                    return target
                }
                override fun getMatrix(): ByteArray = luminances
            }
            val binaryBitmap = BinaryBitmap(HybridBinarizer(source))
            QRCodeReader().decode(binaryBitmap).text
        } catch (_: Exception) {
            null
        }
    }
}
