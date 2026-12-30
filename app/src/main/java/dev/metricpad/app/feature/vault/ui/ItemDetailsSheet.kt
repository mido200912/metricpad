package dev.metricpad.app.feature.vault.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.metricpad.app.R
import dev.metricpad.app.core.storage.MediaKind
import dev.metricpad.app.core.storage.VaultItem
import dev.metricpad.app.feature.vault.VaultFormatters
import dev.metricpad.app.ui.theme.LocalMetricPadColors

/**
 * Stage 2 item inspection sheet invoked by the Stage 3 `onOpenItem` hook.
 * Shows decrypted metadata and quick item actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemDetailsSheet(
    item: VaultItem,
    folderName: String?,
    onToggleFavorite: () -> Unit,
    onMove: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    val meta = item.meta

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        contentColor = colors.textPrimary,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = meta.originalName,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.prefs_close_cd),
                        tint = colors.textSecondary
                    )
                }
            }

            HorizontalDivider(color = colors.divider)
            Spacer(modifier = Modifier.height(12.dp))

            val kindLabel = when (meta.mediaKind) {
                MediaKind.PHOTO -> stringResource(R.string.vault_filter_photos)
                MediaKind.VIDEO -> stringResource(R.string.vault_filter_videos)
                MediaKind.AUDIO -> stringResource(R.string.vault_filter_audio)
                MediaKind.DOCUMENT -> stringResource(R.string.vault_filter_documents)
            }

            DetailRow(stringResource(R.string.details_kind_label), kindLabel)
            DetailRow(stringResource(R.string.details_mime_label), meta.mimeType)
            DetailRow(stringResource(R.string.details_size_label), VaultFormatters.formatByteSize(meta.sizeBytes))
            if (meta.width != null && meta.height != null) {
                DetailRow(stringResource(R.string.details_dimensions_label), "${meta.width} × ${meta.height}")
            }
            VaultFormatters.formatDuration(meta.durationMs)?.let { duration ->
                DetailRow(stringResource(R.string.details_duration_label), duration)
            }
            DetailRow(stringResource(R.string.details_sha256_label), meta.sha256Hex.take(16))
            DetailRow(stringResource(R.string.details_imported_label), VaultFormatters.formatTimestamp(meta.importedAt))
            DetailRow(
                stringResource(R.string.details_folder_label),
                folderName ?: stringResource(R.string.folder_uncategorized)
            )

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = colors.divider)
            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DetailActionTile(
                    icon = if (meta.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    label = stringResource(
                        if (meta.isFavorite) R.string.vault_unfavorite_action else R.string.vault_favorite_action
                    ),
                    tint = colors.textPrimary,
                    onClick = onToggleFavorite,
                    modifier = Modifier.weight(1f)
                )
                DetailActionTile(
                    icon = Icons.AutoMirrored.Rounded.DriveFileMove,
                    label = stringResource(R.string.vault_move_action),
                    tint = colors.textPrimary,
                    onClick = onMove,
                    modifier = Modifier.weight(1f)
                )
                DetailActionTile(
                    icon = Icons.Rounded.FileDownload,
                    label = stringResource(R.string.vault_export_action),
                    tint = colors.textPrimary,
                    onClick = onExport,
                    modifier = Modifier.weight(1f)
                )
                DetailActionTile(
                    icon = Icons.Rounded.DeleteOutline,
                    label = stringResource(R.string.vault_delete_action),
                    tint = colors.destructive,
                    onClick = onDelete,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    val colors = LocalMetricPadColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary
        )
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp)
            )
        }
    }
}

@Composable
private fun DetailActionTile(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMetricPadColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.divider),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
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
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
