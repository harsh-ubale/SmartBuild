package com.example

import com.example.core.AiErrorCategory
import com.example.core.classifyAiError
import com.example.core.formatFriendlyAiError
import com.example.core.isAppCheckError
import com.example.data.ai.AiChatMessage
import com.example.data.ai.SmartBuildAiException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class AppCheckAndAiErrorTest {

    @Test
    fun classifyAiError_detectsAppCheckVariants() {
        val samples = listOf(
            IllegalStateException("HTTP 403 Forbidden: Firebase App Check token is invalid."),
            RuntimeException("AppCheck attestation failed via Play Integrity API"),
            RuntimeException("reCAPTCHA enterprise verification rejected the request"),
            RuntimeException("Outer failure", IllegalStateException("App not verified for this project (403)"))
        )
        samples.forEach { err ->
            assertEquals("Expected APP_CHECK for ${err.message}", AiErrorCategory.APP_CHECK, classifyAiError(err))
            assertTrue(isAppCheckError(err))
        }
    }

    @Test
    fun classifyAiError_distinguishesNetworkAndTimeoutFromAppCheck() {
        assertEquals(AiErrorCategory.NETWORK, classifyAiError(UnknownHostException("Unable to resolve host")))
        assertEquals(AiErrorCategory.NETWORK, classifyAiError(ConnectException("Failed to connect to /142.250.0.1")))
        assertEquals(AiErrorCategory.NETWORK, classifyAiError(SocketTimeoutException("Read timed out")))
        assertEquals(AiErrorCategory.NETWORK, classifyAiError(IOException("Stream reset")))
        assertEquals(AiErrorCategory.TIMEOUT, classifyAiError(IllegalStateException("Timed out after 60000 ms")))

        assertFalse(isAppCheckError(UnknownHostException("Unable to resolve host")))
    }

    @Test
    fun classifyAiError_detectsAuthQuotaAndGenericApi() {
        assertEquals(AiErrorCategory.AUTH, classifyAiError(IllegalStateException("401 Unauthenticated session")))
        assertEquals(AiErrorCategory.QUOTA, classifyAiError(IllegalStateException("HTTP 429 RESOURCE_EXHAUSTED quota exceeded")))
        assertEquals(AiErrorCategory.API, classifyAiError(IllegalStateException("Model returned malformed JSON")))
    }

    @Test
    fun formatFriendlyAiError_releaseBuildNeverExposesDebugInstructions() {
        val err = IllegalStateException("HTTP 403 Forbidden: Firebase App Check verification failed")
        val (category, message) = formatFriendlyAiError(
            error = err,
            context = null,
            isDebugBuild = false
        )

        assertEquals(AiErrorCategory.APP_CHECK, category)
        assertTrue(message.contains("Play Services", ignoreCase = true))
        assertTrue(message.contains("Retry", ignoreCase = true))
        assertFalse(message.contains("debug token", ignoreCase = true))
        assertFalse(message.contains("Logcat", ignoreCase = true))
        assertFalse(message.contains("DebugAppCheckProvider", ignoreCase = true))
    }

    @Test
    fun formatFriendlyAiError_debugBuildIncludesActionableConsoleGuidance() {
        val err = IllegalStateException("HTTP 403: App Check token invalid")
        val (category, message) = formatFriendlyAiError(
            error = err,
            context = null,
            isDebugBuild = true
        )

        assertEquals(AiErrorCategory.APP_CHECK, category)
        assertTrue(message.contains("Firebase Console > App Check", ignoreCase = true))
        assertTrue(message.contains("debug", ignoreCase = true))
    }

    @Test
    fun smartBuildAiExceptionAndChatMessage_preserveCategoryAndRetryPrompt() {
        val ex = SmartBuildAiException(
            category = AiErrorCategory.NETWORK,
            message = "Unable to reach SmartBuild AI."
        )
        val msg = AiChatMessage(
            id = "err_1",
            isUser = false,
            text = ex.message,
            isError = true,
            errorCategory = ex.category,
            failedPrompt = "Analyze my project budget"
        )

        assertEquals(AiErrorCategory.NETWORK, msg.errorCategory)
        assertEquals("Analyze my project budget", msg.failedPrompt)
        assertTrue(msg.isError)
    }
}
