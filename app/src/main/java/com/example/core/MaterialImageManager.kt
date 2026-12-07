package com.example.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import com.example.ui.components.ImagePickerHelper
import com.google.firebase.Firebase
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.storage
import com.google.firebase.storage.storageMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

sealed class MaterialImageValidationResult {
    data class Valid(val normalizedMimeType: String, val extension: String) : MaterialImageValidationResult()
    data class Invalid(val errorMessage: String) : MaterialImageValidationResult()
}

data class PreparedMaterialImage(
    val bytes: ByteArray,
    val contentType: String,
    val extension: String,
    val originalSizeBytes: Long
)

data class UploadedMaterialImage(
    val downloadUrl: String,
    val storagePath: String
)

object MaterialImageManager {
    private const val TAG = "MaterialImageManager"
    const val MAX_RAW_FILE_BYTES: Long = 5L * 1024L * 1024L // 5 MB
    const val MAX_UPLOAD_DIMENSION_PX: Int = 1280
    const val MAX_COMPRESSED_BYTES: Int = 1_500_000
    const val MAX_INLINE_DIMENSION_PX: Int = 560
    const val MAX_INLINE_BYTES: Int = 75_000
    const val MAX_INLINE_DATA_URL_LENGTH: Int = 140_000

    private val DATA_URL_IMAGE_REGEX = Regex("^data:image/(jpeg|jpg|png|webp);base64,[A-Za-z0-9+/=]+$")

    @Volatile
    private var storageBucketUnavailable: Boolean = false

    private val ALLOWED_MIME_EXTENSIONS = mapOf(
        "image/jpeg" to "jpg",
        "image/jpg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp"
    )

    private val ALLOWED_FILENAME_EXTENSIONS = mapOf(
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp"
    )

    fun isValidMaterialImageUrl(rawUrl: String): Boolean {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) return true
        if (clean.startsWith("https://") && clean.length <= 1000) return true
        if (clean.length <= MAX_INLINE_DATA_URL_LENGTH && DATA_URL_IMAGE_REGEX.matches(clean)) return true
        return false
    }

    fun validateImageMetadata(
        mimeType: String?,
        fileName: String?,
        byteSize: Long
    ): MaterialImageValidationResult {
        if (byteSize <= 0L) {
            return MaterialImageValidationResult.Invalid("Selected image file is empty.")
        }
        if (byteSize > MAX_RAW_FILE_BYTES) {
            val sizeMb = String.format(java.util.Locale.US, "%.1f", byteSize / (1024.0 * 1024.0))
            return MaterialImageValidationResult.Invalid(
                "Image is too large ($sizeMb MB). Maximum allowed size is 5 MB."
            )
        }
        val cleanMime = mimeType?.trim()?.lowercase()?.substringBefore(';').orEmpty()
        val mappedExt = ALLOWED_MIME_EXTENSIONS[cleanMime]
        if (mappedExt != null) {
            return MaterialImageValidationResult.Valid(cleanMime, mappedExt)
        }
        val extFromName = fileName?.substringAfterLast('.', "")?.trim()?.lowercase().orEmpty()
        val inferredMime = ALLOWED_FILENAME_EXTENSIONS[extFromName]
        if (inferredMime != null) {
            return MaterialImageValidationResult.Valid(
                normalizedMimeType = inferredMime,
                extension = ALLOWED_MIME_EXTENSIONS[inferredMime] ?: "jpg"
            )
        }
        return MaterialImageValidationResult.Invalid(
            "Unsupported image format. Please choose a JPG, PNG, or WebP photograph."
        )
    }

    fun buildStoragePath(
        supplierUid: String,
        materialId: String,
        extension: String = "jpg",
        timestampMs: Long = System.currentTimeMillis(),
        uniqueSuffix: String = UUID.randomUUID().toString().take(8)
    ): String {
        val safeUid = supplierUid.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        val safeMatId = materialId.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        val safeExt = when (extension.lowercase()) {
            "png" -> "png"
            "webp" -> "webp"
            else -> "jpg"
        }
        return "materials/$safeUid/$safeMatId/product_${timestampMs}_$uniqueSuffix.$safeExt"
    }

    fun createCameraCaptureUri(context: Context): Uri {
        val dir = File(context.cacheDir, "camera_images").apply { mkdirs() }
        val file = File(dir, "material_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun validateAndPrepareUri(context: Context, uri: Uri): Result<PreparedMaterialImage> {
        return try {
            val resolver = context.contentResolver
            val mime = resolver.getType(uri)
            var displayName: String? = null
            var reportedSize = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) displayName = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) reportedSize = cursor.getLong(sizeIdx)
                }
            }

            if (reportedSize > MAX_RAW_FILE_BYTES) {
                val res = validateImageMetadata(mime, displayName, reportedSize)
                if (res is MaterialImageValidationResult.Invalid) {
                    return Result.failure(IllegalArgumentException(res.errorMessage))
                }
            }

            val rawBytes = resolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = stream.read(chunk)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_RAW_FILE_BYTES) {
                        val sizeMb = String.format(java.util.Locale.US, "%.1f", total / (1024.0 * 1024.0))
                        return Result.failure(
                            IllegalArgumentException("Image exceeds 5 MB limit (>$sizeMb MB). Please pick a smaller image.")
                        )
                    }
                    buffer.write(chunk, 0, read)
                }
                buffer.toByteArray()
            } ?: return Result.failure(IllegalArgumentException("Unable to read the selected image."))

            val effectiveSize = if (reportedSize > 0L) maxOf(reportedSize, rawBytes.size.toLong()) else rawBytes.size.toLong()
            val validation = validateImageMetadata(mime, displayName ?: uri.lastPathSegment, effectiveSize)
            if (validation is MaterialImageValidationResult.Invalid) {
                return Result.failure(IllegalArgumentException(validation.errorMessage))
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return Result.failure(IllegalArgumentException("Selected file is not a valid image."))
            }

            val maxOrig = maxOf(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (maxOrig / (sampleSize * 2) >= MAX_UPLOAD_DIMENSION_PX) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return Result.failure(IllegalArgumentException("Could not decode the selected image."))

            val ratio = minOf(
                MAX_UPLOAD_DIMENSION_PX.toFloat() / decoded.width.coerceAtLeast(1),
                MAX_UPLOAD_DIMENSION_PX.toFloat() / decoded.height.coerceAtLeast(1),
                1f
            )
            val targetW = (decoded.width * ratio).toInt().coerceAtLeast(1)
            val targetH = (decoded.height * ratio).toInt().coerceAtLeast(1)
            val scaled = if (targetW != decoded.width || targetH != decoded.height) {
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
            } else {
                decoded
            }

            var quality = 86
            var compressed: ByteArray
            do {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                compressed = out.toByteArray()
                quality -= 10
            } while (compressed.size > MAX_COMPRESSED_BYTES && quality >= 40)

            if (scaled !== decoded) decoded.recycle()
            scaled.recycle()

            Result.success(
                PreparedMaterialImage(
                    bytes = compressed,
                    contentType = "image/jpeg",
                    extension = "jpg",
                    originalSizeBytes = rawBytes.size.toLong()
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException(e.message ?: "Failed to process selected image."))
        }
    }

    private fun buildCompactFallbackImage(prepared: PreparedMaterialImage): Result<UploadedMaterialImage> {
        val dataUrl = ImagePickerHelper.encodeBytesToDataUrl(
            bytes = prepared.bytes,
            maxDimension = MAX_INLINE_DIMENSION_PX,
            maxBytes = MAX_INLINE_BYTES
        ) ?: return Result.failure(IllegalStateException("Could not compress selected product photo for saving."))
        if (!isValidMaterialImageUrl(dataUrl)) {
            return Result.failure(IllegalStateException("Compressed product image is still too large. Pick a simpler photo."))
        }
        return Result.success(UploadedMaterialImage(downloadUrl = dataUrl, storagePath = ""))
    }

    private fun isStorageUnavailableError(e: StorageException): Boolean {
        val msg = e.message?.lowercase().orEmpty()
        return e.httpResultCode == 404 ||
            e.errorCode == StorageException.ERROR_BUCKET_NOT_FOUND ||
            e.errorCode == StorageException.ERROR_PROJECT_NOT_FOUND ||
            e.errorCode == StorageException.ERROR_OBJECT_NOT_FOUND ||
            msg.contains("not initialized") ||
            msg.contains("does not exist") ||
            msg.contains("404")
    }

    suspend fun uploadMaterialImage(
        context: Context,
        imageUri: Uri,
        supplierUid: String,
        materialId: String
    ): Result<UploadedMaterialImage> = withContext(Dispatchers.IO) {
        try {
            require(supplierUid.isNotBlank()) { "Authenticated supplier ID is required." }
            require(materialId.isNotBlank()) { "Material ID is required." }

            val prepared = validateAndPrepareUri(context, imageUri).getOrElse {
                return@withContext Result.failure(it)
            }

            if (storageBucketUnavailable) {
                return@withContext buildCompactFallbackImage(prepared)
            }

            val storagePath = buildStoragePath(
                supplierUid = supplierUid,
                materialId = materialId,
                extension = prepared.extension
            )
            try {
                val storage = Firebase.storage
                storage.maxUploadRetryTimeMillis = 8_000L
                val ref = storage.reference.child(storagePath)
                val metadata = storageMetadata {
                    contentType = prepared.contentType
                    setCustomMetadata("supplierUid", supplierUid)
                    setCustomMetadata("materialId", materialId)
                }
                ref.putBytes(prepared.bytes, metadata).await()
                val downloadUrl = ref.downloadUrl.await().toString()
                Result.success(UploadedMaterialImage(downloadUrl = downloadUrl, storagePath = storagePath))
            } catch (e: StorageException) {
                Log.w(TAG, "Firebase Storage bucket unavailable (${e.errorCode}/http=${e.httpResultCode}: ${e.message}); using compressed inline fallback.")
                storageBucketUnavailable = true
                buildCompactFallbackImage(prepared)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Firebase Storage not configured (${e.message}); using compressed inline fallback.")
                storageBucketUnavailable = true
                buildCompactFallbackImage(prepared)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Firebase Storage bucket invalid (${e.message}); using compressed inline fallback.")
                storageBucketUnavailable = true
                buildCompactFallbackImage(prepared)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected upload failure: ${e.message}", e)
            Result.failure(IllegalStateException(e.message ?: "Failed to process product image.", e))
        }
    }

    suspend fun deleteStorageObjectByPath(storagePath: String): Boolean = withContext(Dispatchers.IO) {
        val clean = storagePath.trim()
        if (clean.isBlank()) return@withContext true
        try {
            Firebase.storage.reference.child(clean).delete().await()
            true
        } catch (e: StorageException) {
            Log.w(TAG, "Best-effort cleanup skipped for $clean: ${e.message}")
            false
        } catch (e: Exception) {
            Log.w(TAG, "Best-effort cleanup failed for $clean: ${e.message}")
            false
        }
    }
}
