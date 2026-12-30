# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

# Room generated implementations are referenced by generated code.
-keep class * extends androidx.room.RoomDatabase { *; }

# JavaScript bridge used by the scan WebView.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# OkHttp platform warnings on Android are harmless.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
