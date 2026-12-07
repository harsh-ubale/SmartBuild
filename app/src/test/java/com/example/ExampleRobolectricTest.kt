package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("SmartBuild", appName)
    }

    @Test
    fun `payment callback bus extracts razorpay deep link params and consumes cleanly`() {
        PaymentCallbackBus.consume()
        val callbackIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse(
                "smartbuild://payment-callback?razorpay_payment_id=pay_RoboSuccess1&razorpay_order_id=order_Robo01&razorpay_payment_link_id=plink_Robo1&razorpay_payment_link_reference_id=SB-ROBO-1&razorpay_signature=sig_abc123&razorpay_payment_link_status=paid"
            )
        )
        PaymentCallbackBus.dispatchFromIntent(callbackIntent)
        val payload = PaymentCallbackBus.latestCallback.value
        assertNotNull(payload)
        assertEquals("pay_RoboSuccess1", payload?.razorpayPaymentId)
        assertEquals("order_Robo01", payload?.razorpayOrderId)
        assertEquals("plink_Robo1", payload?.razorpayPaymentLinkId)
        assertEquals("SB-ROBO-1", payload?.razorpayPaymentLinkReferenceId)
        assertEquals("paid", payload?.razorpayPaymentLinkStatus)
        assertEquals("sig_abc123", payload?.razorpaySignature)
        assertEquals("paid", payload?.status)

        PaymentCallbackBus.consume()
        assertNull(PaymentCallbackBus.latestCallback.value)
    }

    @Test
    fun `upi and dial intent queries resolve cleanly under Robolectric PackageManager`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val upiIntent = Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay?pa=test@upi&am=10.00&cu=INR"))
        val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:+919876543210"))
        assertNotNull(context.packageManager.queryIntentActivities(upiIntent, 0))
        assertNotNull(context.packageManager.queryIntentActivities(dialIntent, 0))
    }
}
