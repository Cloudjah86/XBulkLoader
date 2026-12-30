# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

# Room generated implementations are referenced by generated code.
-keep class * extends androidx.room.RoomDatabase { *; }

# OkHttp platform warnings on Android are harmless.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
