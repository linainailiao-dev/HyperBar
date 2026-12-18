# Names and callback contracts referenced by the two framework entry lists.
-keep,allowoptimization class com.hyperlyric.status.xposed.XposedEntry {
    public <init>();
    public void handleLoadPackage(...);
}
-keep,allowoptimization class com.hyperlyric.status.xposed.ModernXposedEntry {
    public <init>();
    public void onModuleLoaded(...);
    public void onPackageReady(...);
}
-keep,allowoptimization class com.hyperlyric.status.ipc.LyricProvider {
    public <init>();
}
# Hooked by name: never inline or fold this method into its callers.
-keep class com.hyperlyric.status.ModuleStatus {
    public static boolean isSelfHooked();
}

# Framework APIs are supplied at runtime, not packaged into the application.
-dontwarn de.robv.android.xposed.**
-dontwarn io.github.libxposed.**

# OkHttp / Okio optional platform dependencies
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn kotlin.annotations.jvm.**
