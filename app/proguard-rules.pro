# App-specific R8 rules. Libraries bring their own; add rules here only for a
# confirmed release-only failure.

# OpenTelemetry (pulled in by the Anthropic SDK) is annotated with AutoValue, a compile-time-only
# annotation that isn't on the runtime classpath.
-dontwarn com.google.auto.value.AutoValue
-dontwarn com.google.auto.value.AutoValue$Builder

# Native runtime uses JNI class names.
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-dontwarn java.awt.**
-dontwarn javax.swing.**
