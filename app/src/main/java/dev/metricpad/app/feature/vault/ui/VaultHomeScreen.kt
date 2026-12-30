package dev.metricpad.app.feature.vault.ui

import android.app.Activity
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.metricpad.app.R
import dev.metricpad.app.core.media.ThumbnailCache
import dev.metricpad.app.core.storage.MediaKind
import dev.metricpad.app.core.storage.VaultFolder
import dev.metricpad.app.core.storage.VaultItem
import dev.metricpad.app.feature.disguise.TriggerInputMode
import dev.metricpad.app.feature.vault.VaultEvent
import dev.metricpad.app.feature.vault.VaultFilter
import dev.metricpad.app.feature.vault.VaultFormatters
import dev.metricpad.app.feature.vault.VaultUiState
import dev.metricpad.app.feature.vault.VaultViewModel
import dev.metricpad.app.ui.theme.LocalMetricPadColors

@Composable
fun VaultHomeScreen(
    viewModel: VaultViewModel,
    onBeforeExternalPickerLaunch: () -> Unit,
    onExternalPickerReturned: () -> Unit,
    onOpenItem: ((VaultItem) -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onLockedReturnToCover: () -> Unit,
    applySystemBarInsets: Boolean = true
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val triggerConfig by viewModel.triggerConfig.collectAsStateWithLifecycle()
    val colors = LocalMetricPadColors.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showFabMenu by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var showManageFoldersSheet by remember { mutableStateOf(false) }
    var folderToRename by remember { mutableStateOf<VaultFolder?>(null) }
    var folderToDelete by remember { mutableStateOf<VaultFolder?>(null) }
    var inspectedItem by remember { mutableStateOf<VaultItem?>(null) }
    var moveTargetItemIds by remember { mutableStateOf<Set<String>?>(null) }
    var deleteTargetItemIds by remember { mutableStateOf<Set<String>?>(null) }
    var showSecondaryDialog by remember { mutableStateOf(false) }
    var showTriggerDialog by remember { mutableStateOf(false) }

    var pendingSingleExportItem by remember { mutableStateOf<VaultItem?>(null) }
    var pendingBatchExportItems by remember { mutableStateOf<List<VaultItem>>(emptyList()) }
    var pendingMediaDeleteMeta by remember { mutableStateOf<Pair<Int, Int>?>(null) } // pendingCount, priorUndeletable

    val deleteDoneText = stringResource(R.string.delete_done_toast)
    val exportSingleSuccess = stringResource(R.string.export_single_success)
    val exportSingleFailed = stringResource(R.string.export_single_failed)
    val exportBatchFormat = stringResource(R.string.export_batch_result)
    val originalsAllRemoved = stringResource(R.string.import_originals_deleted_all)
    val originalsPartialFormat = stringResource(R.string.import_originals_partial)
    val secondaryDuplicateErr = stringResource(R.string.secondary_err_duplicate)
    val secondaryCreatedToast = stringResource(R.string.secondary_created_toast)
    val triggerSavedToast = stringResource(R.string.trigger_settings_saved)

    // Photo Picker launcher (Photos & Videos, zero storage permissions)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        onExternalPickerReturned()
        if (uris.isNotEmpty()) {
            viewModel.startImport(uris)
        }
    }

    // SAF multi-document launcher (Audio, Documents, mixed files, zero storage permissions)
    val safDocumentsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        onExternalPickerReturned()
        if (uris.isNotEmpty()) {
            viewModel.startImport(uris)
        }
    }

    // SAF single-file export launcher
    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        onExternalPickerReturned()
        val item = pendingSingleExportItem
        pendingSingleExportItem = null
        if (uri != null && item != null) {
            viewModel.exportSingleItem(
                item = item,
                destinationUri = uri,
                successMessage = exportSingleSuccess,
                failureMessage = exportSingleFailed
            )
        }
    }

    // SAF multi-item directory export launcher
    val openTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        onExternalPickerReturned()
        val items = pendingBatchExportItems
        pendingBatchExportItems = emptyList()
        if (treeUri != null && items.isNotEmpty()) {
            viewModel.exportSelectedItems(
                items = items,
                treeUri = treeUri,
                resultFormat = { exported, failed -> String.format(exportBatchFormat, exported, failed) }
            )
        }
    }

    // Android 11+ MediaStore.createDeleteRequest launcher for verified originals
    val mediaDeleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        onExternalPickerReturned()
        val meta = pendingMediaDeleteMeta
        pendingMediaDeleteMeta = null
        if (meta != null) {
            viewModel.onMediaStoreDeleteResult(
                approved = result.resultCode == Activity.RESULT_OK,
                pendingCount = meta.first,
                priorUndeletable = meta.second,
                allRemovedText = originalsAllRemoved,
                partialFormat = { count -> String.format(originalsPartialFormat, count) }
            )
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is VaultEvent.Message -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(event.text)
                }
                is VaultEvent.LaunchMediaStoreDelete -> {
                    pendingMediaDeleteMeta = event.pendingCount to event.priorUndeletable
                    onBeforeExternalPickerLaunch()
                    mediaDeleteLauncher.launch(
                        IntentSenderRequest.Builder(event.intentSender).build()
                    )
                }
            }
        }
    }

    // Navigate back to converter only if an unlocked session transitions back to locked.
    var sawUnlocked by remember { mutableStateOf(state.isUnlocked) }
    LaunchedEffect(state.isUnlocked) {
        if (state.isUnlocked) {
            sawUnlocked = true
        } else if (sawUnlocked) {
            onLockedReturnToCover()
        }
    }

    // Back press closes multi-select / search first, then locks and returns to Converter.
    BackHandler {
        when {
            showFabMenu -> showFabMenu = false
            state.isMultiSelect -> viewModel.clearSelection()
            state.isSearchOpen -> viewModel.toggleSearch()
            else -> {
                viewModel.lockVault()
                onLockedReturnToCover()
            }
        }
    }

    val launchPhotoPicker: () -> Unit = {
        showFabMenu = false
        onBeforeExternalPickerLaunch()
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        )
    }

    val launchFilePicker: () -> Unit = {
        showFabMenu = false
        onBeforeExternalPickerLaunch()
        safDocumentsLauncher.launch(arrayOf("*/*"))
    }

    val launchSingleExport: (VaultItem) -> Unit = { item ->
        pendingSingleExportItem = item
        onBeforeExternalPickerLaunch()
        createDocumentLauncher.launch(item.meta.originalName)
    }

    val launchBatchExport: (List<VaultItem>) -> Unit = { items ->
        if (items.size == 1) {
            launchSingleExport(items.first())
        } else if (items.isNotEmpty()) {
            pendingBatchExportItems = items
            onBeforeExternalPickerLaunch()
            openTreeLauncher.launch(null)
        }
    }

    val filterTitle = resolveFilterTitle(state.activeFilter, state.folders)

    Scaffold(
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        floatingActionButton = {
            if (!state.isMultiSelect) {
                Box {
                    FloatingActionButton(
                        onClick = { showFabMenu = !showFabMenu },
                        containerColor = colors.textPrimary,
                        contentColor = colors.background,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            imageVector = if (showFabMenu) Icons.Rounded.Close else Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.vault_fab_import_cd)
                        )
                    }
                    DropdownMenu(
                        expanded = showFabMenu,
                        onDismissRequest = { showFabMenu = false },
                        containerColor = colors.surfaceElevated
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.vault_import_media), color = colors.textPrimary) },
                            leadingIcon = {
                                Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, tint = colors.textPrimary)
                            },
                            onClick = launchPhotoPicker
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.vault_import_files), color = colors.textPrimary) },
                            leadingIcon = {
                                Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = colors.textPrimary)
                            },
                            onClick = launchFilePicker
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .then(
                    if (applySystemBarInsets) {
                        Modifier
                            .statusBarsPadding()
                            .navigationBarsPadding()
                    } else {
                        Modifier
                    }
                )
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            if (state.isMultiSelect) {
                val singleSelected = if (state.selectedIds.size == 1) {
                    val onlyId = state.selectedIds.first()
                    state.allItems.firstOrNull { it.id == onlyId }
                } else {
                    null
                }
                MultiSelectTopBar(
                    selectedCount = state.selectedIds.size,
                    allSelectedFavorited = state.allItems
                        .filter { it.id in state.selectedIds }
                        .all { it.meta.isFavorite },
                    onClear = viewModel::clearSelection,
                    onSelectAll = viewModel::selectAllVisible,
                    onInspectSingle = singleSelected?.let { item ->
                        {
                            viewModel.clearSelection()
                            inspectedItem = item
                        }
                    },
                    onToggleFavorite = { makeFavorite ->
                        viewModel.setFavorite(state.selectedIds, makeFavorite)
                    },
                    onMove = { moveTargetItemIds = state.selectedIds },
                    onExport = {
                        val selectedItems = state.allItems.filter { it.id in state.selectedIds }
                        launchBatchExport(selectedItems)
                    },
                    onDelete = { deleteTargetItemIds = state.selectedIds }
                )
            } else {
                VaultTopBar(
                    title = filterTitle,
                    isGridView = state.isGridView,
                    isPrimary = state.isPrimary,
                    showOverflow = showOverflowMenu,
                    onToggleSearch = viewModel::toggleSearch,
                    onToggleGrid = viewModel::toggleGridView,
                    onOpenSettings = onOpenSettings,
                    onLock = {
                        viewModel.lockVault()
                        onLockedReturnToCover()
                    },
                    onOpenOverflow = { showOverflowMenu = true },
                    onDismissOverflow = { showOverflowMenu = false },
                    onManageFolders = {
                        showOverflowMenu = false
                        showManageFoldersSheet = true
                    },
                    onOpenTriggerSettings = {
                        showOverflowMenu = false
                        showTriggerDialog = true
                    },
                    onOpenSecondarySpace = {
                        showOverflowMenu = false
                        showSecondaryDialog = true
                    }
                )
            }

            if (state.isSearchOpen && !state.isMultiSelect) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::updateSearchQuery,
                    placeholder = { Text(stringResource(R.string.vault_search_placeholder)) },
                    singleLine = true,
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = colors.textSecondary)
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.textPrimary,
                        unfocusedBorderColor = colors.divider,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                        cursorColor = colors.textPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            state.exportProgress?.let { (done, total) ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.export_in_progress, done, total),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        color = colors.textPrimary,
                        trackColor = colors.divider,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            FilterChipStrip(
                activeFilter = state.activeFilter,
                folders = state.folders,
                onSelectFilter = viewModel::selectFilter,
                onCreateFolder = { showCreateFolderDialog = true }
            )

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = colors.divider)

            val handleTapItem: (VaultItem) -> Unit = { item ->
                if (state.isMultiSelect) {
                    viewModel.toggleSelection(item.id)
                } else if (onOpenItem != null) {
                    onOpenItem(item)
                } else {
                    inspectedItem = item
                }
            }

            if (state.visibleItems.isEmpty()) {
                VaultEmptyState(
                    isCompletelyEmpty = state.allItems.isEmpty(),
                    onImportMedia = launchPhotoPicker,
                    onImportFiles = launchFilePicker,
                    modifier = Modifier.weight(1f)
                )
            } else if (state.isGridView) {
                VaultGrid(
                    items = state.visibleItems,
                    selectedIds = state.selectedIds,
                    thumbnailCache = viewModel.thumbnailCache,
                    onTapItem = handleTapItem,
                    onLongPressItem = { viewModel.toggleSelection(it.id) },
                    modifier = Modifier.weight(1f)
                )
            } else {
                VaultList(
                    items = state.visibleItems,
                    selectedIds = state.selectedIds,
                    thumbnailCache = viewModel.thumbnailCache,
                    onTapItem = handleTapItem,
                    onLongPressItem = { viewModel.toggleSelection(it.id) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    // Item details modal (Stage 2 tap behavior; Stage 3 swaps in viewers via onOpenItem)
    inspectedItem?.let { current ->
        // Keep metadata fresh if item was favorited/moved while sheet is open.
        val liveItem = state.allItems.firstOrNull { it.id == current.id }
        if (liveItem == null) {
            inspectedItem = null
        } else {
            val folderName = state.folders.firstOrNull { it.id == liveItem.meta.folderId }?.meta?.name
            ItemDetailsSheet(
                item = liveItem,
                folderName = folderName,
                onToggleFavorite = {
                    viewModel.setFavorite(setOf(liveItem.id), !liveItem.meta.isFavorite)
                },
                onMove = {
                    inspectedItem = null
                    moveTargetItemIds = setOf(liveItem.id)
                },
                onExport = {
                    inspectedItem = null
                    launchSingleExport(liveItem)
                },
                onDelete = {
                    inspectedItem = null
                    deleteTargetItemIds = setOf(liveItem.id)
                },
                onDismiss = { inspectedItem = null }
            )
        }
    }

    // Folder creation & management dialogs
    if (showCreateFolderDialog) {
        FolderNameDialog(
            title = stringResource(R.string.folder_create_title),
            onConfirm = viewModel::createFolder,
            onDismiss = { showCreateFolderDialog = false }
        )
    }

    if (showManageFoldersSheet) {
        ManageFoldersSheet(
            folders = state.folders,
            onRename = { folder ->
                showManageFoldersSheet = false
                folderToRename = folder
            },
            onDelete = { folder ->
                showManageFoldersSheet = false
                folderToDelete = folder
            },
            onDismiss = { showManageFoldersSheet = false }
        )
    }

    folderToRename?.let { folder ->
        FolderNameDialog(
            title = stringResource(R.string.folder_rename_title),
            initialName = folder.meta.name,
            onConfirm = { newName -> viewModel.renameFolder(folder.id, newName) },
            onDismiss = { folderToRename = null }
        )
    }

    folderToDelete?.let { folder ->
        AlertDialog(
            onDismissRequest = { folderToDelete = null },
            containerColor = colors.surfaceElevated,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(stringResource(R.string.folder_delete_title)) },
            text = { Text(stringResource(R.string.folder_delete_message, folder.meta.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteFolder(folder.id)
                        folderToDelete = null
                    }
                ) {
                    Text(stringResource(R.string.action_delete), color = colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { folderToDelete = null }) {
                    Text(stringResource(R.string.action_cancel), color = colors.textSecondary)
                }
            }
        )
    }

    moveTargetItemIds?.let { ids ->
        MoveToFolderSheet(
            folders = state.folders,
            onSelectFolder = { targetFolder ->
                viewModel.moveItemsToFolder(ids, targetFolder)
            },
            onDismiss = { moveTargetItemIds = null }
        )
    }

    deleteTargetItemIds?.let { ids ->
        ConfirmPermanentDeleteDialog(
            count = ids.size,
            onConfirm = { viewModel.deleteItemsPermanently(ids, deleteDoneText) },
            onDismiss = { deleteTargetItemIds = null }
        )
    }

    // Import progress & post-import summary with verified original deletion prompt
    state.importProgress?.let { progress ->
        ImportProgressCard(
            progress = progress,
            onCancel = viewModel::cancelImport
        )
    }

    state.importSummary?.let { summary ->
        ImportSummaryDialog(
            summary = summary,
            onKeepOriginals = viewModel::dismissImportSummary,
            onDeleteOriginals = {
                val verifiedSourceIds = summary.succeeded.map { it.sourceId }
                viewModel.requestDeleteVerifiedOriginals(
                    verifiedSourceIds = verifiedSourceIds,
                    allRemovedText = originalsAllRemoved,
                    partialFormat = { count -> String.format(originalsPartialFormat, count) }
                )
            }
        )
    }

    // Secondary space & trigger settings (ONLY reachable when unlocked as PRIMARY)
    if (showSecondaryDialog && state.isPrimary) {
        SecondarySpaceSetupDialog(
            alreadyConfigured = state.hasSecondarySlot,
            isPinMode = triggerConfig.inputMode == TriggerInputMode.KEYPAD_PIN,
            onSubmit = { chars, onDone ->
                viewModel.createSecondarySpace(chars, secondaryCreatedToast) { result ->
                    if (result.isSuccess) {
                        onDone(null)
                    } else {
                        val err = result.exceptionOrNull()
                        val msg = if (viewModel.isDuplicatePassphraseError(err)) {
                            secondaryDuplicateErr
                        } else {
                            err?.message ?: "Failed"
                        }
                        onDone(msg)
                    }
                }
            },
            onDismiss = { showSecondaryDialog = false }
        )
    }

    if (showTriggerDialog && state.isPrimary) {
        TriggerRuleDialog(
            initial = triggerConfig,
            onSave = { updated -> viewModel.updateTriggerConfig(updated, triggerSavedToast) },
            onDismiss = { showTriggerDialog = false }
        )
    }
}

@Composable
private fun VaultTopBar(
    title: String,
    isGridView: Boolean,
    isPrimary: Boolean,
    showOverflow: Boolean,
    onToggleSearch: () -> Unit,
    onToggleGrid: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    onLock: () -> Unit,
    onOpenOverflow: () -> Unit,
    onDismissOverflow: () -> Unit,
    onManageFolders: () -> Unit,
    onOpenTriggerSettings: () -> Unit,
    onOpenSecondarySpace: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onToggleSearch) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = stringResource(R.string.vault_search_cd),
                tint = colors.textSecondary
            )
        }
        IconButton(onClick = onToggleGrid) {
            Icon(
                imageVector = if (isGridView) Icons.AutoMirrored.Rounded.FormatListBulleted else Icons.Rounded.GridView,
                contentDescription = stringResource(
                    if (isGridView) R.string.vault_list_view_cd else R.string.vault_grid_view_cd
                ),
                tint = colors.textSecondary
            )
        }
        if (onOpenSettings != null) {
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = stringResource(R.string.vault_settings_cd),
                    tint = colors.textSecondary
                )
            }
        }
        IconButton(onClick = onLock) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = stringResource(R.string.vault_lock_cd),
                tint = colors.textPrimary
            )
        }
        Box {
            IconButton(onClick = onOpenOverflow) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.vault_more_cd),
                    tint = colors.textSecondary
                )
            }
            DropdownMenu(
                expanded = showOverflow,
                onDismissRequest = onDismissOverflow,
                containerColor = colors.surfaceElevated
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.vault_menu_manage_folders), color = colors.textPrimary) },
                    onClick = onManageFolders
                )
                if (onOpenSettings == null && isPrimary) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.vault_menu_trigger_settings), color = colors.textPrimary) },
                        onClick = onOpenTriggerSettings
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.vault_menu_secondary_space), color = colors.textPrimary) },
                        onClick = onOpenSecondarySpace
                    )
                }
            }
        }
    }
}

@Composable
private fun MultiSelectTopBar(
    selectedCount: Int,
    allSelectedFavorited: Boolean,
    onClear: () -> Unit,
    onSelectAll: () -> Unit,
    onInspectSingle: (() -> Unit)?,
    onToggleFavorite: (Boolean) -> Unit,
    onMove: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceElevated)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onClear) {
            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_cancel), tint = colors.textPrimary)
        }
        Text(
            text = stringResource(R.string.vault_selected_count, selectedCount),
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f)
        )
        if (onInspectSingle != null) {
            IconButton(onClick = onInspectSingle) {
                Icon(Icons.Rounded.Info, contentDescription = stringResource(R.string.viewer_info_cd), tint = colors.textSecondary)
            }
        }
        IconButton(onClick = onSelectAll) {
            Icon(Icons.Rounded.SelectAll, contentDescription = stringResource(R.string.vault_select_all_cd), tint = colors.textSecondary)
        }
        IconButton(onClick = { onToggleFavorite(!allSelectedFavorited) }) {
            Icon(
                imageVector = if (allSelectedFavorited) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                contentDescription = stringResource(R.string.vault_favorite_action),
                tint = colors.textPrimary
            )
        }
        IconButton(onClick = onMove) {
            Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = stringResource(R.string.vault_move_action), tint = colors.textPrimary)
        }
        IconButton(onClick = onExport) {
            Icon(Icons.Rounded.FileDownload, contentDescription = stringResource(R.string.vault_export_action), tint = colors.textPrimary)
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.vault_delete_action), tint = colors.destructive)
        }
    }
}

@Composable
private fun FilterChipStrip(
    activeFilter: VaultFilter,
    folders: List<VaultFolder>,
    onSelectFilter: (VaultFilter) -> Unit,
    onCreateFolder: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    val staticFilters = listOf(
        VaultFilter.All to R.string.vault_filter_all,
        VaultFilter.Photos to R.string.vault_filter_photos,
        VaultFilter.Videos to R.string.vault_filter_videos,
        VaultFilter.Audio to R.string.vault_filter_audio,
        VaultFilter.Documents to R.string.vault_filter_documents,
        VaultFilter.Favorites to R.string.vault_filter_favorites
    )

    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        items(staticFilters, key = { it.second }) { (filter, labelRes) ->
            FilterChipItem(
                label = stringResource(labelRes),
                selected = activeFilter == filter,
                onClick = { onSelectFilter(filter) }
            )
        }
        items(folders, key = { "folder_${it.id}" }) { folder ->
            val filter = VaultFilter.Folder(folder.id)
            FilterChipItem(
                label = folder.meta.name,
                selected = activeFilter == filter,
                onClick = { onSelectFilter(filter) }
            )
        }
        item(key = "add_folder_chip") {
            Surface(
                onClick = onCreateFolder,
                shape = RoundedCornerShape(8.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.divider)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.vault_new_folder_chip),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterChipItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (selected) colors.textPrimary else colors.surfaceElevated,
        border = BorderStroke(1.dp, if (selected) colors.textPrimary else colors.divider)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.background else colors.textSecondary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultGrid(
    items: List<VaultItem>,
    selectedIds: Set<String>,
    thumbnailCache: ThumbnailCache,
    onTapItem: (VaultItem) -> Unit,
    onLongPressItem: (VaultItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        items(items, key = { it.id }) { item ->
            val isSelected = item.id in selectedIds
            Box(
                modifier = Modifier
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceElevated)
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) colors.textPrimary else colors.divider,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .combinedClickable(
                        onClick = { onTapItem(item) },
                        onLongClick = { onLongPressItem(item) }
                    )
            ) {
                VaultThumbnailContent(
                    item = item,
                    thumbnailCache = thumbnailCache,
                    modifier = Modifier.fillMaxSize()
                )

                // Video duration badge
                if (item.meta.mediaKind == MediaKind.VIDEO) {
                    val dur = VaultFormatters.formatDuration(item.meta.durationMs)
                    Surface(
                        color = colors.background.copy(alpha = 0.82f),
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = colors.textPrimary,
                                modifier = Modifier.size(12.dp)
                            )
                            if (dur != null) {
                                Text(
                                    text = dur,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textPrimary,
                                    modifier = Modifier.padding(start = 2.dp)
                                )
                            }
                        }
                    }
                }

                // Favorite indicator
                if (item.meta.isFavorite) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(colors.background.copy(alpha = 0.78f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }

                // Selection checkmark
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(colors.background),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultList(
    items: List<VaultItem>,
    selectedIds: Set<String>,
    thumbnailCache: ThumbnailCache,
    onTapItem: (VaultItem) -> Unit,
    onLongPressItem: (VaultItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current
    LazyColumn(
        contentPadding = PaddingValues(vertical = 8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        items(items, key = { it.id }) { item ->
            val isSelected = item.id in selectedIds
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isSelected) colors.surfaceActive else colors.background)
                    .combinedClickable(
                        onClick = { onTapItem(item) },
                        onLongClick = { onLongPressItem(item) }
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.divider, RoundedCornerShape(8.dp))
                ) {
                    VaultThumbnailContent(
                        item = item,
                        thumbnailCache = thumbnailCache,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                ) {
                    Text(
                        text = item.meta.originalName,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val metaLine = buildString {
                        append(VaultFormatters.formatByteSize(item.meta.sizeBytes))
                        VaultFormatters.formatDuration(item.meta.durationMs)?.let {
                            append(" · ")
                            append(it)
                        }
                        append(" · ")
                        append(VaultFormatters.formatTimestamp(item.meta.importedAt))
                    }
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (item.meta.isFavorite) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            HorizontalDivider(
                color = colors.divider,
                thickness = 0.5.dp,
                modifier = Modifier.padding(start = 76.dp, end = 16.dp)
            )
        }
    }
}

@Composable
private fun VaultThumbnailContent(
    item: VaultItem,
    thumbnailCache: ThumbnailCache,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current
    val thumbUuid = item.meta.thumbFileUuid

    if (thumbUuid != null) {
        var bitmap by remember(thumbUuid) {
            mutableStateOf(thumbnailCache.getCached(thumbUuid))
        }
        LaunchedEffect(thumbUuid) {
            if (bitmap == null) {
                bitmap = thumbnailCache.loadThumbnail(thumbUuid)
            }
        }
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = item.meta.originalName,
                contentScale = ContentScale.Crop,
                modifier = modifier
            )
            return
        }
    }

    val fallbackIcon = when (item.meta.mediaKind) {
        MediaKind.PHOTO -> Icons.Rounded.Image
        MediaKind.VIDEO -> Icons.Rounded.Videocam
        MediaKind.AUDIO -> Icons.Rounded.AudioFile
        MediaKind.DOCUMENT -> Icons.Rounded.Description
    }
    Box(
        modifier = modifier.background(colors.surfaceElevated),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = fallbackIcon,
            contentDescription = item.meta.originalName,
            tint = colors.textSecondary,
            modifier = Modifier.size(26.dp)
        )
    }
}

@Composable
private fun VaultEmptyState(
    isCompletelyEmpty: Boolean,
    onImportMedia: () -> Unit,
    onImportFiles: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.FolderOpen,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(36.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(
                if (isCompletelyEmpty) R.string.vault_empty_title else R.string.vault_empty_filtered
            ),
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary
        )
        if (isCompletelyEmpty) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.vault_empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(modifier = Modifier.height(20.dp))
            OutlinedButton(
                onClick = onImportMedia,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.vault_import_media), color = colors.textPrimary)
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onImportFiles,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.vault_import_files), color = colors.textPrimary)
            }
        }
    }
}

@Composable
private fun resolveFilterTitle(filter: VaultFilter, folders: List<VaultFolder>): String = when (filter) {
    VaultFilter.All -> stringResource(R.string.vault_filter_all)
    VaultFilter.Photos -> stringResource(R.string.vault_filter_photos)
    VaultFilter.Videos -> stringResource(R.string.vault_filter_videos)
    VaultFilter.Audio -> stringResource(R.string.vault_filter_audio)
    VaultFilter.Documents -> stringResource(R.string.vault_filter_documents)
    VaultFilter.Favorites -> stringResource(R.string.vault_filter_favorites)
    is VaultFilter.Folder -> folders.firstOrNull { it.id == filter.folderId }?.meta?.name
        ?: stringResource(R.string.vault_filter_all)
}
