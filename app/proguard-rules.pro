# ==============================================================================
# OJO (大眼仔) R8 Full Mode ProGuard Rules
# ==============================================================================

# 1. Stack trace readability & metadata required by R8 Full Mode
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,AnnotationDefault,RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations

# 2. kotlinx.serialization (all @Serializable models, enums, Companion & $$serializer)
# Covers:
# - data/session/SessionModels.kt (UserProfile, WeiboSession)
# - data/db/model/PostPayloads.kt (MediaType, VideoQualityVariant, PostMediaItem, ExternalLinkCard, RetweetedPostPayload)
# - data/ai/AiProviderConfig.kt (AiHealthStatus, AiRoutingMode, AiProviderConfig, AiQuickPrompt)
# - data/ai/AiPreferencesRepository.kt (private PersistedAiProviderConfig)
# - data/backup/BackupModels.kt (OjoBackupEnvelope, OjoBackupPayload, AiQuickPromptBackupItem,
#     BlockRuleBackupItem, GroupPreferenceBackupItem, AppPreferencesBackup, AiNodeBackupItem)
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.ojo.app.** {
    *;
}
-keep,includedescriptorclasses class com.ojo.app.**$$serializer { *; }
-keepclassmembers class com.ojo.app.** {
    *** Companion;
    <init>(int, ..., kotlinx.serialization.internal.SerializationConstructorMarker);
}
-keepclassmembers class com.ojo.app.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.ojo.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-keepclassmembers enum com.ojo.app.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    public static kotlin.enums.EnumEntries getEntries();
}

# 3. Room Database (OjoDatabase, Entities, DAOs, KSP-generated *_Impl & MIGRATION_*)
-keep class * extends androidx.room.RoomDatabase {
    <init>();
    public static ** getInstance(...);
}
-keep @androidx.room.Database class com.ojo.app.** { *; }
-keep @androidx.room.Entity class com.ojo.app.** { *; }
-keep @androidx.room.Dao interface com.ojo.app.** { *; }
-keep class com.ojo.app.data.db.**_Impl { *; }
-keep class com.ojo.app.data.db.**_Impl$* { *; }
-keep class * extends androidx.room.migration.Migration { *; }
-keepclassmembers class com.ojo.app.data.db.OjoDatabase$Companion {
    private static final androidx.room.migration.Migration MIGRATION_*;
    public static final androidx.room.migration.Migration MIGRATION_*;
}
-dontwarn androidx.room.paging.**

# 4. OkHttp 5 / Okio optional TLS & JVM platform classes
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.**

# 5. Jsoup HTML parser optional annotations & XML APIs
-dontwarn org.jsoup.**
-dontwarn org.jspecify.**

# 6. Coil 3 (ServiceLoader fetchers/decoders & SingletonImageLoader.Factory)
-keep class * implements coil3.util.FetcherServiceLoaderTarget {
    <init>(...);
    *;
}
-keep class * implements coil3.util.DecoderServiceLoaderTarget {
    <init>(...);
    *;
}
-keep class com.ojo.app.OjoApplication {
    public coil3.ImageLoader newImageLoader(...);
}
-dontwarn coil3.**

# 7. Media3 (ExoPlayer, HLS reflective factory, SimpleCache, CacheDataSource, PlayerView)
-keep class androidx.media3.exoplayer.hls.HlsMediaSource$Factory {
    <init>(androidx.media3.datasource.DataSource$Factory);
    <init>(androidx.media3.exoplayer.hls.HlsDataSourceFactory);
}
-keep class androidx.media3.ui.PlayerView { *; }
-keep class androidx.media3.datasource.cache.** { *; }
-dontwarn androidx.media3.**

# 8. Telephoto sub-sampling ultra-long image viewer
-keep class me.saket.telephoto.subsamplingimage.** { *; }
-dontwarn me.saket.telephoto.**

# 9. ZXing Core offline QR generator
-dontwarn com.google.zxing.**

# 10. DataStore Preferences (protobuf-lite) & Coroutines
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}
-dontwarn kotlinx.coroutines.**

# 11. WebView clients & in-app diagnostics (keep OjoAppLogger & OjoCrashHandler intact in Release)
-keepclassmembers class * extends android.webkit.WebViewClient { *; }
-keepclassmembers class * extends android.webkit.WebChromeClient { *; }
-keep class com.ojo.app.diagnostics.OjoAppLogger { *; }
-keep class com.ojo.app.diagnostics.OjoCrashHandler { *; }
