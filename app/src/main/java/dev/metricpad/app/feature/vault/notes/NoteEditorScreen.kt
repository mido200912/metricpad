package dev.metricpad.app.feature.vault.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.metricpad.app.R
import dev.metricpad.app.core.storage.NoteChecklistItem
import dev.metricpad.app.core.storage.NoteMeta
import dev.metricpad.app.core.storage.NoteType
import dev.metricpad.app.core.storage.VaultNote
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.VaultSessionState
import dev.metricpad.app.ui.theme.LocalMetricPadColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Distraction-free monochrome encrypted note & checklist editor.
 * Debounces encrypted Room writes (500ms), flushes on Back / ON_PAUSE / pre-lock hook,
 * and clears all in-memory editor buffers immediately when the vault locks.
 */
@Composable
fun NoteEditorScreen(
    existingNote: VaultNote?,
    initialType: NoteType,
    notesViewModel: NotesViewModel,
    sessionManager: VaultSessionManager,
    onBack: () -> Unit,
    onLockVault: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val sessionState by sessionManager.sessionState.collectAsStateWithLifecycle()

    val resolvedNoteId = remember(existingNote?.id) {
        existingNote?.id ?: UUID.randomUUID().toString()
    }
    val createdAt by remember(existingNote?.id) {
        mutableLongStateOf(existingNote?.meta?.createdAt ?: System.currentTimeMillis())
    }

    var title by remember(existingNote?.id) { mutableStateOf(existingNote?.meta?.title ?: "") }
    var noteType by remember(existingNote?.id) { mutableStateOf(existingNote?.meta?.noteType ?: initialType) }
    var body by remember(existingNote?.id) { mutableStateOf(existingNote?.meta?.body ?: "") }
    var checklistItems by remember(existingNote?.id) {
        mutableStateOf(
            existingNote?.meta?.checklistItems?.sortedBy { it.order }
                ?: if (initialType == NoteType.CHECKLIST) {
                    listOf(NoteChecklistItem(id = UUID.randomUUID().toString(), text = "", checked = false, order = 0))
                } else {
                    emptyList()
                }
        )
    }
    var isPinned by remember(existingNote?.id) { mutableStateOf(existingNote?.meta?.isPinned ?: false) }
    var isDirty by remember(existingNote?.id) { mutableStateOf(false) }
    var savedOnce by remember(existingNote?.id) { mutableStateOf(existingNote != null) }
    var showSavedBadge by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    fun hasMeaningfulContent(): Boolean {
        if (title.isNotBlank()) return true
        return when (noteType) {
            NoteType.TEXT -> body.isNotBlank()
            NoteType.CHECKLIST -> checklistItems.any { it.text.isNotBlank() }
        }
    }

    fun buildCurrentMeta(): NoteMeta {
        val normalizedItems = checklistItems.mapIndexed { idx, item -> item.copy(order = idx) }
        return NoteMeta(
            title = title.trim(),
            noteType = noteType,
            body = body,
            checklistItems = normalizedItems,
            isPinned = isPinned,
            createdAt = createdAt,
            updatedAt = System.currentTimeMillis()
        )
    }

    fun clearEditorBuffers() {
        title = ""
        body = ""
        checklistItems = emptyList()
        isDirty = false
    }

    suspend fun saveNowIfNeeded() {
        if (!isDirty) return
        if (!hasMeaningfulContent() && !savedOnce) {
            isDirty = false
            return
        }
        val saved = notesViewModel.saveNote(resolvedNoteId, buildCurrentMeta())
        if (saved != null) {
            isDirty = false
            savedOnce = true
            showSavedBadge = true
        }
    }

    // Debounced auto-save (500ms after user stops editing)
    LaunchedEffect(title, body, checklistItems, noteType, isPinned, isDirty) {
        if (!isDirty) return@LaunchedEffect
        delay(500L)
        saveNowIfNeeded()
    }

    // Pre-lock hook: encrypt dirty draft synchronously BEFORE DEK wipe, then clear RAM buffers.
    DisposableEffect(sessionManager, resolvedNoteId) {
        val preLockHook: () -> Unit = {
            if (isDirty && (hasMeaningfulContent() || savedOnce)) {
                notesViewModel.flushDirtyNoteBeforeLock(resolvedNoteId, buildCurrentMeta())
            }
            clearEditorBuffers()
        }
        sessionManager.addBeforeLockListener(preLockHook)
        onDispose {
            sessionManager.removeBeforeLockListener(preLockHook)
            clearEditorBuffers()
        }
    }

    // Flush save when pausing (e.g., transient focus shift before onStop)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && isDirty && (hasMeaningfulContent() || savedOnce)) {
                notesViewModel.flushDirtyNoteBeforeLock(resolvedNoteId, buildCurrentMeta())
                isDirty = false
                savedOnce = true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(sessionState) {
        if (sessionState is VaultSessionState.Locked) {
            clearEditorBuffers()
        }
    }

    val exitAndSave: () -> Unit = {
        scope.launch {
            saveNowIfNeeded()
            onBack()
        }
    }

    BackHandler(onBack = exitAndSave)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Editor top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = exitAndSave) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.setup_back_cd),
                    tint = colors.textPrimary
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            if (showSavedBadge && !isDirty) {
                Text(
                    text = stringResource(R.string.notes_saved_indicator),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(end = 4.dp)
                )
            }
            IconButton(
                onClick = {
                    isPinned = !isPinned
                    isDirty = true
                }
            ) {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = stringResource(
                        if (isPinned) R.string.notes_unpin_action else R.string.notes_pin_action
                    ),
                    tint = if (isPinned) colors.textPrimary else colors.textSecondary.copy(alpha = 0.55f)
                )
            }
            // Convert between Text and Checklist cleanly
            IconButton(
                onClick = {
                    if (noteType == NoteType.TEXT) {
                        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        checklistItems = if (lines.isEmpty()) {
                            listOf(NoteChecklistItem(UUID.randomUUID().toString(), "", false, 0))
                        } else {
                            lines.mapIndexed { idx, line ->
                                NoteChecklistItem(UUID.randomUUID().toString(), line, false, idx)
                            }
                        }
                        noteType = NoteType.CHECKLIST
                    } else {
                        body = checklistItems.sortedBy { it.order }
                            .map { it.text }
                            .filter { it.isNotBlank() }
                            .joinToString("\n")
                        noteType = NoteType.TEXT
                    }
                    isDirty = true
                }
            ) {
                Icon(
                    imageVector = if (noteType == NoteType.TEXT) Icons.Rounded.CheckBox else Icons.AutoMirrored.Rounded.Notes,
                    contentDescription = stringResource(
                        if (noteType == NoteType.TEXT) R.string.notes_convert_to_checklist
                        else R.string.notes_convert_to_text
                    ),
                    tint = colors.textSecondary
                )
            }
            if (savedOnce) {
                IconButton(onClick = { showDeleteConfirm = true }) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = colors.destructive
                    )
                }
            }
            IconButton(onClick = onLockVault) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = stringResource(R.string.vault_lock_cd),
                    tint = colors.textPrimary
                )
            }
        }
        HorizontalDivider(color = colors.divider)

        // Title input
        BasicTextField(
            value = title,
            onValueChange = {
                title = it.take(120)
                isDirty = true
                showSavedBadge = false
            },
            textStyle = MaterialTheme.typography.headlineSmall.copy(color = colors.textPrimary),
            cursorBrush = SolidColor(colors.textPrimary),
            singleLine = true,
            decorationBox = { inner ->
                if (title.isEmpty()) {
                    Text(
                        text = stringResource(R.string.notes_editor_title_placeholder),
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textSecondary.copy(alpha = 0.6f)
                    )
                }
                inner()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        )

        if (noteType == NoteType.TEXT) {
            BasicTextField(
                value = body,
                onValueChange = {
                    body = it
                    isDirty = true
                    showSavedBadge = false
                },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.textPrimary),
                decorationBox = { inner ->
                    if (body.isEmpty()) {
                        Text(
                            text = stringResource(R.string.notes_editor_body_placeholder),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textSecondary.copy(alpha = 0.6f)
                        )
                    }
                    inner()
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                itemsIndexed(checklistItems, key = { _, item -> item.id }) { index, item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = item.checked,
                            onCheckedChange = { checked ->
                                checklistItems = checklistItems.map {
                                    if (it.id == item.id) it.copy(checked = checked) else it
                                }
                                isDirty = true
                                showSavedBadge = false
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = colors.textPrimary,
                                uncheckedColor = colors.textSecondary,
                                checkmarkColor = colors.background
                            )
                        )
                        BasicTextField(
                            value = item.text,
                            onValueChange = { updatedText ->
                                checklistItems = checklistItems.map {
                                    if (it.id == item.id) it.copy(text = updatedText.take(300)) else it
                                }
                                isDirty = true
                                showSavedBadge = false
                            },
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = if (item.checked) colors.textSecondary else colors.textPrimary,
                                textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None
                            ),
                            cursorBrush = SolidColor(colors.textPrimary),
                            decorationBox = { inner ->
                                if (item.text.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.notes_checklist_item_placeholder),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = colors.textSecondary.copy(alpha = 0.55f)
                                    )
                                }
                                inner()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 8.dp)
                        )
                        if (index > 0) {
                            IconButton(
                                onClick = {
                                    val mutable = checklistItems.toMutableList()
                                    val moved = mutable.removeAt(index)
                                    mutable.add(index - 1, moved)
                                    checklistItems = mutable.mapIndexed { idx, row -> row.copy(order = idx) }
                                    isDirty = true
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.ArrowUpward,
                                    stringResource(R.string.notes_move_up_cd),
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        if (index < checklistItems.lastIndex) {
                            IconButton(
                                onClick = {
                                    val mutable = checklistItems.toMutableList()
                                    val moved = mutable.removeAt(index)
                                    mutable.add(index + 1, moved)
                                    checklistItems = mutable.mapIndexed { idx, row -> row.copy(order = idx) }
                                    isDirty = true
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.ArrowDownward,
                                    stringResource(R.string.notes_move_down_cd),
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                checklistItems = checklistItems.filterNot { it.id == item.id }
                                    .mapIndexed { idx, row -> row.copy(order = idx) }
                                isDirty = true
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                stringResource(R.string.notes_remove_item_cd),
                                tint = colors.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                item(key = "add_checklist_item") {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        onClick = {
                            val newItem = NoteChecklistItem(
                                id = UUID.randomUUID().toString(),
                                text = "",
                                checked = false,
                                order = checklistItems.size
                            )
                            checklistItems = checklistItems + newItem
                            isDirty = true
                        },
                        shape = RoundedCornerShape(8.dp),
                        color = colors.surfaceElevated,
                        border = BorderStroke(1.dp, colors.divider),
                        modifier = Modifier.padding(horizontal = 8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Icon(Icons.Rounded.Add, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                            Text(
                                text = stringResource(R.string.notes_checklist_add),
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textPrimary,
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        ConfirmDeleteNotesDialog(
            count = 1,
            onConfirm = {
                showDeleteConfirm = false
                isDirty = false
                notesViewModel.deleteNotes(setOf(resolvedNoteId))
                clearEditorBuffers()
                onBack()
            },
            onDismiss = { showDeleteConfirm = false }
        )
    }
}
