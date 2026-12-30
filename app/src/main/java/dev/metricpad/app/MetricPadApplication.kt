package dev.metricpad.app

import android.app.Application
import android.os.SystemClock
import dev.metricpad.app.core.backup.VaultBackupExporter
import dev.metricpad.app.core.backup.VaultBackupImporter
import dev.metricpad.app.core.media.AndroidImportSourceReader
import dev.metricpad.app.core.media.InMemoryImageDecoder
import dev.metricpad.app.core.media.InMemoryThumbnailGenerator
import dev.metricpad.app.core.media.ThumbnailCache
import dev.metricpad.app.core.media.VaultExporter
import dev.metricpad.app.core.media.VaultImportEngine
import dev.metricpad.app.core.security.AutoLockController
import dev.metricpad.app.core.security.SecurityPreferencesRepository
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.db.MetricPadDatabase
import dev.metricpad.app.core.storage.db.RoomVaultStoreGateway
import dev.metricpad.app.feature.disguise.data.ConverterPreferencesRepository
import dev.metricpad.app.feature.disguise.data.TriggerPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Manual dependency container keeping key ownership, storage, security, and backup lifetimes auditable.
 */
class AppContainer(
    val application: Application,
    val appScope: CoroutineScope
) {
    val converterPrefsRepo: ConverterPreferencesRepository =
        ConverterPreferencesRepository(application)

    val triggerPrefsRepo: TriggerPreferencesRepository =
        TriggerPreferencesRepository(application)

    val securityPrefsRepo: SecurityPreferencesRepository =
        SecurityPreferencesRepository(application)

    val autoLockController: AutoLockController =
        AutoLockController(elapsedRealtimeMs = { SystemClock.elapsedRealtime() })

    val database: MetricPadDatabase = MetricPadDatabase.create(application)

    val fileStore: VaultFileStore = VaultFileStore(
        filesDir = application.filesDir,
        noBackupFilesDir = application.noBackupFilesDir,
        cacheDir = application.cacheDir
    )

    val sessionManager: VaultSessionManager = VaultSessionManager(
        store = RoomVaultStoreGateway(database),
        fileStore = fileStore
    )

    val thumbnailCache: ThumbnailCache = ThumbnailCache(
        fileStore = fileStore,
        sessionManager = sessionManager
    )

    val imageDecoder: InMemoryImageDecoder = InMemoryImageDecoder(
        fileStore = fileStore,
        sessionManager = sessionManager
    )

    val thumbnailGenerator: InMemoryThumbnailGenerator = InMemoryThumbnailGenerator(application)

    val importSourceReader: AndroidImportSourceReader = AndroidImportSourceReader(
        context = application,
        thumbnailGenerator = thumbnailGenerator
    )

    val importEngine: VaultImportEngine = VaultImportEngine(
        fileStore = fileStore,
        sessionManager = sessionManager
    )

    val exporter: VaultExporter = VaultExporter(
        context = application,
        fileStore = fileStore,
        sessionManager = sessionManager
    )

    val backupExporter: VaultBackupExporter = VaultBackupExporter(
        fileStore = fileStore,
        sessionManager = sessionManager
    )

    val backupImporter: VaultBackupImporter = VaultBackupImporter(
        fileStore = fileStore,
        sessionManager = sessionManager
    )
}

class MetricPadApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this, appScope)
        // Clean interrupted `.part` staging files and temp directories on startup without
        // touching committed `.bin` blobs that may belong to any locked vault slot.
        appScope.launch {
            container.fileStore.ensureDirs()
            container.fileStore.sweepStartupOrphans(container.importEngine::isImportActive)
        }
    }
}
