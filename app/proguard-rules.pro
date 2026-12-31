# NOVA release keeps.
# Entry points reached by the framework, by manifest, by reflection
# (Shizuku user service loaded by class name, AIDL stubs) or by JNI
# (native registration derives from class/method names) must keep
# their names/members, or the release build breaks at runtime.

-keep class * extends android.app.Activity { *; }
-keep class * extends android.app.Service { *; }
-keep class * extends android.content.BroadcastReceiver { *; }
-keep class * extends android.app.Application { *; }
-keep class * extends android.view.View { *; }

-keep class com.novaos.launcher.NovaShellService { *; }
-keep class com.novaos.launcher.INovaShell { *; }
-keep class com.novaos.launcher.INovaShell$Stub { *; }

-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class io.github.muntashirakon.adb.** { *; }
-keep class org.conscrypt.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.schabi.newpipe.** { *; }
-keep class org.jsoup.** { *; }

-keepclasseswithmembernames class * {
    native <methods>;
}

-keepattributes Signature, InnerClasses, EnclosingMethod

-dontwarn org.conscrypt.**
-dontwarn io.github.muntashirakon.adb.**
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**
-dontwarn org.mozilla.javascript.**
-dontwarn com.google.re2j.**
-dontwarn org.jspecify.**
-dontwarn org.jetbrains.annotations.**

# WebView bridges (home page, music embed, TabCast) are looked up by name from JavaScript.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.novaos.launcher.**Bridge { *; }
