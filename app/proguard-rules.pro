# R8 rules for OmniLand. Android components named in the manifest, views named in
# layouts and native methods are kept by the default rules; these add what R8 can't see.

# The Rust library (libomniland.so) finds Native.call by its JNI name
# Java_com_theglitchh_NothingLand_core_Native_call: class and method must keep their names.
-keep class com.theglitchh.NothingLand.core.Native {
    native <methods>;
}

# Readable stack traces in crash reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Volley (update check) still has an optional path through the old Apache HTTP client,
# which Android no longer ships; it is never used.
-dontwarn org.apache.http.**
-dontwarn android.net.http.AndroidHttpClient
