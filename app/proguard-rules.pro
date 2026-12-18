# Native libraries are called via JNI / reflection; keep their classes intact.
-keep class libXray.** { *; }
-keep class hev.htproxy.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Gson serializes these models by reflection (SharedPreferences storage).
-keep class com.github.mohammed_mahmoudzadeh.meow.vpn.config.ServerConfig { *; }
-keepattributes Signature
-keepattributes *Annotation*
