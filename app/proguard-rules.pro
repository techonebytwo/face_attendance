# SQLCipher JNI
-keep class net.zetetic.database.** { *; }
-keep class net.zetetic.database.sqlcipher.** { *; }
# LiteRT / TFLite JNI entry points
-keep class org.tensorflow.lite.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn org.tensorflow.lite.**
-dontwarn com.google.ai.edge.litert.**
# kotlinx.serialization (backup format)
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class com.faceattendance.kiosk.**$$serializer { *; }
-keepclasseswithmembers class com.faceattendance.kiosk.** { kotlinx.serialization.KSerializer serializer(...); }
# Strip verbose/debug/info logs from release builds (no personal data in release logs).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
-dontwarn com.google.android.play.**
-dontwarn com.google.ai.edge.litert.deployment.**
