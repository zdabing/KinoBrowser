# UniFFI & JNA native bridge
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-keep class uniffi.zbrowser_core.** { *; }
-keepclassmembers class * extends uniffi.zbrowser_core.** { *; }
-dontwarn uniffi.zbrowser_core.**
-dontwarn com.sun.jna.**

# FFmpegKit JNI callbacks
-keep class com.arthenica.ffmpegkit.** { *; }
-dontwarn com.arthenica.ffmpegkit.**

# Bundled Chromium Cronet native callbacks
-keep class org.chromium.net.** { *; }
-dontwarn org.chromium.net.**
-dontwarn org.chromium.base.**

# WebView @JavascriptInterface bridges
-keepattributes JavascriptInterface, *Annotation*, InnerClasses
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Kotlinx Serialization models
-keepclassmembers class * {
    *** Companion;
}
-keepclasseswithmembers class * {
    public <init>(...);
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.zweb.browser.model.**$$serializer { *; }
-keepclassmembers class com.zweb.browser.model.** {
    *** Companion;
}
-keep,includedescriptorclasses class com.zweb.browser.data.**$$serializer { *; }
-keepclassmembers class com.zweb.browser.data.** {
    *** Companion;
}
-keep,includedescriptorclasses class com.zweb.browser.proxy.**$$serializer { *; }
-keepclassmembers class com.zweb.browser.proxy.** {
    *** Companion;
}
-keep,includedescriptorclasses class com.zweb.browser.service.**$$serializer { *; }
-keepclassmembers class com.zweb.browser.service.** {
    *** Companion;
}
