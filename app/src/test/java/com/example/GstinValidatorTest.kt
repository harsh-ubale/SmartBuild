package com.example

import com.example.core.GstinValidator
import com.example.data.model.AccessStatus
import com.example.data.model.BusinessDocType
import com.example.data.model.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GstinValidatorTest {

    @Test
    fun `validates GSTIN with computed mod36 check digit`() {
        val prefix = "27AABCU9603R1Z"
        val checkDigit = GstinValidator.computeCheckDigit(prefix)
        assertNotNull(checkDigit)
        val validGstin = "$prefix$checkDigit"

        val result = GstinValidator.validate("  ${validGstin.lowercase()}  ")
        assertTrue(result.errorMessage ?: "expected valid", result.isValid)
        assertEquals(validGstin, result.normalizedGstin)
        assertEquals("Maharashtra", result.stateName)
        assertEquals("AABCU9603R", result.panPart)
        assertEquals("Regular GSTIN", result.registrationType)
    }

    @Test
    fun `validates all India state UT and special jurisdiction codes`() {
        val allStateCodes = listOf(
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
        allStateCodes.forEach { (code, expectedState) ->
            val prefix = "${code}AABCU9603R1Z"
            val checkDigit = GstinValidator.computeCheckDigit(prefix)
            assertNotNull(checkDigit)
            val res = GstinValidator.validate("$prefix$checkDigit")
            assertTrue("Expected $code ($expectedState) to be valid: ${res.errorMessage}", res.isValid)
            assertEquals(expectedState, res.stateName)
        }
    }

    @Test
    fun `validates special GSTIN formats including TDS TCS SEZ TAN UIN and OIDAR`() {
        val specials = listOf(
            "07AAACG1234D1D" to "TDS / Government GSTIN (PAN-based)",
            "27AAACC1234D1C" to "TCS E-Commerce GSTIN",
            "29AAACS1234D1S" to "SEZ / Special Entity GSTIN",
            "27MUMA12345B1D" to "Govt / TAN-based TDS GSTIN",
            "0718UNP00123UZ" to "UIN (UN / Embassy)",
            "9618OID00123OC" to "OIDAR Registration"
        )
        specials.forEach { (prefix, expectedType) ->
            val checkDigit = GstinValidator.computeCheckDigit(prefix)
            assertNotNull(checkDigit)
            val res = GstinValidator.validate("$prefix$checkDigit")
            assertTrue("Expected $prefix$checkDigit to be valid: ${res.errorMessage}", res.isValid)
            assertEquals(expectedType, res.registrationType)
        }
    }

    @Test
    fun `rejects GSTIN with wrong length`() {
        val result = GstinValidator.validate("27AABCU9603R1")
        assertFalse(result.isValid)
        assertTrue(result.errorMessage?.contains("15 characters") == true)
    }

    @Test
    fun `rejects GSTIN with invalid state code`() {
        val prefix = "55AABCU9603R1Z"
        val checkDigit = GstinValidator.computeCheckDigit(prefix)
        val result = GstinValidator.validate("$prefix$checkDigit")
        assertFalse(result.isValid)
        assertTrue(result.errorMessage?.contains("state/UT code", ignoreCase = true) == true)
    }

    @Test
    fun `rejects GSTIN with tampered check digit`() {
        val prefix = "29AABCU9603R1Z"
        val checkDigit = GstinValidator.computeCheckDigit(prefix)!!
        val wrongDigit = if (checkDigit == 'A') 'B' else 'A'
        val result = GstinValidator.validate("$prefix$wrongDigit")
        assertFalse(result.isValid)
        assertTrue(result.errorMessage?.contains("checksum") == true)
    }

    @Test
    fun `enum fallbacks handle unknown and new values safely`() {
        assertEquals(AccessStatus.ACTION_REQUIRED, AccessStatus.fromRaw("ACTION_REQUIRED"))
        assertEquals(AccessStatus.PENDING, AccessStatus.fromRaw("UNKNOWN_STATUS"))
        assertEquals(UserRole.CUSTOMER, UserRole.fromRaw("UNKNOWN_ROLE"))
        assertEquals(BusinessDocType.GST_CERTIFICATE, BusinessDocType.fromRaw("GST_CERTIFICATE"))
        assertEquals(BusinessDocType.ROLE_SPECIFIC_DOC, BusinessDocType.fromRaw("UNKNOWN_DOC"))
    }
}
