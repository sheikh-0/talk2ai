# App-specific R8 rules. Libraries bring their own; add rules here only for a
# confirmed release-only failure.

# OpenTelemetry (pulled in by the Anthropic SDK) is annotated with AutoValue, a compile-time-only
# annotation that isn't on the runtime classpath.
-dontwarn com.google.auto.value.AutoValue
-dontwarn com.google.auto.value.AutoValue$Builder
