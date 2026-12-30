package dev.metricpad.app.feature.vault.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.metricpad.app.R
import dev.metricpad.app.core.storage.NoteType
import dev.metricpad.app.core.storage.VaultNote
import dev.metricpad.app.feature.vault.VaultFormatters
import dev.metricpad.app.ui.theme.LocalMetricPadColors

@Composable
fun NotesListScreen(
    viewModel: NotesViewModel,
    onOpenNote: (VaultNote) -> Unit,
    onCreateNote: (NoteType) -> Unit,
    onLockVault: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalMetricPadColors.current

    var showFabMenu by remember { mutableStateOf(false) }
    var deleteIds by remember { mutableStateOf<Set<String>?>(null) }

    BackHandler(enabled = state.isMultiSelect || state.isSearchOpen || showFabMenu) {
        when {
            showFabMenu -> showFabMenu = false
            state.isMultiSelect -> viewModel.clearSelection()
            state.isSearchOpen -> viewModel.toggleSearch()
        }
    }

    Scaffold(
        modifier = modifier,
        containerColor = colors.background,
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
                            contentDescription = stringResource(R.string.notes_new_text)
                        )
                    }
                    DropdownMenu(
                        expanded = showFabMenu,
                        onDismissRequest = { showFabMenu = false },
                        containerColor = colors.surfaceElevated
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.notes_new_text), color = colors.textPrimary) },
                            leadingIcon = { Icon(Icons.Rounded.EditNote, null, tint = colors.textPrimary) },
                            onClick = {
                                showFabMenu = false
                                onCreateNote(NoteType.TEXT)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.notes_new_checklist), color = colors.textPrimary) },
                            leadingIcon = { Icon(Icons.Rounded.CheckBox, null, tint = colors.textPrimary) },
                            onClick = {
                                showFabMenu = false
                                onCreateNote(NoteType.CHECKLIST)
                            }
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
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            if (state.isMultiSelect) {
                val allPinned = state.allNotes
                    .filter { it.id in state.selectedIds }
                    .all { it.meta.isPinned }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceElevated)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = viewModel::clearSelection) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.action_cancel), tint = colors.textPrimary)
                    }
                    Text(
                        text = stringResource(R.string.vault_selected_count, state.selectedIds.size),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { viewModel.setPinned(state.selectedIds, !allPinned) }) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = stringResource(
                                if (allPinned) R.string.notes_unpin_action else R.string.notes_pin_action
                            ),
                            tint = colors.textPrimary
                        )
                    }
                    IconButton(onClick = { deleteIds = state.selectedIds }) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.action_delete),
                            tint = colors.destructive
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.notes_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = viewModel::toggleSearch) {
                        Icon(Icons.Rounded.Search, stringResource(R.string.vault_search_cd), tint = colors.textSecondary)
                    }
                    IconButton(onClick = onLockVault) {
                        Icon(Icons.Rounded.Lock, stringResource(R.string.vault_lock_cd), tint = colors.textPrimary)
                    }
                }
            }

            if (state.isSearchOpen && !state.isMultiSelect) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::updateSearchQuery,
                    placeholder = { Text(stringResource(R.string.notes_search_placeholder)) },
                    singleLine = true,
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                Icon(Icons.Rounded.Close, null, tint = colors.textSecondary)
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

            HorizontalDivider(color = colors.divider)

            val hasResults = state.pinnedNotes.isNotEmpty() || state.otherNotes.isNotEmpty()
            if (!hasResults) {
                NotesEmptyState(
                    isCompletelyEmpty = state.allNotes.isEmpty(),
                    onNewText = { onCreateNote(NoteType.TEXT) },
                    onNewChecklist = { onCreateNote(NoteType.CHECKLIST) },
                    modifier = Modifier.weight(1f)
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (state.pinnedNotes.isNotEmpty()) {
                        item(key = "hdr_pinned") {
                            Text(
                                text = stringResource(R.string.notes_pinned_section),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                        items(state.pinnedNotes, key = { it.id }) { note ->
                            NotePreviewCard(
                                note = note,
                                isSelected = note.id in state.selectedIds,
                                onClick = {
                                    if (state.isMultiSelect) viewModel.toggleSelection(note.id)
                                    else onOpenNote(note)
                                },
                                onLongClick = { viewModel.toggleSelection(note.id) }
                            )
                        }
                    }

                    if (state.otherNotes.isNotEmpty()) {
                        if (state.pinnedNotes.isNotEmpty()) {
                            item(key = "hdr_other") {
                                Text(
                                    text = stringResource(R.string.notes_other_section),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textSecondary,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                )
                            }
                        }
                        items(state.otherNotes, key = { it.id }) { note ->
                            NotePreviewCard(
                                note = note,
                                isSelected = note.id in state.selectedIds,
                                onClick = {
                                    if (state.isMultiSelect) viewModel.toggleSelection(note.id)
                                    else onOpenNote(note)
                                },
                                onLongClick = { viewModel.toggleSelection(note.id) }
                            )
                        }
                    }
                }
            }
        }
    }

    deleteIds?.let { ids ->
        ConfirmDeleteNotesDialog(
            count = ids.size,
            onConfirm = {
                viewModel.deleteNotes(ids)
                deleteIds = null
            },
            onDismiss = { deleteIds = null }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotePreviewCard(
    note: VaultNote,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    val meta = note.meta
    val displayTitle = meta.title.ifBlank { stringResource(R.string.notes_untitled) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) colors.surfaceActive else colors.surfaceElevated,
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) colors.textPrimary else colors.divider
        ),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (meta.isPinned) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .size(15.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (meta.noteType == NoteType.CHECKLIST) {
                val total = meta.checklistItems.size
                val done = meta.checklistItems.count { it.checked }
                Text(
                    text = stringResource(R.string.notes_checklist_progress, done, total),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary
                )
                val previewLines = meta.checklistItems
                    .sortedBy { it.order }
                    .take(3)
                    .map { item ->
                        val mark = if (item.checked) "[x]" else "[ ]"
                        "$mark ${item.text}"
                    }
                    .joinToString("\n")
                if (previewLines.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = previewLines,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (meta.body.isNotBlank()) {
                Text(
                    text = meta.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = VaultFormatters.formatTimestamp(meta.updatedAt),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary.copy(alpha = 0.78f)
            )
        }
    }
}

@Composable
private fun NotesEmptyState(
    isCompletelyEmpty: Boolean,
    onNewText: () -> Unit,
    onNewChecklist: () -> Unit,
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
            imageVector = Icons.Rounded.EditNote,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(36.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(
                if (isCompletelyEmpty) R.string.notes_empty_title else R.string.notes_empty_search
            ),
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary
        )
        if (isCompletelyEmpty) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.notes_empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(20.dp))
            OutlinedButton(
                onClick = onNewText,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.notes_new_text), color = colors.textPrimary)
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onNewChecklist,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.notes_new_checklist), color = colors.textPrimary)
            }
        }
    }
}

@Composable
fun ConfirmDeleteNotesDialog(
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    val body = if (count == 1) {
        stringResource(R.string.notes_delete_confirm_single)
    } else {
        stringResource(R.string.notes_delete_confirm_plural, count)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text(stringResource(R.string.notes_delete_confirm_title)) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.action_delete), color = colors.destructive)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = colors.textSecondary)
            }
        }
    )
}
