package com.example

import com.example.core.MaterialImageManager
import com.example.core.MaterialImageValidationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaterialImageValidationTest {

    @Test
    fun `valid jpeg png webp under 5MB are accepted`() {
        val jpg = MaterialImageManager.validateImageMetadata("image/jpeg", "cement.jpg", 420_000L)
        assertTrue(jpg is MaterialImageValidationResult.Valid)
        assertEquals("jpg", (jpg as MaterialImageValidationResult.Valid).extension)

        val png = MaterialImageManager.validateImageMetadata("image/png", "tile.png", 1_200_000L)
        assertTrue(png is MaterialImageValidationResult.Valid)
        assertEquals("png", (png as MaterialImageValidationResult.Valid).extension)

        val webp = MaterialImageManager.validateImageMetadata("image/webp", "brick.webp", 900_000L)
        assertTrue(webp is MaterialImageValidationResult.Valid)
        assertEquals("webp", (webp as MaterialImageValidationResult.Valid).extension)
    }

    @Test
    fun `missing mime type infers supported image extension from filename`() {
        val inferred = MaterialImageManager.validateImageMetadata(null, "steel_rods.PNG", 50_000L)
        assertTrue(inferred is MaterialImageValidationResult.Valid)
        assertEquals("image/png", (inferred as MaterialImageValidationResult.Valid).normalizedMimeType)
        assertEquals("png", inferred.extension)
    }

    @Test
    fun `oversized and empty or unsupported files are rejected`() {
        val empty = MaterialImageManager.validateImageMetadata("image/jpeg", "empty.jpg", 0L)
        assertTrue(empty is MaterialImageValidationResult.Invalid)

        val tooBig = MaterialImageManager.validateImageMetadata(
            "image/jpeg",
            "huge.jpg",
            MaterialImageManager.MAX_RAW_FILE_BYTES + 1L
        )
        assertTrue(tooBig is MaterialImageValidationResult.Invalid)

        val pdf = MaterialImageManager.validateImageMetadata("application/pdf", "invoice.pdf", 45_000L)
        assertTrue(pdf is MaterialImageValidationResult.Invalid)
    }

    @Test
    fun `buildStoragePath scopes image to authenticated supplier and material ID`() {
        val path = MaterialImageManager.buildStoragePath(
            supplierUid = "sup_123",
            materialId = "mat_456",
            extension = "png",
            timestampMs = 1700000000000L,
            uniqueSuffix = "ab12cd34"
        )
        assertEquals("materials/sup_123/mat_456/product_1700000000000_ab12cd34.png", path)
    }

    @Test
    fun `isValidMaterialImageUrl accepts empty https and bounded data urls and rejects unsafe or oversized`() {
        assertTrue(MaterialImageManager.isValidMaterialImageUrl(""))
        assertTrue(
            MaterialImageManager.isValidMaterialImageUrl(
                "https://firebasestorage.googleapis.com/v0/b/demo/o/materials%2Fu1%2Fm1%2Fp.jpg?alt=media"
            )
        )
        assertTrue(MaterialImageManager.isValidMaterialImageUrl("data:image/jpeg;base64,/9j/4AAQSkZJRg=="))
        assertTrue(MaterialImageManager.isValidMaterialImageUrl("data:image/webp;base64,UklGRh4AAABXRUJQ"))

        assertTrue(!MaterialImageManager.isValidMaterialImageUrl("http://insecure.example.com/img.jpg"))
        assertTrue(!MaterialImageManager.isValidMaterialImageUrl("data:text/html;base64,PHNjcmlwdD4="))
        val oversized = "data:image/jpeg;base64," + "A".repeat(MaterialImageManager.MAX_INLINE_DATA_URL_LENGTH + 10)
        assertTrue(!MaterialImageManager.isValidMaterialImageUrl(oversized))
    }
}
