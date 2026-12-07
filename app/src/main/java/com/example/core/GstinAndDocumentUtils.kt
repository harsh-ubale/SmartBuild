package com.example.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

data class GstinValidationResult(
    val normalizedGstin: String,
    val isValid: Boolean,
    val stateName: String? = null,
    val panPart: String? = null,
    val registrationType: String? = null,
    val errorMessage: String? = null
)

object GstinValidator {
    private val STANDARD_PAN_REGEX = Regex("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$")
    private val SPECIAL_PAN_REGEX = Regex("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][0-9A-Z][ZCDS][0-9A-Z]$")
    private val TAN_TDS_REGEX = Regex("^[0-9]{2}[A-Z]{4}[0-9]{5}[A-Z][0-9A-Z][ZDS][0-9A-Z]$")
    private val UIN_NRTP_OIDAR_REGEX = Regex("^[0-9]{4}[A-Z]{3}[0-9]{5}[UNOFR][ZNC][0-9A-Z]$")
    private const val CHECKSUM_CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"

    private val STATE_CODES = mapOf(
        "01" to "Jammu & Kashmir",
        "02" to "Himachal Pradesh",
        "03" to "Punjab",
        "04" to "Chandigarh",
        "05" to "Uttarakhand",
        "06" to "Haryana",
        "07" to "Delhi",
        "08" to "Rajasthan",
        "09" to "Uttar Pradesh",
        "10" to "Bihar",
        "11" to "Sikkim",
        "12" to "Arunachal Pradesh",
        "13" to "Nagaland",
        "14" to "Manipur",
        "15" to "Mizoram",
        "16" to "Tripura",
        "17" to "Meghalaya",
        "18" to "Assam",
        "19" to "West Bengal",
        "20" to "Jharkhand",
        "21" to "Odisha",
        "22" to "Chhattisgarh",
        "23" to "Madhya Pradesh",
        "24" to "Gujarat",
        "25" to "Daman & Diu (Merged UT)",
        "26" to "Dadra & Nagar Haveli and Daman & Diu",
        "27" to "Maharashtra",
        "28" to "Andhra Pradesh (Pre-division)",
        "29" to "Karnataka",
        "30" to "Goa",
        "31" to "Lakshadweep",
        "32" to "Kerala",
        "33" to "Tamil Nadu",
        "34" to "Puducherry",
        "35" to "Andaman & Nicobar Islands",
        "36" to "Telangana",
        "37" to "Andhra Pradesh",
        "38" to "Ladakh",
        "96" to "Foreign Country / OIDAR",
        "97" to "Other Territory",
        "99" to "Centre Jurisdiction"
    )

    fun normalize(raw: String): String = raw.trim().uppercase(Locale.US).replace("\\s+".toRegex(), "")

    fun computeCheckDigit(first14Chars: String): Char? {
        if (first14Chars.length != 14) return null
        var sum = 0
        for (i in 0 until 14) {
            val codePoint = CHECKSUM_CHARS.indexOf(first14Chars[i])
            if (codePoint < 0) return null
            val factor = if (i % 2 == 0) 1 else 2
            val product = codePoint * factor
            val quotient = product / 36
            val remainder = product % 36
            sum += quotient + remainder
        }
        val checkCodePoint = (36 - (sum % 36)) % 36
        return CHECKSUM_CHARS[checkCodePoint]
    }

    fun validate(rawGstin: String): GstinValidationResult {
        val clean = normalize(rawGstin)
        if (clean.isEmpty()) {
            return GstinValidationResult(
                normalizedGstin = clean,
                isValid = false,
                errorMessage = "Please enter your 15-character GSTIN."
            )
        }
        if (clean.length != 15) {
            return GstinValidationResult(
                normalizedGstin = clean,
                isValid = false,
                errorMessage = "GSTIN must be 15 characters (currently ${clean.length})."
            )
        }

        val stateCode = clean.substring(0, 2)
        val stateName = STATE_CODES[stateCode]
            ?: return GstinValidationResult(
                normalizedGstin = clean,
                isValid = false,
                errorMessage = "Invalid GST state/UT code '$stateCode'. Use valid Indian codes (01–38, 96, 97, or 99)."
            )

        val registrationType = when {
            STANDARD_PAN_REGEX.matches(clean) -> "Regular GSTIN"
            SPECIAL_PAN_REGEX.matches(clean) -> when (clean[13]) {
                'D' -> "TDS / Government GSTIN (PAN-based)"
                'C' -> "TCS E-Commerce GSTIN"
                'S' -> "SEZ / Special Entity GSTIN"
                else -> "ISD / PAN-based GSTIN"
            }
            TAN_TDS_REGEX.matches(clean) -> "Govt / TAN-based TDS GSTIN"
            UIN_NRTP_OIDAR_REGEX.matches(clean) -> when (clean[12]) {
                'U' -> "UIN (UN / Embassy)"
                'N', 'F', 'R' -> "NRTP / Temp Registration"
                'O' -> "OIDAR Registration"
                else -> "Special GSTIN"
            }
            else -> null
        }

        if (registrationType == null) {
            return GstinValidationResult(
                normalizedGstin = clean,
                isValid = false,
                stateName = stateName,
                errorMessage = "Invalid GSTIN format for $stateName ($stateCode). Check PAN/TAN segment or 14th character (Z/C/D/S/N)."
            )
        }

        val expectedCheckDigit = computeCheckDigit(clean.substring(0, 14))
        if (expectedCheckDigit == null || clean[14] != expectedCheckDigit) {
            return GstinValidationResult(
                normalizedGstin = clean,
                isValid = false,
                stateName = stateName,
                registrationType = registrationType,
                errorMessage = "GSTIN checksum mismatch for $stateName (expected last character '$expectedCheckDigit')."
            )
        }

        return GstinValidationResult(
            normalizedGstin = clean,
            isValid = true,
            stateName = stateName,
            panPart = clean.substring(2, 12),
            registrationType = registrationType
        )
    }
}

data class PickedBusinessDocument(
    val fileName: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val contentBase64: String
)

object BusinessDocumentHelper {
    const val MAX_PDF_BYTES = 450 * 1024 // ~600 KB base64 inside 1 MiB Firestore document cap
    const val MAX_BASE64_LENGTH = 650_000
    val ALLOWED_MIME_TYPES = arrayOf("application/pdf", "image/jpeg", "image/png")

    fun readAndPrepareDocument(context: Context, uri: Uri): Result<PickedBusinessDocument> {
        return try {
            val resolver = context.contentResolver
            val detectedMime = resolver.getType(uri)?.lowercase(Locale.US) ?: ""
            val fileName = queryDisplayName(context, uri)
            val resolvedMime = when {
                detectedMime in ALLOWED_MIME_TYPES -> detectedMime
                detectedMime == "image/jpg" -> "image/jpeg"
                fileName.endsWith(".pdf", ignoreCase = true) -> "application/pdf"
                fileName.endsWith(".jpg", ignoreCase = true) || fileName.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
                fileName.endsWith(".png", ignoreCase = true) -> "image/png"
                else -> ""
            }
            if (resolvedMime !in ALLOWED_MIME_TYPES) {
                return Result.failure(IllegalArgumentException("Only PDF, JPG, and PNG files are supported."))
            }

            val rawBytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return Result.failure(IllegalStateException("Unable to read selected file."))

            if (rawBytes.isEmpty()) {
                return Result.failure(IllegalArgumentException("Selected file is empty."))
            }

            if (resolvedMime == "application/pdf") {
                if (rawBytes.size > MAX_PDF_BYTES) {
                    return Result.failure(
                        IllegalArgumentException("PDF size is ${formatFileSize(rawBytes.size.toLong())}. Maximum allowed is 450 KB.")
                    )
                }
                val header = String(rawBytes.take(5).toByteArray(), Charsets.US_ASCII)
                if (!header.startsWith("%PDF")) {
                    return Result.failure(IllegalArgumentException("Selected file is not a valid PDF document."))
                }
                val base64 = Base64.encodeToString(rawBytes, Base64.NO_WRAP)
                if (base64.length > MAX_BASE64_LENGTH) {
                    return Result.failure(IllegalArgumentException("Encoded PDF exceeds upload limit."))
                }
                return Result.success(
                    PickedBusinessDocument(
                        fileName = fileName.take(120),
                        mimeType = resolvedMime,
                        fileSizeBytes = rawBytes.size.toLong(),
                        contentBase64 = base64
                    )
                )
            } else {
                val compressed = compressImageForStorage(rawBytes, resolvedMime)
                    ?: return Result.failure(IllegalArgumentException("Could not decode image file."))
                val (finalBytes, finalMime) = compressed
                val base64 = Base64.encodeToString(finalBytes, Base64.NO_WRAP)
                if (base64.length > MAX_BASE64_LENGTH) {
                    return Result.failure(IllegalArgumentException("Image is too large even after compression. Choose a smaller photo."))
                }
                return Result.success(
                    PickedBusinessDocument(
                        fileName = fileName.take(120),
                        mimeType = finalMime,
                        fileSizeBytes = finalBytes.size.toLong(),
                        contentBase64 = base64
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun compressImageForStorage(rawBytes: ByteArray, mimeType: String): Pair<ByteArray, String>? {
        var workingBitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
        val maxDim = 1200f
        val initialScale = minOf(1f, maxDim / maxOf(workingBitmap.width, workingBitmap.height).toFloat())
        if (initialScale < 1f) {
            val matrix = Matrix().apply { postScale(initialScale, initialScale) }
            val scaled = Bitmap.createBitmap(workingBitmap, 0, 0, workingBitmap.width, workingBitmap.height, matrix, true)
            if (scaled !== workingBitmap) workingBitmap.recycle()
            workingBitmap = scaled
        }

        val maxImageBytes = 380 * 1024
        val out = ByteArrayOutputStream()

        if (mimeType == "image/png" && rawBytes.size <= 220 * 1024) {
            workingBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            if (out.size() in 1..maxImageBytes) {
                val pngBytes = out.toByteArray()
                workingBitmap.recycle()
                return pngBytes to "image/png"
            }
        }

        var attempt = 0
        while (attempt < 3) {
            var quality = 85
            do {
                out.reset()
                workingBitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                quality -= 15
            } while (out.size() > maxImageBytes && quality >= 35)

            if (out.size() <= maxImageBytes || minOf(workingBitmap.width, workingBitmap.height) < 320) {
                break
            }
            val shrink = Matrix().apply { postScale(0.7f, 0.7f) }
            val smaller = Bitmap.createBitmap(workingBitmap, 0, 0, workingBitmap.width, workingBitmap.height, shrink, true)
            if (smaller !== workingBitmap) workingBitmap.recycle()
            workingBitmap = smaller
            attempt++
        }

        val finalBytes = out.toByteArray()
        workingBitmap.recycle()
        if (finalBytes.isEmpty()) return null
        return finalBytes to "image/jpeg"
    }

    fun saveDocumentToUri(
        context: Context,
        destinationUri: Uri,
        contentBase64: String
    ): Result<Unit> {
        return try {
            if (contentBase64.isBlank()) {
                return Result.failure(IllegalStateException("Document content is empty."))
            }
            val decodedBytes = Base64.decode(contentBase64, Base64.DEFAULT)
            context.contentResolver.openOutputStream(destinationUri)?.use { stream ->
                stream.write(decodedBytes)
                stream.flush()
            } ?: return Result.failure(IllegalStateException("Could not open destination file for saving."))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun decodeImagePreview(contentBase64: String): Bitmap? {
        if (contentBase64.isBlank()) return null
        return try {
            val bytes = Base64.decode(contentBase64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    fun renderPdfPagePreview(context: Context, contentBase64: String, pageIndex: Int = 0): Pair<Bitmap, Int>? {
        if (contentBase64.isBlank()) return null
        var tempFile: File? = null
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            val bytes = Base64.decode(contentBase64, Base64.DEFAULT)
            tempFile = File.createTempFile("sb_doc_preview_", ".pdf", context.cacheDir)
            tempFile.writeBytes(bytes)
            pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            val totalPages = renderer.pageCount
            if (totalPages <= 0) return null
            val safeIndex = pageIndex.coerceIn(0, totalPages - 1)
            renderer.openPage(safeIndex).use { page ->
                val targetWidth = 960
                val targetHeight = (page.height.toFloat() / page.width.toFloat() * targetWidth)
                    .toInt()
                    .coerceIn(300, 1600)
                val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap to totalPages
            }
        } catch (_: Exception) {
            null
        } finally {
            try { renderer?.close() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
            try { tempFile?.delete() } catch (_: Exception) {}
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        var name = "document"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    name = cursor.getString(idx) ?: name
                }
            }
        }
        return name
    }

    fun formatFileSize(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f))
    }
}
