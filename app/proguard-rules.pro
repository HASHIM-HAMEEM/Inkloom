-keep class io.legere.pdfiumandroid.** { *; }

# Room-generated database implementations are instantiated reflectively (WorkManager, ML Kit).
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Encoder

-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**

# AndroidX Ink loads renderer/native implementations through library discovery. Keep the public
# engine surface stable in minified builds; the native .so files themselves are packaged by Gradle.
-keep class androidx.ink.** { *; }
