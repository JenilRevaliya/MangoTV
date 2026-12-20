# Play Rooster TV Launcher — Hardened Release R8/ProGuard Rules
# Full obfuscation & class repackaging enabled to deter reverse engineering.

-repackageclasses 'o'
-allowaccessmodification
-optimizationpasses 5

# Strip verbose/debug/info logs from release APK
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Keep Android entry points referenced by AndroidManifest.xml
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider
-keep public class * extends android.accessibilityservice.AccessibilityService
-keep public class * extends android.app.admin.DeviceAdminReceiver
-keep public class * extends android.service.dreams.DreamService

# Keep custom Views constructed via XML layout inflation
-keepclasseswithmembers class * {
    public <init>(android.content.Context, android.util.AttributeSet);
}
-keepclasseswithmembers class * {
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# Keep ZXing QR code writer classes intact
-keep class com.google.zxing.qrcode.** { *; }
-keep class com.google.zxing.common.** { *; }
-keep enum com.google.zxing.** { *; }
