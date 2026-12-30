package dev.metricpad.app.feature.vault.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.metricpad.app.R
import dev.metricpad.app.core.media.InMemoryImageDecoder
import dev.metricpad.app.core.storage.MediaKind
import dev.metricpad.app.core.storage.NoteType
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultItem
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.feature.settings.BackupRestoreScreen
import dev.metricpad.app.feature.settings.SettingsViewModel
import dev.metricpad.app.feature.settings.VaultSettingsScreen
import dev.metricpad.app.feature.vault.VaultViewModel
import dev.metricpad.app.feature.vault.notes.NoteEditorScreen
import dev.metricpad.app.feature.vault.notes.NotesListScreen
import dev.metricpad.app.feature.vault.notes.NotesViewModel
import dev.metricpad.app.feature.vault.viewer.AudioPlayerScreen
import dev.metricpad.app.feature.vault.viewer.DocumentViewerScreen
import dev.metricpad.app.feature.vault.viewer.PhotoViewerScreen
import dev.metricpad.app.feature.vault.viewer.VideoPlayerScreen
import dev.metricpad.app.ui.theme.LocalMetricPadColors

private enum class VaultTab {
    FILES,
    NOTES
}

private sealed interface VaultOverlay {
    data class OpenMediaItem(val itemId: String, val kind: MediaKind) : VaultOverlay
    data class OpenNoteEditor(val noteId: String?, val initialType: NoteType) : VaultOverlay
    data object OpenSettings : VaultOverlay
    data object OpenBackupRestore : VaultOverlay
}

/**
 * Top-level unlocked vault workspace unifying Files, Encrypted Notes, In-Memory Viewers,
 * Vault Settings, and Encrypted Backup/Restore. Tears down all overlays immediately on lock.
 */
@Composable
fun VaultShellScreen(
    vaultViewModel: VaultViewModel,
    notesViewModel: NotesViewModel,
    settingsViewModel: SettingsViewModel,
    fileStore: VaultFileStore,
    sessionManager: VaultSessionManager,
    imageDecoder: InMemoryImageDecoder,
    onBeforeExternalPickerLaunch: () -> Unit,
    onExternalPickerReturned: () -> Unit,
    onLockedReturnToCover: () -> Unit
) {
    val sessionState by sessionManager.sessionState.collectAsStateWithLifecycle()
    val isSessionUnlocked = sessionState is dev.metricpad.app.core.storage.VaultSessionState.Unlocked
    val vaultState by vaultViewModel.uiState.collectAsStateWithLifecycle()
    val notesState by notesViewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalMetricPadColors.current

    var activeTab by remember { mutableStateOf(VaultTab.FILES) }
    var activeOverlay by remember { mutableStateOf<VaultOverlay?>(null) }

    // Viewer-level detail/move/delete/export state
    var viewerInfoItem by remember { mutableStateOf<VaultItem?>(null) }
    var viewerMoveItemId by remember { mutableStateOf<String?>(null) }
    var viewerDeleteItemId by remember { mutableStateOf<String?>(null) }
    var pendingViewerExportItem by remember { mutableStateOf<VaultItem?>(null) }

    val deleteDoneText = stringResource(R.string.delete_done_toast)
    val exportSingleSuccess = stringResource(R.string.export_single_success)
    val exportSingleFailed = stringResource(R.string.export_single_failed)

    val viewerExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        onExternalPickerReturned()
        val item = pendingViewerExportItem
        pendingViewerExportItem = null
        if (uri != null && item != null) {
            vaultViewModel.exportSingleItem(
                item = item,
                destinationUri = uri,
                successMessage = exportSingleSuccess,
                failureMessage = exportSingleFailed
            )
        }
    }

    val launchViewerExport: (VaultItem) -> Unit = { item ->
        pendingViewerExportItem = item
        onBeforeExternalPickerLaunch()
        viewerExportLauncher.launch(item.meta.originalName)
    }

    // Tear down overlays and return immediately to disguise when vault locks.
    // Driven directly by sessionManager.sessionState (synchronous truth) to prevent any initial
    // stateIn placeholder from falsely re-locking on first composition after unlock.
    LaunchedEffect(isSessionUnlocked) {
        if (!isSessionUnlocked) {
            activeOverlay = null
            viewerInfoItem = null
            viewerMoveItemId = null
            viewerDeleteItemId = null
            onLockedReturnToCover()
        }
    }

    if (!isSessionUnlocked) {
        return
    }

    when (val overlay = activeOverlay) {
        VaultOverlay.OpenSettings -> {
            VaultSettingsScreen(
                settingsViewModel = settingsViewModel,
                onBeforeExternalPickerLaunch = onBeforeExternalPickerLaunch,
                onExternalPickerReturned = onExternalPickerReturned,
                onOpenBackupRestore = { activeOverlay = VaultOverlay.OpenBackupRestore },
                onBack = { activeOverlay = null }
            )
            return
        }

        VaultOverlay.OpenBackupRestore -> {
            BackupRestoreScreen(
                settingsViewModel = settingsViewModel,
                onBeforeExternalPickerLaunch = onBeforeExternalPickerLaunch,
                onExternalPickerReturned = onExternalPickerReturned,
                onBack = { activeOverlay = VaultOverlay.OpenSettings }
            )
            return
        }

        is VaultOverlay.OpenNoteEditor -> {
            val existing = overlay.noteId?.let { id -> notesState.allNotes.firstOrNull { it.id == id } }
            NoteEditorScreen(
                existingNote = existing,
                initialType = overlay.initialType,
                notesViewModel = notesViewModel,
                sessionManager = sessionManager,
                onBack = { activeOverlay = null },
                onLockVault = {
                    activeOverlay = null
                    vaultViewModel.lockVault()
                    onLockedReturnToCover()
                }
            )
            return
        }

        is VaultOverlay.OpenMediaItem -> {
            val liveItem = vaultState.allItems.firstOrNull { it.id == overlay.itemId }
            if (liveItem == null) {
                LaunchedEffect(overlay.itemId) { activeOverlay = null }
                return
            }

            BackHandler { activeOverlay = null }

            when (overlay.kind) {
                MediaKind.PHOTO -> {
                    val photoList = remember(vaultState.visibleItems, liveItem.id) {
                        val filtered = vaultState.visibleItems.filter { it.meta.mediaKind == MediaKind.PHOTO }
                        if (filtered.any { it.id == liveItem.id }) filtered else listOf(liveItem)
                    }
                    PhotoViewerScreen(
                        photos = photoList,
                        initialItemId = liveItem.id,
                        imageDecoder = imageDecoder,
                        onToggleFavorite = { item ->
                            vaultViewModel.setFavorite(setOf(item.id), !item.meta.isFavorite)
                        },
                        onShowInfo = { item -> viewerInfoItem = item },
                        onExport = launchViewerExport,
                        onRequestDelete = { item -> viewerDeleteItemId = item.id },
                        onBack = { activeOverlay = null }
                    )
                }

                MediaKind.VIDEO -> {
                    VideoPlayerScreen(
                        item = liveItem,
                        fileStore = fileStore,
                        sessionManager = sessionManager,
                        onToggleFavorite = {
                            vaultViewModel.setFavorite(setOf(liveItem.id), !liveItem.meta.isFavorite)
                        },
                        onShowInfo = { viewerInfoItem = liveItem },
                        onExport = { launchViewerExport(liveItem) },
                        onRequestDelete = { viewerDeleteItemId = liveItem.id },
                        onBack = { activeOverlay = null }
                    )
                }

                MediaKind.AUDIO -> {
                    val audioList = remember(vaultState.visibleItems, liveItem.id) {
                        val filtered = vaultState.visibleItems.filter { it.meta.mediaKind == MediaKind.AUDIO }
                        if (filtered.any { it.id == liveItem.id }) filtered else listOf(liveItem)
                    }
                    AudioPlayerScreen(
                        audioItems = audioList,
                        initialItemId = liveItem.id,
                        fileStore = fileStore,
                        sessionManager = sessionManager,
                        onToggleFavorite = { item ->
                            vaultViewModel.setFavorite(setOf(item.id), !item.meta.isFavorite)
                        },
                        onShowInfo = { item -> viewerInfoItem = item },
                        onExport = launchViewerExport,
                        onRequestDelete = { item -> viewerDeleteItemId = item.id },
                        onBack = { activeOverlay = null }
                    )
                }

                MediaKind.DOCUMENT -> {
                    DocumentViewerScreen(
                        item = liveItem,
                        fileStore = fileStore,
                        sessionManager = sessionManager,
                        onToggleFavorite = {
                            vaultViewModel.setFavorite(setOf(liveItem.id), !liveItem.meta.isFavorite)
                        },
                        onShowInfo = { viewerInfoItem = liveItem },
                        onExport = { launchViewerExport(liveItem) },
                        onRequestDelete = { viewerDeleteItemId = liveItem.id },
                        onBack = { activeOverlay = null }
                    )
                }
            }

            viewerInfoItem?.let { target ->
                val fresh = vaultState.allItems.firstOrNull { it.id == target.id }
                if (fresh == null) {
                    viewerInfoItem = null
                } else {
                    val folderName = vaultState.folders.firstOrNull { it.id == fresh.meta.folderId }?.meta?.name
                    ItemDetailsSheet(
                        item = fresh,
                        folderName = folderName,
                        onToggleFavorite = {
                            vaultViewModel.setFavorite(setOf(fresh.id), !fresh.meta.isFavorite)
                        },
                        onMove = {
                            viewerInfoItem = null
                            viewerMoveItemId = fresh.id
                        },
                        onExport = {
                            viewerInfoItem = null
                            launchViewerExport(fresh)
                        },
                        onDelete = {
                            viewerInfoItem = null
                            viewerDeleteItemId = fresh.id
                        },
                        onDismiss = { viewerInfoItem = null }
                    )
                }
            }

            viewerMoveItemId?.let { id ->
                MoveToFolderSheet(
                    folders = vaultState.folders,
                    onSelectFolder = { folderId ->
                        vaultViewModel.moveItemsToFolder(setOf(id), folderId)
                    },
                    onDismiss = { viewerMoveItemId = null }
                )
            }

            viewerDeleteItemId?.let { id ->
                ConfirmPermanentDeleteDialog(
                    count = 1,
                    onConfirm = {
                        vaultViewModel.deleteItemsPermanently(setOf(id), deleteDoneText)
                        if ((activeOverlay as? VaultOverlay.OpenMediaItem)?.itemId == id) {
                            activeOverlay = null
                        }
                    },
                    onDismiss = { viewerDeleteItemId = null }
                )
            }
            return
        }

        null -> Unit
    }

    // Root Vault Shell with Files & Notes tabs
    BackHandler(enabled = activeTab == VaultTab.NOTES && !notesState.isMultiSelect && !notesState.isSearchOpen) {
        activeTab = VaultTab.FILES
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Box(modifier = Modifier.weight(1f)) {
            when (activeTab) {
                VaultTab.FILES -> {
                    VaultHomeScreen(
                        viewModel = vaultViewModel,
                        onBeforeExternalPickerLaunch = onBeforeExternalPickerLaunch,
                        onExternalPickerReturned = onExternalPickerReturned,
                        onOpenItem = { item ->
                            activeOverlay = VaultOverlay.OpenMediaItem(
                                itemId = item.id,
                                kind = item.meta.mediaKind
                            )
                        },
                        onOpenSettings = { activeOverlay = VaultOverlay.OpenSettings },
                        onLockedReturnToCover = onLockedReturnToCover,
                        applySystemBarInsets = false
                    )
                }

                VaultTab.NOTES -> {
                    NotesListScreen(
                        viewModel = notesViewModel,
                        onOpenNote = { note ->
                            activeOverlay = VaultOverlay.OpenNoteEditor(
                                noteId = note.id,
                                initialType = note.meta.noteType
                            )
                        },
                        onCreateNote = { type ->
                            activeOverlay = VaultOverlay.OpenNoteEditor(
                                noteId = null,
                                initialType = type
                            )
                        },
                        onLockVault = {
                            vaultViewModel.lockVault()
                            onLockedReturnToCover()
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        HorizontalDivider(color = colors.divider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            VaultBottomTabItem(
                icon = Icons.Rounded.FolderOpen,
                label = stringResource(R.string.vault_tab_files),
                selected = activeTab == VaultTab.FILES,
                onClick = { activeTab = VaultTab.FILES },
                modifier = Modifier.weight(1f)
            )
            VaultBottomTabItem(
                icon = Icons.Rounded.EditNote,
                label = stringResource(R.string.vault_tab_notes),
                selected = activeTab == VaultTab.NOTES,
                onClick = { activeTab = VaultTab.NOTES },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun VaultBottomTabItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current
    val tint = if (selected) colors.textPrimary else colors.textSecondary.copy(alpha = 0.7f)
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = tint
        )
    }
}
