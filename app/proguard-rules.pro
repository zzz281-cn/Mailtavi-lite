# Keep Hilt / Room / Mime4j / Tink / Kotlinx Serialization / OkHttp rules for R8
-dontwarn org.apache.james.mime4j.**
-dontwarn java.lang.instrument.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.zmail.**$$serializer { *; }
-keepclassmembers class com.zmail.** {
    *** Companion;
}
-keepclasseswithmembers class com.zmail.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Tink crypto primitives & protobuf reflection
-keepclassmembers class * extends com.google.crypto.tink.shaded.protobuf.GeneratedMessageLite {
    <fields>;
}
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.crypto.tink.**

# Room entities / DAOs / generated impls
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keepclassmembers class com.zmail.core.storage.** { <fields>; <init>(...); }

# OkHttp / Okio
-dontwarn okhttp3.internal.platform.**
-dontwarn okio.**

# Mime4j
-keep class org.apache.james.mime4j.** { *; }

# Keep WorkManager / BroadcastReceiver / Service entry points
-keep class com.zmail.core.sync.P0SyncWorker { *; }
-keep class com.zmail.core.sync.CopyOtpReceiver { *; }
-keep class com.zmail.core.sync.TokenRefreshForegroundService { *; }

# Google ML Kit On-Device Translation & Language Identification
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
-keep class com.google.android.gms.internal.mlkit_translate.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_translate.**
-keep class com.google.android.gms.internal.mlkit_language_id.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_language_id.**
-keep class com.google.android.gms.internal.mlkit_language_id_common.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_language_id_common.**
-keepclasseswithmembernames class * {
    native <methods>;
}
