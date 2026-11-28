# Sol Next — Hardened R8 / ProGuard Obfuscation & Release Build Rules
# Copyright (c) 2026 重阳 (Chongyang). Licensed under Apache-2.0 (see LICENSE and NOTICE).
#
# Public Extension SDK (`ai.sol.next.core.open.**`) remains clean and readable for secondary
# development, while internal runtime modules are aggressively shrunk and obfuscated in release APKs.

-optimizationpasses 5
-allowaccessmodification
-overloadaggressively
-repackageclasses 'ai.sol.next.o'
-renamesourcefileattribute SolNext
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Strip verbose / debug logs in release artifacts
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
}

# 0. Public Secondary-Development Extension SDK (kept readable for plugins & AI analysis)
-keep public interface ai.sol.next.core.open.** { *; }
-keep public class ai.sol.next.core.open.SolExtensionRegistry { public *; }
-keep public class ai.sol.next.core.open.SolBuildProfile { *; }
-keep public class ai.sol.next.core.open.SolPlannerContext { *; }
-keep public interface ai.sol.next.core.open.SolPlannerDecision { *; }
-keep public class ai.sol.next.core.open.SolPlannerDecision$** { *; }
-keep public class ai.sol.next.core.SolNextAuthorship { public *; }

# 1. JNI Native Kernel (`libsol_kernel.so` Rust 2024 bridge)
-keep class ai.sol.next.kernel.SolNativeKernel {
    native <methods>;
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# 2. Android Background Shell Helper (`app_process` entry point & AIDL Binder)
-keep class ai.sol.next.bg.SolBgHelperMain {
    public static void main(java.lang.String[]);
}
-keep class ai.sol.next.bg.SolBgHelperMain$** { *; }
-keep class ai.sol.next.bg.ISolBgShell { *; }
-keep class ai.sol.next.bg.ISolBgShell$** { *; }
-keep class ai.sol.next.bg.SolBgShellService { *; }
-keep class ai.sol.next.bg.SolHelperProvider { *; }
-keep class ai.sol.next.bg.SolBgHandoff { *; }

# 3. Android Manifest Components
-keep public class * extends android.app.Application
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider
-keep public class * extends android.appwidget.AppWidgetProvider
-keep public class * extends android.service.quicksettings.TileService
-keep public class * extends android.accessibilityservice.AccessibilityService
-keep public class * extends android.telecom.InCallService
-keep public class * extends android.service.notification.NotificationListenerService

# 4. Kotlinx Serialization (`@Serializable`, `Companion`, `$$serializer`)
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class ai.sol.next.**$$serializer { *; }
-keepclassmembers class ai.sol.next.** {
    *** Companion;
}
-keepclasseswithmembers class ai.sol.next.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class **
-keep class <1>$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

# 5. Kotlin Coroutines & Compose Runtime
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}

# 6. OkHttp / Okio / ML Kit / On-Device Neural Voice JNI
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn android.net.http.**
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**
-keep interface kotlin.jvm.functions.Function1 { *; }
