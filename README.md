# MetricPad (`dev.metricpad.app`)

MetricPad is a completely offline, ad-free, privacy-first Android application built with Kotlin and Jetpack Compose.

On the surface, it is a minimalist offline **Unit Converter** supporting 8 measurement categories (`Length`, `Weight`, `Temperature`, `Area`, `Volume`, `Data`, `Speed`, `Time`) with `BigDecimal` precision. Behind a user-configured trigger gesture inside the converter sits an encrypted local file, media, and notes space with optional **dual-space (primary + secondary/decoy)** isolation.

## Privacy Guarantees

- **Zero network access:** Neither `INTERNET` nor `ACCESS_NETWORK_STATE` is declared or merged into the APK (Media3's transitive `ACCESS_NETWORK_STATE` is stripped via `tools:node="remove"` and paired with `OfflineBandwidthMeter`).
- **Zero broad storage or runtime permissions:** Imports and exports rely exclusively on Android's Photo Picker (`PickMultipleVisualMedia`) and Storage Access Framework (`OpenMultipleDocuments`, `CreateDocument`, `OpenDocumentTree`). The only normal permission declared is `USE_BIOMETRIC` (for optional, disabled-by-default primary-space unlock).
- **Backup & transfer exclusion:** `android:allowBackup="false"`, `backup_rules.xml`, and `data_extraction_rules.xml` exclude app files, Room databases, and DataStore preferences from cloud backup and device transfer.
- **Screen capture & background lock:** Applies `WindowManager.LayoutParams.FLAG_SECURE` while unlocked (configurable inside settings) and clears keys, media buffers, thumbnail caches, and the navigation back stack back to the Unit Converter on background lock (`IMMEDIATE_ON_BACKGROUND` by default, or `30s` / `1m` / `5m` inactivity timers, plus optional shake/flip panic gestures).
- **Plausible deniability:** Primary and secondary spaces share the same encrypted directory (`files/store/*.bin`) and SQLite schema with no plaintext `isDecoy` marker. When unlocked as `SECONDARY`, decoy management and biometric settings are hidden and `.mpbak` exports include only the active space.

## Architecture & Package Layout

```text
app/src/main/java/dev/metricpad/app/
├── core/
│   ├── crypto/      # PBKDF2-HMAC-SHA256, DEK wrap/rewrap, 64 KiB chunked AES-256-GCM + random-access reader
│   ├── storage/     # Room DB v2 (MIGRATION_1_2), AAD-bound encrypted metadata codecs, VaultFileStore, VaultSessionManager
│   ├── media/       # Streaming SAF/Photo Picker importer, SHA-256 verifier, in-memory thumbnail/photo decoders,
│   │                # Media3 EncryptedChunkDataSource + OfflineBandwidthMeter, zero-wiped PdfTempSession
│   ├── security/    # AutoLockController, PanicSensorMonitor, BiometricKeyManager, IconAliasManager, SecurityPreferencesRepository
│   └── backup/      # .mpbak streaming binary format (MPBAK1), VaultBackupExporter, VaultBackupImporter
├── feature/
│   ├── disguise/    # Standalone Unit Converter (BigDecimal math, recents, preferences) & decoupled stealth trigger bridge
│   ├── vault/       # Albums/folders, grid/list, multi-select, import/export, in-memory Photo/Video/Audio/Doc viewers, Encrypted Notes
│   └── settings/    # VaultSettingsScreen, passphrase rotation, trigger editor, decoy management, icon switcher, backup/restore
└── ui/theme/        # Stark monochrome theme (matte dark default + optional light cover converter)
```

## Cryptographic Design Summary

- **Key hierarchy (per space slot):**
  - A 256-bit Key Encryption Key (KEK) is derived from the user's PIN/passphrase using `PBKDF2WithHmacSHA256` with a unique 32-byte random salt and **210,000 iterations** on `Dispatchers.Default`.
  - A random 256-bit Data Encryption Key (DEK) is wrapped with the KEK via `AES/GCM/NoPadding` and a random 12-byte IV. Rotating a passphrase re-wraps only the 32-byte DEK without re-encrypting stored `.bin` files.
  - Slot role (`PRIMARY` vs. `SECONDARY`) is stored only inside the DEK-encrypted `verifyBlob`.
  - Optional biometric unlock (primary space only, off by default) wraps the primary DEK under an Android Keystore `AES/GCM/NoPadding` key requiring `BIOMETRIC_STRONG` authentication and invalidated on new biometric enrollment.
- **Chunked authenticated file encryption (`MPV1`):**
  - Imported files and in-memory generated thumbnails are streamed in **64 KiB** plaintext chunks using `AES/GCM/NoPadding` into `filesDir/store/<random-uuid>.bin.part`, SHA-256 verified by full chunk decryption, and atomically renamed to `.bin`.
  - Each file derives a per-file subkey via HKDF-Expand-SHA256 from the slot DEK and random `fileId`, uses deterministic `baseNonce XOR chunkIndex` nonces, and binds `{magic, version, fileId, chunkIndex, isFinalChunk}` in per-chunk AAD to detect chunk reordering, splicing, or truncation.
- **Encrypted SQLite metadata (Room v2):**
  - Folder names, filenames, MIME types, dimensions, durations, favorites, SHA-256 digests, file UUIDs, and notes/checklists are serialized and encrypted with the slot DEK (`AES/GCM/NoPadding`, random 12-byte nonce, AAD bound to `{slotId, recordId}`).
- **Streaming `.mpbak` offline backups (`MPBAK1`):**
  - Uses an independent backup passphrase (`PBKDF2WithHmacSHA256`, 210,000 iterations, fresh 32-byte salt, 12-byte base nonce) and 64 KiB chunked AES-GCM with the 62-byte preamble authenticated in every chunk's AAD.
  - Export and restore stream-transcode directly between the active slot's DEK and the backup key in bounded ~64 KiB memory buffers with zero plaintext temp files, fresh non-colliding UUIDs on restore, and SHA-256 verification before commit.
- **Documented PDF viewer trade-off (`PdfTempSession`):**
  - Android's platform `android.graphics.pdf.PdfRenderer` requires a seekable `ParcelFileDescriptor` backed by a filesystem file rather than an in-memory stream.
  - When viewing a PDF, `TempPdfFileHandle` decrypts strictly into `noBackupFilesDir/tmp/<random-uuid>.tmp` (excluded from backups), and on viewer exit or `VaultSessionManager.lock()` closes `PdfRenderer`/`ParcelFileDescriptor`, overwrites the entire file with zeros, truncates to 0 bytes, syncs, and unlinks it. Startup sweeping in `VaultFileStore` clears `noBackupFilesDir/tmp/` on crash recovery.
  - Photos, videos (`EncryptedChunkDataSource`), audio (`EncryptedChunkDataSource`), text documents (5 MiB cap), thumbnails, and notes never write plaintext to disk.

## Release Signing Setup (Local)

Release builds (`assembleRelease`) enable R8 minification, resource shrinking, `isDebuggable = false`, and log stripping. Without a signing configuration, `./gradlew assembleRelease` produces an **unsigned** release APK (`app-release-unsigned.apk`).

To build a locally signed release APK:

1. Generate a PKCS12 signing keystore (keep it strictly private and outside version control):

   ```bash
   keytool -genkeypair -v \
     -keystore metricpad-release.jks \
     -storetype PKCS12 \
     -keyalg RSA -keysize 4096 -validity 10000 \
     -alias metricpad
   ```

2. Create an untracked `keystore.properties` file in the repository root (already excluded by `.gitignore`):

   ```properties
   storeFile=/absolute/path/to/metricpad-release.jks
   storePassword=YOUR_STORE_PASSWORD
   keyAlias=metricpad
   keyPassword=YOUR_KEY_PASSWORD
   ```

   Alternatively, export environment variables instead of creating `keystore.properties`:

   ```bash
   export METRICPAD_STORE_FILE=/absolute/path/to/metricpad-release.jks
   export METRICPAD_STORE_PASSWORD=...
   export METRICPAD_KEY_ALIAS=metricpad
   export METRICPAD_KEY_PASSWORD=...
   ```

3. Build the signed release APK:

   ```bash
   ./gradlew assembleRelease
   ```

## Build & Verification Commands

Requires JDK 17+ (project compiles Java 17 bytecode with `compileSdk = 35`, `minSdk = 26`, `targetSdk = 35`).

```bash
# Run all JVM & Robolectric unit tests (Debug + Release)
./gradlew test

# Run Android Lint checks
./gradlew lintDebug

# Build Debug APK
./gradlew assembleDebug

# Build Release APK (R8 minified + shrunk)
./gradlew assembleRelease
```

## Localization

Full English (`res/values/strings.xml`) and Arabic RTL (`res/values-ar/strings.xml`) localization is included, with neutral launcher alias labels (`MetricPad` / `محول الوحدات`, `UnitLog` / `سجل القياس`, `SimpleTimer` / `مؤقت بسيط`) and automated string-key and placeholder parity verification (`LocalizationParityTest`).
