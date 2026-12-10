-dontobfuscate
-keep class kotlin.coroutines.** { *; }
-keepattributes RuntimeVisibleAnnotations,Metadata

# Keep XianStream v2.0 extension entrypoints loaded reflectively by ExtensionLoader
-keep class app.xianstream.extension.** { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod

# Keep compileOnly source-api references intact
-dontwarn eu.kanade.tachiyomi.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn androidx.preference.**
-dontwarn kotlinx.coroutines.**

# Strip verbose debug logs in release APKs (Huawei / Play Protect hygiene)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
