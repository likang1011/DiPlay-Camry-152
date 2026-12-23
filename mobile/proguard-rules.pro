# R8 dead-code-only shrinking rules (Gate 3/4 opt-in via -PdiplayEnableR8=true).
# Keep names readable and protect all Pioneer OEM reflection and JNI entrypoints.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

-keep class jp.pioneer.** { *; }
-dontwarn jp.pioneer.**

-keep class com.shilapi.xcertplay.pioneer.** { *; }
-keep class com.shilapi.xcertplay.platform.** { *; }
-keep class com.shilapi.xcertplay.transport.UsbBulkTransfer { *; }
-keep class com.shilapi.xcertplay.network.UserspaceLwip { *; }
-keep class com.shilapi.xcertplay.media.FfmpegNative { *; }
-keep class com.shilapi.xcertplay.airplay.NativeChacha { *; }

-keepclasseswithmembernames class * {
    native <methods>;
}
