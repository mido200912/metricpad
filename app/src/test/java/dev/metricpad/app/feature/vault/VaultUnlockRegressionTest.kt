package dev.metricpad.app.feature.vault

import dev.metricpad.app.core.storage.InMemoryVaultStoreGateway
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.VaultSessionState
import dev.metricpad.app.feature.vault.notes.NotesViewModel
import dev.metricpad.app.feature.vault.ui.normalizeAsciiDigits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class VaultUnlockRegressionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val mainDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun notesViewModelUpdatesEagerlyBeforeAnyCollectorAttaches() = runTest(mainDispatcher) {
        val store = InMemoryVaultStoreGateway()
        val fileStore = VaultFileStore(
            filesDir = tempFolder.newFolder("files"),
            noBackupFilesDir = tempFolder.newFolder("nobackup"),
            cacheDir = tempFolder.newFolder("cache")
        )
        val sessionManager = VaultSessionManager(
            store = store,
            fileStore = fileStore,
            kdfIterations = 10_000,
            cryptoDispatcher = mainDispatcher,
            ioDispatcher = mainDispatcher
        )

        // Instantiate NotesViewModel BEFORE unlock with zero UI collectors attached.
        val notesVm = NotesViewModel(sessionManager = sessionManager, appScope = backgroundScope)
        advanceUntilIdle()
        assertFalse(notesVm.uiState.value.isUnlocked)

        assertTrue(sessionManager.createPrimaryVault("2580".toCharArray()).isSuccess)
        assertTrue(sessionManager.unlock("2580".toCharArray()))
        assertTrue(sessionManager.sessionState.value is VaultSessionState.Unlocked)

        // Because SharingStarted.Eagerly is used, uiState transitions immediately without waiting
        // for a Compose collector to subscribe first (preventing false re-lock on first frame).
        advanceUntilIdle()
        assertTrue(notesVm.uiState.value.isUnlocked)

        sessionManager.lock()
        advanceUntilIdle()
        assertFalse(notesVm.uiState.value.isUnlocked)
    }

    @Test
    fun normalizeAsciiDigitsConvertsArabicAndPersianDigitsToAscii() {
        assertEquals("1234", normalizeAsciiDigits("١٢٣٤"))
        assertEquals("0987", normalizeAsciiDigits("۰۹۸۷"))
        assertEquals("2580", normalizeAsciiDigits("25-80 abc"))
    }
}
