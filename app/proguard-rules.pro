# Add project specific ProGuard rules here.
# Razorpay Android Standard Checkout SDK rules
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*
-dontwarn com.razorpay.**
-keep class com.razorpay.** { *; }
-optimizations !method/inlining/*
-keepclasseswithmembers class * {
    public void onPaymentSuccess(java.lang.String);
}
-keepclasseswithmembers class * {
    public void onPaymentError(int, java.lang.String);
}
-keepclassmembers class * implements com.razorpay.PaymentResultWithDataListener {
    *;
}
-keepclassmembers class * implements com.razorpay.PaymentResultListener {
    *;
}
