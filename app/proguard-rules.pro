# MetricPad R8 / ProGuard Release Hardening Rules
# Preserves Kotlinx Serialization DTOs, Room schema/migrations, Media3 encrypted DataSource,
# BiometricPrompt components, launcher entry points, and strips all android.util.Log calls.

# ---------------------------------------------------------------------------
# 1. Kotlinx Serialization (Encrypted Room Metadata, .mpbak Backup Manifests, Converter Recents)
# ---------------------------------------------------------------------------
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Preserve every @Serializable DTO, its fields, Companion, and generated $$serializer so
# JSON property names are NEVER obfuscated across upgrades or backup/restore rounds.
-keep @kotlinx.serialization.Serializable class dev.metricpad.app.** { *; }
-keep,includedescriptorclasses class dev.metricpad.app.**$$serializer { *; }
-keepclassmembers class dev.metricpad.app.** {
    *** Companion;
}
-keepclasseswithmembers class dev.metricpad.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Preserve all app enum names used by Kotlinx Serialization and DataStore Enum.valueOf().
-keep enum dev.metricpad.app.** { *; }

# ---------------------------------------------------------------------------
# 2. Room Database, Entities, DAOs, and Schema Migrations
# ---------------------------------------------------------------------------
-keep class dev.metricpad.app.core.storage.db.MetricPadDatabase { *; }
-keep class dev.metricpad.app.core.storage.db.MetricPadDatabase_Impl { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class dev.metricpad.app.** { *; }
-keep @androidx.room.Dao interface dev.metricpad.app.** { *; }
-keep class * extends androidx.room.migration.Migration { *; }
-dontwarn androidx.room.paging.**

# ---------------------------------------------------------------------------
# 3. Launcher Entry Points & Activity-Alias Switching
# ---------------------------------------------------------------------------
# Manifest <activity-alias> entries (.alias.MetricPadAlias, .alias.UnitLogAlias,
# .alias.SimpleTimerAlias) target .MainActivity directly; keep MainActivity & alias manager intact.
-keep class dev.metricpad.app.MetricPadApplication { *; }
-keep class dev.metricpad.app.MainActivity { *; }
-keep class dev.metricpad.app.core.security.IconAliasManager { *; }
-keep class dev.metricpad.app.core.security.LauncherIconAlias { *; }

# ---------------------------------------------------------------------------
# 4. Media3 ExoPlayer & Custom EncryptedChunkDataSource
# ---------------------------------------------------------------------------
-keep class dev.metricpad.app.core.media.EncryptedChunkDataSource { *; }
-keep class dev.metricpad.app.core.media.EncryptedChunkDataSourceFactory { *; }
-keep class dev.metricpad.app.core.media.OfflineBandwidthMeter { *; }
-keep class dev.metricpad.app.core.media.VaultMediaUri { *; }
-keepclassmembers class * extends androidx.media3.datasource.BaseDataSource {
    public <init>(...);
}

# ---------------------------------------------------------------------------
# 5. BiometricPrompt & Keystore Wrapper
# ---------------------------------------------------------------------------
-keep class dev.metricpad.app.core.security.BiometricKeyManager { *; }
-keep class androidx.biometric.BiometricPrompt$** { *; }

# ---------------------------------------------------------------------------
# 6. Privacy Hardening: Strip All android.util.Log Calls in Release Builds
# ---------------------------------------------------------------------------
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
}
