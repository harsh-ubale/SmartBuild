package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import java.io.ByteArrayOutputStream

object ImagePickerHelper {
    private val bitmapCache = object : LruCache<String, Bitmap>(8 * 1024) { // 8 MB cache (in KB)
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    fun encodeUriToDataUrl(
        context: Context,
        uri: Uri,
        maxDimension: Int = 520,
        maxBytes: Int = 48_000
    ): String? {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            encodeBytesToDataUrl(bytes = bytes, maxDimension = maxDimension, maxBytes = maxBytes)
        } catch (_: Exception) {
            null
        }
    }

    fun encodeBytesToDataUrl(
        bytes: ByteArray,
        maxDimension: Int = 560,
        maxBytes: Int = 75_000
    ): String? {
        if (bytes.isEmpty()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxOrig = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sampleSize = 1
            while (maxOrig / (sampleSize * 2) >= maxDimension) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null

            val ratio = minOf(
                maxDimension.toFloat() / decoded.width.coerceAtLeast(1),
                maxDimension.toFloat() / decoded.height.coerceAtLeast(1),
                1f
            )
            val targetW = (decoded.width * ratio).toInt().coerceAtLeast(1)
            val targetH = (decoded.height * ratio).toInt().coerceAtLeast(1)
            val scaled = if (targetW != decoded.width || targetH != decoded.height) {
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
            } else {
                decoded
            }

            var quality = 80
            var compressed: ByteArray
            do {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                compressed = out.toByteArray()
                quality -= 10
            } while (compressed.size > maxBytes && quality >= 24)

            if (scaled !== decoded) decoded.recycle()
            scaled.recycle()

            if (compressed.size > maxBytes) {
                // One final downscale pass if still over target byte budget
                val tinyOpts = BitmapFactory.Options().apply { inSampleSize = (sampleSize * 2).coerceAtLeast(2) }
                val tiny = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, tinyOpts) ?: return null
                val out = ByteArrayOutputStream()
                tiny.compress(Bitmap.CompressFormat.JPEG, 42, out)
                compressed = out.toByteArray()
                tiny.recycle()
            }

            val b64 = Base64.encodeToString(compressed, Base64.NO_WRAP)
            "data:image/jpeg;base64,$b64"
        } catch (_: Exception) {
            null
        }
    }

    fun decodeDataUrlBitmap(raw: String): Bitmap? {
        val clean = raw.trim()
        if (clean.isBlank()) return null
        val payload = if (clean.startsWith("data:image", ignoreCase = true)) {
            clean.substringAfter("base64,", "")
        } else if (!clean.startsWith("http", ignoreCase = true) && !clean.startsWith("content://")) {
            clean
        } else {
            return null
        }
        if (payload.isBlank()) return null
        val cacheKey = "${payload.length}:${payload.hashCode()}:${payload.take(24)}:${payload.takeLast(24)}"
        bitmapCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return cached
        }
        return try {
            val decoded = Base64.decode(payload, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(decoded, 0, decoded.size)?.also { bmp ->
                bitmapCache.put(cacheKey, bmp)
            }
        } catch (_: Exception) {
            null
        }
    }
}

@Composable
fun SmartBuildImage(
    imageSource: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    fallbackIcon: ImageVector = Icons.Default.Apartment
) {
    val clean = imageSource.trim()
    val bitmap = remember(clean) { ImagePickerHelper.decodeDataUrlBitmap(clean) }

    when {
        bitmap != null -> {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = contentDescription,
                modifier = modifier,
                contentScale = contentScale
            )
        }
        clean.startsWith("http://", ignoreCase = true) ||
            clean.startsWith("https://", ignoreCase = true) ||
            clean.startsWith("content://", ignoreCase = true) -> {
            SubcomposeAsyncImage(
                model = clean,
                contentDescription = contentDescription,
                modifier = modifier,
                contentScale = contentScale,
                loading = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.material3.CircularProgressIndicator(
                            modifier = Modifier.fillMaxSize(0.32f),
                            strokeWidth = 2.dp
                        )
                    }
                },
                error = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = fallbackIcon,
                            contentDescription = contentDescription,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxSize(0.45f)
                        )
                    }
                }
            )
        }
        else -> {
            Box(
                modifier = modifier.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = fallbackIcon,
                    contentDescription = contentDescription,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxSize(0.45f)
                )
            }
        }
    }
}
