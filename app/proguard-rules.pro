# Keep Xposed entry point, hooks, self-check, IPC provider, and native lyric renderer
-keep class com.hyperlyric.status.xposed.** { *; }
-keep class com.hyperlyric.status.ModuleStatus { *; }
-keep class com.hyperlyric.status.ipc.** { *; }
-keep class com.hyperlyric.status.model.** { *; }
-keep class com.hyperlyric.status.ui.view.** { *; }
-keep class com.hyperlyric.status.HyperLyricApp { *; }
-keep class com.hyperlyric.status.ui.MainActivity { *; }

# Keep modern libxposed API 101+ entry classes and java_init.list mapping
-dontwarn io.github.libxposed.**
-keep class io.github.libxposed.** { *; }
-adaptresourcefilecontents META-INF/xposed/java_init.list
-keep public class * extends io.github.libxposed.api.XposedModule {
    public <init>();
}

# Keep legacy Xposed compileOnly API fallback references intact
-dontwarn de.robv.android.xposed.**
-keep class de.robv.android.xposed.** { *; }

# OkHttp / Okio optional platform dependencies
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn kotlin.annotations.jvm.**
