# Native code (JNI) looks these classes, fields and methods up by name.
-keep class ai.moonshine.voice.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclasseswithmembernames class app.trace.llm.NativeLlm { native <methods>; }
-keep class net.zetetic.database.** { *; }

# Moonshine's optional downloader and Android helpers reference libraries Trace
# doesn't ship (it never calls them).
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn androidx.work.**
-dontwarn androidx.appcompat.**
-dontwarn com.google.android.material.**

# Release builds: remove verbose/debug/info logging entirely (Trace never logs
# transcripts or audio, and this makes sure nothing chatty survives either).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
