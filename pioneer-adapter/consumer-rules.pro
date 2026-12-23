# Keep Pioneer OEM reflection targets and JNI entrypoints when R8 dead-code shrinking is enabled.
-keep class jp.pioneer.** { *; }
-dontwarn jp.pioneer.**
-keep class com.shilapi.xcertplay.pioneer.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
