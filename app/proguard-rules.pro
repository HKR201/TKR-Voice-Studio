# Preserve FFmpegKit JNI & wrapper classes for release builds
-keep class com.antonkarpenko.ffmpegkit.** { *; }
-dontwarn com.antonkarpenko.ffmpegkit.**
-keep class com.arthenica.ffmpegkit.** { *; }
-dontwarn com.arthenica.ffmpegkit.**

# Preserve OkHttp & Kotlin Coroutines
-dontwarn okhttp3.**
-dontwarn okio.**
